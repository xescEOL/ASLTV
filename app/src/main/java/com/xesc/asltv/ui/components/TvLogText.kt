package com.xesc.asltv.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xesc.asltv.ui.themes.AccentGold
import com.xesc.asltv.ui.themes.TextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Text de logs desplaçable amb el comandament de la TV.
 *
 * Els diàlegs de logs no podien fer scroll amb el DPAD perquè el text no tenia
 * focus ni tractava les tecles amunt/avall. Aquest composable els dona el focus
 * en obrir-se i desplaça el contingut mentre hi hagi marge; en arribar al final,
 * deixa que el focus passi als botons del diàleg.
 */
@Composable
fun TvLogText(text: String, modifier: Modifier = Modifier) {
    val scrollState = rememberScrollState()
    val focusRequester = remember { FocusRequester() }
    val coroutineScope = rememberCoroutineScope()
    var isFocused by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(250)
        runCatching { focusRequester.requestFocus() }
    }

    Text(
        text = text,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        fontFamily = FontFamily.Monospace,
        color = TextSecondary,
        modifier = modifier
            .onFocusChanged { isFocused = it.isFocused }
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) {
                    return@onKeyEvent false
                }
                when (keyEvent.key) {
                    Key.DirectionDown -> {
                        if (scrollState.value < scrollState.maxValue) {
                            coroutineScope.launch { scrollState.animateScrollBy(300f) }
                            true
                        } else {
                            false
                        }
                    }

                    Key.DirectionUp -> {
                        if (scrollState.value > 0) {
                            coroutineScope.launch { scrollState.animateScrollBy(-300f) }
                            true
                        } else {
                            false
                        }
                    }

                    else -> false
                }
            }
            .verticalScroll(scrollState)
            .border(
                width = 2.dp,
                color = if (isFocused) AccentGold.copy(alpha = 0.35f) else Color.Transparent,
                shape = RoundedCornerShape(6.dp)
            )
    )
}
