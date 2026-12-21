package com.xesc.asltv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xesc.asltv.desktop.AppContainer
import com.xesc.asltv.desktop.data.EpgChannelInfo
import com.xesc.asltv.desktop.data.EpgProgram
import com.xesc.asltv.desktop.data.Group
import com.xesc.asltv.desktop.data.MirrorGroup
import com.xesc.asltv.desktop.player.PlayTarget
import com.xesc.asltv.desktop.util.FlagHelper

@Composable
fun ChannelsScreen(container: AppContainer, onPlay: (PlayTarget) -> Unit, onOpenSettings: () -> Unit) {
    val vm = container.channelsViewModel
    val state by vm.uiState.collectAsState()
    var mirrorDialogFor by remember { mutableStateOf<MirrorGroup?>(null) }

    Box(Modifier.fillMaxSize().background(BackgroundDark)) {
        when {
            state.list == null -> EmptyListsState(onOpenSettings)
            state.selectedGroup == null -> HomeView(container)
            else -> CategoryView(
                container = container,
                onChannelClick = { channel ->
                    vm.focusChannel(channel)
                    if (channel.hasMirrors) mirrorDialogFor = channel
                    else channel.stations.firstOrNull()?.let { onPlay(vm.playTarget(channel, it)) }
                }
            )
        }
    }

    mirrorDialogFor?.let { channel ->
        val displayName = FlagHelper.nameWithoutFlag(channel.name)
        AsltvDialog(title = "Escollir font: $displayName", onDismiss = { mirrorDialogFor = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MutedText("Aquest canal té ${channel.stations.size} fonts alternatives. Tria'n una per reproduir.")
                channel.stations.forEachIndexed { index, station ->
                    CardBox(
                        Modifier.fillMaxWidth().clickable {
                            mirrorDialogFor = null
                            vm.focusChannel(channel)
                            onPlay(vm.playTarget(channel, station, signalNumber = index + 1))
                        }
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RemoteLogo(station.image ?: channel.image, displayName, size = 38.dp, corner = 8.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Font ${index + 1}", color = AccentGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(displayName, color = TextPrimary, fontSize = 14.sp)
                                MutedText(station.url.trim(), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyListsState(onOpenSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("ASLTV", color = AccentGold, fontSize = 34.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(10.dp))
        Text("Reproductor de llistes personalitzables", color = TextPrimary, fontSize = 16.sp)
        Spacer(Modifier.height(6.dp))
        MutedText("No hi ha cap llista activa. Ves a Paràmetres i afegeix una llista JSON per començar.")
        Spacer(Modifier.height(20.dp))
        GoldButton("Anar a Paràmetres", onClick = onOpenSettings)
    }
}

/** Pantalla d'inici: mateix disseny que HomeView d'Android (banner + categories grans en 2 columnes). */
@Composable
private fun HomeView(container: AppContainer) {
    val vm = container.channelsViewModel
    val state by vm.uiState.collectAsState()
    val list = state.list ?: return
    val bannerImage = list.bannerImage

    Column(Modifier.fillMaxSize().background(BackgroundDark)) {
        if (!bannerImage.isNullOrBlank()) {
            Box(Modifier.fillMaxWidth().height(140.dp)) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(listOf(Color(0xFF1C1A14), Color(0xFF2A2416)))
                    )
                )
                RemoteImage(bannerImage, Modifier.fillMaxSize(), ContentScale.Crop)
                Box(
                    Modifier.fillMaxWidth().height(60.dp).align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, BackgroundDark)))
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(
                start = 24.dp, end = 24.dp,
                top = if (bannerImage.isNullOrBlank()) 20.dp else 8.dp,
                bottom = 8.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "CATEGORIES",
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                color = NavIconInactive,
                letterSpacing = 2.5.sp,
                modifier = Modifier.weight(1f)
            )
            state.epgLoadingStatus?.let { MutedText(it) }
        }
        if (state.groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No hi ha canals en aquesta categoria", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    MutedText("Canvia el tipus de llista a Completa des de Paràmetres si el mode Bàsic no en mostra cap.")
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(state.groups, key = { it.first.name }) { (group, channels) ->
                    CategoryBanner(group = group, channelCount = channels.size) { vm.selectGroup(group.name) }
                }
            }
        }
    }
}

/** Targeta gran de categoria, igual que CategoryBanner d'Android. */
@Composable
private fun CategoryBanner(group: Group, channelCount: Int, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(135.dp)
            .clip(shape)
            .then(if (hovered) Modifier.border(2.dp, AccentGold, shape) else Modifier)
            .hoverable(interaction)
            .clickable(onClick = onClick)
    ) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(listOf(Color(0xFF1C1A14), Color(0xFF2A2416)))
            )
        )
        RemoteImage(group.image, Modifier.fillMaxSize(), ContentScale.Crop)
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.88f),
                    0.5f to Color.Black.copy(alpha = 0.55f),
                    0.85f to Color.Black.copy(alpha = 0.10f),
                    1f to Color.Transparent
                )
            )
        )
        Column(
            modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 26.dp)
        ) {
            Text(
                text = group.name.uppercase(),
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (hovered) AccentGold else Color.White,
                letterSpacing = 0.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = "$channelCount canals",
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.6f)
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = if (hovered) 1f else 0.3f),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 22.dp).size(32.dp)
        )
    }
}

