package com.xesc.asltv.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xesc.asltv.desktop.ui.loadResourceBitmap
import java.awt.GraphicsEnvironment
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.xesc.asltv.desktop.engine.InternalEngineState
import com.xesc.asltv.desktop.ui.AccentGold
import com.xesc.asltv.desktop.ui.AsltvDialog
import com.xesc.asltv.desktop.ui.AsltvTheme
import com.xesc.asltv.desktop.ui.BackgroundDark
import com.xesc.asltv.desktop.ui.ChannelsScreen
import com.xesc.asltv.desktop.ui.DividerColor
import com.xesc.asltv.desktop.ui.LiveDot
import com.xesc.asltv.desktop.ui.MutedText
import com.xesc.asltv.desktop.ui.PlayerScreen
import com.xesc.asltv.desktop.ui.SecondaryButton
import com.xesc.asltv.desktop.ui.SettingsScreen
import com.xesc.asltv.desktop.ui.SidebarBg
import com.xesc.asltv.desktop.ui.StatusDot
import com.xesc.asltv.desktop.ui.SurfaceElevated
import com.xesc.asltv.desktop.ui.TextPrimary
import com.xesc.asltv.desktop.ui.TextSecondary
import com.xesc.asltv.desktop.ui.WarningAmber
import com.xesc.asltv.desktop.warp.WarpTunnelState
import java.awt.Dimension

private enum class AppScreen { CHANNELS, SETTINGS, PLAYER }

fun main() = application {
    val container = remember { AppContainer().also { it.start() } }
    // Mida inicial adaptada a la pantalla i a l'escala de Windows (125 %, 150 %...)
    val screenInfo = remember {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val bounds = ge.maximumWindowBounds
        val scale = runCatching {
            ge.defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX
        }.getOrDefault(1.0).takeIf { it > 0.1 } ?: 1.0
        val w = (bounds.width / scale - 24.0).coerceIn(980.0, 1440.0)
        val h = (bounds.height / scale - 24.0).coerceIn(620.0, 880.0)
        Triple(w, h, scale)
    }
    val windowState = rememberWindowState(width = screenInfo.first.dp, height = screenInfo.second.dp)
    val appIcon = remember { loadResourceBitmap("icon.png")?.let { BitmapPainter(it) } }
    var screen by remember { mutableStateOf(AppScreen.CHANNELS) }
    var lastScreen by remember { mutableStateOf(AppScreen.CHANNELS) }
    var isFullscreen by remember { mutableStateOf(false) }

    fun applyFullscreen(fullscreen: Boolean) {
        if (isFullscreen == fullscreen) return
        isFullscreen = fullscreen
        // Pantalla completa nativa (sense barra de títol ni barra de tasques) amb la API de Windows.
        if (fullscreen) com.xesc.asltv.desktop.util.WindowsWindow.enterFullscreen("ASLTV")
        else com.xesc.asltv.desktop.util.WindowsWindow.exitFullscreen("ASLTV")
    }

    fun toggleFullscreen() {
        applyFullscreen(!isFullscreen)
    }

    fun closeApp() {
        container.shutdown()
        exitApplication()
    }

    fun leavePlayer() {
        container.playerController.close()
        if (isFullscreen) {
            applyFullscreen(false)
        }
        screen = lastScreen
    }

    Window(
        onCloseRequest = ::closeApp,
        state = windowState,
        title = "ASLTV",
        icon = appIcon
    ) {
        LaunchedEffect(Unit) {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val bounds = ge.maximumWindowBounds
            val scale = screenInfo.third
            val minW = minOf(1000.0, bounds.width / scale - 16.0).toInt().coerceAtLeast(800)
            val minH = minOf(620.0, bounds.height / scale - 16.0).toInt().coerceAtLeast(560)
            window.minimumSize = Dimension(minW, minH)
            container.playerController.video.onDoubleClick = { toggleFullscreen() }
            // Preescalfa VLC perquè el primer canal trigui menys a obrir-se.
            runCatching { container.playerController.video.getOrCreateComponent() }
        }
        // F11 i Esc a nivell d'AWT perquè també funcionin quan el focus és al canvas de VLC.
        DisposableEffect(Unit) {
            val dispatcher = KeyEventDispatcher { event ->
                if (event.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
                // Les finestres de diàleg (DialogWindow) gestionen els seus propis accents.
                val source = event.component
                val sourceWindow = when (source) {
                    is java.awt.Window -> source
                    else -> javax.swing.SwingUtilities.getWindowAncestor(source)
                }
                if (sourceWindow != null && sourceWindow !== window) return@KeyEventDispatcher false
                when (event.keyCode) {
                    KeyEvent.VK_F11 -> { toggleFullscreen(); true }
                    KeyEvent.VK_ESCAPE -> {
                        if (isFullscreen) {
                            applyFullscreen(false)
                            true
                        } else if (screen == AppScreen.PLAYER) {
                            leavePlayer()
                            true
                        } else false
                    }
                    else -> false
                }
            }
            KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
            onDispose {
                KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
            }
        }
        AsltvTheme {
            AppRoot(
                container = container,
                screen = screen,
                isFullscreen = isFullscreen,
                onNavigate = { target ->
                    if (screen == AppScreen.PLAYER) leavePlayer()
                    screen = target
                },
                onPlay = { target ->
                    lastScreen = if (screen == AppScreen.PLAYER) lastScreen else screen
                    container.playerController.open(target)
                    screen = AppScreen.PLAYER
                },
                onPlayManual = {
                    lastScreen = AppScreen.SETTINGS
                    screen = AppScreen.PLAYER
                },
                onLeavePlayer = ::leavePlayer,
                onToggleFullscreen = ::toggleFullscreen
            )
        }
    }
}

@Composable
private fun AppRoot(
    container: AppContainer,
    screen: AppScreen,
    isFullscreen: Boolean,
    onNavigate: (AppScreen) -> Unit,
    onPlay: (com.xesc.asltv.desktop.player.PlayTarget) -> Unit,
    onPlayManual: () -> Unit,
    onLeavePlayer: () -> Unit,
    onToggleFullscreen: () -> Unit
) {
    val activeList by container.channelRepository.activeList.collectAsState()
    var msgInfo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeList?.msginfo) {
        val msg = activeList?.msginfo?.takeIf { it.isNotBlank() }
        if (msg != null) msgInfo = msg
    }

    Box(Modifier.fillMaxSize().background(BackgroundDark)) {
        if (screen == AppScreen.PLAYER) {
            PlayerScreen(
                container = container,
                onBack = onLeavePlayer,
                isFullscreen = isFullscreen,
                onToggleFullscreen = onToggleFullscreen
            )
        } else {
            Row(Modifier.fillMaxSize()) {
                SideNav(container = container, current = screen, onNavigate = onNavigate)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (screen) {
                        AppScreen.CHANNELS -> ChannelsScreen(
                            container = container,
                            onPlay = onPlay,
                            onOpenSettings = { onNavigate(AppScreen.SETTINGS) }
                        )
                        AppScreen.SETTINGS -> SettingsScreen(container, onPlayManual = onPlayManual)
                        else -> Unit
                    }
                }
            }
        }
    }

    msgInfo?.let { message ->
        AsltvDialog(title = "Informació", onDismiss = { msgInfo = null }, maxWidth = 520.dp) {
            Text(message, color = TextPrimary, fontSize = 14.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                com.xesc.asltv.desktop.ui.GoldButton("D'acord", onClick = { msgInfo = null })
            }
        }
    }
}

