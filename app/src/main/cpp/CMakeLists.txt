cmake_minimum_required(VERSION 3.22.1)
project("androidclaw")

# Include Node.js header files
include_directories(${CMAKE_SOURCE_DIR}/../../../libnode/include/node/)

# Find the Android log library
find_library(log-lib log)

# Add the native bridge library
add_library(native-lib SHARED native-lib.cpp)

# Import the prebuilt libnode shared library
add_library(libnode SHARED IMPORTED)
set_target_properties(libnode PROPERTIES
  IMPORTED_LOCATION
  ${CMAKE_SOURCE_DIR}/../../../libnode/bin/${ANDROID_ABI}/libnode.so
)

# Link native-lib against libnode and the Android log library
target_link_libraries(native-lib libnode ${log-lib})