/** Vista de categoria: menú ràpid de categories + graella de canals 4:3 + barra EPG. */
@Composable
private fun CategoryView(container: AppContainer, onChannelClick: (MirrorGroup) -> Unit) {
    val vm = container.channelsViewModel
    val state by vm.uiState.collectAsState()
    val groupName = state.selectedGroup ?: return

    Column(Modifier.fillMaxSize().background(BackgroundDark)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SurfaceCard)
                    .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                    .clickable { vm.clearGroup() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Torna", tint = TextPrimary, modifier = Modifier.size(18.dp))
            }
            Text(
                text = groupName.uppercase(),
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f)
            )
            state.epgLoadingStatus?.let { MutedText(it) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))

        Row(Modifier.weight(1f).fillMaxWidth()) {
            QuickGroupSidebar(container)

            if (state.channels.isEmpty()) {
                Box(Modifier.weight(0.65f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text("No hi ha canals en aquesta categoria", color = NavIconInactive, fontSize = 14.sp)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(0.65f).fillMaxHeight()
                ) {
                    items(state.channels, key = { it.name }) { channel ->
                        ChannelCard(
                            mirrorGroup = channel,
                            epgInfo = state.epgData[channel.name],
                            onClick = { onChannelClick(channel) },
                            onHover = { vm.focusChannel(channel) }
                        )
                    }
                }
            }

            Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
            Box(
                Modifier.weight(0.35f).fillMaxHeight().background(SurfaceCard.copy(alpha = 0.3f))
            ) {
                EpgSidebar(focusedChannel = state.focusedChannel, epgInfo = state.focusedChannel?.let { state.epgData[it.name] })
            }
        }
    }
}

