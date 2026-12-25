cmake_minimum_required(VERSION 3.22)
project(dgextra LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 20)
set(B ${CMAKE_CURRENT_SOURCE_DIR}/../bannerlator)
add_subdirectory(${B}/thirdparty/dxbc dxbc)
add_library(dgextra SHARED extra.cpp vkinfo.c
    ${B}/winlator/lsfg/lsfg_dll.cpp ${B}/winlator/lsfg/lsfg_dxbc.cpp
    ${B}/thirdparty/linkernsbypass/android_linker_ns.cpp ${B}/thirdparty/linkernsbypass/elf_soname_patcher.cpp)
target_compile_options(dgextra PRIVATE -fvisibility=hidden)
target_compile_options(dxbc PRIVATE -fvisibility=hidden)
target_link_libraries(dgextra PRIVATE dxbc log android dl)
target_link_options(dgextra PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -s)

# GPU load and clock for the HUD where a phone keeps Android's own numbers from apps.
set(G ${CMAKE_CURRENT_SOURCE_DIR}/../gpu)
add_library(gpuclock SHARED ${G}/kgsl_clock.c ${G}/kgsl_busy.c ${G}/mali_counters.cpp)
target_compile_options(gpuclock PRIVATE -fvisibility=hidden)
target_link_libraries(gpuclock PRIVATE log)
target_link_options(gpuclock PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -s)

# Goes into Wine's server: what a game does to a shared file of Windows stays with that game.
add_library(dgshare SHARED share.c)
target_compile_options(dgshare PRIVATE -fvisibility=hidden -Wall)
target_link_libraries(dgshare PRIVATE dl)
target_link_options(dgshare PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -s)

add_library(dgnet4 SHARED net4.c)
target_compile_options(dgnet4 PRIVATE -fvisibility=hidden -Wall)
target_link_libraries(dgnet4 PRIVATE dl)
target_link_options(dgnet4 PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -s)
