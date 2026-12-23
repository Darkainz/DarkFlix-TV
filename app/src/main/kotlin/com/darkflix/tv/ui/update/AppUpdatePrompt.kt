package com.darkflix.tv.ui.update

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.darkflix.tv.data.update.AppUpdateManager
import com.darkflix.tv.data.update.AppUpdateState
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixDialog
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.DarkFlixSpacing

@Composable
internal fun AppUpdatePrompt(manager: AppUpdateManager, visible: Boolean) {
    val state by manager.state.collectAsStateWithLifecycle()
    val release = when (val current = state) {
        is AppUpdateState.Available -> current.release
        is AppUpdateState.Downloading -> current.release
        is AppUpdateState.ReadyToInstall -> current.release
        is AppUpdateState.DownloadFailed -> current.release
        else -> null
    }
    if (!visible || release == null) return

    val laterFocus = remember(release.versionCode) { FocusRequester() }
    DarkFlixDialog(
        title = stringResource(R.string.update_title),
        onDismiss = manager::dismissUpdate,
    ) {
        Text(stringResource(R.string.update_version_available, release.versionName), color = BoneSoft)
        when (val current = state) {
            is AppUpdateState.Downloading ->
                Text(stringResource(R.string.update_downloading_long), color = BoneSoft)
            is AppUpdateState.ReadyToInstall -> {
                Text(stringResource(R.string.update_downloaded), color = BoneSoft)
                if (current.installFailed) {
                    Text(
                        stringResource(R.string.update_install_failed),
                        color = BoneSoft,
                    )
                } else if (current.installPermissionRequired) {
                    Text(
                        stringResource(R.string.update_permission_needed),
                        color = BoneSoft,
                    )
                } else {
                    Text(stringResource(R.string.update_confirm_hint), color = BoneSoft)
                }
            }
            is AppUpdateState.DownloadFailed ->
                Text(stringResource(R.string.update_failed), color = BoneSoft)
            else -> Unit
        }

        Row(horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap)) {
            DarkFlixButton(
                text = stringResource(R.string.later),
                onClick = manager::dismissUpdate,
                modifier = Modifier.focusRequester(laterFocus),
            )
            when (state) {
                is AppUpdateState.Available,
                is AppUpdateState.DownloadFailed -> DarkFlixButton(
                    text = stringResource(if (state is AppUpdateState.DownloadFailed) R.string.retry else R.string.download),
                    onClick = manager::downloadUpdate,
                    style = DarkFlixButtonStyle.Primary,
                )
                is AppUpdateState.Downloading ->
                    DarkFlixButton(text = stringResource(R.string.update_downloading), onClick = {}, enabled = false)
                is AppUpdateState.ReadyToInstall ->
                    DarkFlixButton(
                        text = stringResource(R.string.install),
                        onClick = manager::installUpdate,
                        style = DarkFlixButtonStyle.Primary,
                    )
                else -> Unit
            }
        }
    }
    LaunchedEffect(release.versionCode) { laterFocus.requestFocusSafely() }
}
