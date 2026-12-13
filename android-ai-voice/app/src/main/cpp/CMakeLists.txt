cmake_minimum_required(VERSION 3.22.1)
project(workly_offline_ai LANGUAGES C CXX)

include(FetchContent)

# Keep the native runtime pinned so model/runtime behavior is reproducible.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG b8637
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(llama_cpp)

add_library(worklyllama SHARED offline_llama_jni.cpp)
target_compile_features(worklyllama PRIVATE cxx_std_17)
target_link_libraries(worklyllama PRIVATE llama log android)

# PRoot PTY bridge from the pinned upstream oonid/pr Android engine.
add_library(ptyjni SHARED ptyjni.c)
target_compile_features(ptyjni PRIVATE c_std_11)
target_link_options(ptyjni PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(ptyjni PRIVATE log)
