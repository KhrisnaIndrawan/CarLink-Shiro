package com.carlink.core.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import com.carlink.core.detect.ExternalBluetoothProbe
import com.carlink.core.detect.InstalledApp
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import kotlin.coroutines.resume

/** A driver-requested package change. Nothing runs at boot or when a phone connects. */
class ZLinkControl(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("zlink_restore", Context.MODE_PRIVATE)

    // The wider projection-app name search in Diagnostics must never supply a shell argument.
    enum class Target(val packageName: String) {
        ZLINK("com.zjinnova.zlink"), ZLINK5("com.zjinnova.zlink5"),
    }

    enum class State { DEFAULT_ON, ENABLED, DISABLED_USER, INACTIVE, UNKNOWN }

    data class App(
        val target: Target,
        val state: State,
        val installed: Long,
        val updated: Long,
        val owner: Boolean,
        val restoreDefault: Boolean = false,
    ) {
        val enabled get() = state == State.DEFAULT_ON || state == State.ENABLED

        // Local ADB only acts on user 0. Never change another profile's apps.
        val command: String? get() {
            if (!owner) return null
            val verb = when (state) {
                State.DEFAULT_ON, State.ENABLED -> "disable-user"
                State.DISABLED_USER -> if (restoreDefault) "default-state" else "enable"
                State.INACTIVE, State.UNKNOWN -> return null
            }
            return "pm $verb --user 0 ${target.packageName}"
        }
    }

    enum class Result { APPLIED, BUSY, CHANGED, NO_ADB, NOT_APPROVED, FAILED }

    /** Empty only when neither package was found. Reading the status never contacts ADB. */
    fun installed(idle: Boolean): List<App> {
        val current = Target.entries.mapNotNull(::read)
        // The driver may also have used Android's App info or a computer and returned to Settings.
        val previous = ExternalBluetoothProbe.cached()
        if (idle && previous != null && routingChanged(previous.packages, current)) {
            ExternalBluetoothProbe.refresh(app)
        }
        return current
    }

    @Suppress("DEPRECATION") // The int overload covers Android 7.1 through current versions.
    private fun read(target: Target): App? {
        val pm = app.packageManager
        val name = target.packageName
        return try {
            val info = pm.getPackageInfo(name, PackageManager.MATCH_DISABLED_COMPONENTS)
            val setting = pm.getApplicationEnabledSetting(name)
            val state = stateOf(setting, info.applicationInfo?.enabled)
            App(target, state, info.firstInstallTime, info.lastUpdateTime,
                app.getSystemService(UserManager::class.java)?.isSystemUser == true,
                state == State.DISABLED_USER && prefs.getLong(name, -1) == info.firstInstallTime)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: IllegalArgumentException) {
            // Removed between the two package queries.
            App(target, State.UNKNOWN, 0, 0, false)
        } catch (_: SecurityException) {
            App(target, State.UNKNOWN, 0, 0, false)
        }
    }

    /** Only the confirmation button may ask Android to trust the local ADB key. */
    suspend fun change(selected: App, idle: () -> Boolean): Result = withContext(Dispatchers.IO) {
        if (!idle()) return@withContext Result.BUSY
        if (selected.command == null || read(selected.target) != selected) return@withContext Result.CHANGED
        try {
            LocalAdb(AdbKeys.load(app)).use { adb ->
                suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation { adb.cancelPendingOperations() }
                    val result = when (adb.connect(mayAsk = true)) {
                        LocalAdb.Access.NOT_APPROVED -> Result.NOT_APPROVED
                        LocalAdb.Access.UNREACHABLE, LocalAdb.Access.UNSUPPORTED -> Result.NO_ADB
                        LocalAdb.Access.READY -> applyChange(selected,
                            idle = { continuation.isActive && idle() },
                            inspect = { read(selected.target) },
                            remember = { rememberState(selected) },
                            send = { adb.shell(it) },
                        )
                    }
                    if (result == Result.APPLIED) {
                        if (!selected.enabled) prefs.edit().remove(selected.target.packageName).apply()
                        ExternalBluetoothProbe.refresh(app)
                    }
                    continuation.resume(result)
                }
            }
        } catch (_: IOException) {
            Result.FAILED
        } catch (_: GeneralSecurityException) {
            Result.FAILED
        } catch (_: SecurityException) {
            Result.FAILED
        }
    }

    // Persist before disabling. Even if the app exits, a default-enabled install can be returned
    // to its manifest default. Never apply a saved default to a replacement installation.
    private fun rememberState(selected: App): Boolean {
        val key = selected.target.packageName
        val edit = prefs.edit()
        if (selected.state == State.DEFAULT_ON) edit.putLong(key, selected.installed) else edit.remove(key)
        return edit.commit()
    }

    companion object {
        internal fun routingChanged(previous: List<InstalledApp>, current: List<App>): Boolean =
            Target.entries.any { target ->
                val before = previous.find { it.packageName == target.packageName }
                val now = current.find { it.target == target }
                when (now?.state) {
                    null -> before != null
                    State.UNKNOWN, State.INACTIVE -> false
                    else -> before == null || (before.enabled != null && before.enabled != now.enabled)
                }
            }

        internal fun stateOf(setting: Int, enabled: Boolean?): State = when (setting) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> State.ENABLED
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> when (enabled) {
                true -> State.DEFAULT_ON
                false -> State.INACTIVE
                null -> State.UNKNOWN
            }
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER -> State.DISABLED_USER
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> State.INACTIVE
            else -> State.UNKNOWN
        }

        internal fun applyChange(
            selected: App,
            idle: () -> Boolean,
            inspect: () -> App?,
            remember: () -> Boolean,
            send: (String) -> Unit,
        ): Result {
            val command = selected.command ?: return Result.CHANGED
            // Approval can take a minute. A phone may have connected or the app been replaced.
            if (!idle()) return Result.BUSY
            if (inspect() != selected) return Result.CHANGED
            if (selected.enabled && !remember()) return Result.FAILED
            if (!idle()) return Result.BUSY
            send(command)
            // ADB can lose its reply, or the firmware can refuse a command. Only Android's
            // independent package readback for this installation can confirm the change.
            val after = inspect() ?: return Result.CHANGED
            if (after.target != selected.target || after.installed != selected.installed ||
                after.updated != selected.updated || !after.owner) return Result.CHANGED
            val expected = when {
                selected.enabled -> State.DISABLED_USER
                selected.restoreDefault -> State.DEFAULT_ON
                else -> State.ENABLED
            }
            return if (after.state == expected) Result.APPLIED else Result.FAILED
        }
    }
}
