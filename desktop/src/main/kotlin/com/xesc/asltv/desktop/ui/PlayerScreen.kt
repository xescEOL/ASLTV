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
import androidx.compose.runtime.LaunchedEffect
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
import com.xesc.asltv.desktop.data.EpgChannelInfo
import com.xesc.asltv.desktop.player.AudioOption
import com.xesc.asltv.desktop.player.PlayerUiState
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
            PlayerTopBar(container, state, onBack, isFullscreen, onToggleFullscreen)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black)) {
                    if (injected != null) {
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

                    if (state.isLoading) {
                        Box(
                            Modifier.align(Alignment.Center).clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.72f)).padding(22.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(22.dp), color = AccentGold, strokeWidth = 2.dp)
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    if (state.engineLabel != null) "Connectant amb el directe..." else "Carregant canal...",
                                    color = TextPrimary, fontSize = 14.sp
                                )
                            }
                        }
                    }

                    state.playbackError?.let { error ->
                        Box(
                            Modifier.align(Alignment.Center).padding(24.dp).width(520.dp)
                                .clip(RoundedCornerShape(14.dp)).background(DialogBg.copy(alpha = 0.95f))
                                .border(1.dp, ErrorRed.copy(alpha = 0.6f), RoundedCornerShape(14.dp)).padding(20.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                Text("No s'ha pogut reproduir el contingut", color = ErrorRed, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Spacer(Modifier.height(8.dp))
                                Text(error, color = TextPrimary, fontSize = 13.sp, lineHeight = 18.sp)
                                Spacer(Modifier.height(14.dp))
                                GoldButton("Tornar a la llista", onClick = onBack)
                            }
                        }
                    }

                    (state.delayCountdown ?: if (state.isAdjustingDelay) -1 else null)?.let { countdown ->
                        Box(
                            Modifier.align(Alignment.TopCenter).padding(top = 14.dp).clip(RoundedCornerShape(10.dp))
                                .background(Color.Black.copy(alpha = 0.75f)).border(1.dp, AccentGold.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                if (countdown > 0) "Ajustant retard: ${countdown}s" else "Reajustant retard...",
                                color = AccentGold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (!isFullscreen) {
                    PlayerSidePanel(state)
                }
            }
        }
    }

    if (state.showAudioSelector) {
        AudioSelectorDialog(controller, state)
    }
    if (state.showDelaySelector) {
        DelayDialog(controller, state)
    }
    state.savedAudioPrompt?.let { profile ->
        AsltvDialog(title = "Àudio recordat per a aquest canal", onDismiss = { controller.dismissSavedAudioPrompt() }) {
            Text("${profile.channelName}: ${profile.sourceName}", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            MutedText(
                "${if (profile.sourceType.name == "YOUTUBE") "Directe de YouTube" else "Ràdio externa"} · retard recordat de ${profile.delaySeconds} s. " +
                        "Vols aplicar-lo ara?"
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                SecondaryButton("Descartar", onClick = { controller.dismissSavedAudioPrompt() })
                Spacer(Modifier.width(10.dp))
                GoldButton("Aplicar", onClick = { controller.applySavedAudioProfile(profile) })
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
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit
) {
    val controller = container.playerController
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
            val subtitle = buildString {
                state.engineLabel?.let { append(it) }
                if (state.activeRadioName != null) {
                    if (isNotEmpty()) append(" · ")
                    append("Ràdio: ${state.activeRadioName}")
                    append(" · retard ${state.audioDelay}s")
                }
            }
            if (subtitle.isNotBlank()) MutedText(subtitle, maxLines = 1, fontSize = 11.sp)
        }
        SecondaryButton(
            if (state.isPlaying) "⏸ Pausa" else "▶ Reproduir",
            onClick = { controller.video.togglePause() },
            enabled = state.isPlaying || state.isLoading.not()
        )
        Spacer(Modifier.width(8.dp))
        SecondaryButton("Àudio", onClick = { controller.toggleAudioSelector(true) }, accent = AccentGold)
        Spacer(Modifier.width(8.dp))
        SecondaryButton(
            if (state.isAuxActive) "Retard ${state.audioDelay}s" else "Retard",
            onClick = { controller.setShowDelaySelector(true) },
            accent = if (state.isAuxActive || state.appliedDelaySeconds != 0) AccentGold else TextPrimary
        )
        Spacer(Modifier.width(8.dp))
        SecondaryButton(
            if (isFullscreen) "Sortir de pantalla completa" else "Pantalla completa",
            onClick = onToggleFullscreen
        )
    }
}

@Composable
private fun PlayerSidePanel(state: PlayerUiState) {
    Column(
        Modifier.width(360.dp).fillMaxHeight().background(EpgBarBg)
            .border(1.dp, DividerColor, RoundedCornerShape(0.dp))
            .verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        state.auxError?.let { error ->
            CardBox(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                borderColor = ErrorRed.copy(alpha = 0.6f),
                background = ErrorRed.copy(alpha = 0.08f)
            ) {
                Text(error, color = ErrorRed, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
            }
        }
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
            }
        }
        Spacer(Modifier.height(16.dp))
        SectionTitle("Programació")
        Spacer(Modifier.height(8.dp))
        val info = state.epgInfo
        if (info?.current == null) {
            MutedText("No hi ha informació de programació disponible.")
        } else {
            val current = info.current
            val now = System.currentTimeMillis()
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
                Spacer(Modifier.height(12.dp))
                SectionTitle("A continuació")
                Spacer(Modifier.height(6.dp))
                info.upcoming.take(8).forEach { program ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        MutedText("${formatClock(program.startTime)} – ${formatClock(program.endTime)}")
                        Text(program.title, color = TextPrimary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioSelectorDialog(controller: com.xesc.asltv.desktop.player.PlayerController, state: PlayerUiState) {
    AsltvDialog(title = "Seleccionar pista d'àudio", onDismiss = { controller.toggleAudioSelector(false) }, maxWidth = 540.dp) {
        if (state.isAuxLoading) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), color = AccentGold, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Connectant àudio...", color = TextSecondary, fontSize = 12.sp)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            state.audioOptions.forEach { option ->
                val selected = when (option) {
                    is AudioOption.StopAux -> !state.isAuxActive
                    is AudioOption.VideoTrack -> !state.isAuxActive && state.selectedTrackId == option.trackId
                    is AudioOption.ExternalRadio -> state.isAuxActive && state.activeRadioName == option.station.name
                    is AudioOption.YouTubeLive -> state.isAuxActive && state.activeRadioName == option.radio.name
                }
                val subtitle = when (option) {
                    is AudioOption.StopAux -> "So original del vídeo"
                    is AudioOption.VideoTrack -> "Pista d'àudio del vídeo"
                    is AudioOption.ExternalRadio -> "Ràdio externa" + if (option.station.image != null) "" else ""
                    is AudioOption.YouTubeLive -> "Directe de YouTube" + option.radio.streamTitle.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                }
                CardBox(
                    Modifier.fillMaxWidth().clickable {
                        controller.selectAudioOption(option)
                        if (option is AudioOption.StopAux || option is AudioOption.VideoTrack) {
                            controller.toggleAudioSelector(false)
                        }
                    },
                    borderColor = if (selected) AccentGold else CardBorder,
                    background = if (selected) AccentGold.copy(alpha = 0.08f) else SurfaceCard
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (option is AudioOption.ExternalRadio && option.station.image != null) {
                            RemoteLogo(option.station.image, option.station.name, size = 32.dp, corner = 7.dp)
                            Spacer(Modifier.width(10.dp))
                        } else if (option is AudioOption.YouTubeLive && option.radio.image != null) {
                            RemoteLogo(option.radio.image, option.radio.name, size = 32.dp, corner = 7.dp)
                            Spacer(Modifier.width(10.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(option.label, color = if (selected) AccentGold else TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            MutedText(subtitle, maxLines = 1, fontSize = 11.sp)
                        }
                        if (selected) Text("●", color = AccentGold, fontSize = 12.sp)
                    }
                }
            }
        }
        if (state.isCheckingYouTube) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), color = AccentGold, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Comprovant directes de YouTube...", color = TextSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        MutedText(
            "Els directes de YouTube es comproven en obrir aquest selector i només s'afegeixen els canals que estan en directe.",
            fontSize = 11.sp
        )
    }
}

@Composable
private fun DelayDialog(controller: com.xesc.asltv.desktop.player.PlayerController, state: PlayerUiState) {
    var sliderValue by remember(state.audioDelay) { mutableStateOf(state.audioDelay.toFloat()) }
    AsltvDialog(
        title = if (state.isAuxActive) "Retard d'àudio i vídeo" else "Retard de l'àudio",
        onDismiss = { controller.setShowDelaySelector(false) },
        maxWidth = 520.dp
    ) {
        MutedText(
            "Els valors negatius endarrereixen el vídeo (pausa) i els positius endarrereixen l'àudio auxiliar. " +
                    "Per recuperar retard s'accelera el reproductor a 2x. Rang: -40 s a 180 s.",
            fontSize = 12.sp
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${sliderValue.roundToInt()} s",
                color = AccentGold, fontSize = 26.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(14.dp))
            Column {
                MutedText("Retard seleccionat: ${state.audioDelay} s")
                MutedText("Retard aplicat: ${state.appliedDelaySeconds} s")
                when {
                    state.delayCountdown != null -> MutedText("Ajustant retard: ${state.delayCountdown}s", color = WarningAmber)
                    state.isAdjustingDelay -> MutedText("Reajustant retard...", color = WarningAmber)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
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
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(-10, -5, -1, 1, 5, 10).forEach { delta ->
                SecondaryButton(
                    text = if (delta > 0) "+$delta" else "$delta",
                    onClick = { controller.setAudioDelay((state.audioDelay + delta).coerceIn(-40, 180)) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            GoldButton("Treure retard (0)", onClick = { controller.setAudioDelay(0) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
        }
        Spacer(Modifier.height(12.dp))
        MutedText(
            if (state.isAuxActive) "El retard es guarda automàticament per a aquest canal i per a la font de YouTube."
            else "Sense àudio auxiliar només es poden aplicar valors negatius (retard del vídeo).",
            fontSize = 11.sp
        )
    }
}
