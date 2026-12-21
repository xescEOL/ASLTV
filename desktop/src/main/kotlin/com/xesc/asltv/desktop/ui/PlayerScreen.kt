package com.xesc.asltv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xesc.asltv.desktop.AppContainer
import com.xesc.asltv.desktop.player.AudioOption
import com.xesc.asltv.desktop.player.PlaybackStats
import com.xesc.asltv.desktop.player.PlayerController
import com.xesc.asltv.desktop.player.PlayerUiState
import com.xesc.asltv.desktop.warp.WarpTunnelState
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PlayerScreen(
    container: AppContainer,
    onBack: () -> Unit,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit
) {
    val controller = container.playerController
    val state by controller.state.collectAsState()
    val injected = remember { controller.video.getOrCreateComponent() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            // En pantalla completa s'amaguen els menús; F11, Esc o doble clic en surten.
            if (!isFullscreen) {
                PlayerTopBar(container, state, onBack, onToggleFullscreen)
            }
            // Barra d'estat FORA del SwingPanel: el canvas natiu de VLC tapa qualsevol
            // overlay de Compose que hi hagi a sobre, per això l'estat es mostra aquí.
            if (state.isLoading) {
                Row(
                    Modifier.fillMaxWidth().background(SurfaceElevated).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = AccentGold, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (state.engineLabel != null) "Connectant amb el directe... (els canals AceStream en fred poden trigar uns segons)"
                        else "Carregant canal...",
                        color = TextPrimary, fontSize = 13.sp
                    )
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black)) {
                    val error = state.playbackError
                    if (error != null) {
                        // Sense SwingPanel perquè la targeta d'error (Compose) sigui visible.
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.width(540.dp).clip(RoundedCornerShape(14.dp))
                                    .background(DialogBg).border(1.dp, ErrorRed.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                                    .padding(22.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                    Text("No s'ha pogut reproduir el contingut", color = ErrorRed, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Spacer(Modifier.height(8.dp))
                                    Text(error, color = TextPrimary, fontSize = 13.sp, lineHeight = 18.sp)
                                    Spacer(Modifier.height(16.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        GoldButton("Reintentar", onClick = { controller.retryPlayback() })
                                        SecondaryButton("Tornar a la llista", onClick = onBack)
                                    }
                                }
                            }
                        }
                    } else if (injected != null) {
                        SwingPanel(
                            factory = { injected },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(30.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text("No s'ha trobat VLC (libvlc)", color = ErrorRed, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            MutedText(
                                "Executa desktop/scripts/fetch-binaries.ps1 per descarregar VLC portable, " +
                                        "o instal·la VLC al sistema. També pots indicar la carpeta amb la variable VLC_HOME.",
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                if (!isFullscreen) {
                    PlayerSidePanel(container, state)
                }
            }
        }
    }

    if (state.playlistChannels.isNotEmpty()) {
        var dismissed by remember(state.playlistChannels) { mutableStateOf(false) }
        if (!dismissed) {
            AsltvDialog(title = "Llista IPTV (${state.playlistChannels.size} canals)", onDismiss = { dismissed = true }) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.playlistChannels.forEachIndexed { index, channel ->
                        CardBox(
                            Modifier.fillMaxWidth().clickable {
                                dismissed = true
                                controller.selectPlaylistChannel(index)
                            },
                            borderColor = if (index == state.currentPlaylistIndex) AccentGold else CardBorder
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                RemoteLogo(channel.logo, channel.name, size = 34.dp, corner = 7.dp)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(channel.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    MutedText(channel.url, maxLines = 1, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTopBar(
    container: AppContainer,
    state: PlayerUiState,
    onBack: () -> Unit,
    onToggleFullscreen: () -> Unit
) {
    val controller = container.playerController
    val warpState by container.warpTunnelManager.state.collectAsState()
    val engineState by container.engineManager.state.collectAsState()
    val isAceStreamContent = remember(state.url) {
        val url = state.url.orEmpty()
        url.contains("/streams/ace/", ignoreCase = true) || url.contains("/ace/getstream", ignoreCase = true)
    }
    val transportLabel = remember(isAceStreamContent, engineState.externalEngine, warpState.state) {
        if (isAceStreamContent && engineState.externalEngine == null &&
            warpState.state == WarpTunnelState.Running
        ) "WARP Activat" else null
    }
    val audioLabel = remember(state.activeRadioName, state.audioDelay) {
        state.activeRadioName?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it ${state.audioDelay}s" }
    }
    val statsText = remember(state.playbackStats, transportLabel, audioLabel) {
        formatPlaybackStats(state.playbackStats, transportLabel, audioLabel)
    }
    Row(
        Modifier.fillMaxWidth().height(58.dp).background(SidebarBg)
            .border(1.dp, DividerColor, RoundedCornerShape(0.dp)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SecondaryButton("← Tornar", onClick = onBack, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
        Spacer(Modifier.width(12.dp))
        RemoteLogo(state.logo, state.title.orEmpty(), size = 36.dp, corner = 8.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                state.signalNumber?.let { number ->
                    Text(
                        "Senyal $number", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(AccentGold)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    state.title ?: "Reproductor", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (!state.isAudioOnly && statsText != null) {
                MutedText(statsText, maxLines = 1, fontSize = 11.sp)
            }
        }
        SecondaryButton(
            if (state.isPlaying) "⏸ Pausa" else "▶ Reproduir",
            onClick = { controller.video.togglePause() },
            enabled = state.isPlaying || state.isLoading.not()
        )
        Spacer(Modifier.width(8.dp))
        SecondaryButton(
            text = "Pantalla completa (F11)",
            onClick = onToggleFullscreen
        )
    }
}

/** Columna dreta del reproductor: àudio, retard i programació integrats (sense popups). */
@Composable
private fun PlayerSidePanel(container: AppContainer, state: PlayerUiState) {
    val controller = container.playerController
    Column(
        Modifier.width(360.dp).fillMaxHeight().background(EpgBarBg)
            .border(1.dp, DividerColor, RoundedCornerShape(0.dp))
            .verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        state.auxError?.let { error ->
            CardBox(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                borderColor = ErrorRed.copy(alpha = 0.6f),
                background = ErrorRed.copy(alpha = 0.08f)
            ) {
                Text(error, color = ErrorRed, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
            }
        }

        // ── Àudio ────────────────────────────────────────────────────────────
        SectionTitle("Àudio")
        Spacer(Modifier.height(8.dp))
        CardBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                if (state.isAuxActive) {
                    Text("Àudio auxiliar: ${state.activeRadioName ?: "connectant..."}", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(3.dp))
                    MutedText("Retard seleccionat: ${state.audioDelay} s · retard aplicat: ${state.appliedDelaySeconds} s")
                } else {
                    Text("Àudio del vídeo", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (state.appliedDelaySeconds != 0) {
                        Spacer(Modifier.height(3.dp))
                        MutedText("Retard de vídeo aplicat: ${state.appliedDelaySeconds} s")
                    }
                }
                if (state.isAuxLoading) {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = AccentGold, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        MutedText("Connectant àudio...")
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // ── Retard ───────────────────────────────────────────────────────────
        SectionTitle("Retard d'àudio i vídeo")
        Spacer(Modifier.height(8.dp))
        DelayControls(controller, state)

        Spacer(Modifier.height(14.dp))
        Text("SELECCIONAR PISTA D'ÀUDIO", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        Spacer(Modifier.height(6.dp))
        val visibleOptions = if (state.videoTracks.isNotEmpty()) {
            state.audioOptions.filterNot { it is AudioOption.StopAux }
        } else state.audioOptions
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            visibleOptions.forEach { option ->
                val selected = when (option) {
                    is AudioOption.StopAux -> !state.isAuxActive
                    is AudioOption.VideoTrack -> !state.isAuxActive && state.selectedTrackId == option.trackId
                    is AudioOption.ExternalRadio -> state.isAuxActive && state.activeRadioName == option.station.name
                    is AudioOption.YouTubeLive -> state.isAuxActive && state.activeRadioName == option.radio.name
                }
                val subtitle = when (option) {
                    is AudioOption.StopAux -> "So original del vídeo"
                    is AudioOption.VideoTrack -> "Pista d'àudio del vídeo"
                    is AudioOption.ExternalRadio -> "Ràdio externa"
                    is AudioOption.YouTubeLive ->
                        "Directe de YouTube" + option.radio.streamTitle.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                }
                val logoUrl = when (option) {
                    is AudioOption.ExternalRadio -> option.station.image
                    is AudioOption.YouTubeLive -> option.radio.image
                    else -> null
                }
                CardBox(
                    Modifier.fillMaxWidth().clickable { controller.selectAudioOption(option) },
                    borderColor = if (selected) AccentGold else CardBorder,
                    background = if (selected) AccentGold.copy(alpha = 0.08f) else SurfaceCard
                ) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!logoUrl.isNullOrBlank()) {
                            RemoteLogo(logoUrl, option.label, size = 28.dp, corner = 6.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                option.label, color = if (selected) AccentGold else TextPrimary,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            MutedText(subtitle, maxLines = 1, fontSize = 10.sp)
                        }
                        if (selected) Text("●", color = AccentGold, fontSize = 10.sp)
                    }
                }
            }
            if (state.isCheckingYouTube) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = AccentGold, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    MutedText("Comprovant directes de YouTube...")
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // ── Àudio recordat del canal ─────────────────────────────────────────
        state.savedAudioPrompt?.let { profile ->
            Spacer(Modifier.height(12.dp))
            CardBox(Modifier.fillMaxWidth(), borderColor = AccentGold.copy(alpha = 0.6f), background = AccentGold.copy(alpha = 0.06f)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Àudio recordat per a aquest canal", color = AccentGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("${profile.sourceName} · retard ${profile.delaySeconds} s", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GoldButton("Aplicar", onClick = { controller.applySavedAudioProfile(profile) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp))
                        SecondaryButton("Descartar", onClick = { controller.dismissSavedAudioPrompt() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // ── Programació ──────────────────────────────────────────────────────
        SectionTitle("Programació")
        Spacer(Modifier.height(8.dp))
        val info = state.epgInfo
        if (info?.current == null) {
            MutedText("No hi ha informació de programació disponible.")
        } else {
            val current = info.current
            CardBox(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(LiveDot, 8.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("ARA", color = LiveDot, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        MutedText("${formatClock(current.startTime)} – ${formatClock(current.endTime)}")
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(current.title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (current.description.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(current.description, color = TextSecondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (info.upcoming.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                info.upcoming.take(8).forEach { program ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        MutedText("${formatClock(program.startTime)} – ${formatClock(program.endTime)}")
                        Text(program.title, color = TextPrimary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/**
 * Mateix format que l'indicador de reproducció d'Android:
 * `WARP Activat · 1920x1080 10 Mbps · Rac1 -8s · 2 peers 15 Mbps`.
 * Les dades que falten s'ometen.
 */
internal fun formatPlaybackStats(
    stats: PlaybackStats,
    transportLabel: String?,
    audioLabel: String? = null
): String? {
    val quality = mutableListOf<String>()
    val download = mutableListOf<String>()

    val width = stats.width
    val height = stats.height
    if (width != null && height != null && width > 0 && height > 0) {
        quality.add("${width}x${height}")
    }
    stats.nominalBitrateBps?.takeIf { it > 0 }?.let { bps ->
        quality.add(formatBitrate(bps))
    }
    stats.peers?.takeIf { it >= 0 }?.let { peers ->
        download.add(if (peers == 1) "1 peer" else "$peers peers")
    }
    stats.actualBitrateBps?.takeIf { it > 0 }?.let { bps ->
        download.add(formatBitrate(bps))
    }

    val groups = buildList {
        transportLabel?.let { add(it) }
        if (quality.isNotEmpty()) add(quality.joinToString(" "))
        audioLabel?.let { add(it) }
        if (download.isNotEmpty()) add(download.joinToString(" "))
    }
    return groups.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun formatBitrate(bps: Long): String {
    val mbps = bps / 1_000_000.0
    return if (mbps >= 1.0) {
        val value = if (mbps % 1.0 == 0.0) {
            String.format(Locale.US, "%.0f", mbps)
        } else {
            String.format(Locale.US, "%.1f", mbps)
        }
        "$value Mbps"
    } else {
        "${(bps / 1000).coerceAtLeast(1)} kbps"
    }
}

@Composable
private fun DelayControls(controller: PlayerController, state: PlayerUiState) {
    var sliderValue by remember(state.audioDelay) { mutableStateOf(state.audioDelay.toFloat()) }
    CardBox(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${sliderValue.roundToInt()} s", color = AccentGold, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Column {
                    // Sempre dues línies: mentre s'aplica es substitueix "Aplicat" per "Aplicant"
                    // perquè el recuadre no canviï de mida.
                    MutedText("Seleccionat: ${state.audioDelay} s")
                    val applying = state.delayCountdown != null || state.isAdjustingDelay
                    if (applying) {
                        val countdown = state.delayCountdown
                        Text(
                            text = if (countdown != null && countdown > 0) "Aplicant retard: ${countdown}s" else "Aplicant retard...",
                            color = WarningAmber, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        MutedText("Aplicat: ${state.appliedDelaySeconds} s")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Slider(
                value = sliderValue,
                onValueChange = { sliderValue = it },
                onValueChangeFinished = {
                    val target = sliderValue.roundToInt().coerceIn(-40, 180)
                    sliderValue = target.toFloat()
                    controller.setAudioDelay(target)
                },
                valueRange = -40f..180f,
                steps = 219,
                colors = SliderDefaults.colors(
                    thumbColor = AccentGold,
                    activeTrackColor = AccentGold,
                    inactiveTrackColor = DividerColor,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent
                )
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(-10, -5, -1, 1, 5, 10).forEach { delta ->
                    SecondaryButton(
                        text = if (delta > 0) "+$delta" else "$delta",
                        onClick = { controller.setAudioDelay((state.audioDelay + delta).coerceIn(-40, 180)) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            GoldButton(
                "Treure retard (0)",
                onClick = { controller.setAudioDelay(0) },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}
