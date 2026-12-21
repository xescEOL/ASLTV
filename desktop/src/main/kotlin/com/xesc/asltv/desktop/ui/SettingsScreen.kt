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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xesc.asltv.desktop.AppContainer
import com.xesc.asltv.desktop.data.AppPaths
import com.xesc.asltv.desktop.data.SavedListInfo
import com.xesc.asltv.desktop.engine.EngineAssets
import com.xesc.asltv.desktop.engine.EngineControlPath
import com.xesc.asltv.desktop.engine.InternalEngineState
import com.xesc.asltv.desktop.player.VlcRuntime
import com.xesc.asltv.desktop.engine.BinaryResolver
import com.xesc.asltv.desktop.util.LicenseInfo
import com.xesc.asltv.desktop.util.ManualContent
import com.xesc.asltv.desktop.util.ManualContentParser
import com.xesc.asltv.desktop.warp.WarpTunnelState
import kotlinx.coroutines.delay
import java.awt.Desktop

@Composable
fun SettingsScreen(container: AppContainer, onPlayManual: () -> Unit) {
    val vm = container.settingsViewModel
    val state by vm.uiState.collectAsState()
    var showLicenses by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(BackgroundDark)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp)
        ) {
            Text("ParÃ metres", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            Column(Modifier.widthIn(max = 1040.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {

                // â”€â”€ Llistes de canals â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                Column {
                    SectionTitle("Llistes de canals")
                    Spacer(Modifier.height(10.dp))
                    state.errorMessage?.let { error ->
                        CardBox(
                            Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            borderColor = ErrorRed.copy(alpha = 0.6f),
                            background = ErrorRed.copy(alpha = 0.08f)
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(error, color = ErrorRed, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                SecondaryButton("Tancar", onClick = vm::clearError, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp))
                            }
                        }
                    }
                    if (state.savedLists.isEmpty()) {
                        CardBox(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text("Encara no hi ha cap llista", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                MutedText("Afegeix la URL d'una llista JSON. Si no inclou http:// o https://, s'assumeix https://.")
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            state.savedLists.forEach { list ->
                                SavedListCard(list, vm)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        GoldButton(
                            text = if (state.isRefreshing) "Actualitzant..." else "Actualitzar llista",
                            onClick = { vm.refreshActiveList() },
                            enabled = !state.isRefreshing
                        )
                        SecondaryButton("Afegeix una llista nova", onClick = { vm.showAddListDialog() })
                        state.lastUpdateText?.let { MutedText(it) }
                    }
                }

                // â”€â”€ Tipus de llista â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                Column {
                    SectionTitle("Tipus de llista")
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ListTypeCard(
                            title = "Completa",
                            description = "Tots els canals disponibles",
                            selected = !state.isLiteMode,
                            modifier = Modifier.weight(1f),
                            onClick = { vm.setLiteMode(false) }
                        )
                        ListTypeCard(
                            title = "BÃ sica",
                            description = "NomÃ©s canals marcats com a bÃ sics",
                            selected = state.isLiteMode,
                            modifier = Modifier.weight(1f),
                            onClick = { vm.setLiteMode(true) }
                        )
                    }
                }

                // â”€â”€ Contingut manual â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                ManualContentCard(container, onPlayManual)

                // â”€â”€ Motor AceStream â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                EngineSection(container, onShowLicenses = { showLicenses = true })

                // â”€â”€ TÃºnel WARP â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                WarpSection(container)

                // â”€â”€ InformaciÃ³ del sistema â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                SystemInfoCard()
            }
            Spacer(Modifier.height(30.dp))
        }
    }

    if (state.showAddListDialog) {
        AddListDialog(
            isBusy = state.isRefreshing,
            onDismiss = vm::hideAddListDialog,
            onAdd = { vm.addList(it) }
        )
    }

    if (showLicenses) {
        AsltvDialog(title = "LlicÃ¨ncies i codi font", onDismiss = { showLicenses = false }, maxWidth = 620.dp) {
            Text(LicenseInfo.SUMMARY, color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun SavedListCard(list: SavedListInfo, vm: SettingsViewModel) {
    CardBox(
        Modifier.fillMaxWidth(),
        borderColor = if (list.isActive) AccentGold.copy(alpha = 0.65f) else CardBorder
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(list.name, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    if (list.isActive) {
                        Text(
                            "ACTIVA", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(AccentGold)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (list.author.isNotBlank()) MutedText("Autor: ${list.author}")
                MutedText("${list.groupCount} grups Â· ${list.channelCount} canals Â· actualitzada ${formatDateTime(list.lastUpdated)}", maxLines = 2)
                MutedText(list.userUrl, maxLines = 1, fontSize = 11.sp)
                if (!list.epgUrl.isNullOrBlank()) MutedText("EPG: ${list.epgUrl}", maxLines = 1, fontSize = 11.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!list.isActive) {
                    SecondaryButton("Activar", onClick = { vm.setActiveList(list.userUrl) }, accent = AccentGold)
                }
                SecondaryButton("Eliminar", onClick = { vm.deleteList(list.userUrl) }, accent = ErrorRed)
            }
        }
    }
}

@Composable
private fun ListTypeCard(title: String, description: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    CardBox(
        modifier = modifier.clickable { onClick() },
        borderColor = if (selected) AccentGold else CardBorder,
        background = if (selected) AccentGold.copy(alpha = 0.08f) else SurfaceCard
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(18.dp).clip(RoundedCornerShape(9.dp))
                    .border(2.dp, if (selected) AccentGold else TextMuted, RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(AccentGold))
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                MutedText(description)
            }
        }
    }
}

@Composable
private fun AddListDialog(isBusy: Boolean, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    AsltvDialog(title = "Afegeix una llista nova", onDismiss = onDismiss) {
        MutedText("Enganxa la URL pÃºblica del fitxer JSON de la llista. Si no inclou http:// o https://, s'assumeix https://.")
        Spacer(Modifier.height(12.dp))
        AsltvTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "https://exemple.com/llista.json"
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            SecondaryButton("CancelÂ·lar", onClick = onDismiss)
            Spacer(Modifier.width(10.dp))
            GoldButton(if (isBusy) "Descarregant..." else "Afegir", onClick = { onAdd(url) }, enabled = !isBusy && url.isNotBlank())
        }
    }
}

@Composable
private fun ManualContentCard(container: AppContainer, onPlayManual: () -> Unit) {
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column {
        SectionTitle("Contingut manual")
        Spacer(Modifier.height(10.dp))
        CardBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                MutedText("Enganxa un ID/enllaÃ§ AceStream (acestream://â€¦) o una URL IPTV (http, https, rtsp o rtmp) per reproduir-lo sense afegir-lo a la llista.")
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsltvTextField(
                        value = input,
                        onValueChange = { input = it; error = null },
                        modifier = Modifier.weight(1f),
                        placeholder = "acestream://â€¦ o https://â€¦/canal.m3u8"
                    )
                    Spacer(Modifier.width(10.dp))
                    GoldButton("Reproduir", enabled = input.isNotBlank(), onClick = {
                        when (val parsed = ManualContentParser.parse(input)) {
                            is ManualContent.Invalid -> error = parsed.reason
                            else -> {
                                error = null
                                container.playerController.openManual(input)
                                onPlayManual()
                            }
                        }
                    })
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = ErrorRed, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun EngineSection(container: AppContainer, onShowLicenses: () -> Unit) {
    val engine = container.engineManager
    val engineState by engine.state.collectAsState()
    var logs by remember { mutableStateOf(engine.recentLogs()) }
    LaunchedEffect(Unit) {
        while (true) {
            logs = engine.recentLogs()
            delay(1000)
        }
    }
    Column {
        SectionTitle("Motor AceStream")
        Spacer(Modifier.height(10.dp))
        CardBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val runningStates = listOf(InternalEngineState.RUNNING, InternalEngineState.STARTING, InternalEngineState.PREPARING)
                val statusLabel = when (engineState.internalState) {
                    InternalEngineState.STOPPED -> "Aturat"
                    InternalEngineState.PREPARING -> "Preparant"
                    InternalEngineState.STARTING -> "Iniciant"
                    InternalEngineState.RUNNING -> "En marxa"
                    InternalEngineState.STOPPING -> "Aturant"
                    InternalEngineState.ERROR -> "Error"
                }
                val statusColor = when (engineState.internalState) {
                    InternalEngineState.RUNNING -> LiveDot
                    InternalEngineState.PREPARING, InternalEngineState.STARTING, InternalEngineState.STOPPING -> WarningAmber
                    InternalEngineState.ERROR -> ErrorRed
                    InternalEngineState.STOPPED -> TextSecondary
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(statusColor, 10.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Motor intern: $statusLabel", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    MutedText("Outpace ${EngineAssets.OUTPACE_VERSION} Â· ${if (engineState.internalPort != null) "port ${engineState.internalPort}" else "sense port"}")
                }
                engineState.message?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = if (engineState.internalState == InternalEngineState.ERROR) ErrorRed else TextSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.height(10.dp))
                val external = engineState.externalEngine
                if (external != null) {
                    Text(
                        "Motor extern detectat: ${external.displayAddress}" +
                                (external.version?.let { " (versiÃ³ $it)" } ?: "") +
                                " Â· ${if (external.isOutpace) "Outpace" else "AceStream compatible"}",
                        color = AccentBlue, fontSize = 13.sp
                    )
                } else {
                    MutedText("Cap motor extern detectat a 127.0.0.1:6878. S'utilitzarÃ  el motor intern inclÃ²s.")
                }
                Spacer(Modifier.height(8.dp))
                val pathLabel = when (engineState.controlPath) {
                    EngineControlPath.DIRECT -> "ConnexiÃ³ directa"
                    EngineControlPath.WARP -> "TÃºnel WARP selectiu"
                    EngineControlPath.WARP_PENDING -> "WARP pendent"
                    EngineControlPath.EXTERNAL -> "Motor extern"
                    null -> "â€”"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MutedText("CamÃ­ de control: ", fontSize = 12.sp)
                    Text(pathLabel, color = AccentGold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                engineState.controlDetail?.let { MutedText(it, maxLines = 3) }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (engineState.internalState in runningStates) {
                        GoldButton("Aturar motor", onClick = { engine.stopInternal() })
                    } else {
                        GoldButton("Iniciar motor", onClick = { engine.startInternal() }, enabled = external == null && engineState.internalState != InternalEngineState.STOPPING)
                    }
                    SecondaryButton(if (engineState.externalChecking) "Comprovant..." else "Comprovar motor extern", onClick = { engine.refreshExternal() })
                    SecondaryButton("LlicÃ¨ncies i codi font", onClick = onShowLicenses)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        LogPanel(
            text = logs,
            height = 200.dp,
            onClear = { engine.clearLogs(); logs = "" }
        )
    }
}

@Composable
private fun WarpSection(container: AppContainer) {
    val warp = container.warpTunnelManager
    val warpState by warp.state.collectAsState()
    var logs by remember { mutableStateOf(warp.recentLogs()) }
    LaunchedEffect(Unit) {
        while (true) {
            logs = warp.recentLogs()
            delay(1000)
        }
    }
    Column {
        SectionTitle("TÃºnel WARP selectiu")
        Spacer(Modifier.height(10.dp))
        CardBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val label = when (warpState.state) {
                    WarpTunnelState.Disabled -> "Desactivat"
                    WarpTunnelState.Starting -> "Iniciant"
                    WarpTunnelState.Running -> "En marxa"
                    is WarpTunnelState.Error -> "Error"
                }
                val color = when (warpState.state) {
                    WarpTunnelState.Running -> LiveDot
                    WarpTunnelState.Starting -> WarningAmber
                    is WarpTunnelState.Error -> ErrorRed
                    WarpTunnelState.Disabled -> TextSecondary
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(color, 10.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("TÃºnel: $label", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    val details = buildList {
                        warpState.proxyPort?.let { add("SOCKS5 127.0.0.1:$it") }
                        warpState.latencyMs?.let { add("${it} ms") }
                    }.joinToString(" Â· ")
                    if (details.isNotBlank()) MutedText(details)
                }
                (warpState.state as? WarpTunnelState.Error)?.message?.let {
                    Spacer(Modifier.height(6.dp)); Text(it, color = ErrorRed, fontSize = 12.sp)
                } ?: warpState.message?.let {
                    Spacer(Modifier.height(6.dp)); Text(it, color = TextSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                MutedText(
                    "NomÃ©s el trÃ nsit de control del motor (catÃ leg, APIs, registre i descriptors) passa per WARP; " +
                            "els peers, els trackers, el vÃ­deo i la resta del trÃ nsit continuen directes. " +
                            "No cal instalÂ·lar cap client WARP: wireproxy s'executa des de l'aplicaciÃ³."
                )
                Spacer(Modifier.height(10.dp))
                CheckRow(
                    label = "Iniciar automÃ ticament en obrir l'app",
                    checked = warpState.autoStart,
                    onChange = { warp.setAutoStart(it) }
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val active = warpState.state == WarpTunnelState.Running || warpState.state == WarpTunnelState.Starting
                    if (active) GoldButton("Aturar tÃºnel", onClick = { warp.stop() })
                    else GoldButton("Activar tÃºnel", onClick = { warp.start() })
                    SecondaryButton("Comprovar", onClick = { warp.check() }, enabled = warpState.state == WarpTunnelState.Running)
                    SecondaryButton("Renovar claus", onClick = { warp.renewKeys() })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        LogPanel(
            text = logs,
            height = 180.dp,
            onClear = { warp.clearLogs(); logs = "" }
        )
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
                .background(if (checked) AccentGold else Color.Transparent)
                .border(1.dp, if (checked) AccentGold else CardBorder, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) Text("âœ“", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(8.dp))
        Text(label, color = TextPrimary, fontSize = 13.sp)
    }
}

@Composable
private fun SystemInfoCard() {
    Column {
        SectionTitle("Sistema i informaciÃ³")
        Spacer(Modifier.height(10.dp))
        CardBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MutedText("ASLTV per a Windows Â· versiÃ³ 1.0.0 Â· Windows 10/11 x64")
                MutedText("Carpeta de dades: ${AppPaths.dataDir.absolutePath}", maxLines = 2)
                val outpace = BinaryResolver.find("outpace.exe")
                val wireproxy = BinaryResolver.find("wireproxy.exe")
                val vlcOk = VlcRuntime.ensureAvailable()
                MutedText("outpace.exe: ${outpace?.absolutePath ?: "NO TROBAT (executa desktop/scripts/fetch-binaries.ps1)"}", maxLines = 2,
                    color = if (outpace != null) TextSecondary else WarningAmber)
                MutedText("wireproxy.exe: ${wireproxy?.absolutePath ?: "NO TROBAT (executa desktop/scripts/fetch-binaries.ps1)"}", maxLines = 2,
                    color = if (wireproxy != null) TextSecondary else WarningAmber)
                MutedText(
                    "libVLC: " + (if (vlcOk) (VlcRuntime.vlcDir?.absolutePath ?: "VLC del sistema") else "NO TROBAT (executa desktop/scripts/fetch-binaries.ps1 o instalÂ·la VLC)"),
                    maxLines = 2, color = if (vlcOk) TextSecondary else WarningAmber
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Obrir carpeta de dades", onClick = {
                        runCatching { Desktop.getDesktop().open(AppPaths.dataDir) }
                    })
                }
            }
        }
    }
}
