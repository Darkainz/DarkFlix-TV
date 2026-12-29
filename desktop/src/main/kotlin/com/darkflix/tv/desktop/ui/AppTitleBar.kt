package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import com.darkflix.tv.desktop.system.iconImage
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Void
import dev.nucleusframework.window.DecoratedWindowDefaults
import dev.nucleusframework.window.DecoratedWindowScope
import dev.nucleusframework.window.TitleBar

/**
 * The window's header in the app's colours, with its logo. The library draws the minimise, maximise and
 * close buttons, and gives the bar the drag, double-click and snap of a Windows title bar.
 */
@Composable
fun DecoratedWindowScope.AppTitleBar() {
    val logo: ImageBitmap = remember { org.jetbrains.skia.Image.makeFromEncoded(iconImage(LOGO_PIXELS)).toComposeImageBitmap() }
    val base = DecoratedWindowDefaults.darkTitleBarStyle()
    val style = base.copy(colors = base.colors.copy(background = Void, inactiveBackground = Void, content = Bone, border = Void))
    TitleBar(style = style) {
        Row(Modifier.align(Alignment.Start).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(logo, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("DarkFlix", style = LogoStyle, color = Bone, maxLines = 1)
        }
    }
}

private const val LOGO_PIXELS = 64
