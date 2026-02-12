package ai.openclaw.androidclaw.proxy

import android.content.Context
import android.os.Build
import android.util.Log
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class TapRequest(val x: Int, val y: Int)

@Serializable
data class SwipeRequest(
  val startX: Int,
  val startY: Int,
  val endX: Int,
  val endY: Int,
  val durationMs: Int = 300,
)

@Serializable
data class LongPressRequest(val x: Int, val y: Int, val durationMs: Int = 1000)

@Serializable
data class KeyRequest(val keyCode: Int)

@Serializable
data class TextRequest(val text: String)

@Serializable
data class LaunchRequest(val packageName: String)

@Serializable
data class SuccessResponse(val success: Boolean, val activity: String? = null)

@Serializable
data class ErrorResponse(val success: Boolean = false, val error: String)

@Serializable
data class HealthResponse(val status: String, val uptime: Long)

@Serializable
data class DeviceInfo(
  val model: String,
  val manufacturer: String,
  val sdkVersion: Int,
  val width: Int,
  val height: Int,
)

fun createServer(context: Context, port: Int): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> {
  val startTime = System.currentTimeMillis()

  return embeddedServer(CIO, port = port, host = "0.0.0.0") {
    install(ContentNegotiation) {
      json(Json { encodeDefaults = true })
    }

    install(StatusPages) {
      exception<Throwable> { call, cause ->
        Log.e("ProxyServer", "Request failed: ${call.request.uri}", cause)
        call.respond(
          HttpStatusCode.InternalServerError,
          ErrorResponse(error = cause.message ?: "Unknown error"),
        )
      }
    }

    routing {
      get("/health") {
        val uptime = (System.currentTimeMillis() - startTime) / 1000
        call.respond(HealthResponse(status = "running", uptime = uptime))
      }

      get("/device/info") {
        val (w, h) = withContext(Dispatchers.IO) { ScreenCapture.screenSize(context) }
        call.respond(
          DeviceInfo(
            model = Build.MODEL,
            manufacturer = Build.MANUFACTURER,
            sdkVersion = Build.VERSION.SDK_INT,
            width = w,
            height = h,
          )
        )
      }

      get("/screenshot") {
        val format = call.request.queryParameters["format"] ?: "png"
        val quality = call.request.queryParameters["quality"]?.toIntOrNull() ?: 80
        val scale = call.request.queryParameters["scale"]?.toFloatOrNull() ?: 1.0f

        val bytes = withContext(Dispatchers.IO + NonCancellable) {
          ScreenCapture.captureScaled(scale, format, quality)
        }

        val contentType = when (format.lowercase()) {
          "jpeg", "jpg" -> ContentType.Image.JPEG
          else -> ContentType.Image.PNG
        }
        call.respondBytes(bytes, contentType)
      }

      post("/input/tap") {
        val req = call.receive<TapRequest>()
        withContext(Dispatchers.IO) { InputInjector.tap(req.x, req.y) }
        call.respond(SuccessResponse(success = true))
      }

      post("/input/swipe") {
        val req = call.receive<SwipeRequest>()
        withContext(Dispatchers.IO) {
          InputInjector.swipe(req.startX, req.startY, req.endX, req.endY, req.durationMs)
        }
        call.respond(SuccessResponse(success = true))
      }

      post("/input/longpress") {
        val req = call.receive<LongPressRequest>()
        withContext(Dispatchers.IO) {
          InputInjector.longPress(req.x, req.y, req.durationMs)
        }
        call.respond(SuccessResponse(success = true))
      }

      post("/input/key") {
        val req = call.receive<KeyRequest>()
        withContext(Dispatchers.IO) { InputInjector.keyEvent(req.keyCode) }
        call.respond(SuccessResponse(success = true))
      }

      post("/input/text") {
        val req = call.receive<TextRequest>()
        withContext(Dispatchers.IO) { InputInjector.text(req.text) }
        call.respond(SuccessResponse(success = true))
      }

      post("/app/launch") {
        val req = call.receive<LaunchRequest>()
        val activity = withContext(Dispatchers.IO) {
          AppLauncher.launch(context, req.packageName)
        }
        call.respond(SuccessResponse(success = true, activity = activity))
      }

      get("/app/list") {
        val apps = withContext(Dispatchers.IO) { AppLauncher.list(context) }
        call.respond(apps)
      }
    }
  }
}
