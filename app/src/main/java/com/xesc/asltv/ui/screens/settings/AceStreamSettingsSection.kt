package com.xesc.asltv.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xesc.asltv.acestream.AceStreamEngineManager
import com.xesc.asltv.acestream.EngineAssets
import com.xesc.asltv.acestream.EngineControlPath
import com.xesc.asltv.acestream.InternalEngineState
import com.xesc.asltv.acestream.LicenseInfo
import com.xesc.asltv.ui.components.PrimaryButton
import com.xesc.asltv.ui.components.SecondaryButton
import com.xesc.asltv.ui.components.SectionTitle
import com.xesc.asltv.ui.components.TvLogText
import com.xesc.asltv.ui.themes.AccentGold
import com.xesc.asltv.ui.themes.DialogBg
import com.xesc.asltv.ui.themes.DividerColor
import com.xesc.asltv.ui.themes.LiveDot
import com.xesc.asltv.ui.themes.SurfaceCard
import com.xesc.asltv.ui.themes.TextMuted
import com.xesc.asltv.ui.themes.TextSecondary
import kotlinx.coroutines.delay

/**
 * Estat i control del motor AceStream des de Configuració.
 */
@Composable
fun AceStreamSettingsSection(context: Context) {
    val engineState by AceStreamEngineManager.state.collectAsState()
    var showLicenses by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        AceStreamEngineManager.refresh()
    }

    val external = engineState.externalEngine
    val internal = engineState.internalState
    val control = when {
        external != null -> EngineControlPath.EXTERNAL
        internal == InternalEngineState.RUNNING -> engineState.controlPath
        else -> null
    }
    val busy = internal in listOf(
        InternalEngineState.PREPARING,
        InternalEngineState.STARTING,
        InternalEngineState.STOPPING
    )

    SectionTitle("MOTOR ACESTREAM")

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
                        .background(statusColor(external != null, internal), CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = statusTitle(external != null, internal),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = statusSubtitle(external, internal, engineState),
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                    if (control != null) {
                        Text(
                            text = controlTitle(control),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = controlColor(control)
                        )
                        Text(
                            text = controlDetail(control, engineState.controlDetail),
                            fontSize = 10.sp,
                            color = TextMuted
                        )
                    }
                }
                if (control != null) {
                    Text(
                        text = controlBadge(control),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = controlColor(control),
                        letterSpacing = 1.sp
                    )
                }
            }

            if (external == null) {
                Text(
                    text = "No s'ha detectat cap motor extern en marxa. ASLTV utilitzarà el motor intern inclòs.",
                    fontSize = 11.sp,
                    color = TextSecondary
                )
            } else {
                Text(
                    text = "ASLTV utilitzarà aquest motor extern i no iniciarà el motor intern.",
                    fontSize = 11.sp,
                    color = TextSecondary
                )
            }

            engineState.message?.let { message ->
                Text(
                    text = message,
                    fontSize = 11.sp,
                    color = if (internal == InternalEngineState.ERROR) Color(0xFFEF5350) else TextSecondary
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when {
                    external == null && internal == InternalEngineState.RUNNING -> {
                        PrimaryButton(
                            text = "Aturar motor intern",
                            onClick = { AceStreamEngineManager.stopInternal(context) },
                            enabled = !busy
                        )
                    }

                    external == null && internal != InternalEngineState.RUNNING -> {
                        PrimaryButton(
                            text = if (internal == InternalEngineState.ERROR) {
                                "Reintentar motor intern"
                            } else {
                                "Iniciar motor intern"
                            },
                            onClick = { AceStreamEngineManager.startInternal(context) },
                            enabled = !busy
                        )
                    }

                    external != null && internal == InternalEngineState.RUNNING -> {
                        SecondaryButton(
                            text = "Aturar motor intern",
                            onClick = { AceStreamEngineManager.stopInternal(context) }
                        )
                    }
                }

                SecondaryButton(
                    text = if (engineState.externalChecking) "Comprovant..." else "Comprovar",
                    onClick = { AceStreamEngineManager.refresh() }
                )
            }

            HorizontalDivider(color = DividerColor)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Outpace ${EngineAssets.OUTPACE_VERSION} inclòs a l'APK",
                    fontSize = 10.sp,
                    color = TextMuted,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        logs = AceStreamEngineManager.recentLogs().ifBlank {
                            "Encara no hi ha logs del motor."
                        }
                        showLogs = true
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        "Logs",
                        fontSize = 11.sp,
                        color = AccentGold,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(
                    onClick = { showLicenses = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = AccentGold,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Llicències",
                        fontSize = 11.sp,
                        color = AccentGold,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showLicenses) {
        AceStreamLicenseDialog(onDismiss = { showLicenses = false })
    }

    if (showLogs) {
        AceStreamLogsDialog(
            logs = logs,
            onRefresh = {
                logs = AceStreamEngineManager.recentLogs().ifBlank {
                    "Encara no hi ha logs del motor."
                }
            },
            onDismiss = { showLogs = false }
        )
    }
}

private fun statusColor(
    hasExternal: Boolean,
    internal: InternalEngineState
): Color = when {
    hasExternal -> LiveDot
    internal == InternalEngineState.RUNNING -> LiveDot
    internal == InternalEngineState.PREPARING ||
            internal == InternalEngineState.STARTING -> AccentGold
    internal == InternalEngineState.ERROR -> Color(0xFFEF5350)
    else -> TextMuted
}

private fun statusTitle(hasExternal: Boolean, internal: InternalEngineState): String = when {
    hasExternal -> "Motor extern detectat"
    internal == InternalEngineState.RUNNING -> "Motor intern en marxa"
    internal == InternalEngineState.PREPARING -> "Preparant el motor intern"
    internal == InternalEngineState.STARTING -> "Iniciant el motor intern"
    internal == InternalEngineState.STOPPING -> "Aturant el motor intern"
    internal == InternalEngineState.ERROR -> "Error del motor intern"
    else -> "Motor intern aturat"
}

private fun statusSubtitle(
    external: com.xesc.asltv.acestream.ExternalEngineInfo?,
    internal: InternalEngineState,
    state: com.xesc.asltv.acestream.AceStreamEngineState
): String {
    if (external != null) {
        val version = external.version?.let { " · v$it" }.orEmpty()
        return "${external.displayAddress}$version"
    }
    return when (internal) {
        InternalEngineState.RUNNING ->
            "Outpace ${state.internalVersion} · 127.0.0.1:${state.internalPort ?: "?"}"
        InternalEngineState.PREPARING ->
            "Extraient i verificant el binari..."
        InternalEngineState.STARTING ->
            "Esperant que el motor respongui..."
        InternalEngineState.STOPPING ->
            "Tancant el procés..."
        InternalEngineState.ERROR ->
            state.message ?: "No s'ha pogut iniciar."
        InternalEngineState.STOPPED ->
            "S'iniciarà quan obris un canal AceStream."
    }
}

private fun controlBadge(path: EngineControlPath): String = when (path) {
    EngineControlPath.WARP -> "WARP"
    EngineControlPath.DIRECT -> "DIRECTE"
    EngineControlPath.WARP_PENDING -> "PENDENT"
    EngineControlPath.EXTERNAL -> "EXTERN"
}

private fun controlColor(path: EngineControlPath): Color = when (path) {
    EngineControlPath.WARP -> LiveDot
    EngineControlPath.DIRECT -> AccentGold
    EngineControlPath.WARP_PENDING -> AccentGold
    EngineControlPath.EXTERNAL -> TextMuted
}

private fun controlTitle(path: EngineControlPath): String = when (path) {
    EngineControlPath.WARP -> "Control: túnel WARP selectiu"
    EngineControlPath.DIRECT -> "Control: connexió directa"
    EngineControlPath.WARP_PENDING -> "Control: WARP pendent"
    EngineControlPath.EXTERNAL -> "Control: motor extern"
}

private fun controlDetail(path: EngineControlPath, detail: String?): String =
    detail?.takeIf { it.isNotBlank() } ?: when (path) {
        EngineControlPath.WARP ->
            "El catàleg i les APIs surten per WARP; el vídeo i els peers van directes."
        EngineControlPath.DIRECT ->
            "El motor no té cap proxy WARP actiu; el catàleg sortirà directe."
        EngineControlPath.WARP_PENDING ->
            "WARP ja funciona; el motor es reiniciarà quan no hi hagi cap canal actiu."
        EngineControlPath.EXTERNAL ->
            "El túnel selectiu d'ASLTV no s'aplica a aquest motor."
    }

@Composable
private fun AceStreamLicenseDialog(onDismiss: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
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
                .fillMaxWidth(0.82f)
                .fillMaxHeight(0.82f),
            shape = RoundedCornerShape(18.dp),
            color = DialogBg,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                Color.White.copy(alpha = 0.12f)
            )
        ) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxSize()
            ) {
                Text(
                    text = "LLICÈNCIES I CODI FONT",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentGold,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = LicenseInfo.SUMMARY.trimIndent(),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = TextSecondary,
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    SecondaryButton(
                        text = "Tancar",
                        onClick = onDismiss,
                        modifier = Modifier
                            .width(150.dp)
                            .focusRequester(focusRequester)
                    )
                }
            }
        }
    }
}

@Composable
private fun AceStreamLogsDialog(
    logs: String,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current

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
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                Color.White.copy(alpha = 0.12f)
            )
        ) {
            Column(
                modifier = Modifier
                    .padding(22.dp)
                    .fillMaxSize()
            ) {
                Text(
                    text = "LOGS DEL MOTOR ACESTREAM",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentGold,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Desplaça't amb ↑ / ↓",
                    fontSize = 9.sp,
                    color = TextMuted
                )
                Spacer(Modifier.height(4.dp))
                TvLogText(
                    text = logs,
                    modifier = Modifier.weight(1f)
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
                    SecondaryButton(
                        text = "Actualitzar",
                        onClick = onRefresh
                    )
                    SecondaryButton(
                        text = "Tancar",
                        onClick = onDismiss,
                        modifier = Modifier
                            .width(140.dp)
                    )
                }
            }
        }
    }
}
