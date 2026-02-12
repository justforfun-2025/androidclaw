package ai.openclaw.androidclaw.proxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ProxyService : Service() {

  companion object {
    private const val TAG = "ProxyService"
    private const val CHANNEL_ID = "androidclaw_proxy"
    private const val NOTIFICATION_ID = 2
    const val PORT = 18791

    fun start(context: Context) {
      context.startForegroundService(Intent(context, ProxyService::class.java))
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, ProxyService::class.java))
    }
  }

  enum class Status { Stopped, Starting, Running, Error }

  data class ProxyState(
    val status: Status = Status.Stopped,
    val port: Int = PORT,
    val errorMessage: String? = null,
    val logs: List<String> = emptyList(),
  )

  private val _state = MutableStateFlow(ProxyState())
  val state: StateFlow<ProxyState> = _state.asStateFlow()

  private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

  inner class LocalBinder : Binder() {
    val service: ProxyService get() = this@ProxyService
  }

  private val binder = LocalBinder()
  override fun onBind(intent: Intent?): IBinder = binder

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
    startForeground(NOTIFICATION_ID, buildNotification("Starting..."))

    val pm = getSystemService(PowerManager::class.java)
    if (!pm.isIgnoringBatteryOptimizations(packageName)) {
      val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = android.net.Uri.parse("package:$packageName")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      startActivity(intent)
    }

    val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidClawProxy::Server")
    wl.acquire()
    wakeLock = wl

    startServer()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    // startForegroundService may be called multiple times — only start server once
    if (server == null && _state.value.status != Status.Starting) {
      startServer()
    }
    return START_STICKY
  }

  override fun onDestroy() {
    super.onDestroy()
    scope.cancel()
    server?.stop(500, 1000)
    server = null
    wakeLock?.let { if (it.isHeld) it.release() }
    wakeLock = null
    _state.value = _state.value.copy(status = Status.Stopped)
  }

  private fun startServer() {
    if (server != null) return
    _state.value = _state.value.copy(status = Status.Starting)
    appendLog("Starting Ktor server on 0.0.0.0:$PORT...")

    scope.launch {
      try {
        val s = createServer(this@ProxyService, PORT)
        server = s
        s.start(wait = false)
        appendLog("Server started on port $PORT")
        _state.value = _state.value.copy(status = Status.Running)
        updateNotification("Running on port $PORT")
      } catch (e: Exception) {
        Log.e(TAG, "Server failed to start", e)
        appendLog("ERROR: ${e.message}")
        _state.value = _state.value.copy(
          status = Status.Error,
          errorMessage = e.message,
        )
        updateNotification("Error")
      }
    }
  }

  private fun appendLog(message: String) {
    Log.i(TAG, message)
    val current = _state.value
    val updated = current.logs + message
    _state.value = current.copy(logs = updated.takeLast(200))
  }

  private fun createNotificationChannel() {
    val channel = NotificationChannel(
      CHANNEL_ID,
      "Proxy Service",
      NotificationManager.IMPORTANCE_LOW,
    ).apply {
      description = "Shows when the AndroidClaw proxy server is running"
    }
    getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
  }

  private fun buildNotification(text: String): Notification {
    return Notification.Builder(this, CHANNEL_ID)
      .setContentTitle("AndroidClaw Proxy")
      .setContentText(text)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setOngoing(true)
      .build()
  }

  private fun updateNotification(text: String) {
    getSystemService(NotificationManager::class.java)
      .notify(NOTIFICATION_ID, buildNotification(text))
  }
}
