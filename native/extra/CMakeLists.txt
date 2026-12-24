cmake_minimum_required(VERSION 3.22)
project(dgextra LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 20)
set(B ${CMAKE_CURRENT_SOURCE_DIR}/../bannerlator)
add_subdirectory(${B}/thirdparty/dxbc dxbc)
add_library(dgextra SHARED extra.cpp
    ${B}/winlator/lsfg/lsfg_dll.cpp ${B}/winlator/lsfg/lsfg_dxbc.cpp
    ${B}/thirdparty/linkernsbypass/android_linker_ns.cpp ${B}/thirdparty/linkernsbypass/elf_soname_patcher.cpp)
target_compile_options(dgextra PRIVATE -fvisibility=hidden)
target_compile_options(dxbc PRIVATE -fvisibility=hidden)
target_link_libraries(dgextra PRIVATE dxbc log android dl)
target_link_options(dgextra PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -s)
