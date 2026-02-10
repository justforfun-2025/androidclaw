package ai.openclaw.androidclaw.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.openclaw.androidclaw.NodeEngineService.GatewayState
import ai.openclaw.androidclaw.NodeEngineService.Status

@Composable
fun MainScreen(
  state: GatewayState,
  onStart: () -> Unit,
  onStop: () -> Unit,
  onSaveApiKey: (String) -> Unit = {},
) {
  Surface(
    modifier = Modifier.fillMaxSize(),
    color = MaterialTheme.colorScheme.background,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(16.dp),
    ) {
      Text(
        text = "AndroidClaw",
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
      )

      Spacer(modifier = Modifier.height(8.dp))

      Text(
        text = "OpenClaw AI Gateway for Android",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Spacer(modifier = Modifier.height(24.dp))

      // Status card
      StatusCard(state)

      Spacer(modifier = Modifier.height(16.dp))

      // API key section
      ApiKeySection(
        apiKeyConfigured = state.apiKeyConfigured,
        onSaveApiKey = onSaveApiKey,
      )

      Spacer(modifier = Modifier.height(16.dp))

      // Start / Stop button
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
      ) {
        when (state.status) {
          Status.Stopped, Status.Error -> {
            Button(onClick = onStart) {
              Text("Start Gateway")
            }
          }
          Status.Starting -> {
            Button(onClick = {}, enabled = false) {
              Text("Starting...")
            }
          }
          Status.Running -> {
            Button(
              onClick = onStop,
              colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
              ),
            ) {
              Text("Stop Gateway")
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(16.dp))

      // Log output
      Text(
        text = "Logs",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )

      Spacer(modifier = Modifier.height(8.dp))

      LogOutput(
        logs = state.logs,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun ApiKeySection(
  apiKeyConfigured: Boolean,
  onSaveApiKey: (String) -> Unit,
) {
  var keyText by remember { mutableStateOf("") }
  var saved by remember { mutableStateOf(false) }

  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant,
    ),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(
        text = "Gemini API Key",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )

      Spacer(modifier = Modifier.height(4.dp))

      Text(
        text = if (apiKeyConfigured) "API key saved" else "No API key configured",
        style = MaterialTheme.typography.bodySmall,
        color = if (apiKeyConfigured)
          Color(0xFF4CAF50)
        else
          MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Spacer(modifier = Modifier.height(8.dp))

      OutlinedTextField(
        value = keyText,
        onValueChange = { keyText = it; saved = false },
        label = { Text("Enter API key") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )

      Spacer(modifier = Modifier.height(8.dp))

      Button(
        onClick = {
          onSaveApiKey(keyText)
          keyText = ""
          saved = true
        },
        enabled = keyText.isNotBlank(),
      ) {
        Text("Save")
      }
    }
  }
}

@Composable
private fun StatusCard(state: GatewayState) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant,
    ),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(state.status)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = when (state.status) {
            Status.Stopped -> "Stopped"
            Status.Starting -> "Starting..."
            Status.Running -> "Running"
            Status.Error -> "Error"
          },
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }

      if (state.status == Status.Running) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = "Port: ${state.port}",
          style = MaterialTheme.typography.bodyMedium,
        )
        state.nodeVersion?.let {
          Text(
            text = "Node: $it",
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }

      if (state.status == Status.Error && state.errorMessage != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = state.errorMessage,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
  }
}

@Composable
private fun StatusDot(status: Status) {
  val color = when (status) {
    Status.Stopped -> Color.Gray
    Status.Starting -> Color(0xFFFFA500) // orange
    Status.Running -> Color(0xFF4CAF50) // green
    Status.Error -> Color(0xFFF44336) // red
  }
  Spacer(
    modifier = Modifier
      .size(12.dp)
      .clip(CircleShape)
      .background(color),
  )
}

@Composable
private fun LogOutput(logs: List<String>, modifier: Modifier = Modifier) {
  val listState = rememberLazyListState()

  // Auto-scroll to bottom when new logs arrive
  LaunchedEffect(logs.size) {
    if (logs.isNotEmpty()) {
      listState.animateScrollToItem(logs.size - 1)
    }
  }

  LazyColumn(
    state = listState,
    modifier = modifier
      .fillMaxWidth()
      .background(
        color = Color(0xFF1E1E1E),
        shape = RoundedCornerShape(8.dp),
      )
      .padding(8.dp),
  ) {
    items(logs) { line ->
      Text(
        text = line,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        color = Color(0xFFCCCCCC),
        modifier = Modifier.padding(vertical = 1.dp),
      )
    }
  }
}
