package dev.junjo.anchor.anchor

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.Settings
import dev.junjo.anchor.AppPrefs
import java.util.concurrent.ConcurrentHashMap

/**
 * Lean, 100% local Android `UsageStatsManager` wrapper.
 * Zero background services and zero polling on its own — callers invoke [queryTransitions]
 * only while an Anchor is active and the screen is turned on.
 */
object UsageTracker {
    private val labelCache = ConcurrentHashMap<String, String>()

    fun hasPermission(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** True only when the user's in-app Anti-drift switch is on AND Usage Access is granted. */
    fun isEnabled(ctx: Context): Boolean = AppPrefs.antiDrift(ctx) && hasPermission(ctx)

    fun openPermissionSettings(ctx: Context) {
        val pkgIntent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            .setData(Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(pkgIntent) }
            .onFailure { runCatching { ctx.startActivity(fallback) } }
    }

    /** Packages excluded from foreground transition tracking so Home/Shade/Anchor never trigger false chain-hops. */
    fun ignoredPackages(ctx: Context): Set<String> = buildSet {
        add(ctx.packageName)
        add("com.android.systemui")
        add("android")
        defaultHomePackage(ctx)?.let(::add)
    }

    private fun defaultHomePackage(ctx: Context): String? = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        ctx.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }.getOrNull()

    /** Returns chronological `ACTIVITY_RESUMED` transitions in `[sinceMs, nowMs]`. */
    fun queryTransitions(ctx: Context, sinceMs: Long, nowMs: Long): List<AppEvent> {
        if (!isEnabled(ctx) || nowMs <= sinceMs) return emptyList()
        return runCatching {
            val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
            val events = usm.queryEvents(sinceMs, nowMs) ?: return emptyList()
            val holder = UsageEvents.Event()
            buildList {
                while (events.hasNextEvent()) {
                    events.getNextEvent(holder)
                    if (holder.eventType == UsageEvents.Event.ACTIVITY_RESUMED && !holder.packageName.isNullOrBlank()) {
                        add(AppEvent(holder.packageName, holder.timeStamp))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Human-readable app name, cached in memory to avoid repeated PackageManager IPCs. */
    fun appLabel(ctx: Context, packageName: String): String =
        labelCache.getOrPut(packageName) {
            runCatching {
                val pm = ctx.packageManager
                val info = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(info).toString().trim().ifEmpty { packageName.substringAfterLast('.') }
            }.getOrDefault(packageName.substringAfterLast('.'))
        }

    /**
     * Jumps back to the anchored place: opens a shared URL directly, or resumes the anchored app's
     * existing task stack cleanly without resetting its scroll position.
     */
    fun launchReturn(ctx: Context, item: AnchorItem): Boolean {
        if (!item.uri.isNullOrBlank() && !item.isImageUri) {
            val opened = runCatching {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(item.uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess
            if (opened) return true
        }
        val pkg = item.packageName ?: return false
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching { ctx.startActivity(launch) }.isSuccess
    }
}
