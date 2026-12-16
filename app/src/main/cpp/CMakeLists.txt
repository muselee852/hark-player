cmake_minimum_required(VERSION 3.22.1)
project(harkremux C)
# Static FFmpeg (demuxers + Matroska muxer, file protocol) built by .github/scripts/build-ffmpeg.sh.
# Its symbols are hidden so they never clash with the FFmpeg shared libraries bundled in libmpv.
set(FF ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI})
if(NOT EXISTS ${FF}/lib/libavformat.a)
  message(FATAL_ERROR "FFmpeg static libs missing in ${FF}; run .github/scripts/build-ffmpeg.sh")
endif()
add_library(harkremux SHARED remux.c)
target_include_directories(harkremux PRIVATE ${FF}/include)
target_compile_options(harkremux PRIVATE -O2 -Wall -fvisibility=hidden)
target_link_libraries(harkremux
  ${FF}/lib/libavformat.a ${FF}/lib/libavcodec.a ${FF}/lib/libavutil.a
  log m z)
target_link_options(harkremux PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,-z,max-page-size=16384)
