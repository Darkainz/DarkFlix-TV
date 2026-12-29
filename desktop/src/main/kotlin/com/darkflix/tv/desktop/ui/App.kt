package com.darkflix.tv.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.ui.components.PlayTarget
import com.darkflix.tv.ui.setup.needsTmdbSetup
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass10
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Umbra
import com.darkflix.tv.ui.theme.Void

sealed interface Route {
    data object Setup : Route
    data object Home : Route
    data object Search : Route
    data class Browse(val section: CatalogSection) : Route
    data object Library : Route
    data object Settings : Route
    data class Details(val mediaId: String) : Route
    data class Episodes(val mediaId: String, val seasonId: String?) : Route
    data class Sources(val mediaId: String, val seasonId: String?, val episodeId: String?) : Route
    data class Player(val sessionKey: String, val from: Sources) : Route
}

/** One screen of the back stack, with the view models that live as long as it does. */
class Entry(val route: Route, val id: Int) {
    val store = ViewModelStore()
}

class Navigator(start: Route) {
    private var nextId = 0
    val stack = mutableStateListOf(Entry(start, nextId++))

    val current: Entry get() = stack.last()

    fun push(route: Route) {
        if (current.route != route) stack.add(Entry(route, nextId++))
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex).store.clear()
    }

    /** From the menu: Home stays underneath, so Back from any menu screen returns to it. */
    fun switchTo(route: Route) {
        if (current.route == route) return
        while (stack.size > 1) back()
        if (stack.first().route != Route.Home) {
            stack[0].store.clear()
            stack[0] = Entry(Route.Home, nextId++)
        }
        if (route != Route.Home) push(route)
    }

    /** Puts [route] where the current screen is, so Back does not return to it. */
    fun replaceTop(route: Route) {
        stack.removeAt(stack.lastIndex).store.clear()
        stack.add(Entry(route, nextId++))
    }

    fun play(target: PlayTarget) = push(
        when (target) {
            is PlayTarget.Sources -> Route.Sources(target.mediaId, target.seasonId, target.episodeId)
            is PlayTarget.Episodes -> Route.Episodes(target.mediaId, target.seasonId)
        },
    )

    fun close() = stack.forEach { it.store.clear() }
}

/** The view model of [entry], created once and cleared when the screen leaves the stack. */
@Composable
inline fun <reified T : ViewModel> entryViewModel(entry: Entry, noinline create: () -> T): T = remember(entry) {
    ViewModelProvider.create(entry.store, viewModelFactory { initializer { create() } })[T::class]
}

/** What Escape and Alt+Left do, set by the screens and called by the window that receives the keys. */
class BackKeys {
    var back: () -> Unit = {}

    /** The player's shortcuts while it is shown; they come first, Escape included. */
    var player: ((KeyEvent) -> Boolean)? = null

    fun handle(event: KeyEvent): Boolean {
        val pressed = event.type == KeyEventType.KeyDown &&
            (event.key == Key.Escape || (event.isAltPressed && event.key == Key.DirectionLeft))
        if (pressed) back()
        return pressed
    }
}

@Composable
fun DarkFlixApp(container: DesktopContainer, keys: BackKeys, window: PlayerWindow) {
    val language by container.appLanguage.language.collectAsState()
    // A new language rebuilds every screen, so nothing already loaded stays in the previous one.
    key(language) {
        val navigator = remember {
            val start = if (needsTmdbSetup(container.providerSettings, container.setupState)) Route.Setup else Route.Home
            Navigator(start)
        }
        androidx.compose.runtime.DisposableEffect(navigator) { onDispose { navigator.close() } }
        keys.back = navigator::back
        Screens(container, navigator, keys, window)
        // Never over what is being watched.
        if (navigator.current.route !is Route.Player) UpdatePrompt(container.updates)
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Screens(container: DesktopContainer, navigator: Navigator, keys: BackKeys, window: PlayerWindow) {
    Surface(
        modifier = Modifier.fillMaxSize()
            // The "back" button on the side of a mouse.
            .onPointerEvent(PointerEventType.Press) { if (it.buttons.isBackPressed) navigator.back() },
        color = Void,
    ) {
        val entry = navigator.current
        val states = rememberSaveableStateHolder()
        Row(Modifier.fillMaxSize()) {
            if (entry.route != Route.Setup && entry.route !is Route.Player) SideMenu(navigator)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                states.SaveableStateProvider(entry.id) {
                    key(entry.id) {
                        // Not the player: its video and web views are not to be drawn through a layer.
                        FadeIn(enabled = entry.route !is Route.Player) { ScreenFor(container, navigator, entry, keys, window) }
                    }
                }
            }
        }
    }
}

/** A new screen fades in; the previous one is already gone, so only one is ever composed. */
@Composable
private fun FadeIn(enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) return content()
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(durationMillis = 180)) }
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) { content() }
}

