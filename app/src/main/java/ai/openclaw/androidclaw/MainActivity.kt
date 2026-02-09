package ai.openclaw.androidclaw

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import ai.openclaw.androidclaw.ui.MainScreen

class MainActivity : ComponentActivity() {

  private val serviceState = MutableStateFlow(NodeEngineService.GatewayState())
  private var service: NodeEngineService? = null
  private var bound = false
  private var stateJob: Job? = null

  private val connection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
      val localBinder = binder as NodeEngineService.LocalBinder
      service = localBinder.service
      bound = true
      observeServiceState()
    }

    override fun onServiceDisconnected(name: ComponentName?) {
      service = null
      bound = false
      stateJob?.cancel()
      stateJob = null
    }
  }

  private val notificationPermissionLauncher =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
      startGateway()
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    setContent {
      MaterialTheme {
        val state by serviceState.collectAsState()
        MainScreen(
          state = state,
          onStart = ::onStartClicked,
          onStop = ::stopGateway,
        )
      }
    }
  }

  override fun onStart() {
    super.onStart()
    Intent(this, NodeEngineService::class.java).also { intent ->
      bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }
  }

  override fun onStop() {
    super.onStop()
    if (bound) {
      unbindService(connection)
      bound = false
    }
    stateJob?.cancel()
    stateJob = null
  }

  private fun onStartClicked() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      if (ContextCompat.checkSelfPermission(
          this,
          Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
      ) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        return
      }
    }
    startGateway()
  }

  private fun startGateway() {
    NodeEngineService.start(this)
    Intent(this, NodeEngineService::class.java).also { intent ->
      bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }
  }

  private fun stopGateway() {
    NodeEngineService.stop(this)
    serviceState.value = NodeEngineService.GatewayState()
  }

  private fun observeServiceState() {
    val svc = service ?: return
    stateJob?.cancel()
    stateJob = lifecycleScope.launch {
      svc.state.collect { newState ->
        serviceState.value = newState
      }
    }
  }
}
