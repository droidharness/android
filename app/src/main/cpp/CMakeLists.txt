cmake_minimum_required(VERSION 3.22)
project(droidharness C)

# 平台探测（Landlock ABI / uid / kernel），不依赖任何外部库
add_library(platform SHARED platform_jni.c)
target_link_libraries(platform android log)

# QuickJS：随 APK 发布的 JS 引擎（constraints.md §1.3：脚本是数据，被引擎读取执行）
set(QJS_DIR ${CMAKE_CURRENT_SOURCE_DIR}/quickjs)
if(NOT EXISTS ${QJS_DIR}/quickjs.c)
    message(FATAL_ERROR "缺少 QuickJS 源码：run scripts/fetch-quickjs.sh")
endif()

add_library(jsrt SHARED
        js_jni.c
        ${QJS_DIR}/quickjs.c
        ${QJS_DIR}/libregexp.c
        ${QJS_DIR}/libunicode.c
        ${QJS_DIR}/cutils.c
        ${QJS_DIR}/xsum.c)
target_include_directories(jsrt PRIVATE ${QJS_DIR})
target_compile_options(jsrt PRIVATE -O2 -Wno-unused-parameter)
target_link_libraries(jsrt android log m)
