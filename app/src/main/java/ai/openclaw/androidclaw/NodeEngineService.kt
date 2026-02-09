package ai.openclaw.androidclaw

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class NodeEngineService : Service() {

  companion object {
    private const val TAG = "NodeEngine"
    private const val CHANNEL_ID = "androidclaw_gateway"
    private const val NOTIFICATION_ID = 1

    fun start(context: Context) {
      context.startForegroundService(Intent(context, NodeEngineService::class.java))
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, NodeEngineService::class.java))
    }
  }

  enum class Status {
    Stopped,
    Starting,
    Running,
    Error,
  }

  data class GatewayState(
    val status: Status = Status.Stopped,
    val port: Int = 18789,
    val nodeVersion: String? = null,
    val errorMessage: String? = null,
    val logs: List<String> = emptyList(),
  )

  private val _state = MutableStateFlow(GatewayState())
  val state: StateFlow<GatewayState> = _state.asStateFlow()

  private var nodeThread: Thread? = null
  private var healthPollThread: Thread? = null

  @Serializable
  private data class HealthResponse(
    val status: String,
    val node: String = "",
    val uptime: Int = 0,
  )

  private val json = Json { ignoreUnknownKeys = true }

  inner class LocalBinder : Binder() {
    val service: NodeEngineService get() = this@NodeEngineService
  }

  private val binder = LocalBinder()

  override fun onBind(intent: Intent?): IBinder = binder

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
    startForeground(NOTIFICATION_ID, buildNotification("Starting..."))
    startNodeRuntime()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    return START_STICKY
  }

  override fun onDestroy() {
    super.onDestroy()
    Log.i(TAG, "Service destroyed")
    _state.value = _state.value.copy(status = Status.Stopped)
    // Node.js thread will be killed when the process dies
    nodeThread = null
  }

  private fun startNodeRuntime() {
    _state.value = _state.value.copy(status = Status.Starting)
    appendLog("Preparing Node.js runtime...")

    nodeThread = Thread({
      try {
        // Copy assets/nodejs-project/ to filesDir/nodejs-project/ so Node.js can access them
        val nodeDir = copyNodeProjectToFiles()
        appendLog("Node project extracted to: ${nodeDir.absolutePath}")

        val mainJs = File(nodeDir, "main.js")
        if (!mainJs.exists()) {
          throw IllegalStateException("main.js not found at ${mainJs.absolutePath}")
        }

        appendLog("Starting Node.js with: ${mainJs.absolutePath}")

        // Load native libraries
        System.loadLibrary("node")
        System.loadLibrary("native-lib")

        // Poll health endpoint to detect when server is ready
        startHealthPoller()

        val result = startNodeWithArguments(arrayOf("node", mainJs.absolutePath))

        // node::Start() blocks until the event loop exits
        appendLog("Node.js exited with code: $result")
        if (result != 0) {
          _state.value = _state.value.copy(
            status = Status.Error,
            errorMessage = "Node.js exited with code $result",
          )
          updateNotification("Error (exit $result)")
        } else {
          _state.value = _state.value.copy(status = Status.Stopped)
          updateNotification("Stopped")
        }
      } catch (e: UnsatisfiedLinkError) {
        val msg = "libnode.so not available — install nodejs-mobile binaries. See app/libnode/README.md"
        Log.e(TAG, msg, e)
        appendLog("ERROR: $msg")
        _state.value = _state.value.copy(
          status = Status.Error,
          errorMessage = msg,
        )
        updateNotification("Error: missing native libs")
      } catch (e: Exception) {
        Log.e(TAG, "Node.js startup failed", e)
        appendLog("ERROR: ${e.message}")
        _state.value = _state.value.copy(
          status = Status.Error,
          errorMessage = e.message,
        )
        updateNotification("Error")
      }
    }, "nodejs-engine")

    nodeThread?.start()
  }

  /**
   * JNI bridge to native-lib.cpp → node::Start()
   * This call blocks until the Node.js event loop exits.
   */
  private external fun startNodeWithArguments(arguments: Array<String>): Int

  /**
   * Copies the bundled nodejs-project from assets to internal storage
   * so that Node.js can read files from the filesystem.
   */
  private fun copyNodeProjectToFiles(): File {
    val destDir = File(filesDir, "nodejs-project")

    // Always copy fresh on each start to pick up updates
    if (destDir.exists()) {
      destDir.deleteRecursively()
    }
    destDir.mkdirs()

    copyAssetsDir("nodejs-project", destDir)
    return destDir
  }

  private fun copyAssetsDir(assetPath: String, destDir: File) {
    val entries = assets.list(assetPath) ?: return

    if (entries.isEmpty()) {
      // It's a file, copy it
      assets.open(assetPath).use { input ->
        FileOutputStream(File(destDir, "")).use { output ->
          input.copyTo(output)
        }
      }
      return
    }

    for (entry in entries) {
      val childAssetPath = "$assetPath/$entry"
      val childEntries = assets.list(childAssetPath)

      if (childEntries != null && childEntries.isNotEmpty()) {
        // Directory: recurse
        val childDir = File(destDir, entry)
        childDir.mkdirs()
        copyAssetsDir(childAssetPath, childDir)
      } else {
        // File: copy
        assets.open(childAssetPath).use { input ->
          FileOutputStream(File(destDir, entry)).use { output ->
            input.copyTo(output)
          }
        }
      }
    }
  }

  private fun startHealthPoller() {
    healthPollThread = Thread({
      val port = _state.value.port
      val url = URL("http://127.0.0.1:$port/health")
      for (attempt in 1..30) {
        Thread.sleep(500)
        try {
          val conn = url.openConnection() as HttpURLConnection
          conn.connectTimeout = 1000
          conn.readTimeout = 1000
          if (conn.responseCode == 200) {
            val body = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val health = json.decodeFromString<HealthResponse>(body)
            appendLog("Gateway ready on port $port (Node ${health.node})")
            _state.value = _state.value.copy(
              status = Status.Running,
              port = port,
              nodeVersion = health.node,
            )
            updateNotification("Running on port $port")
            return@Thread
          }
          conn.disconnect()
        } catch (e: Exception) {
          Log.d(TAG, "Health poll attempt $attempt: ${e.javaClass.simpleName}: ${e.message}")
        }
      }
      // If we get here after 30 attempts (15s), something is wrong
      if (_state.value.status == Status.Starting) {
        appendLog("Health check timed out — server may not have started")
      }
    }, "health-poller")
    healthPollThread?.start()
  }

  private fun appendLog(message: String) {
    Log.i(TAG, message)
    val current = _state.value
    val updated = current.logs + message
    // Keep last 200 lines
    _state.value = current.copy(logs = updated.takeLast(200))
  }

  private fun createNotificationChannel() {
    val channel = NotificationChannel(
      CHANNEL_ID,
      "OpenClaw Gateway",
      NotificationManager.IMPORTANCE_LOW,
    ).apply {
      description = "Shows when the local gateway is running"
    }
    val mgr = getSystemService(NotificationManager::class.java)
    mgr.createNotificationChannel(channel)
  }

  private fun buildNotification(text: String): Notification {
    return Notification.Builder(this, CHANNEL_ID)
      .setContentTitle("AndroidClaw Gateway")
      .setContentText(text)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setOngoing(true)
      .build()
  }

  private fun updateNotification(text: String) {
    val mgr = getSystemService(NotificationManager::class.java)
    mgr.notify(NOTIFICATION_ID, buildNotification(text))
  }
}
