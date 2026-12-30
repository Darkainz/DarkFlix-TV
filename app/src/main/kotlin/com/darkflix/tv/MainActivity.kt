package com.darkflix.tv

import com.darkflix.tv.core.DarkFlixApplication
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.darkflix.tv.core.AppLanguageStore
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private fun languageStore(context: Context): AppLanguageStore =
        (context.applicationContext as DarkFlixApplication).container.appLanguage

    /** Puts the activity in the language chosen in Settings (see [AppLanguageStore.wrap]). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(languageStore(newBase).wrap(newBase))
    }

    /** Refusing only hides the progress notification: downloads run either way. */
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Asked with the first download, not at launch. A TV shows no such notification. */
    private fun askForDownloadNotifications() {
        if (Build.VERSION.SDK_INT < 33 || packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        lifecycleScope.launch {
            (application as DarkFlixApplication).container.downloads.downloads.first { items -> items.any { it.isActive } }
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Changed in Android's "App languages" settings: start over so no screen keeps the old language.
        if (languageStore(this).takeExternalChange()) {
            AppLanguageStore.restart(this)
            return
        }
        // Transparent system bars with light icons on the dark background (a TV has none).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        askForDownloadNotifications()
        setContent {
            DarkFlixTheme {
                ProvideFormFactor {
                    // Keeps the content out of the status bar, the cutout, the gesture bar and the keyboard.
                    // All insets are zero on a TV.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing),
                    ) {
                        DarkFlixNavigation()
                    }
                }
            }
        }
    }
}
