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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xesc.asltv.desktop.AppContainer
import com.xesc.asltv.desktop.data.MirrorGroup
import com.xesc.asltv.desktop.data.Station
import com.xesc.asltv.desktop.player.PlayTarget
import java.net.URI

@Composable
fun ChannelsScreen(container: AppContainer, onPlay: (PlayTarget) -> Unit, onOpenSettings: () -> Unit) {
    val vm = container.channelsViewModel
    val state by vm.uiState.collectAsState()
    var mirrorDialogFor by remember { mutableStateOf<MirrorGroup?>(null) }

    Row(Modifier.fillMaxSize().background(BackgroundDark)) {
        // Panell esquerre de grups
        Column(
            Modifier.width(270.dp).fillMaxHeight().background(SidebarBg)
                .border(width = 1.dp, color = DividerColor, shape = RoundedCornerShape(0.dp))
        ) {
            Column(Modifier.padding(16.dp)) {
                SectionTitle("Grups")
                Spacer(Modifier.height(12.dp))
            }
            if (state.groups.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
                    item {
                        val selected = state.selectedGroup == null
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) SurfaceElevated else Color.Transparent)
                                .border(1.dp, if (selected) AccentGold.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable { vm.clearGroup() }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("⌂", color = AccentGold, fontSize = 16.sp)
                            Spacer(Modifier.width(10.dp))
                            Text("Inici", color = TextPrimary, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp)
                        }
                    }
                    items(state.groups, key = { it.first.name }) { (group, channels) ->
                        val selected = state.selectedGroup == group.name
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) SurfaceElevated else Color.Transparent)
                                .border(1.dp, if (selected) AccentGold.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable { vm.selectGroup(group.name) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RemoteLogo(group.image, group.name, size = 30.dp, corner = 7.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    group.name, color = if (selected) AccentGold else TextPrimary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                                )
                                Text("${channels.size} canals", color = TextSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    MutedText("Encara no hi ha cap llista activa.")
                }
            }
        }

        // Zona central
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when {
                state.list == null -> EmptyListsState(onOpenSettings)
                state.selectedGroup == null -> GroupHome(
                    container = container,
                    onGroupClick = { vm.selectGroup(it) }
                )
                else -> GroupChannels(
                    container = container,
                    onChannelClick = { channel ->
                        vm.focusChannel(channel)
                        if (channel.hasMirrors) mirrorDialogFor = channel
                        else channel.stations.firstOrNull()?.let { onPlay(vm.playTarget(channel, it)) }
                    }
                )
            }
        }

        // Panell dret de programació
        EpgSidePanel(container, state, onPlay)

        mirrorDialogFor?.let { channel ->
            AsltvDialog(title = "Escollir font: ${channel.name}", onDismiss = { mirrorDialogFor = null }) {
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
                                RemoteLogo(station.image ?: channel.image, channel.name, size = 38.dp, corner = 8.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Font ${index + 1}", color = AccentGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(channel.name, color = TextPrimary, fontSize = 14.sp)
                                    MutedText(previewUrl(station), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun previewUrl(station: Station): String {
    val raw = station.url.trim()
    return raw.take(90)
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

@Composable
private fun GroupHome(container: AppContainer, onGroupClick: (String) -> Unit) {
    val vm = container.channelsViewModel
    val state by vm.uiState.collectAsState()
    val list = state.list ?: return
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        if (!list.bannerImage.isNullOrBlank()) {
            Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp)).background(SurfaceElevated)) {
                RemoteImage(list.bannerImage, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(16.dp))
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(list.name.ifBlank { "Llista de canals" }, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                if (list.author.isNotBlank()) MutedText("per ${list.author}")
            }
            state.epgLoadingStatus?.let { status ->
                MutedText(if (state.epgSyncing) status else status, modifier = Modifier.padding(start = 12.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        MutedText("${state.groups.size} grups · ${state.groups.sumOf { it.second.size }} canals")
        Spacer(Modifier.height(16.dp))
        if (state.groups.isEmpty()) {
            CardBox(Modifier.fillMaxWidth()) {
                Box(Modifier.padding(24.dp)) { MutedText("Aquesta llista no té canals per al mode seleccionat.") }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 260.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                items(state.groups, key = { it.first.name }) { (group, channels) ->
                    CardBox(Modifier.clickable { onGroupClick(group.name) }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            RemoteLogo(group.image, group.name, size = 54.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(group.name, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                MutedText("${channels.size} canals" + if (channels.any { it.lite }) " · ${channels.count { it.lite }} bàsics" else "")
                            }
                            Text("›", color = AccentGold, fontSize = 24.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupChannels(container: AppContainer, onChannelClick: (MirrorGroup) -> Unit) {
    val vm = container.channelsViewModel
    val state by vm.uiState.collectAsState()
    val group = state.groups.firstOrNull { it.first.name == state.selectedGroup }?.first ?: return
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SecondaryButton("← Grups", onClick = { vm.clearGroup() })
            Spacer(Modifier.width(14.dp))
            RemoteLogo(group.image, group.name, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(group.name, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                MutedText("${state.channels.size} canals")
            }
            state.epgLoadingStatus?.let { MutedText(it) }
        }
        Spacer(Modifier.height(16.dp))
        if (state.channels.isEmpty()) {
            CardBox(Modifier.fillMaxWidth()) {
                Box(Modifier.padding(24.dp)) { MutedText("No hi ha canals en aquesta categoria") }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 300.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                items(state.channels, key = { it.name }) { channel ->
                    val focused = state.focusedChannel?.name == channel.name
                    val epg = state.epgData[channel.name]
                    CardBox(
                        modifier = Modifier.clickable { onChannelClick(channel) },
                        borderColor = if (focused) AccentGold.copy(alpha = 0.8f) else CardBorder
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RemoteLogo(channel.image, channel.name, size = 56.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusDot(LiveDot, 7.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        channel.name, color = TextPrimary, fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                val current = epg?.current
                                if (current != null) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "${formatClock(current.startTime)} ${current.title}",
                                        color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (channel.hasMirrors) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("${channel.stations.size} fonts alternatives", color = AccentBlue, fontSize = 11.sp)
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
private fun EpgSidePanel(container: AppContainer, state: ChannelsUiState, onPlay: (PlayTarget) -> Unit) {
    val vm = container.channelsViewModel
    Column(
        Modifier.width(340.dp).fillMaxHeight().background(EpgBarBg)
            .border(width = 1.dp, color = DividerColor, shape = RoundedCornerShape(0.dp))
            .verticalScroll(rememberScrollState())
            .padding(18.dp)
    ) {
        val focused = state.focusedChannel
        if (focused == null) {
            SectionTitle("Programació")
            Spacer(Modifier.height(12.dp))
            MutedText(
                if (state.selectedGroup == null) "Selecciona un grup i un canal per veure'n la programació."
                else "Selecciona un canal per veure'n la programació."
            )
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteLogo(focused.image, focused.name, size = 58.dp, corner = 12.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(focused.name, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (focused.hasMirrors) MutedText("${focused.stations.size} fonts disponibles", maxLines = 1)
            }
        }
        Spacer(Modifier.height(14.dp))
        GoldButton(
            text = "▶ Veure canal",
            onClick = { focused.stations.firstOrNull()?.let { onPlay(vm.playTarget(focused, it)) } },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(18.dp))
        SectionTitle("Programació")
        Spacer(Modifier.height(10.dp))
        val info = state.epgData[focused.name]
        val current = info?.current
        if (current == null) {
            MutedText("No hi ha informació de programació disponible.")
        } else {
            val now = System.currentTimeMillis()
            Column(Modifier.fillMaxWidth()) {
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
                        Text(current.title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        if (current.category.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            MutedText(current.category)
                        }
                        val total = (current.endTime - current.startTime).coerceAtLeast(1)
                        val elapsed = (now - current.startTime).coerceIn(0, total)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { elapsed.toFloat() / total.toFloat() },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = AccentGold,
                            trackColor = DividerColor
                        )
                        if (current.description.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(current.description, color = TextSecondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (!info.upcoming.isNullOrEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    SectionTitle("A continuació")
                    Spacer(Modifier.height(8.dp))
                    info.upcoming.take(8).forEach { program ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MutedText("${formatClock(program.startTime)} – ${formatClock(program.endTime)}")
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(program.title, color = TextPrimary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
