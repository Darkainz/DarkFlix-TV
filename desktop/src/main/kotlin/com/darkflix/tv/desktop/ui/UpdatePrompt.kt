package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.update.DesktopUpdates
import com.darkflix.tv.desktop.update.UpdateState
import com.darkflix.tv.ui.theme.Ember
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
        is UpdateState.Ready -> if (current.installFailed) {
            AppStrings.get(Texts.pc_update_install_failed) to (Texts.retry to updates::install)
        } else {
            "${AppStrings.get(Texts.update_downloaded)} ${AppStrings.get(Texts.pc_update_install_hint)}" to (Texts.install to updates::install)
        }
        is UpdateState.Installing ->
            AppStrings.get(if (current.overdue) Texts.pc_update_installing_slow else Texts.pc_update_installing) to null
        is UpdateState.DownloadFailed -> AppStrings.get(Texts.update_failed) to (Texts.retry to updates::download)
        // A new check is running behind an offer: it comes back with the result.
        else -> return
    }
    AlertDialog(
        onDismissRequest = updates::later,
        title = { Text(AppStrings.get(Texts.update_title), style = MaterialTheme.typography.headlineMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(message, style = MaterialTheme.typography.bodyMedium, color = Mist)
                // Moving, so that a long installation does not look like a frozen window.
                if (state is UpdateState.Installing) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Ember)
            }
        },
        confirmButton = {
            if (action != null) PillButton(AppStrings.get(action.first), { action.second() }, primary = true)
        },
        dismissButton = {
            if ((state as? UpdateState.Installing)?.overdue != false) PillButton(AppStrings.get(Texts.later), updates::later)
        },
    )
}