@Composable
private fun ScreenFor(container: DesktopContainer, navigator: Navigator, entry: Entry, keys: BackKeys, window: PlayerWindow) {
    when (val route = entry.route) {
        Route.Setup -> SetupScreen(container, entry) { navigator.switchTo(Route.Home) }
        Route.Home -> HomeScreen(container, navigator, entry)
        Route.Search -> SearchScreen(container, navigator, entry)
        is Route.Browse -> BrowseScreen(container, navigator, entry, route.section)
        Route.Library -> LibraryScreen(container, navigator, entry)
        Route.Settings -> SettingsScreen(container, entry)
        is Route.Details -> DetailsScreen(container, navigator, entry, route.mediaId)
        is Route.Episodes -> EpisodesScreen(container, entry, route.mediaId, route.seasonId, navigator::back) { seasonId, episodeId ->
            navigator.play(PlayTarget.Sources(route.mediaId, seasonId, episodeId))
        }
        is Route.Sources -> SourcesScreen(container, entry, route.mediaId, route.seasonId, route.episodeId, navigator::back) {
            navigator.push(Route.Player(it, route))
        }
        is Route.Player -> PlayerScreen(container, entry, route.sessionKey, keys, window, navigator::back) { request ->
            // Another source for what is playing now, which may be a later episode than the one opened.
            navigator.back()
            val wanted = Route.Sources(route.from.mediaId, request?.season?.id, request?.episode?.id)
            if (navigator.current.route != wanted) navigator.replaceTop(wanted)
        }
    }
}

@Composable
private fun SideMenu(navigator: Navigator) {
    // The menu entry of the screen the current one was opened from.
    val selected = navigator.stack.lastOrNull { it.route !is Route.Details && it.route !is Route.Episodes && it.route !is Route.Sources && it.route !is Route.Player }?.route
    Column(
        Modifier.width(200.dp).fillMaxHeight().background(Umbra).padding(horizontal = 12.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.padding(start = 10.dp, bottom = 16.dp)) {
            Text("○ ", style = LogoStyle, color = Ember)
            Text("DARKFLIX", style = LogoStyle, color = Bone, maxLines = 1)
        }
        @Composable
        fun item(label: TextKey, icon: ImageVector, route: Route) =
            MenuItem(AppStrings.get(label), icon, selected == route) { navigator.switchTo(route) }
        item(Texts.nav_search, Icons.Filled.Search, Route.Search)
        item(Texts.nav_home, Icons.Filled.Home, Route.Home)
        item(Texts.nav_anime, Icons.Filled.Star, Route.Browse(CatalogSection.ANIME))
        item(Texts.nav_movies, Icons.Filled.PlayArrow, Route.Browse(CatalogSection.MOVIES))
        item(Texts.nav_series, Icons.Filled.DateRange, Route.Browse(CatalogSection.SERIES))
        item(Texts.nav_library, Icons.Filled.Favorite, Route.Library)
        Spacer(Modifier.weight(1f))
        item(Texts.nav_settings, Icons.Filled.Settings, Route.Settings)
    }
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Pressable(onClick) { active ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                .background(if (selected || active) Glass10 else androidx.compose.ui.graphics.Color.Transparent)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = if (selected) Ember else Mist, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected || active) Bone else Mist, maxLines = 1)
        }
    }
}
