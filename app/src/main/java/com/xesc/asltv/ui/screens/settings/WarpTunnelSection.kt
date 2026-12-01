package com.xesc.asltv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xesc.asltv.ui.components.PrimaryButton
import com.xesc.asltv.ui.components.SecondaryButton
import com.xesc.asltv.ui.components.SectionTitle
import com.xesc.asltv.ui.themes.AccentGold
import com.xesc.asltv.ui.themes.DialogBg
import com.xesc.asltv.ui.themes.DividerColor
import com.xesc.asltv.ui.themes.LiveDot
import com.xesc.asltv.ui.themes.SurfaceCard
import com.xesc.asltv.ui.themes.TextMuted
import com.xesc.asltv.ui.themes.TextSecondary
import com.xesc.asltv.warp.WarpAssets
import com.xesc.asltv.warp.WarpTunnelManager
import com.xesc.asltv.warp.WarpTunnelState
import kotlinx.coroutines.delay

/**
 * Control del túnel WARP selectiu. No és una VPN de sistema: només el
 * catàleg d'AceStream surt per WARP.
 */
@Composable
fun WarpTunnelSection() {
    val state by WarpTunnelManager.state.collectAsState()
    var showLogs by remember { mutableStateOf(false) }
    var showRenew by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        WarpTunnelManager.refresh()
    }

    SectionTitle("TÚNEL WARP SELECTIU")

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = androidx.compose.foundation.BorderStroke(1.dp, DividerColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(warpStatusColor(state.state), CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = warpStatusTitle(state.state),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = warpStatusSubtitle(state.state, state.latencyMs, state.proxyPort),
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                }
                Text(
                    text = "WARP",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentGold,
                    letterSpacing = 1.sp
                )
            }

            Text(
                text = "Només el catàleg, les APIs i els descriptors d'AceStream passen per Cloudflare WARP. " +
                    "El vídeo, els peers i els trackers continuen anant directes per la teva xarxa.",
                fontSize = 11.sp,
                color = TextSecondary
            )

            state.message?.let { message ->
                Text(
                    text = message,
                    fontSize = 11.sp,
                    color = if (state.state is WarpTunnelState.Error) Color(0xFFEF5350) else TextSecondary
                )
            }

            Text(
                text = "Feed automàtic: hayahora.futbol · ${state.feed.rules} regles" +
                    (state.feed.lastUpdated?.let { " · " + formatFeedTime(it) } ?: "") +
                    (if (state.feed.fromCache) " · cache" else ""),
                fontSize = 10.sp,
                color = if (state.feed.fromCache) AccentGold else TextMuted
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.state == WarpTunnelState.Running) {
                    PrimaryButton(
                        text = "Aturar túnel",
                        onClick = { WarpTunnelManager.stop() }
                    )
                } else {
                    PrimaryButton(
                        text = if (state.state == WarpTunnelState.Starting) "Connectant..." else "Activar túnel",
                        onClick = { WarpTunnelManager.start() },
                        enabled = state.state != WarpTunnelState.Starting
                    )
                }
                SecondaryButton(
                    text = "Comprovar",
                    onClick = { WarpTunnelManager.check() }
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Iniciar automàticament en obrir l'app",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Text(
                        text = "Decideix si el túnel s'encén sol la propera vegada. No afecta el túnel d'aquesta sessió.",
                        fontSize = 10.sp,
                        color = TextMuted
                    )
                }
                Switch(
                    checked = state.autoStart,
                    onCheckedChange = { WarpTunnelManager.setAutoStart(it) }
                )
            }

            HorizontalDivider(color = DividerColor)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Wireproxy ${WarpAssets.WIREPROXY_VERSION} · WARP 1.1.1.1",
                    fontSize = 10.sp,
                    color = TextMuted,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        logs = WarpTunnelManager.recentLogs().ifBlank {
                            "Encara no hi ha logs del túnel."
                        }
                        showLogs = true
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Logs", fontSize = 11.sp, color = AccentGold, fontWeight = FontWeight.SemiBold)
                }
                TextButton(
                    onClick = { WarpTunnelManager.refreshFeed() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Refrescar feed", fontSize = 11.sp, color = AccentGold, fontWeight = FontWeight.SemiBold)
                }
                TextButton(
                    onClick = { showRenew = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Renovar", fontSize = 11.sp, color = AccentGold, fontWeight = FontWeight.SemiBold)
                }
            }

            Text(
                text = "Aquest túnel no crea una VPN de sistema ni mostra la icona de VPN. " +
                    "WARP és un servei de Cloudflare i el registre automàtic no és una API oficial.",
                fontSize = 9.sp,
                color = TextMuted
            )
        }
    }

    if (showLogs) {
        WarpLogsDialog(
            logs = logs,
            onRefresh = {
                logs = WarpTunnelManager.recentLogs().ifBlank {
                    "Encara no hi ha logs del túnel."
                }
            },
            onDismiss = { showLogs = false }
        )
    }

    if (showRenew) {
        AlertDialog(
            onDismissRequest = { showRenew = false },
            containerColor = DialogBg,
            title = { Text("Renovar claus WARP", color = Color.White) },
            text = {
                Text(
                    "S'esborrarà el compte WARP actual i se'n registrarà un de nou. " +
                        "El túnel es reiniciarà.",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRenew = false
                    WarpTunnelManager.renewKeys()
                }) { Text("Renovar") }
            },
            dismissButton = {
                TextButton(onClick = { showRenew = false }) { Text("Cancel·la") }
            }
        )
    }
}

