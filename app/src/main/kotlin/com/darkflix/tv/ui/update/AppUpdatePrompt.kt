package com.darkflix.tv.ui.update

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
        title = "Mise à jour disponible",
        onDismiss = manager::dismissUpdate,
    ) {
        Text("DarkFlix TV ${release.versionName} est disponible.", color = BoneSoft)
        when (val current = state) {
            is AppUpdateState.Downloading ->
                Text("Téléchargement de la mise à jour…", color = BoneSoft)
            is AppUpdateState.ReadyToInstall -> {
                Text("Le fichier a été téléchargé et vérifié.", color = BoneSoft)
                if (current.installFailed) {
                    Text(
                        "Android n’a pas pu ouvrir l’installation. Autorise les applications inconnues pour DarkFlix TV dans les réglages Android, puis réessaie.",
                        color = BoneSoft,
                    )
                } else if (current.installPermissionRequired) {
                    Text(
                        "Autorise l’installation pour DarkFlix TV dans les réglages Android, reviens ici, puis relance l’installation.",
                        color = BoneSoft,
                    )
                } else {
                    Text("Android demandera confirmation avant d’installer la mise à jour.", color = BoneSoft)
                }
            }
            is AppUpdateState.DownloadFailed ->
                Text("Le téléchargement ou la vérification a échoué. Vérifie ta connexion et réessaie.", color = BoneSoft)
            else -> Unit
        }

        Row(horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap)) {
            DarkFlixButton(
                text = "Plus tard",
                onClick = manager::dismissUpdate,
                modifier = Modifier.focusRequester(laterFocus),
            )
            when (state) {
                is AppUpdateState.Available,
                is AppUpdateState.DownloadFailed -> DarkFlixButton(
                    text = if (state is AppUpdateState.DownloadFailed) "Réessayer" else "Télécharger",
                    onClick = manager::downloadUpdate,
                    style = DarkFlixButtonStyle.Primary,
                )
                is AppUpdateState.Downloading ->
                    DarkFlixButton(text = "Téléchargement…", onClick = {}, enabled = false)
                is AppUpdateState.ReadyToInstall ->
                    DarkFlixButton(
                        text = "Installer",
                        onClick = manager::installUpdate,
                        style = DarkFlixButtonStyle.Primary,
                    )
                else -> Unit
            }
        }
    }
    LaunchedEffect(release.versionCode) { laterFocus.requestFocusSafely() }
}
