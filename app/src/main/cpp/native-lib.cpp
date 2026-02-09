#include <jni.h>
#include <string>
#include <cstdlib>
#include <cstring>
#include <android/log.h>

#include "node.h"

#define LOG_TAG "NodeEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" {

/**
 * JNI bridge: starts the Node.js runtime with the given arguments.
 * Called from Kotlin as: startNodeWithArguments(arrayOf("node", "/path/to/main.js"))
 *
 * IMPORTANT: This function blocks until Node.js exits. Run it on a background thread.
 */
JNIEXPORT jint JNICALL
Java_ai_openclaw_androidclaw_NodeEngineService_startNodeWithArguments(
    JNIEnv *env,
    jobject /* this */,
    jobjectArray arguments) {

  jsize argc = env->GetArrayLength(arguments);

  // Calculate total buffer size for all argument strings
  int totalSize = 0;
  for (int i = 0; i < argc; i++) {
    auto arg = (jstring)env->GetObjectArrayElement(arguments, i);
    const char *argStr = env->GetStringUTFChars(arg, nullptr);
    totalSize += strlen(argStr) + 1;
    env->ReleaseStringUTFChars(arg, argStr);
  }

  // Allocate contiguous memory for argument strings (required by libuv/Node.js)
  char *buffer = (char *)calloc(totalSize, sizeof(char));
  if (!buffer) {
    LOGE("Failed to allocate argument buffer");
    return -1;
  }

  // Allocate argv array
  char **argv = (char **)malloc(argc * sizeof(char *));
  if (!argv) {
    LOGE("Failed to allocate argv array");
    free(buffer);
    return -1;
  }

  // Populate argv, each pointing into the contiguous buffer
  char *pos = buffer;
  for (int i = 0; i < argc; i++) {
    auto arg = (jstring)env->GetObjectArrayElement(arguments, i);
    const char *argStr = env->GetStringUTFChars(arg, nullptr);
    size_t len = strlen(argStr);
    strncpy(pos, argStr, len);
    argv[i] = pos;
    pos += len + 1;
    env->ReleaseStringUTFChars(arg, argStr);
    LOGI("argv[%d] = %s", i, argv[i]);
  }

  LOGI("Starting Node.js with %d arguments", argc);

  // node::Start() blocks until the Node.js event loop exits.
  int result = node::Start(argc, argv);

  free(argv);
  free(buffer);

  return result;
}

} // extern "C"
