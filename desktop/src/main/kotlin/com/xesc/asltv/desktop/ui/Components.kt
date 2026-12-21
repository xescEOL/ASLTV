package com.xesc.asltv.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import com.xesc.asltv.desktop.data.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private val imageCache = ConcurrentHashMap<String, ImageBitmap>()
private val failedImages = ConcurrentHashMap.newKeySet<String>()

/** Carrega una imatge dels recursos del JAR (p. ex. icon.png o logo.png). */
fun loadResourceBitmap(name: String): ImageBitmap? = runCatching {
    val bytes = object {}.javaClass.getResourceAsStream("/$name")?.use { it.readBytes() } ?: return null
    org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()

@Composable
fun rememberRemoteImage(url: String?): ImageBitmap? {
    var image by remember(url) { mutableStateOf(url?.let { imageCache[it] }) }
    LaunchedEffect(url) {
        if (url.isNullOrBlank() || image != null || url in failedImages) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url).header("User-Agent", "ASLTV").build()
                Network.http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val bytes = response.body?.bytes() ?: return@withContext null
                    org.jetbrains.skia.Image.makeFromEncoded(bytes)
                }
            } catch (_: Exception) {
                null
            }
        }
        if (loaded != null) {
            val bitmap = runCatching { loaded.toComposeImageBitmap() }.getOrNull()
            if (bitmap != null) {
                imageCache[url] = bitmap
                image = bitmap
            } else failedImages.add(url)
        } else failedImages.add(url)
    }
    return image
}

@Composable
fun RemoteImage(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val image = rememberRemoteImage(url)
    if (image != null) {
        Image(bitmap = image, contentDescription = null, modifier = modifier, contentScale = contentScale)
    }
}

@Composable
fun RemoteLogo(
    url: String?,
    fallbackText: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    corner: Dp = 10.dp
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier.size(size).clip(shape).background(SurfaceElevated).border(1.dp, CardBorder, shape),
        contentAlignment = Alignment.Center
    ) {
        RemoteImage(
            url = url,
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit
        )
        val image = rememberRemoteImage(url)
        if (image == null) {
            Text(
                text = fallbackText.trim().take(1).uppercase().ifEmpty { "?" },
                color = AccentGold,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.42f).sp
            )
        }
    }
}

@Composable
fun GoldButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = contentPadding,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = AccentGold,
            contentColor = Color.Black,
            disabledContainerColor = AccentGoldDim.copy(alpha = 0.35f),
            disabledContentColor = Color.Black.copy(alpha = 0.5f)
        )
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    accent: Color = TextPrimary
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = contentPadding,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (enabled) CardBorder else DividerColor),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = accent, disabledContentColor = TextMuted)
    ) {
        Text(text, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
fun CardBox(
    modifier: Modifier = Modifier,
    borderColor: Color = CardBorder,
    borderWidth: Dp = 1.dp,
    background: Color = SurfaceCard,
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = background,
        border = if (borderWidth > 0.dp) BorderStroke(borderWidth, borderColor) else null
    ) {
        content()
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = AccentGold,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.4.sp,
        modifier = modifier
    )
}

@Composable
fun StatusDot(color: Color, size: Dp = 8.dp) {
    Box(modifier = Modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun MutedText(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    fontSize: androidx.compose.ui.unit.TextUnit = 12.sp,
    color: Color = TextSecondary
) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
fun AsltvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true
) {
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        placeholder = { Text(placeholder, color = TextMuted) },
        singleLine = singleLine,
        shape = RoundedCornerShape(8.dp),
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AccentGold,
            unfocusedBorderColor = CardBorder,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
            cursorColor = AccentGold,
            focusedContainerColor = BackgroundDark,
            unfocusedContainerColor = BackgroundDark
        )
    )
}

@Composable
fun LogPanel(
    text: String,
    modifier: Modifier = Modifier,
    height: Dp = 220.dp,
    onClear: (() -> Unit)? = null
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MutedText("Registre", fontSize = 12.sp)
            Spacer(Modifier.width(12.dp))
            if (onClear != null) {
                SecondaryButton(
                    text = "Netejar",
                    onClick = onClear,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(8.dp))
                .background(BackgroundDark).border(1.dp, DividerColor, RoundedCornerShape(8.dp))
                .padding(10.dp)
        ) {
            SelectionContainer {
                Text(
                    text = text.ifBlank { "(buit)" },
                    color = TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

@Composable
fun AsltvDialog(
    title: String,
    onDismiss: () -> Unit,
    maxWidth: Dp = 560.dp,
    content: @Composable () -> Unit
) {
    // Finestra nativa separada (DialogWindow): el Dialog normal de Compose Desktop es
    // dibuixa dins la mateixa finestra i queda tapat pel canvas natiu de VLC.
    val state = rememberDialogState(width = maxWidth + 44.dp, height = 560.dp)
    DialogWindow(
        onCloseRequest = onDismiss,
        state = state,
        title = title,
        resizable = false,
        alwaysOnTop = true,
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                onDismiss()
                true
            } else false
        }
    ) {
        AsltvTheme {
            Surface(modifier = Modifier.fillMaxSize(), color = DialogBg) {
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryButton("Tancar", onClick = onDismiss, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { content() }
                }
            }
        }
    }
}

fun formatClock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

fun formatDateTime(ms: Long): String = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault()).format(Date(ms))

fun formatDuration(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
