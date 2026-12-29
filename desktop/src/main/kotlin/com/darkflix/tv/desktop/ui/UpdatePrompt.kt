package com.darkflix.tv.desktop.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.update.DesktopUpdates
import com.darkflix.tv.desktop.update.UpdateState
import com.darkflix.tv.ui.theme.Mist

/** Offers a newer version, then shows its download and asks before installing it. */
@Composable
fun UpdatePrompt(updates: DesktopUpdates) {
    val shown by updates.prompt.collectAsState()
    val state by updates.state.collectAsState()
    if (!shown) return
    val (message, action) = when (val current = state) {
        is UpdateState.Available ->
            AppStrings.get(Texts.pc_update_available_message, current.version) to (Texts.download to updates::download)
        is UpdateState.Downloading -> "${AppStrings.get(Texts.update_downloading_long)} ${current.percent} %" to null
        is UpdateState.Ready ->
            "${AppStrings.get(Texts.update_downloaded)} ${AppStrings.get(Texts.pc_update_install_hint)}" to (Texts.install to updates::install)
        is UpdateState.DownloadFailed -> AppStrings.get(Texts.update_failed) to (Texts.retry to updates::download)
        // A new check is running behind an offer: it comes back with the result.
        else -> return
    }
    AlertDialog(
        onDismissRequest = updates::later,
        title = { Text(AppStrings.get(Texts.update_title), style = MaterialTheme.typography.headlineMedium) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium, color = Mist) },
        confirmButton = {
            if (action != null) PillButton(AppStrings.get(action.first), { action.second() }, primary = true)
        },
        dismissButton = { PillButton(AppStrings.get(Texts.later), updates::later) },
    )
}
