package com.mccray.heyingtv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UpdateFileProvider : FileProvider()

internal enum class UpdateStep {
    Idle, Checking, Current, Available, CheckFailed, Downloading, DownloadFailed, InvalidApk,
    Ready, ReadyCheckFailed, PermissionNeeded, InstallerUnavailable,
}

internal class AppUpdates(private val app: Context, private val scope: CoroutineScope) {
    private val releases = GitHubReleases()
    private val directory = File(app.cacheDir, "updates")
    private val apkFile = File(directory, "HeyingTV.apk")
    private var job: Job? = null
    private var lastCheck = 0L
    private var lastFailure = 0L

    var step by mutableStateOf(UpdateStep.Idle)
        private set
    var release by mutableStateOf<ReleaseApk?>(null)
        private set
    var progress by mutableIntStateOf(0)
        private set
    val hasUpdate get() = release != null
    private val canInstall get() = step == UpdateStep.Ready || step == UpdateStep.ReadyCheckFailed ||
        step == UpdateStep.PermissionNeeded || step == UpdateStep.InstallerUnavailable

    fun check(automatic: Boolean = false) {
        if (job?.isCompleted == false) return
        val now = System.currentTimeMillis()
        if (automatic && (isFreshCheck(lastCheck, now) || now - lastFailure in 0 until 15 * 60 * 1000L)) return
        val wasReady = canInstall
        step = UpdateStep.Checking
        job = scope.launch {
            try {
                val (result, ready) = withContext(Dispatchers.IO) {
                    val check = checkRelease(
                        File(app.cacheDir, "github-release.json"), BuildConfig.VERSION_NAME,
                        Build.SUPPORTED_ABIS.toList(), automatic, now, releases::latest,
                    )
                    val reusable = !BuildConfig.DEBUG && check.release?.canReuse(apkFile, app::acceptsUpdate) == true
                    if (!reusable) apkFile.delete()
                    check to reusable
                }
                lastCheck = result.checkedAt
                lastFailure = 0L
                release = result.release
                step = when {
                    ready -> UpdateStep.Ready
                    hasUpdate -> UpdateStep.Available
                    else -> UpdateStep.Current
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                lastFailure = now
                if (wasReady && apkFile.isFile) {
                    step = UpdateStep.ReadyCheckFailed
                } else {
                    release = null
                    step = UpdateStep.CheckFailed
                }
            }
        }
    }

    fun download() {
        val apk = release ?: return
        if (job?.isCompleted == false || BuildConfig.DEBUG) return
        progress = 0
        step = UpdateStep.Downloading
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val temp = File.createTempFile("update-", ".apk", app.cacheDir)
                    try {
                        releases.download(apk, temp) { withContext(Dispatchers.Main) { progress = it } }
                        ensureActive()
                        require(app.acceptsUpdate(temp, apk.version))
                        ensureActive()
                        directory.mkdirs()
                        check(temp.renameTo(apkFile))
                    } finally {
                        temp.delete()
                    }
                }
                step = UpdateStep.Ready
            } catch (cancel: CancellationException) {
                step = UpdateStep.Available
                throw cancel
            } catch (_: IllegalArgumentException) {
                step = UpdateStep.InvalidApk
            } catch (_: Exception) {
                step = if (job?.isCancelled == true) UpdateStep.Available else UpdateStep.DownloadFailed
            }
        }
    }

    fun cancelDownload() {
        if (step == UpdateStep.Downloading) job?.cancel()
    }

    fun install(context: Context) {
        if (!canInstall) return
        if (!apkFile.isFile) {
            step = UpdateStep.DownloadFailed
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
                step = UpdateStep.PermissionNeeded
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${app.packageName}".toUri()))
                return
            }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apkFile)
            step = UpdateStep.Ready
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (_: RuntimeException) {
            step = UpdateStep.InstallerUnavailable
        }
    }
}

@Suppress("DEPRECATION")
private fun Context.acceptsUpdate(file: File, version: String): Boolean {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val candidate = packageManager.getPackageArchiveInfo(file.path, flags) ?: return false
    val installed = packageManager.getPackageInfo(packageName, flags)
    fun PackageInfo.identity(): ApkIdentity {
        val signers = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
        return ApkIdentity(packageName, versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(this),
            signers.orEmpty().map { it.toCharsString() }.toSet())
    }
    return installed.identity().accepts(candidate.identity(), version)
}

internal data class ApkIdentity(val name: String, val version: String, val code: Long, val signers: Set<String>) {
    fun accepts(candidate: ApkIdentity, expectedVersion: String): Boolean =
        candidate.name == name && candidate.version == expectedVersion && candidate.code > code &&
            signers.isNotEmpty() && candidate.signers == signers
}
