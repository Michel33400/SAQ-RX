cmake_minimum_required(VERSION 3.22.1)
project("saqrx")

find_package(oboe REQUIRED CONFIG)

add_library(saqrx SHARED native-lib.cpp)

target_link_libraries(saqrx log oboe::oboe)
