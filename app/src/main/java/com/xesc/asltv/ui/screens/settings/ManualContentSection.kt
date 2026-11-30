package com.xesc.asltv.ui.screens.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.xesc.asltv.acestream.AceStreamEngineManager
import com.xesc.asltv.acestream.ManualContent
import com.xesc.asltv.acestream.ManualContentParser
import com.xesc.asltv.ui.components.PrimaryButton
import com.xesc.asltv.ui.components.SecondaryButton
import com.xesc.asltv.ui.components.SectionTitle
import com.xesc.asltv.ui.navigation.Screen
import com.xesc.asltv.ui.themes.AccentGold
import com.xesc.asltv.ui.themes.DialogBg
import com.xesc.asltv.ui.themes.DividerColor
import com.xesc.asltv.ui.themes.SurfaceCard
import com.xesc.asltv.ui.themes.TextMuted
import com.xesc.asltv.ui.themes.TextSecondary
import kotlinx.coroutines.launch

/**
 * Camp per obrir manualment un codi AceStream o una URL IPTV.
 */
@Composable
fun ManualContentSection(
    navController: NavHostController,
    context: Context
) {
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var preparing by remember { mutableStateOf(false) }
    val fieldFocusRequester = remember { FocusRequester() }

    fun showError(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun startContent() {
        if (preparing) return
        when (val content = ManualContentParser.parse(text)) {
            is ManualContent.AceStream -> {
                preparing = true
                scope.launch {
                    val result = AceStreamEngineManager.prepare(
                        context.applicationContext,
                        content.id
                    )
                    result.onSuccess { playback ->
                        navController.navigate(
                            Screen.Player.createRoute(
                                url = playback.url,
                                source = "acestream://${content.id}"
                            )
                        ) {
                            launchSingleTop = true
                        }
                    }.onFailure { error ->
                        showError(
                            error.message ?: "No s'ha pogut iniciar el contingut AceStream"
                        )
                    }
                    preparing = false
                }
            }

            is ManualContent.Iptv -> {
                navController.navigate(Screen.Player.createRoute(content.url)) {
                    launchSingleTop = true
                }
            }

            is ManualContent.Invalid -> showError(content.reason)
        }
    }

    SectionTitle("OBRIR CONTINGUT MANUAL")

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = BorderStroke(1.dp, DividerColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Codi AceStream o URL IPTV") },
                placeholder = {
                    Text("acestream://... o http://...", fontSize = 12.sp)
                },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(color = Color.White),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = Color.Black.copy(alpha = 0.25f),
                    unfocusedContainerColor = Color.Black.copy(alpha = 0.25f),
                    focusedBorderColor = AccentGold,
                    unfocusedBorderColor = DividerColor,
                    focusedLabelColor = AccentGold,
                    unfocusedLabelColor = TextMuted,
                    cursorColor = AccentGold
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocusRequester)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SecondaryButton(
                    text = "Enganxar",
                    onClick = {
                        val pasted = clipboardManager.getText()?.text
                            ?.trim()
                            .orEmpty()
                        if (pasted.isBlank()) {
                            showError("El portapapers és buit")
                        } else {
                            text = pasted
                            try {
                                fieldFocusRequester.requestFocus()
                            } catch (_: Exception) {
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                PrimaryButton(
                    text = if (preparing) "Preparant..." else "Reproduir",
                    onClick = { startContent() },
                    enabled = !preparing,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "Accepta un ID AceStream de 40 caràcters, " +
                        "un enllaç acestream:// o una URL http/https/rtsp/rtmp. " +
                        "Els espais sobrants s'eliminen.",
                fontSize = 11.sp,
                color = TextSecondary,
                lineHeight = 16.sp
            )
        }
    }

    if (preparing) {
        AlertDialog(
            onDismissRequest = { },
            containerColor = DialogBg,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = "AceStream",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(
                        color = AccentGold,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Preparant el contingut...",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Si hi ha un motor extern en marxa, s'utilitzarà aquest.",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = { }
        )
    }
}
