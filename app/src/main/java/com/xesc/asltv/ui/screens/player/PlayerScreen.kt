package com.xesc.asltv.ui.screens.player

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Timer
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.xesc.asltv.MainActivity
import com.xesc.asltv.acestream.AceStreamContent
import com.xesc.asltv.acestream.AceStreamEngineManager
import com.xesc.asltv.data.model.ChannelAudioProfile
import com.xesc.asltv.ui.components.PrimaryButton
import com.xesc.asltv.ui.components.SecondaryButton
import com.xesc.asltv.ui.themes.AccentGold
import com.xesc.asltv.ui.themes.DialogBg
import com.xesc.asltv.ui.themes.TextSecondary
import com.xesc.asltv.utils.ChannelKey
import com.xesc.asltv.utils.DelayLimits
import com.xesc.asltv.warp.WarpTunnelManager
import com.xesc.asltv.warp.WarpTunnelState
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Pantalla principal del reproductor de vídeo i àudio.
 * Gestiona la visualització del contingut, els controls de reproducció,
 * la llista de canals i la selecció de pistes d'àudio amb retard.
 *
 * @param url URL del contingut a reproduir.
 * @param initialName Nom inicial del canal (opcional, per quan no ve d'una llista).
 * @param initialLogo Logo inicial del canal (opcional).
 * @param onBack Callback per quan l'usuari vol tancar el reproductor.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    url: String,
    initialName: String? = null,
    initialLogo: String? = null,
    initialSource: String? = null,
    initialSignalNumber: Int? = null,
    onBack: () -> Unit
) {
    // --- ESTAT I VIEWMODEL ---
    val viewModel: PlayerViewModel = hiltViewModel()
    val player by viewModel.player.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val playbackError by viewModel.playbackError.collectAsState()
    val playlistChannels by viewModel.playlistChannels.collectAsState()
    val currentChannelIndex by viewModel.currentChannelIndex.collectAsState()
    val isAudioOnly by viewModel.isAudioOnly.collectAsState()
    val showDelaySelector by viewModel.showDelaySelector.collectAsState()
    val delayCountdown by viewModel.delayCountdown.collectAsState()
    val audioDelay by viewModel.audioDelay.collectAsState()
    val activeRadioName by viewModel.activeRadioName.collectAsState()
    val isAuxLoading by viewModel.isAuxLoading.collectAsState()
    val auxError by viewModel.auxError.collectAsState()
    val savedAudioPrompt by viewModel.savedAudioPrompt.collectAsState()
    val playbackStats by viewModel.playbackStats.collectAsState()
    val engineState by AceStreamEngineManager.state.collectAsState()
    val warpState by WarpTunnelManager.state.collectAsState()

    // Estat de la UI local
    var showAudioTracks by remember { mutableStateOf(false) }
    var showPlaylist by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionCount by remember { mutableIntStateOf(0) }

    // Gestió del focus per a TV
    val backButtonFocusRequester = remember { FocusRequester() }
    val playlistFocusRequester = remember { FocusRequester() }

    // --- LÒGICA DE DADES ---
    // Determina el canal actual de la llista si existeix
    val currentChannel = remember(currentChannelIndex, playlistChannels) {
        if (currentChannelIndex != -1 && currentChannelIndex < playlistChannels.size) {
            playlistChannels[currentChannelIndex]
        } else null
    }

    // Decodifica i obté el nom visible del canal
    val currentChannelName = remember(currentChannel, initialName, player) {
        currentChannel?.name ?: run {
            try {
                initialName?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            } catch (_: Exception) {
                initialName
            }
        } ?: player?.currentMediaItem?.localConfiguration?.uri?.lastPathSegment ?: "ASLTV"
    }

    // Afegeix el número de senyal quan el canal té diversos mirrors.
    val currentChannelTitle = remember(currentChannel, currentChannelName, initialSignalNumber) {
        val signal = initialSignalNumber?.takeIf { it > 0 }
        if (currentChannel == null && signal != null) {
            "$currentChannelName #$signal"
        } else {
            currentChannelName
        }
    }

    // Decodifica i obté el logotip del canal
    val currentChannelLogo = remember(currentChannel, initialLogo) {
        currentChannel?.logo ?: run {
            try {
                initialLogo?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            } catch (_: Exception) {
                initialLogo
            }
        }
    }

    // Nom real del canal (sense el fallback de la URL) per a la clau del perfil
    val profileChannelName = remember(currentChannel, initialName) {
        currentChannel?.name ?: run {
            try {
                initialName?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            } catch (_: Exception) {
                initialName
            }
        }
    }
    // Per als canals AceStream, la URL de reproducció és local i pot canviar
    // de port. La clau del perfil ha de fer servir l'enllaç original estable.
    val currentChannelUrl = currentChannel?.url ?: initialSource ?: url
    val channelKey = remember(profileChannelName, currentChannelUrl) {
        ChannelKey.from(profileChannelName, currentChannelUrl)
    }

    val isAceStreamContent = remember(currentChannelUrl, url) {
        AceStreamContent.isAceStream(currentChannelUrl) ||
                url.contains("/streams/ace/", ignoreCase = true) ||
                url.contains("/ace/getstream", ignoreCase = true)
    }
    val transportLabel = remember(
        isAceStreamContent,
        engineState.externalEngine,
        warpState.state,
        warpState.externalVpn
    ) {
        when {
            warpState.state == WarpTunnelState.ExternalVpn || warpState.externalVpn ->
                "VPN Extern"
            isAceStreamContent &&
                    engineState.externalEngine == null &&
                    warpState.state == WarpTunnelState.Running ->
                "WARP Activat"
            else -> null
        }
    }
    val audioLabel = remember(activeRadioName, audioDelay) {
        activeRadioName?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it ${audioDelay}s" }
    }
    val statsText = remember(playbackStats, transportLabel, audioLabel) {
        formatPlaybackStats(playbackStats, transportLabel, audioLabel)
    }

    LaunchedEffect(channelKey) {
        viewModel.onChannelContextChanged(
            channelKey = channelKey,
            channelName = profileChannelName ?: currentChannelName,
            channelUrl = currentChannelUrl
        )
    }

    // --- EFECTES I GESTIÓ D'EVENTS ---
    // Handler per al botó enrere físic (comandament TV)
    BackHandler(enabled = true) {
        when {
            showPlaylist -> {
                showPlaylist = false
                controlsVisible = true
            }
            showDelaySelector -> {
                showAudioTracks = false
                viewModel.setShowDelaySelector(false)
                controlsVisible = true
            }
            showAudioTracks -> {
                showAudioTracks = false
                controlsVisible = true
            }
            else -> onBack()
        }
    }

    // Inicialització del reproductor
    LaunchedEffect(url) {
        viewModel.preparePlayer(url)
    }

    // Auto-ocultació dels controls després de 5 segons d'inactivitat
    LaunchedEffect(controlsVisible, showAudioTracks, showPlaylist, showDelaySelector, interactionCount) {
        if (controlsVisible && !showAudioTracks && !showPlaylist && !showDelaySelector) {
            delay(5000)
            controlsVisible = false
        }
    }

    // Gestió del focus automàtic quan es mostren els controls
    LaunchedEffect(controlsVisible) {
        if (controlsVisible && !showAudioTracks && !showPlaylist) {
            delay(200)
            try {
                backButtonFocusRequester.requestFocus()
            } catch (_: Exception) {}
        }
    }

    // Focus automàtic a la llista de canals quan s'obre
    LaunchedEffect(showPlaylist) {
        if (showPlaylist) {
            delay(200)
            try {
                playlistFocusRequester.requestFocus()
            } catch (_: Exception) {}
        }
    }

    // Mostra la llista de canals automàticament si és una llista IPTV
    LaunchedEffect(playlistChannels) {
        if (playlistChannels.isNotEmpty() && !showPlaylist) {
            showPlaylist = true
            controlsVisible = false
        }
    }

    // Neteja del reproductor en tancar la pantalla
    DisposableEffect(Unit) {
        onDispose {
            viewModel.releasePlayer()
            MainActivity.isPlayerFullScreen = false
        }
    }

    // --- INTERFÍCIE D'USUARI ---
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onFocusChanged {
                if (it.isFocused && !showAudioTracks && !showPlaylist) {
                    controlsVisible = true
                    try { backButtonFocusRequester.requestFocus() } catch (_: Exception) {}
                }
            }
            .onKeyEvent {
                if (!controlsVisible && !showPlaylist) controlsVisible = true
                interactionCount++
                false
            }
            .focusable()
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Vista del reproductor Media3
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            this.keepScreenOn = true
                            useController = false
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    update = { view ->
                        view.player = player
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Pantalla alternativa per a reproducció només d'àudio (ràdios)
                if (isAudioOnly) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (currentChannelLogo != null) {
                                AsyncImage(
                                    model = currentChannelLogo,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(180.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color.White.copy(alpha = 0.05f))
                                        .padding(12.dp),
                                    contentScale = ContentScale.Fit
                                )
                                Spacer(modifier = Modifier.height(32.dp))
                            }

                            Text(
                                text = "Reproduint $currentChannelTitle",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 40.dp)
                            )
                        }
                    }
                }
                val isAdjustingDelay by viewModel.isAdjustingDelay.collectAsState()
                // Overlay d'estats: Càrrega, Retard i Errors
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (isLoading) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = AccentGold)
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                "Carregant canal...",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    // Indicador de compte enrere pel retard d'àudio
                    delayCountdown?.let { seconds ->
                        Surface(
                            color = Color.Black.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 40.dp, bottom = 40.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    tint = AccentGold,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (audioDelay < 0) {
                                        "Retard del vídeo: ${seconds}s"
                                    } else {
                                        "Ajustant retard: ${seconds}s"
                                    },
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    if (isAdjustingDelay) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 40.dp, bottom = 40.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    tint = AccentGold,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Reajustant retard...",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    if (isAuxLoading) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 40.dp, bottom = 40.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = AccentGold,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    "Connectant amb el directe...",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    auxError?.let { error ->
                        Surface(
                            color = Color.Black.copy(alpha = 0.8f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color.Red.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(24.dp)
                        ) {
                            Text(
                                text = error,
                                color = Color.Red,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }

                    // Missatge d'error de reproducció
                    playbackError?.let { error ->
                        var showError by remember(error) { mutableStateOf(false) }
                        LaunchedEffect(error) {
                            delay(5000)
                            showError = true
                        }

                        if (showError) {
                            Surface(
                                color = Color.Black.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text(
                                    text = error,
                                    color = Color.Red,
                                    modifier = Modifier.padding(16.dp),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Capa interactiva per mostrar/ocultar controls
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            controlsVisible = !controlsVisible
                            interactionCount++
                        }
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = (controlsVisible || showAudioTracks) && !showPlaylist,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            // Barra superior: Enrere + Info Canal + Botons Acció
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 40.dp, vertical = 30.dp)
                                    .align(Alignment.TopCenter),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // 1. Botó Enrere
                                PlayerIconButton(
                                    onClick = onBack,
                                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Torna a la pantalla anterior",
                                    modifier = Modifier.focusRequester(backButtonFocusRequester)
                                )

                                Spacer(modifier = Modifier.width(24.dp))

                                // 2. Logotip i Nom del Canal (Centre)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (currentChannelLogo != null) {
                                        AsyncImage(
                                            model = currentChannelLogo,
                                            contentDescription = null,
                                            modifier = Modifier
                                                .size(45.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color.White.copy(alpha = 0.15f))
                                                .padding(4.dp),
                                            contentScale = ContentScale.Fit
                                        )
                                        Spacer(modifier = Modifier.width(16.dp))
                                    }

                                    Text(
                                        text = currentChannelTitle,
                                        color = Color.White,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(
                                            shadow = Shadow(
                                                color = Color.Black,
                                                offset = Offset(2f, 2f),
                                                blurRadius = 4f
                                            )
                                        ),
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .background(
                                                Color.Black.copy(alpha = 0.4f),
                                                RoundedCornerShape(8.dp)
                                            )
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }

                                // 3. Botons d'acció (Dreta)
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (playlistChannels.isNotEmpty()) {
                                        PlayerIconButton(
                                            onClick = {
                                                showPlaylist = true
                                                controlsVisible = false
                                                interactionCount++
                                            },
                                            icon = Icons.AutoMirrored.Filled.List,
                                            contentDescription = "Mostra la llista de canals"
                                        )
                                    }

                                    PlayerIconButton(
                                        onClick = {
                                            MainActivity.isPlayerFullScreen = !MainActivity.isPlayerFullScreen
                                            controlsVisible = true
                                            interactionCount++
                                        },
                                        icon = if (MainActivity.isPlayerFullScreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                        contentDescription = if (MainActivity.isPlayerFullScreen) "Surt de pantalla completa" else "Pantalla completa"
                                    )

                                    PlayerIconButton(
                                        onClick = {
                                            showAudioTracks = !showAudioTracks
                                            interactionCount++
                                        },
                                        icon = Icons.Default.AudioFile,
                                        contentDescription = "Configuració d'àudio i retard"
                                    )
                                }
                            }

                            // Dades discretes de reproducció a la cantonada inferior dreta.
                            // S'amaguen quan hi ha el selector de retard/àudio o altres avisos.
                            val currentStatsText = statsText
                            if (currentStatsText != null &&
                                !isAudioOnly &&
                                !showAudioTracks &&
                                !showDelaySelector &&
                                delayCountdown == null &&
                                !isAdjustingDelay &&
                                !isAuxLoading &&
                                auxError == null
                            ) {
                                Text(
                                    text = currentStatsText,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    textAlign = TextAlign.End,
                                    style = TextStyle(
                                        shadow = Shadow(
                                            color = Color.Black,
                                            offset = Offset(1.5f, 1.5f),
                                            blurRadius = 4f
                                        )
                                    ),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(end = 32.dp, bottom = 19.dp)
                                )
                            }

                            // Selector d'àudio i retard (Part inferior)
                            if (showAudioTracks || showDelaySelector) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.BottomCenter)
                                        .background(Color.Black.copy(alpha = 0.85f))
                                        .padding(vertical = 32.dp)
                                ) {
                                    if (showDelaySelector) {
                                        AudioDelaySelector(
                                            viewModel = viewModel,
                                            onClose = {
                                                viewModel.setShowDelaySelector(false)
                                                showAudioTracks = false
                                                controlsVisible = true
                                            }
                                        )
                                    } else {
                                        AudioTrackSelector(
                                            viewModel = viewModel,
                                            onSelect = {
                                                if (!viewModel.showDelaySelector.value) {
                                                    showAudioTracks = false
                                                    controlsVisible = true
                                                }
                                                interactionCount++
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Panel Lateral: Llista de Canals (IPTV)
            if (showPlaylist && playlistChannels.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .width(300.dp)
                        .fillMaxHeight()
                        .background(Color.Black.copy(alpha = 0.9f))
                        .padding(16.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "LLISTA DE CANALS",
                                color = AccentGold,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { showPlaylist = false; controlsVisible = true }) {
                                Icon(Icons.Default.Close, "Tanca la llista", tint = Color.White)
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .onKeyEvent { keyEvent ->
                                    if (keyEvent.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                                        showPlaylist = false
                                        controlsVisible = true
                                        true
                                    } else {
                                        false
                                    }
                                },
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(playlistChannels) { index, channel ->
                                val isSelected = index == currentChannelIndex
                                val interactionSource = remember { MutableInteractionSource() }
                                val isFocused by interactionSource.collectIsFocusedAsState()

                                Surface(
                                    onClick = {
                                        viewModel.selectPlaylistChannel(index)
                                        // Mantenim la llista oberta per a canvis ràpids
                                    },
                                    interactionSource = interactionSource,
                                    shape = RoundedCornerShape(8.dp),
                                    color = when {
                                        isFocused -> Color.White
                                        isSelected -> AccentGold.copy(alpha = 0.2f)
                                        else -> Color.Transparent
                                    },
                                    border = if (isSelected) BorderStroke(1.dp, AccentGold) else null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (index == 0) Modifier.focusRequester(playlistFocusRequester) else Modifier)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (channel.logo != null) {
                                            AsyncImage(
                                                model = channel.logo,
                                                contentDescription = null,
                                                modifier = Modifier.size(30.dp),
                                                contentScale = ContentScale.Fit
                                            )
                                            Spacer(Modifier.width(12.dp))
                                        }
                                        Text(
                                            text = channel.name,
                                            color = if (isFocused) Color.Black else Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    savedAudioPrompt?.let { profile ->
        SavedAudioProfileDialog(
            channelName = currentChannelName,
            profile = profile,
            onUseChannelAudio = viewModel::dismissSavedAudioPrompt,
            onUseSavedRadio = { viewModel.applySavedAudioProfile(profile) }
        )
    }
}

/**
 * Diàleg que apareix en tornar a un canal que té una ràdio guardada.
 */
@Composable
private fun SavedAudioProfileDialog(
    channelName: String,
    profile: ChannelAudioProfile,
    onUseChannelAudio: () -> Unit,
    onUseSavedRadio: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(300)
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {
        }
    }

    Dialog(
        onDismissRequest = onUseChannelAudio,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .wrapContentHeight(),
            shape = RoundedCornerShape(20.dp),
            color = DialogBg,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Column {
                    Text(
                        text = "ÀUDIO GUARDAT",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentGold,
                        letterSpacing = 2.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = channelName,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = "Quin àudio vols escoltar?",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    lineHeight = 19.sp
                )

                Surface(
                    color = Color.White.copy(alpha = 0.06f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "${profile.sourceName} · ${profile.delaySeconds} s",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }

                // Sempre un al costat de l'altre: no fem servir els botons
                // de l'AlertDialog, que poden passar a una segona línia.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SecondaryButton(
                        text = "Àudio del canal",
                        onClick = onUseChannelAudio,
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton(
                        text = profile.sourceName,
                        onClick = onUseSavedRadio,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                    )
                }
            }
        }
    }
}

/**
 * Botó d'icona personalitzat per al reproductor, optimitzat per a TV amb estats de focus.
 */
@Composable
fun PlayerIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (isFocused) 1.2f else 1f, label = "iconScale")

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = CircleShape,
        color = if (isFocused) Color.White else Color.Black.copy(0.4f),
        border = if (isFocused) BorderStroke(2.dp, AccentGold) else null,
        modifier = modifier
            .size(48.dp)
            .graphicsLayer(scaleX = scale, scaleY = scale)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (isFocused) Color.Black else Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/**
 * Una sola línia amb les dades disponibles. Les que falten s'ometen.
 *
 * Qualitat: resolució + bitrate nominal.
 * Àudio: nom de la ràdio o YouTube + retard, només si hi ha àudio auxiliar actiu.
 * Descàrrega: peers + bitrate real mesurat pel motor.
 * Exemple: `WARP Activat · 720x1080 4 Mbps · Rac1 -8s · 5 peers 4.7 Mbps`.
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

/**
 * Selector de retard de sincronització.
 *
 * Els valors negatius (-1 a -40) endarrereixen el vídeo. Els positius
 * (1 a 180) endarrereixen l'àudio auxiliar. El 0 no aplica cap retard.
 */
@Composable
fun AudioDelaySelector(
    viewModel: PlayerViewModel,
    onClose: () -> Unit
) {
    val currentDelay by viewModel.audioDelay.collectAsState()
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }

    val minDelay = DelayLimits.MIN_VIDEO_DELAY_SECONDS
    val maxDelay = DelayLimits.MAX_AUDIO_DELAY_SECONDS
    val delayCount = maxDelay - minDelay + 1
    val currentIndex = (currentDelay - minDelay).coerceIn(0, delayCount - 1)

    // Auto-scroll i focus a l'element seleccionat actualment. Deixem uns
    // quants valors negatius visibles a l'esquerra perquè, amb el 0 enfocat,
    // la fletxa esquerra porti directament a -1.
    LaunchedEffect(currentDelay) {
        delay(300)
        try {
            val scrollIndex = (currentIndex - 3).coerceAtLeast(0)
            listState.scrollToItem(scrollIndex)
            delay(150)
            focusRequester.requestFocus()
        } catch (_: Exception) {
        }
    }

    val tracks by viewModel.audioTracks.collectAsState()
    val currentAuxName = tracks
        .find { it.isSelected && (it.groupIndex == -2 || it.groupIndex == -3) }
        ?.label
        ?.removeSuffix(" (Extern)")
        ?.removeSuffix(" (YouTube)")
    val showDelaySelector by viewModel.showDelaySelector.collectAsState()
    val isAuxLoading by viewModel.isAuxLoading.collectAsState()
    val selectorTitle = if (showDelaySelector) {
        "RETARD D'ÀUDIO I VÍDEO ${if (currentAuxName != null) "($currentAuxName)" else ""}"
    } else {
        "SELECCIONAR PISTA D'ÀUDIO"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = selectorTitle,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = AccentGold,
            letterSpacing = 2.sp
        )

        if (isAuxLoading) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    color = AccentGold,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    "Connectant amb el directe...",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp
                )
            }
        }

        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(80.dp)
        ) {
            items(delayCount) { index ->
                val seconds = minDelay + index
                val isSelected = seconds == currentDelay
                val interactionSource = remember { MutableInteractionSource() }
                val isFocused by interactionSource.collectIsFocusedAsState()
                val scale by animateFloatAsState(if (isFocused) 1.1f else 1f, label = "delayScale")

                Surface(
                    onClick = {
                        viewModel.setAudioDelay(seconds)
                        onClose()
                    },
                    interactionSource = interactionSource,
                    shape = RoundedCornerShape(12.dp),
                    color = when {
                        isFocused -> Color.White
                        isSelected -> AccentGold
                        else -> Color.White.copy(alpha = 0.1f)
                    },
                    border = if (isFocused) BorderStroke(3.dp, AccentGold) else null,
                    modifier = Modifier
                        .size(height = 56.dp, width = 70.dp)
                        .graphicsLayer(scaleX = scale, scaleY = scale)
                        .then(if (seconds == currentDelay) Modifier.focusRequester(focusRequester) else Modifier)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "${seconds}s",
                            color = if (isFocused || isSelected) Color.Black else Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Text(
            text = "Negatiu: endarrereix el vídeo. Positiu: endarrereix l'àudio. 0: sense retard.",
            color = Color.White.copy(alpha = 0.6f),
            fontSize = 12.sp
        )
    }
}

/**
 * Selector de pistes d'àudio. Inclou pistes originals i ràdios externes.
 */
@Composable
fun AudioTrackSelector(
    viewModel: PlayerViewModel,
    onSelect: () -> Unit
) {
    val tracks by viewModel.audioTracks.collectAsState()
    val showDelaySelector by viewModel.showDelaySelector.collectAsState()
    val isCheckingYouTube by viewModel.isCheckingYouTube.collectAsState()
    val currentAuxName = tracks
        .find { it.isSelected && (it.groupIndex == -2 || it.groupIndex == -3) }
        ?.label
        ?.removeSuffix(" (Extern)")
        ?.removeSuffix(" (YouTube)")
    val selectorTitle = if (showDelaySelector) {
        "RETARD DE L'ÀUDIO ${if (currentAuxName != null) "($currentAuxName)" else ""}"
    } else {
        "SELECCIONAR PISTA D'ÀUDIO"
    }
    val firstItemFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        viewModel.clearAuxError()
        viewModel.refreshYouTubeRadios()
        if (tracks.isNotEmpty()) {
            delay(200)
            try {
                firstItemFocusRequester.requestFocus()
            } catch (_: Exception) {}
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.cancelYouTubeCheck()
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = selectorTitle,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = AccentGold,
            letterSpacing = 2.sp
        )

        if (isCheckingYouTube) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    color = AccentGold,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    "Comprovant directes de YouTube...",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(horizontal = 32.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(
                items = tracks,
                key = { _, track -> "${track.groupIndex}-${track.sourceId ?: track.trackIndex}" }
            ) { index, track ->
                val isSelected = track.isSelected
                val interactionSource = remember { MutableInteractionSource() }
                val isFocused by interactionSource.collectIsFocusedAsState()
                val scale by animateFloatAsState(if (isFocused) 1.1f else 1f, label = "trackScale")

                Surface(
                    onClick = {
                        viewModel.selectAudioTrack(track)
                        onSelect()
                    },
                    interactionSource = interactionSource,
                    shape = RoundedCornerShape(12.dp),
                    color = when {
                        isFocused -> Color.White
                        isSelected -> AccentGold
                        else -> Color.White.copy(alpha = 0.1f)
                    },
                    border = if (isFocused) BorderStroke(3.dp, AccentGold) else null,
                    modifier = Modifier
                        .height(56.dp)
                        .graphicsLayer(scaleX = scale, scaleY = scale)
                        .then(if (index == 0) Modifier.focusRequester(firstItemFocusRequester) else Modifier)
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = track.label,
                            color = if (isFocused || isSelected) Color.Black else Color.White,
                            fontSize = 15.sp,
                            fontWeight = if (isFocused || isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
