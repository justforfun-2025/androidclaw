package ai.openclaw.androidclaw.proxy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Point
import android.hardware.display.DisplayManager
import java.io.ByteArrayOutputStream

object ScreenCapture {

  fun capture(): ByteArray {
    val process = Runtime.getRuntime().exec(arrayOf("screencap", "-p"))
    val bytes = process.inputStream.readBytes()
    val exitCode = process.waitFor()
    if (bytes.isEmpty()) {
      val stderr = process.errorStream.bufferedReader().readText().trim()
      throw RuntimeException("screencap failed (exit $exitCode): $stderr")
    }
    return bytes
  }

  fun captureScaled(scale: Float, format: String, quality: Int): ByteArray {
    val raw = capture()
    if (scale == 1.0f && format == "png") return raw

    val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size)
      ?: throw RuntimeException("Failed to decode screencap PNG")

    val target = if (scale != 1.0f) {
      val w = (bitmap.width * scale).toInt()
      val h = (bitmap.height * scale).toInt()
      Bitmap.createScaledBitmap(bitmap, w, h, true).also {
        if (it !== bitmap) bitmap.recycle()
      }
    } else {
      bitmap
    }

    val compressFormat = when (format.lowercase()) {
      "jpeg", "jpg" -> Bitmap.CompressFormat.JPEG
      else -> Bitmap.CompressFormat.PNG
    }

    val out = ByteArrayOutputStream()
    target.compress(compressFormat, quality, out)
    target.recycle()
    return out.toByteArray()
  }

  fun screenSize(context: Context): Pair<Int, Int> {
    val dm = context.getSystemService(DisplayManager::class.java)
    val display = dm.getDisplay(0)
    val point = Point()
    @Suppress("DEPRECATION")
    display.getRealSize(point)
    return point.x to point.y
  }
}