/** Menú ràpid de categories dins de la vista de canals (només quan ja has entrat en una categoria). */
@Composable
private fun QuickGroupSidebar(container: AppContainer) {
    val vm = container.channelsViewModel
    val state by vm.uiState.collectAsState()
    Column(
        Modifier.width(205.dp).fillMaxHeight().background(SidebarBg).padding(top = 12.dp)
    ) {
        Text(
            "CATEGORIES",
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            color = NavIconInactive,
            letterSpacing = 2.sp,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
        )
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            items(state.groups, key = { it.first.name }) { (group, channels) ->
                val selected = state.selectedGroup == group.name
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) SurfaceElevated else Color.Transparent)
                        .border(1.dp, if (selected) AccentGold.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(9.dp))
                        .clickable { vm.selectGroup(group.name) }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RemoteLogo(group.image, group.name, size = 26.dp, corner = 6.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            group.name, color = if (selected) AccentGold else TextPrimary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text("${channels.size} canals", color = TextSecondary, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

/** Targeta de canal 4:3 amb imatge, degradat, nom, EPG i comptador de fonts (com Android). */
@Composable
private fun ChannelCard(
    mirrorGroup: MirrorGroup,
    epgInfo: EpgChannelInfo?,
    onClick: () -> Unit,
    onHover: () -> Unit
) {
    val flag = FlagHelper.extractFlag(mirrorGroup.name)
    val displayName = FlagHelper.nameWithoutFlag(mirrorGroup.name)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) onHover() }
    val shape = RoundedCornerShape(16.dp)

    CardBox(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .clip(shape)
            .hoverable(interaction)
            .clickable(onClick = onClick),
        borderColor = if (hovered) AccentGold else CardBorder,
        borderWidth = if (hovered) 2.dp else 1.dp,
        background = Color(0xFF111111),
        shape = shape
    ) {
        Box(Modifier.fillMaxSize()) {
            // Àrea d'imatge (72% superior) amb logotip centrat i text de reserva a sota
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.72f).padding(horizontal = 18.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    displayName.take(3).uppercase(),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = NavIconInactive
                )
                RemoteImage(mirrorGroup.image, Modifier.fillMaxSize(), ContentScale.Fit)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF0C0C0C), Color(0xFF080808)))
                    )
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                Text(
                    text = displayName,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                epgInfo?.current?.let { current ->
                    Text(
                        text = current.title,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentGold.copy(alpha = 0.80f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (mirrorGroup.hasMirrors) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(5.dp))
                        .background(AccentGold).padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Text(
                        mirrorGroup.stations.size.toString(),
                        fontSize = 9.sp,
                        color = Color.Black,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
            if (flag != null) {
                Text(
                    text = flag,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(7.dp)
                )
            }
        }
    }
}

/** Barra lateral de programació (estil ChannelEpgSidebar d'Android). */
@Composable
private fun EpgSidebar(focusedChannel: MirrorGroup?, epgInfo: EpgChannelInfo?) {
    val listState = rememberLazyListState()
    LaunchedEffect(focusedChannel?.name) {
        runCatching { listState.scrollToItem(0) }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        if (focusedChannel == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Selecciona un canal per veure'n la programació.",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(20.dp)
                )
            }
            return@Column
        }
        Text(
            text = "PROGRAMACIÓ ${FlagHelper.nameWithoutFlag(focusedChannel.name)}",
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            color = AccentGold,
            letterSpacing = 1.5.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(12.dp))
        if (epgInfo == null || (epgInfo.current == null && epgInfo.upcoming.isEmpty())) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No hi ha informació de programació disponible.",
                    color = TextSecondary.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                epgInfo.current?.let { program ->
                    item(key = "current-${program.startTime}") { EpgSidebarItem(program, isCurrent = true) }
                }
                items(epgInfo.upcoming.take(20), key = { "up-${it.startTime}-${it.channelId}" }) { program ->
                    EpgSidebarItem(program, isCurrent = false)
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

@Composable
private fun EpgSidebarItem(program: EpgProgram, isCurrent: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (isCurrent) Modifier
                    .background(AccentGold.copy(alpha = 0.10f))
                    .border(1.dp, AccentGold.copy(alpha = 0.20f), RoundedCornerShape(8.dp))
                    .padding(10.dp)
                else Modifier.padding(horizontal = 4.dp)
            )
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isCurrent) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(AccentGold))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = "${formatClock(program.startTime)} - ${formatClock(program.endTime)}",
                fontSize = 11.sp,
                color = if (isCurrent) AccentGold else TextSecondary,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = program.title,
            fontSize = 14.sp,
            color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.85f),
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (isCurrent && program.description.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = program.description,
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.6f),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 15.sp
            )
        }
    }
}
