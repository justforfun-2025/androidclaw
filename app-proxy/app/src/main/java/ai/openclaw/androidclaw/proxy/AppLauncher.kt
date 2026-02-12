package ai.openclaw.androidclaw.proxy

import android.content.Context
import android.content.Intent
import kotlinx.serialization.Serializable

@Serializable
data class AppInfo(
  val packageName: String,
  val label: String,
)

object AppLauncher {

  fun launch(context: Context, packageName: String): String? {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName)
      ?: throw RuntimeException("No launch intent for package: $packageName")
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
    return intent.component?.className
  }

  fun list(context: Context): List<AppInfo> {
    val mainIntent = Intent(Intent.ACTION_MAIN).apply {
      addCategory(Intent.CATEGORY_LAUNCHER)
    }
    val pm = context.packageManager
    return pm.queryIntentActivities(mainIntent, 0).map { resolveInfo ->
      AppInfo(
        packageName = resolveInfo.activityInfo.packageName,
        label = resolveInfo.loadLabel(pm).toString(),
      )
    }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
  }
}
