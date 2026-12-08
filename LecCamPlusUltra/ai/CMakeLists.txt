# Study notes (offline AI): llama.cpp plus lcp_ai.c. Built in CI only:
#   PC:    cmake -S LecCamPlusUltra/ai -B b -A x64 -DLLAMA_SRC=<llama.cpp checkout> -DLCP_CLI=ON
#          -DGGML_BACKEND_DL=ON -DGGML_CPU_ALL_VARIANTS=ON -DGGML_VULKAN=ON         → lcp-ai.exe and its DLLs
#   Phone: cmake -S LecCamPlusUltra/ai -B b -DLLAMA_SRC=<checkout> -DCMAKE_TOOLCHAIN_FILE=<ndk>/build/cmake/android.toolchain.cmake
#          -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_shared → liblcpai.so (llama.cpp inside it)
cmake_minimum_required(VERSION 3.18)
project(lcpai C CXX)

option(LCP_CLI "build lcp-ai.exe (PC)" OFF)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

if(ANDROID)
  # one library with llama.cpp inside, so it can't mix with Whisper's own copy of ggml in the same app;
  # phones from 2018 on (ARMv8.2 with dot product); AiEngine checks the phone first
  set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
  set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
  set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
  set(CMAKE_C_VISIBILITY_PRESET hidden)
  set(CMAKE_CXX_VISIBILITY_PRESET hidden)
  set(CMAKE_POSITION_INDEPENDENT_CODE ON)
  string(APPEND CMAKE_SHARED_LINKER_FLAGS " -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL")
else()
  set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
endif()

# every program and library in one folder (bin, or bin/Release with Visual Studio)
set(CMAKE_RUNTIME_OUTPUT_DIRECTORY ${CMAKE_BINARY_DIR}/bin)
set(CMAKE_LIBRARY_OUTPUT_DIRECTORY ${CMAKE_BINARY_DIR}/bin)
add_subdirectory(${LLAMA_SRC} llama.cpp)

if(LCP_CLI)
  add_executable(lcp-ai lcp_ai.c)
  target_compile_definitions(lcp-ai PRIVATE LCP_AI_MAIN)
  target_link_libraries(lcp-ai PRIVATE llama ggml ggml-base)
  set_target_properties(lcp-ai PROPERTIES RUNTIME_OUTPUT_DIRECTORY ${CMAKE_BINARY_DIR}/bin)
  return()
endif()

add_library(lcpai SHARED lcp_ai.c)
target_link_libraries(lcpai PRIVATE llama ggml ggml-base)
if(ANDROID)
  target_link_libraries(lcpai PRIVATE log)
  set_target_properties(lcpai PROPERTIES C_VISIBILITY_PRESET default)   # the JNI functions stay visible
endif()
