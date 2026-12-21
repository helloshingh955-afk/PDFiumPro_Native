cmake_minimum_required(VERSION 3.22.1)
project("pdfium_bridge")

add_library(pdfium SHARED IMPORTED)
set_target_properties(pdfium PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libpdfium.so"
)

add_library(pdfium_bridge SHARED
    pdfium_bridge.cpp
)

target_include_directories(pdfium_bridge PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/pdfium/include"
)

target_link_options(pdfium_bridge PRIVATE
    "-Wl,-z,max-page-size=16384"
)

target_link_libraries(pdfium_bridge
    pdfium
    android
    jnigraphics
    log
)
