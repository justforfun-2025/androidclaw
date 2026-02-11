#include <jni.h>
#include <string>
#include <cstdlib>
#include <cstring>
#include <unistd.h>
#include <pthread.h>
#include <android/log.h>

#include "node.h"

#define LOG_TAG "NodeEngine"
#define LOG_TAG_NODEJS "nodejs"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

struct PipeThreadArgs {
  int fd;
  int prio;
};

/**
 * Redirect a file descriptor (stdout or stderr) to Android logcat.
 * Reads line-by-line and logs each line with the given priority.
 */
static void *logcat_pipe_thread(void *arg) {
  PipeThreadArgs args = *((PipeThreadArgs *)arg);
  free(arg);

  char buf[4096];
  ssize_t nread;
  std::string line;

  while ((nread = read(args.fd, buf, sizeof(buf) - 1)) > 0) {
    buf[nread] = '\0';
    line += buf;

    // Flush complete lines
    size_t pos;
    while ((pos = line.find('\n')) != std::string::npos) {
      std::string msg = line.substr(0, pos);
      if (!msg.empty()) {
        __android_log_print(args.prio, LOG_TAG_NODEJS, "%s", msg.c_str());
      }
      line = line.substr(pos + 1);
    }
  }

  // Flush any remaining partial line
  if (!line.empty()) {
    __android_log_print(args.prio, LOG_TAG_NODEJS, "%s", line.c_str());
  }

  return nullptr;
}

/**
 * Set up pipes so that stdout and stderr go to logcat.
 * Must be called before node::Start().
 */
static void redirect_stdio_to_logcat() {
  // --- stdout ---
  int stdout_pipe[2];
  if (pipe(stdout_pipe) == 0) {
    dup2(stdout_pipe[1], STDOUT_FILENO);
    close(stdout_pipe[1]);

    auto *args = (PipeThreadArgs *)malloc(sizeof(PipeThreadArgs));
    args->fd = stdout_pipe[0];
    args->prio = ANDROID_LOG_INFO;
    pthread_t tid;
    pthread_create(&tid, nullptr, logcat_pipe_thread, args);
    pthread_detach(tid);
  }

  // --- stderr ---
  int stderr_pipe[2];
  if (pipe(stderr_pipe) == 0) {
    dup2(stderr_pipe[1], STDERR_FILENO);
    close(stderr_pipe[1]);

    auto *args = (PipeThreadArgs *)malloc(sizeof(PipeThreadArgs));
    args->fd = stderr_pipe[0];
    args->prio = ANDROID_LOG_ERROR;
    pthread_t tid;
    pthread_create(&tid, nullptr, logcat_pipe_thread, args);
    pthread_detach(tid);
  }
}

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

  // Redirect stdout/stderr to logcat before starting Node
  redirect_stdio_to_logcat();

  // node::Start() blocks until the Node.js event loop exits.
  int result = node::Start(argc, argv);

  free(argv);
  free(buffer);

  return result;
}

} // extern "C"
