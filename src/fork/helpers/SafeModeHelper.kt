package desu.inugram.helpers

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import desu.inugram.InuConfig
import desu.inugram.helpers.font.FontConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.BootGuard
import desu.inugram.helpers.plugins.PluginManager
// #endif
import desu.inugram.ui.settings.WarningBanner
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Decided once per process. Plugins, custom fonts and icon packs stay off for its whole life. */
object SafeModeHelper {
    enum class Reason { REQUESTED, FROZE }

    const val ACTION = "desu.inugram.action.SAFE_MODE"
    private const val DIR = "inu_safe_mode"
    private const val REQUESTED = "requested"
    private const val BOOT = "boot"
    private const val STALLED = "stalled"
    private const val PUBLIC_FLAG = "safe_mode"
    private const val WATCH_MILLIS = 30_000L
    private const val STALL_MILLIS = 5_000L
    private const val POLL_MILLIS = 1_000L

    @Volatile
    var reason: Reason? = null
        private set

    val isActive: Boolean get() = reason != null

    /**
     * After [InuConfig.load]. The public trigger lives in Android/media, which file managers can still
     * write to on android 11+. The `:widgets` process must not consume the flags meant for the app.
     */
    @Suppress("DEPRECATION")
    fun init(context: Context) {
        if (!isMainProcess(context)) return
        val dir = File(context.filesDir, DIR)
        val requested = listOf(File(dir, REQUESTED)) + context.externalMediaDirs.filterNotNull().map { File(it, PUBLIC_FLAG) }
        if (requested.any { it.exists() }) reason = Reason.REQUESTED
        requested.forEach { it.deleteRecursively() }

        val boot = File(dir, BOOT)
        val stalled = File(dir, STALLED)
        if (reason == null && boot.exists() && (stalled.exists() || diedOfCrashSince(context, boot.lastModified()))) {
            reason = Reason.FROZE
        }
        boot.delete()
        stalled.delete()

        if (reason == null && hasCustomLook()) watchStartup(boot, stalled)
    }

    private fun isMainProcess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return Application.getProcessName() == context.packageName
        val pid = Process.myPid()
        return context.getSystemService(ActivityManager::class.java)?.runningAppProcesses
            ?.firstOrNull { it.pid == pid }?.processName.let { it == null || it == context.packageName }
    }

    private fun diedOfCrashSince(context: Context, since: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val exit = try {
            context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(null, 0, 0)
                ?.firstOrNull { it.processName == context.packageName }
        } catch (e: Exception) {
            Log.d("InuSafeMode", "could not read the last exit reason", e)
            null
        } ?: return false
        return exit.timestamp >= since && exit.reason in intArrayOf(
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
        )
    }

    /** a malformed font or icon freezes or crashes every start, before anything can be changed in the app */
    private fun watchStartup(boot: File, stalled: File) {
        try {
            boot.parentFile?.mkdirs()
            boot.writeText("")
        } catch (e: Exception) {
            Log.d("InuSafeMode", "could not arm the startup guard", e)
            return
        }
        thread(name = "InuStartupWatchdog", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            val main = Handler(Looper.getMainLooper())
            val deadline = SystemClock.uptimeMillis() + WATCH_MILLIS
            while (SystemClock.uptimeMillis() < deadline) {
                val tick = CountDownLatch(1)
                val postedAt = SystemClock.uptimeMillis()
                main.post(tick::countDown)
                // android freezes cached processes, this thread included. A wait that overran its timeout
                // that much was spent frozen, not waiting on a stalled main thread
                if (!tick.await(STALL_MILLIS, TimeUnit.MILLISECONDS) && SystemClock.uptimeMillis() - postedAt < STALL_MILLIS * 2) {
                    runCatching { stalled.writeText("") }
                    tick.await()
                    stalled.delete()
                }
                Thread.sleep(POLL_MILLIS)
            }
            boot.delete()
        }
    }

    private fun hasCustomLook(): Boolean =
        FontConfig.FONT.value !is FontConfig.FontMode.Bundled || FontConfig.MONO_FONT.value.isNotEmpty() ||
            InuConfig.ICON_PACKS.value.isNotEmpty()

    /** closes rather than restarts: android refuses a background activity start, and no alarm set here would fire in time */
    fun request() {
        File(ApplicationLoader.applicationContext.filesDir, DIR).apply { mkdirs() }.resolve(REQUESTED).writeText("")
        Runtime.getRuntime().exit(0)
    }

    fun getNotice(): String? {
        // #if PLUGINS
        when (reason) {
            Reason.REQUESTED -> return getString(R.string.InuSafeModeActivePlugins)
            Reason.FROZE -> return getString(R.string.InuSafeModeFrozePlugins)
            null -> Unit
        }
        return when (PluginManager.safeModeReason) {
            BootGuard.Reason.CRASHED -> getString(R.string.InuPluginsSafeModeCrashed)
            BootGuard.Reason.CRASH_LOOP -> getString(R.string.InuPluginsSafeModeCrashLoop)
            BootGuard.Reason.HOST_ERROR -> getString(R.string.InuPluginsSafeModeHostError)
            BootGuard.Reason.FORCED, null -> null
        }
        // #else
        return when (reason) {
            Reason.REQUESTED -> getString(R.string.InuSafeModeActive)
            Reason.FROZE -> getString(R.string.InuSafeModeFroze)
            null -> null
        }
        // #endif
    }

    fun createBanner(fragment: BaseFragment): WarningBanner =
        WarningBanner(fragment.context, getString(R.string.InuRestartNow), {
            fragment.parentActivity?.let { InuUtils.restartApp(it) }
        }).apply { setTitle(getString(R.string.InuSafeMode)) }
}
