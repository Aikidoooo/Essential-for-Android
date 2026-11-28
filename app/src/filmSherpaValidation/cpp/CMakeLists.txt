cmake_minimum_required(VERSION 3.22)
project(FilmSherpaSegments LANGUAGES CXX)

if(NOT ANDROID OR NOT DEFINED SHERPA_INCLUDE_DIR OR NOT DEFINED SHERPA_C_API)
    message(FATAL_ERROR "Android toolchain, SHERPA_INCLUDE_DIR and SHERPA_C_API are required")
endif()

# 検証APKと同じABIのsherpa C APIへリンクする。
add_library(sherpa_c_api SHARED IMPORTED)
set_target_properties(sherpa_c_api PROPERTIES IMPORTED_LOCATION "${SHERPA_C_API}")
add_library(film_sherpa_segments SHARED FilmSherpaSegments.cpp)
target_compile_features(film_sherpa_segments PRIVATE cxx_std_17)
target_include_directories(film_sherpa_segments PRIVATE "${SHERPA_INCLUDE_DIR}")
target_link_libraries(film_sherpa_segments PRIVATE sherpa_c_api)
target_link_options(film_sherpa_segments PRIVATE "-Wl,-z,max-page-size=16384")