private fun warpStatusColor(state: WarpTunnelState): Color = when (state) {
    WarpTunnelState.Running -> LiveDot
    WarpTunnelState.Starting -> AccentGold
    is WarpTunnelState.Error -> Color(0xFFEF5350)
    WarpTunnelState.ExternalVpn -> Color(0xFF64B5F6)
    WarpTunnelState.Disabled -> TextMuted
}

private fun warpStatusTitle(state: WarpTunnelState): String = when (state) {
    WarpTunnelState.Running -> "Túnel selectiu actiu"
    WarpTunnelState.Starting -> "Connectant WARP..."
    WarpTunnelState.ExternalVpn -> "VPN externa detectada"
    is WarpTunnelState.Error -> "Error del túnel"
    WarpTunnelState.Disabled -> "Túnel aturat"
}

private fun warpStatusSubtitle(
    state: WarpTunnelState,
    latencyMs: Long?,
    proxyPort: Int?
): String = when (state) {
    WarpTunnelState.Running ->
        "127.0.0.1:${proxyPort ?: "?"}" +
            (latencyMs?.let { " · $it ms" } ?: "")
    WarpTunnelState.Starting -> "Registrant o negociant el túnel..."
    WarpTunnelState.ExternalVpn -> "No s'inicia el túnel intern per no interferir-hi."
    is WarpTunnelState.Error -> state.message
    WarpTunnelState.Disabled -> "Aturat en aquesta sessió; el motor anirà directe."
}

private fun formatFeedTime(millis: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(millis))

@Composable
private fun WarpLogsDialog(
    logs: String,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val clipboard = LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        delay(300)
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.85f),
            shape = RoundedCornerShape(18.dp),
            color = DialogBg,
            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
        ) {
            Column(modifier = Modifier.padding(22.dp).fillMaxSize()) {
                Text(
                    text = "LOGS DEL TÚNEL WARP",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentGold,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = logs,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary,
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
                ) {
                    SecondaryButton(
                        text = "Copiar",
                        onClick = {
                            clipboard.setText(AnnotatedString(logs))
                            android.widget.Toast.makeText(
                                context,
                                "Logs copiats",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    SecondaryButton(text = "Actualitzar", onClick = onRefresh)
                    SecondaryButton(
                        text = "Tancar",
                        onClick = onDismiss,
                        modifier = Modifier.width(140.dp).focusRequester(focusRequester)
                    )
                }
            }
        }
    }
}
