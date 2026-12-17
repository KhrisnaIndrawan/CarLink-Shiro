package com.carlink.app.update

import android.content.Context
import android.os.Build
import android.util.Log
import com.carlink.app.BuildConfig
import com.carlink.app.ui.UiPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.MainScope
import java.io.File

/** The app's one [UpdateController], wired to Android (network, PackageManager, PackageInstaller). */
object Updates {
    private val repo = if (BuildConfig.APPLICATION_ID == ReleaseRepo.SHIRO.packageName) ReleaseRepo.SHIRO else ReleaseRepo.UPSTREAM
    private const val TAG = "CarLink-Update"

    @Volatile private var instance: UpdateController? = null

    fun get(context: Context): UpdateController = instance ?: synchronized(this) {
        instance ?: create(context.applicationContext).also { instance = it }
    }

    /** Debug, field and re-signed builds never contact either repository. */
    fun isSupported(context: Context): Boolean =
        repo.supports(context.packageName, AndroidApkInspector.ownSigners(context), BuildConfig.DEBUG, BuildConfig.FIELD_BUILD)

    private fun create(app: Context): UpdateController {
        val current = AppVersion.parseVersionName(BuildConfig.VERSION_NAME) ?: AppVersion(0, 0, 0)
        val http = UrlConnectionHttp("CarLink/${BuildConfig.VERSION_NAME} (Android)")
        val supported = isSupported(app)
        val prefs = UiPreferences(app)
        Log.i(TAG, "updater: version $current, ${if (supported) "updates on (${repo.ownerRepo})" else "updates off (not the signed release build)"}")
        return UpdateController(
            scope = MainScope(),
            io = Dispatchers.IO,
            source = GitHubReleaseSource(http, current, repo, Build.SUPPORTED_ABIS.toList()) { prefs.testVersions },
            http = http,
            verifier = UpdateVerifier(JavaSha256, AndroidApkInspector(app), repo, BuildConfig.VERSION_CODE.toLong()),
            installer = PackageInstallerUpdater(app),
            prefs = prefs,
            current = current,
            supported = supported,
            downloadDir = File(app.cacheDir, "updates"),
            log = { Log.i(TAG, it) },
            awaitSessionQuiet = {
                val connection = com.carlink.core.connection.Connection.get(app)
                kotlinx.coroutines.flow.combine(connection.state, connection.pendingSwitch) { s, p -> UpdatePolicy.sessionQuiet(s, p) }
                    .first { quiet -> quiet.also { if (!it) Log.i(TAG, "update ready; installing once the session ends") } }
            },
        )
    }
}
