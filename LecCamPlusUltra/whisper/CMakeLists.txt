# Native part of the "LCPUltra + Whisper model" APK. Built in CI (build-apk.yml) with the Android NDK:
#   cmake -S LecCamPlusUltra/whisper -B wbuild -DWHISPER_SRC=<whisper.cpp checkout> -DCMAKE_TOOLCHAIN_FILE=<ndk>/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29
# The .so files go into the APK's jniLibs. The normal APK has none of this.
cmake_minimum_required(VERSION 3.18)
project(lcpwhisper C CXX)

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
if(ANDROID)
  # one copy of the CPU code per phone generation; the fastest one the phone supports is loaded at run time
  set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
  set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
endif()
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
# LCP_CLI=ON (Windows build): also whisper-cli and the lcp-requant tool
option(LCP_CLI "build whisper-cli and lcp-requant" OFF)
set(WHISPER_BUILD_EXAMPLES ${LCP_CLI} CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)

if(ANDROID)
  # Android 15+ phones with 16 KB memory pages
  string(APPEND CMAKE_SHARED_LINKER_FLAGS " -Wl,-z,max-page-size=16384")
  string(APPEND CMAKE_MODULE_LINKER_FLAGS " -Wl,-z,max-page-size=16384")
endif()
add_subdirectory(${WHISPER_SRC} whisper.cpp)

if(LCP_CLI)
  add_executable(lcp-requant lcp_requant.c)
  target_compile_definitions(lcp-requant PRIVATE LCP_REQUANT_MAIN)
  target_link_libraries(lcp-requant PRIVATE ggml ggml-base)
  set_target_properties(lcp-requant PROPERTIES RUNTIME_OUTPUT_DIRECTORY ${CMAKE_BINARY_DIR}/bin)
  return()
endif()

find_package(JNI QUIET)
add_library(lcpwhisper SHARED lcp_whisper.c lcp_requant.c)
target_link_libraries(lcpwhisper PRIVATE whisper ggml ggml-base)
if(ANDROID)
  target_link_libraries(lcpwhisper PRIVATE android log)
elseif(JNI_FOUND)
  target_include_directories(lcpwhisper PRIVATE ${JNI_INCLUDE_DIRS})
endif()
