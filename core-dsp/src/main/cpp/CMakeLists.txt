cmake_minimum_required(VERSION 3.22.1)
project(ontu_dsp VERSION 1.0.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Strict IEEE-754 FP64 precision for audiophile DSP accuracy (-fno-fast-math)
set(ONTU_COMMON_FLAGS
    -O3
    -fno-fast-math
    -fno-associative-math
    -Wall
    -Wextra
    -Wno-unused-parameter
)

if(ANDROID)
    find_package(oboe REQUIRED CONFIG)

    add_library(ontu_dsp SHARED
        src/ontu_dsp_pipeline.cpp
        src/oboe_audio_engine.cpp
        src/ontu_jni.cpp
    )

    target_include_directories(ontu_dsp PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/include
        ${CMAKE_CURRENT_SOURCE_DIR}/src
    )

    target_compile_options(ontu_dsp PRIVATE
        ${ONTU_COMMON_FLAGS}
        -fvisibility=hidden
    )

    if(ANDROID_ABI STREQUAL "arm64-v8a")
        # Snapdragon 8s Gen 4 (ARMv9 Cortex-X4 + Cortex-A720) NEON FP64 + DotProd optimization
        target_compile_options(ontu_dsp PRIVATE
            -march=armv8.2-a+fp16+dotprod
        )
    endif()

    # Mandatory Android 15/16/17 16KB ELF page-size alignment
    target_link_options(ontu_dsp PRIVATE
        -Wl,-z,max-page-size=16384
        -Wl,-z,common-page-size=16384
    )

    target_link_libraries(ontu_dsp PRIVATE
        oboe::oboe
        android
        log
        m
    )
else()
    # Host Linux build for quantitative audio DSP verification tests (THD+N, Aliasing, True-Peak, FIR)
    add_library(ontu_dsp_core STATIC
        src/ontu_dsp_pipeline.cpp
    )

    target_include_directories(ontu_dsp_core PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
    )

    target_compile_options(ontu_dsp_core PRIVATE ${ONTU_COMMON_FLAGS})
    target_link_libraries(ontu_dsp_core PUBLIC pthread m)

    add_executable(ontu_dsp_tests
        tests/dsp_verification_tests.cpp
    )
    target_link_libraries(ontu_dsp_tests PRIVATE ontu_dsp_core)
    target_compile_options(ontu_dsp_tests PRIVATE ${ONTU_COMMON_FLAGS})
endif()
