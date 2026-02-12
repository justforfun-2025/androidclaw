package ai.openclaw.androidclaw.proxy

object InputInjector {

  fun tap(x: Int, y: Int) {
    exec("input", "tap", "$x", "$y")
  }

  fun swipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Int) {
    exec("input", "swipe", "$startX", "$startY", "$endX", "$endY", "$durationMs")
  }

  fun longPress(x: Int, y: Int, durationMs: Int) {
    exec("input", "swipe", "$x", "$y", "$x", "$y", "$durationMs")
  }

  fun keyEvent(keyCode: Int) {
    exec("input", "keyevent", "$keyCode")
  }

  fun text(text: String) {
    val escaped = text.replace("'", "'\\''")
    exec("input", "text", escaped)
  }

  private fun exec(vararg args: String) {
    val process = Runtime.getRuntime().exec(args)
    val exitCode = process.waitFor()
    if (exitCode != 0) {
      val stderr = process.errorStream.bufferedReader().readText().trim()
      throw RuntimeException("Command failed (exit $exitCode): ${args.joinToString(" ")} — $stderr")
    }
  }
}
