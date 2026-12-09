package com.nuvio.tv.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.updater.model.AppUpdate
import java.io.File
import java.io.OutputStream

private const val TAG = "UpdateInstall"
private const val SESSION_PREFS_NAME = "update_install_sessions"
private const val SESSION_KEY_PREFIX = "session."
private val sessionLock = Any()

object ApkInstaller {

    /** Install sessions accept dex metadata from Android 9. */
    val supportsDexMetadata: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildUnknownSourcesSettingsIntent(context: Context): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            null
        }
    }

    /**
     * Installs [apkFile] as an update of this app through a PackageInstaller session, adding the APK's own dex
     * metadata so the new version is compiled at install time. A [background] install asks the system to skip the
     * confirmation screen, which Android 12+ allows for an app updating itself; elsewhere the system still asks.
     * The outcome arrives in [UpdateInstallResultReceiver].
     */
    fun install(
        context: Context,
        apkFile: File,
        background: Boolean,
        withDexMetadata: Boolean = true
    ) {
        // A session from an earlier attempt that has nothing left to finish it would otherwise stay open and keep
        // the system reporting the app as installing. Cleanup must never stop the install itself.
        runCatching { reconcileSessions(context) }
            .onFailure { Log.w(TAG, "Could not reconcile install sessions", it) }
        val packageInstaller = context.packageManager.packageInstaller
        val params = sessionParams(context, background)
        val dexMetadata = if (withDexMetadata) {
            UpdateDexMetadata.extract(apkFile, Build.VERSION.SDK_INT, File(apkFile.parentFile, "update.dm"))
        } else {
            null
        }
        val sessionId = packageInstaller.createSession(params)
        recordSession(context, sessionId)
        try {
            packageInstaller.openSession(sessionId).use { session ->
                session.writeFile("base.apk", apkFile)
                dexMetadata?.let { session.writeFile("base.dm", it) }
                if (!background) UpdateRelaunchReceiver.requestReopen(context)
                session.commit(
                    UpdateInstallResultReceiver.statusReceiver(
                        context = context,
                        sessionId = sessionId,
                        apkFile = apkFile,
                        background = background,
                        withDexMetadata = dexMetadata != null
                    ).intentSender
                )
            }
        } catch (e: Exception) {
            runCatching { packageInstaller.abandonSession(sessionId) }
                .onSuccess { forgetSession(context, sessionId) }
            throw e
        } finally {
            dexMetadata?.delete()
        }
    }

    /**
     * Installs an update while it is being downloaded: the bytes go into the install session as they arrive, so the
     * finished APK is not read back from storage and written a second time at install. The download still writes its
     * store file, which is what resume, retry and a cancelled confirmation rely on.
     *
     * [sizeBytes] is the release's exact asset size and [apkFile] is where the download stores it. Returns true when
     * the session received the whole APK and was committed. False means the download came from an existing file (only
     * the rest was mirrored), so the caller installs that file the usual way.
     */
    suspend fun installWhileDownloading(
        context: Context,
        apkFile: File,
        sizeBytes: Long,
        background: Boolean,
        withDexMetadata: Boolean,
        writeApk: suspend (OutputStream) -> Unit
    ): Boolean {
        // A session from an earlier attempt that has nothing left to finish it would otherwise stay open and keep
        // the system reporting the app as installing. Cleanup must never stop the install itself.
        runCatching { reconcileSessions(context) }
            .onFailure { Log.w(TAG, "Could not reconcile install sessions", it) }
        val packageInstaller = context.packageManager.packageInstaller
        val params = sessionParams(context, background).apply { setSize(sizeBytes) }
        val sessionId = packageInstaller.createSession(params)
        recordSession(context, sessionId)
        val committed = try {
            packageInstaller.openSession(sessionId).use { session ->
                val mirrored = CountingOutputStream()
                session.openWrite("base.apk", 0, sizeBytes).use { output ->
                    mirrored.delegate = output
                    writeApk(mirrored)
                    if (mirrored.count > 0) session.fsync(output)
                }
                if (mirrored.count != sizeBytes) {
                    // A resumed download only had the rest to mirror, so the session does not hold the whole APK.
                    false
                } else {
                    val dexMetadata = if (withDexMetadata) {
                        UpdateDexMetadata.extract(
                            apkFile,
                            Build.VERSION.SDK_INT,
                            File(apkFile.parentFile, "update.dm")
                        )
                    } else {
                        null
                    }
                    try {
                        dexMetadata?.let { session.writeFile("base.dm", it) }
                        if (!background) UpdateRelaunchReceiver.requestReopen(context)
                        session.commit(
                            UpdateInstallResultReceiver.statusReceiver(
                                context = context,
                                sessionId = sessionId,
                                apkFile = apkFile,
                                background = background,
                                withDexMetadata = dexMetadata != null
                            ).intentSender
                        )
                        true
                    } finally {
                        dexMetadata?.delete()
                    }
                }
            }
        } catch (e: Exception) {
            runCatching { packageInstaller.abandonSession(sessionId) }
                .onSuccess { forgetSession(context, sessionId) }
            throw e
        }
        if (!committed) {
            runCatching { packageInstaller.abandonSession(sessionId) }
                .onSuccess { forgetSession(context, sessionId) }
        }
        return committed
    }

    /**
     * True when a download that starts now can fill an install session as it streams. It needs the release's exact
     * size (the session file is created at that length) and permission to install updates.
     */
    fun canInstallWhileDownloading(context: Context, update: AppUpdate): Boolean {
        val size = update.assetSizeBytes ?: return false
        return size > 0 && canRequestPackageInstalls(context)
    }

    private fun sessionParams(context: Context, background: Boolean): PackageInstaller.SessionParams =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // Sessions default to internal-only, which the system rejects for an app the user moved to adopted
            // storage. Auto keeps the update on the volume the app is already on.
            setInstallLocation(PackageInfo.INSTALL_LOCATION_AUTO)
            if (background && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }

    /**
     * Abandons sessions this app recorded and can no longer finish, for example after the process was killed
     * between creating a session and committing it. Only sessions older than
     * [InstallSessionReconciler.STALE_AFTER_MS] are touched: a failed download or install error never abandons
     * one, because a running install looks the same in the session list and may still finish.
     */
    fun reconcileSessions(context: Context) {
        val installer = context.packageManager.packageInstaller
        val listed = runCatching { installer.mySessions }
            .onFailure { Log.w(TAG, "Could not list install sessions", it) }
            .getOrNull() ?: return
        val listedIds = listed.mapTo(mutableSetOf()) { it.sessionId }
        val recorded = synchronized(sessionLock) { recordedSessions(context) }
        val now = System.currentTimeMillis()

        InstallSessionReconciler.staleSessionIds(recorded, listedIds, now).forEach { sessionId ->
            runCatching { installer.abandonSession(sessionId) }
                .onSuccess {
                    Log.i(TAG, "Abandoned stale install session $sessionId")
                    forgetSession(context, sessionId)
                }
                .onFailure { Log.w(TAG, "Could not abandon stale install session $sessionId", it) }
        }
        InstallSessionReconciler.finishedSessionIds(recorded, listedIds).forEach { sessionId ->
            forgetSession(context, sessionId)
        }
    }

    /**
     * Hands the APK to the system installer screen, which stays up while the app is closed for the install and
     * offers to open it again.
     */
    fun launchSystemInstaller(context: Context, apkFile: File) {
        UpdateRelaunchReceiver.cancelReopen(context)
        val authority = "${BuildConfig.APPLICATION_ID}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, apkFile)

        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        context.startActivity(intent)
    }

    private fun recordSession(context: Context, sessionId: Int) {
        synchronized(sessionLock) {
            val saved = sessionPrefs(context).edit()
                .putLong("$SESSION_KEY_PREFIX$sessionId", System.currentTimeMillis())
                .commit()
            if (!saved) Log.w(TAG, "Could not record install session $sessionId")
        }
    }

    private fun forgetSession(context: Context, sessionId: Int) {
        synchronized(sessionLock) {
            sessionPrefs(context).edit().remove("$SESSION_KEY_PREFIX$sessionId").apply()
        }
    }

    private fun recordedSessions(context: Context): Map<Int, Long> =
        sessionPrefs(context).all.mapNotNull { (key, value) ->
            if (!key.startsWith(SESSION_KEY_PREFIX)) return@mapNotNull null
            val sessionId = key.removePrefix(SESSION_KEY_PREFIX).toIntOrNull() ?: return@mapNotNull null
            val createdAtMs = value as? Long ?: return@mapNotNull null
            sessionId to createdAtMs
        }.toMap()

    private fun sessionPrefs(context: Context) =
        context.getSharedPreferences(SESSION_PREFS_NAME, Context.MODE_PRIVATE)

    private fun PackageInstaller.Session.writeFile(name: String, file: File) {
        file.inputStream().use { input ->
            openWrite(name, 0, file.length()).use { output ->
                input.copyTo(output)
                fsync(output)
            }
        }
    }

    /** Passes writes through to the session and counts them, so the caller can tell how much was mirrored. */
    private class CountingOutputStream : OutputStream() {
        lateinit var delegate: OutputStream
        var count: Long = 0L
            private set

        override fun write(byte: Int) {
            delegate.write(byte)
            count++
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            delegate.write(bytes, offset, length)
            count += length
        }

        override fun flush() {
            delegate.flush()
        }
    }
}