@Composable
private fun SideNav(container: AppContainer, current: AppScreen, onNavigate: (AppScreen) -> Unit) {
    val engineState by container.engineManager.state.collectAsState()
    val warpState by container.warpTunnelManager.state.collectAsState()

    val logo = remember { loadResourceBitmap("logo.png") }
    Column(
        Modifier.width(215.dp).fillMaxHeight().background(SidebarBg)
            .border(1.dp, DividerColor, RoundedCornerShape(0.dp)).padding(16.dp)
    ) {
        if (logo != null) {
            Image(
                bitmap = logo,
                contentDescription = "ASLTV",
                contentScale = ContentScale.Fit,
                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp).height(38.dp).width(132.dp)
            )
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("ASL", color = AccentGold, fontSize = 28.sp, fontWeight = FontWeight.Black)
                Text("TV", color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Black)
            }
        }
        MutedText("Windows · 10/11 x64", fontSize = 11.sp)
        Spacer(Modifier.height(26.dp))

        NavItem(
            icon = Icons.Default.Home,
            label = "Canals",
            selected = current == AppScreen.CHANNELS,
            onClick = { onNavigate(AppScreen.CHANNELS) }
        )
        Spacer(Modifier.height(6.dp))
        NavItem(
            icon = Icons.Default.Settings,
            label = "Paràmetres",
            selected = current == AppScreen.SETTINGS,
            onClick = { onNavigate(AppScreen.SETTINGS) }
        )

        Spacer(Modifier.weight(1f))

        // Estat ràpid de motor i túnel
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(BackgroundDark)
                .border(1.dp, DividerColor, RoundedCornerShape(10.dp)).padding(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    when (engineState.internalState) {
                        InternalEngineState.RUNNING -> LiveDot
                        InternalEngineState.PREPARING, InternalEngineState.STARTING, InternalEngineState.STOPPING -> WarningAmber
                        InternalEngineState.ERROR -> com.xesc.asltv.desktop.ui.ErrorRed
                        InternalEngineState.STOPPED -> TextSecondary
                    }, 7.dp
                )
                Spacer(Modifier.width(6.dp))
                MutedText(
                    if (engineState.externalEngine != null) "Motor extern"
                    else when (engineState.internalState) {
                        InternalEngineState.RUNNING -> "Motor en marxa"
                        InternalEngineState.STOPPED -> "Motor aturat"
                        InternalEngineState.ERROR -> "Motor amb error"
                        else -> "Motor..."
                    },
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    when (warpState.state) {
                        WarpTunnelState.Running -> LiveDot
                        WarpTunnelState.Starting -> WarningAmber
                        is WarpTunnelState.Error -> com.xesc.asltv.desktop.ui.ErrorRed
                        WarpTunnelState.Disabled -> TextSecondary
                    }, 7.dp
                )
                Spacer(Modifier.width(6.dp))
                MutedText(
                    when (warpState.state) {
                        WarpTunnelState.Running -> "WARP actiu"
                        WarpTunnelState.Starting -> "WARP iniciant"
                        is WarpTunnelState.Error -> "WARP amb error"
                        WarpTunnelState.Disabled -> "WARP desactivat"
                    },
                    fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        MutedText("ASLTV 1.0.1 · AGPL-3.0-or-later", fontSize = 10.sp)
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) SurfaceElevated else Color.Transparent)
            .border(1.dp, if (selected) AccentGold.copy(alpha = 0.55f) else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) AccentGold else TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label, color = if (selected) AccentGold else TextPrimary,
            fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
