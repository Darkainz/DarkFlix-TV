package com.darkflix.tv

import com.darkflix.tv.core.DarkFlixApplication
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import com.darkflix.tv.core.AppLanguageStore
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor

class MainActivity : ComponentActivity() {
    private fun languageStore(context: Context): AppLanguageStore =
        (context.applicationContext as DarkFlixApplication).container.appLanguage

    /** Puts the activity in the language chosen in Settings (see [AppLanguageStore.wrap]). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(languageStore(newBase).wrap(newBase))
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
