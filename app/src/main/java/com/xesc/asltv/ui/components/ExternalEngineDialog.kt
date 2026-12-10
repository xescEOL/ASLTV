package com.xesc.asltv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xesc.asltv.acestream.InstalledExternalEngine
import com.xesc.asltv.ui.themes.AccentGold
import com.xesc.asltv.ui.themes.DialogBg
import kotlinx.coroutines.delay

/**
 * Avís d'inici perquè l'usuari desinstal·li els motors externs coneguts.
 * No bloqueja res: si tria "Més tard", ASLTV continua com fins ara.
 */
@Composable
fun ExternalEngineDialog(
    engines: List<InstalledExternalEngine>,
    onLater: () -> Unit,
    onUninstall: () -> Unit
) {
    val primaryFocus = remember { FocusRequester() }
    val duplicateLabels = engines
        .groupingBy { it.label }
        .eachCount()
    val names = engines.map { engine ->
        if ((duplicateLabels[engine.label] ?: 0) > 1) {
            "${engine.label} (${engine.packageName})"
        } else {
            engine.label
        }
    }

    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.9f)),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .padding(vertical = 24.dp),
                shape = RoundedCornerShape(18.dp),
                color = DialogBg,
                border = androidx.compose.foundation.BorderStroke(
                    2.dp,
                    AccentGold.copy(alpha = 0.65f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "MOTOR ACESTREAM EXTERN",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentGold,
                        letterSpacing = 2.sp
                    )

                    Text(
                        text = if (names.size == 1) {
                            "Aquesta versió d'ASLTV ja incorpora el motor AceStream intern. " +
                                    "Per un funcionament més estable i evitar conflictes, " +
                                    "et recomanem desinstal·lar ${names.first()}."
                        } else {
                            "Aquesta versió d'ASLTV ja incorpora el motor AceStream intern. " +
                                    "Per un funcionament més estable i evitar conflictes, " +
                                    "et recomanem desinstal·lar aquests motors externs:"
                        },
                        fontSize = 17.sp,
                        lineHeight = 25.sp,
                        color = Color.White
                    )

                    if (names.size > 1) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            names.forEach { name ->
                                Text(
                                    text = "• $name",
                                    fontSize = 17.sp,
                                    lineHeight = 24.sp,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SecondaryButton(
                            text = "Més tard",
                            onClick = onLater
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        PrimaryButton(
                            text = if (names.size == 1) "Desinstal·lar" else "Desinstal·lar tots",
                            onClick = onUninstall,
                            modifier = Modifier.focusRequester(primaryFocus)
                        )
                    }
                }
            }
        }

        LaunchedEffect(Unit) {
            delay(300)
            runCatching { primaryFocus.requestFocus() }
        }
    }
}
