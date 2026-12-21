package com.mccray.heyingtv.ui

import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.AppUpdates
import com.mccray.heyingtv.BuildConfig
import com.mccray.heyingtv.R
import com.mccray.heyingtv.ReleasesPage
import com.mccray.heyingtv.UpdateStep
import com.mccray.heyingtv.phoneSetupQr

private enum class UpdateAction(val label: Int) {
    Check(R.string.update_check), Checking(R.string.update_checking), Download(R.string.update_download),
    Cancel(R.string.update_cancel), Install(R.string.update_install),
}

@Composable
internal fun UpdateSettings(updates: AppUpdates, entry: FocusRequester) {
    val context = LocalContext.current
    val theme = HeyingTheme.colors
    val release = updates.release
    val version = release?.version.orEmpty()
    var scan by remember { mutableStateOf(false) }
    val message = when (updates.step) {
        UpdateStep.Idle, UpdateStep.Checking -> stringResource(R.string.update_idle)
        UpdateStep.Current -> stringResource(R.string.update_current)
        UpdateStep.CheckFailed -> stringResource(R.string.update_failed)
        UpdateStep.Available -> if (BuildConfig.DEBUG) stringResource(R.string.update_debug, version)
            else stringResource(R.string.update_available, version, Formatter.formatShortFileSize(context, release!!.size))
        UpdateStep.Downloading -> stringResource(R.string.update_downloading, version, updates.progress)
        UpdateStep.DownloadFailed -> stringResource(R.string.update_download_failed)
        UpdateStep.InvalidApk -> stringResource(R.string.update_invalid)
        UpdateStep.Ready -> stringResource(R.string.update_ready, version)
        UpdateStep.ReadyCheckFailed -> stringResource(R.string.update_ready_check_failed, version)
        UpdateStep.PermissionNeeded -> stringResource(R.string.update_permission)
        UpdateStep.InstallerUnavailable -> stringResource(R.string.update_blocked)
    }
    val action = when (updates.step) {
        UpdateStep.Checking -> UpdateAction.Checking
        UpdateStep.Available -> if (BuildConfig.DEBUG) UpdateAction.Check else UpdateAction.Download
        UpdateStep.Downloading -> UpdateAction.Cancel
        UpdateStep.DownloadFailed -> UpdateAction.Download
        UpdateStep.Ready, UpdateStep.ReadyCheckFailed, UpdateStep.PermissionNeeded,
        UpdateStep.InstallerUnavailable -> UpdateAction.Install
        else -> UpdateAction.Check
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsContentInset), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(message, color = if (updates.hasUpdate) theme.primary else theme.muted, fontSize = 15.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsActionButton(stringResource(action.label), {
                when (action) {
                    UpdateAction.Check -> updates.check()
                    UpdateAction.Checking -> Unit
                    UpdateAction.Download -> updates.download()
                    UpdateAction.Cancel -> updates.cancelDownload()
                    UpdateAction.Install -> updates.install(context)
                }
            }, Modifier.focusRequester(entry), tone = SettingsButtonTone.Primary)
            if (action == UpdateAction.Download || action == UpdateAction.Install) {
                SettingsActionButton(stringResource(R.string.update_check), {
                    entry.requestFocus()
                    updates.check()
                })
            }
            SettingsActionButton(stringResource(if (scan) R.string.update_hide_qr else R.string.update_scan), { scan = !scan })
        }
        if (scan) {
            val qr by produceState<Bitmap?>(null) { value = phoneSetupQr(ReleasesPage) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                qr?.let { Image(it.asImageBitmap(), null, Modifier.size(136.dp)) }
                Text(stringResource(R.string.update_github), color = theme.muted, fontSize = 14.sp)
            }
        }
    }
}
