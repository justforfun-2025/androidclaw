package ai.openclaw.androidclaw.proxy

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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

  private val serviceState = MutableStateFlow(ProxyService.ProxyState())
  private var service: ProxyService? = null
  private var bound = false
  private var stateJob: Job? = null

  private val connection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
      service = (binder as ProxyService.LocalBinder).service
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
      startProxy()
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    ProxyService.start(this)

    setContent {
      MaterialTheme {
        val state by serviceState.collectAsState()
        ProxyScreen(
          state = state,
          onStart = ::onStartClicked,
          onStop = ::stopProxy,
        )
      }
    }
  }

  override fun onStart() {
    super.onStart()
    Intent(this, ProxyService::class.java).also {
      bindService(it, connection, Context.BIND_AUTO_CREATE)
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
          this, Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
      ) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        return
      }
    }
    startProxy()
  }

  private fun startProxy() {
    ProxyService.start(this)
    Intent(this, ProxyService::class.java).also {
      bindService(it, connection, Context.BIND_AUTO_CREATE)
    }
  }

  private fun stopProxy() {
    ProxyService.stop(this)
    serviceState.value = ProxyService.ProxyState()
  }

  private fun observeServiceState() {
    stateJob?.cancel()
    stateJob = lifecycleScope.launch {
      service?.state?.collect { serviceState.value = it }
    }
  }
}

@Composable
fun ProxyScreen(
  state: ProxyService.ProxyState,
  onStart: () -> Unit,
  onStop: () -> Unit,
) {
  val isRunning = state.status == ProxyService.Status.Running
  val isStarting = state.status == ProxyService.Status.Starting

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(16.dp),
  ) {
    Card(
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(16.dp)) {
        Text(
          text = "AndroidClaw Proxy",
          style = MaterialTheme.typography.headlineSmall,
        )
        Spacer(modifier = Modifier.height(8.dp))

        val statusColor = when (state.status) {
          ProxyService.Status.Running -> Color(0xFF4CAF50)
          ProxyService.Status.Starting -> Color(0xFFFFC107)
          ProxyService.Status.Error -> Color(0xFFF44336)
          ProxyService.Status.Stopped -> Color.Gray
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text("Status: ", style = MaterialTheme.typography.bodyLarge)
          Text(
            text = state.status.name,
            style = MaterialTheme.typography.bodyLarge,
            color = statusColor,
          )
        }

        if (isRunning) {
          Text(
            text = "http://0.0.0.0:${state.port}",
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
          )
        }

        state.errorMessage?.let {
          Text(text = it, color = Color(0xFFF44336), style = MaterialTheme.typography.bodySmall)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row {
          Button(
            onClick = onStart,
            enabled = !isRunning && !isStarting,
          ) {
            Text("Start")
          }
          Spacer(modifier = Modifier.width(8.dp))
          OutlinedButton(
            onClick = onStop,
            enabled = isRunning || isStarting,
          ) {
            Text("Stop")
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(16.dp))

    Text("Logs", style = MaterialTheme.typography.titleMedium)
    Spacer(modifier = Modifier.height(4.dp))

    val listState = rememberLazyListState()
    LaunchedEffect(state.logs.size) {
      if (state.logs.isNotEmpty()) {
        listState.animateScrollToItem(state.logs.lastIndex)
      }
    }

    LazyColumn(
      state = listState,
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f)
        .background(Color(0xFF1E1E1E))
        .padding(8.dp),
    ) {
      items(state.logs) { line ->
        Text(
          text = line,
          color = Color(0xFFCCCCCC),
          fontSize = 11.sp,
          fontFamily = FontFamily.Monospace,
          lineHeight = 14.sp,
        )
      }
    }
  }
}
