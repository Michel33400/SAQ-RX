#include <jni.h>
#include <oboe/Oboe.h>
#include <cmath>
#include <algorithm>
#include <atomic>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

struct Biquad {
    double b0 = 1.0, b1 = 0.0, b2 = 0.0;
    double a1 = 0.0, a2 = 0.0;
    double z1 = 0.0, z2 = 0.0;

    inline double process(double in) {
        double out = in * b0 + z1;
        z1 = in * b1 + z2 - a1 * out;
        z2 = in * b2 - a2 * out;
        return out;
    }

    void reset() { z1 = 0.0; z2 = 0.0; }

    void setBandPass(double sr, double freq, double bw) {
        double omega = 2.0 * M_PI * freq / sr;
        double sn = std::sin(omega);
        double cs = std::cos(omega);
        double Q = freq / bw;
        double alpha = sn / (2.0 * Q);
        double a0 = 1.0 + alpha;
        b0 = alpha / a0; b1 = 0.0; b2 = -alpha / a0;
        a1 = (-2.0 * cs) / a0; a2 = (1.0 - alpha) / a0;
    }

    void setLowPass(double sr, double cutoff) {
        double omega = 2.0 * M_PI * cutoff / sr;
        double sn = std::sin(omega);
        double cs = std::cos(omega);
        double alpha = sn / (2.0 * 0.707);
        double a0 = 1.0 + alpha;
        b0 = ((1.0 - cs) / 2.0) / a0; b1 = (1.0 - cs) / a0; b2 = ((1.0 - cs) / 2.0) / a0;
        a1 = (-2.0 * cs) / a0; a2 = (1.0 - alpha) / a0;
    }
};

class SaqEngine : public oboe::AudioStreamDataCallback {
public:
    std::shared_ptr<oboe::AudioStream> inStream;
    std::shared_ptr<oboe::AudioStream> outStream;

    double sampleRate = 48000.0;
    std::atomic<double> targetFreq{17200.0};
    std::atomic<double> bandwidth{100.0};
    std::atomic<float> gain{20.0f};
    std::atomic<float> peakLevel{0.0f};
    std::atomic<bool> needsUpdate{true};

    Biquad bp1, bp2, lpf;
    double bfoPhase = 0.0;
    double bfoInc = 0.0;
    std::vector<float> inputBuffer;

    void updateFilters() {
        double f = targetFreq.load();
        double bw = bandwidth.load() * 1.55;
        bp1.setBandPass(sampleRate, f, bw);
        bp2.setBandPass(sampleRate, f, bw);
        lpf.setLowPass(sampleRate, 1200.0);
        double bfoFreq = f - 700.0;
        bfoInc = (2.0 * M_PI * bfoFreq) / sampleRate;
        needsUpdate.store(false);
    }

    bool start(int inputDeviceId) {
        bp1.reset(); bp2.reset(); lpf.reset();
        bfoPhase = 0.0;

        oboe::AudioStreamBuilder inBuilder;
        inBuilder.setDirection(oboe::Direction::Input)
                 ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                 ->setSharingMode(oboe::SharingMode::Exclusive)
                 ->setFormat(oboe::AudioFormat::Float)
                 ->setChannelCount(1)
                 ->setSampleRate(48000)
                 ->setInputPreset(oboe::InputPreset::Unprocessed);

        if (inputDeviceId > 0) {
            inBuilder.setDeviceId(inputDeviceId);
        }

        if (inBuilder.openStream(inStream) != oboe::Result::OK) return false;
        sampleRate = inStream->getSampleRate();
        updateFilters();

        oboe::AudioStreamBuilder outBuilder;
        outBuilder.setDirection(oboe::Direction::Output)
                  ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                  ->setFormat(oboe::AudioFormat::Float)
                  ->setChannelCount(1)
                  ->setSampleRate(static_cast<int32_t>(sampleRate))
                  ->setDataCallback(this);

        if (outBuilder.openStream(outStream) != oboe::Result::OK) {
            inStream->close();
            return false;
        }

        inputBuffer.resize(4096, 0.0f);
        inStream->requestStart();
        outStream->requestStart();
        return true;
    }

    void stop() {
        if (outStream) { outStream->stop(); outStream->close(); outStream.reset(); }
        if (inStream) { inStream->stop(); inStream->close(); inStream.reset(); }
        peakLevel.store(0.0f);
    }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData, int32_t numFrames) override {
        if (needsUpdate.load()) updateFilters();

        float *out = static_cast<float *>(audioData);
        if (static_cast<int32_t>(inputBuffer.size()) < numFrames) {
            inputBuffer.resize(numFrames);
        }

        auto res = inStream->read(inputBuffer.data(), numFrames, 0);
        int32_t framesRead = (res == oboe::Result::OK) ? res.value() : 0;

        float g = gain.load();
        float maxPeak = 0.0f;

        for (int32_t i = 0; i < numFrames; ++i) {
            double sig = (i < framesRead) ? static_cast<double>(inputBuffer[i]) : 0.0;
            sig = bp1.process(sig);
            sig = bp2.process(sig);

            float absVal = std::abs(static_cast<float>(sig));
            if (absVal > maxPeak) maxPeak = absVal;

            double bfo = std::sin(bfoPhase);
            bfoPhase += bfoInc;
            if (bfoPhase >= 2.0 * M_PI) bfoPhase -= 2.0 * M_PI;

            double audio = lpf.process(sig * bfo * 2.0);
            float finalOut = static_cast<float>(audio) * g;
            out[i] = std::clamp(finalOut, -0.95f, 0.95f);
        }

        peakLevel.store(maxPeak);
        return oboe::DataCallbackResult::Continue;
    }
};

static SaqEngine engine;

extern "C" {
JNIEXPORT jboolean JNICALL Java_com_vlf_saqrx_MainActivity_nativeStart(JNIEnv *, jobject, jint devId) {
    return engine.start(devId);
}
JNIEXPORT void JNICALL JNICALL Java_com_vlf_saqrx_MainActivity_nativeStop(JNIEnv *, jobject) {
    engine.stop();
}
JNIEXPORT void JNICALL Java_com_vlf_saqrx_MainActivity_nativeSetFreq(JNIEnv *, jobject, jdouble freq) {
    engine.targetFreq.store(freq);
    engine.needsUpdate.store(true);
}
JNIEXPORT void JNICALL Java_com_vlf_saqrx_MainActivity_nativeSetBw(JNIEnv *, jobject, jdouble bw) {
    engine.bandwidth.store(bw);
    engine.needsUpdate.store(true);
}
JNIEXPORT void JNICALL Java_com_vlf_saqrx_MainActivity_nativeSetGain(JNIEnv *, jobject, jfloat gain) {
    engine.gain.store(gain);
}
JNIEXPORT jfloat JNICALL Java_com_vlf_saqrx_MainActivity_nativeGetPeak(JNIEnv *, jobject) {
    return engine.peakLevel.load();
}
}
