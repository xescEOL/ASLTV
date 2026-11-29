package com.xesc.asltv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.GetApp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.xesc.asltv.R
import com.xesc.asltv.ui.MainViewModel
import com.xesc.asltv.ui.navigation.Screen
import com.xesc.asltv.ui.themes.BackgroundDark
import com.xesc.asltv.ui.themes.NavIconInactive

/**
 * Menu de navegació lateral (Side Navigation).
 * Adaptat per a pantalles de TV i mòbil/tablet.
 */
@Composable
fun SideNav(navController: NavHostController, isTV: Boolean) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    
    val viewModel: MainViewModel = hiltViewModel()
    val isSyncing by viewModel.isEpgSyncing.collectAsState()
    val progress by viewModel.epgSyncProgress.collectAsState()

    // Definició dels ítems del menú. Usem remember per evitar recrear la llista en cada recomposició.
    val items = remember {
        listOf(
            NavigationItem("Canals", Screen.Channels.route, Icons.Default.Home),
            NavigationItem("Aplicacions", Screen.Apks.route, Icons.Default.GetApp),
            NavigationItem("Paràmetres", Screen.Settings.route, Icons.Default.Settings)
        )
    }

    Column(
        modifier = Modifier
            .width(if (isTV) 130.dp else 180.dp)
            .fillMaxHeight()
            .background(BackgroundDark),
        horizontalAlignment = Alignment.Start
    ) {
        // ── Logo Secció Superior ──────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF111111), BackgroundDark)
                    )
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(id = R.drawable.logo),
                contentDescription = "Logo",
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .height(40.dp),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit
            )
        }

        Spacer(Modifier.height(16.dp))

        // ── Llista d'ítems de navegació ───────────────────────────────────────
        items.forEach { item ->
            val selected = currentRoute == item.route
            NavigationIconButton(
                item = item,
                selected = selected,
                onClick = {
                    if (currentRoute != item.route) {
                        navController.navigate(item.route) {
                            // Evita acumular instàncies a la pila de navegació
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    }
                }
            )
        }

        Spacer(Modifier.weight(1f))

        // ── Estat de Sincronització de l'EPG ──────────────────────────────────
        if (isSyncing) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Text(
                    text = "Carregant la programació",
                    fontSize = 8.sp,
                    color = Color.White.copy(alpha = 0.7f),
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp)),
                    color = Color(0xFFD4AF37),
                    trackColor = Color.White.copy(alpha = 0.1f)
                )
            }
        }

        // ── Footer / Crèdits ──────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "Aplicació desenvolupada per XESC",
                fontSize = 8.sp,
                color = NavIconInactive,
                lineHeight = 12.sp
            )
        }
    }
}

/**
 * Botó individual de navegació amb gestió d'estat de focus i selecció.
 */
@Composable
fun NavigationIconButton(
    item: NavigationItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null, // Eliminem el ripple per a una experiència més neta en TV
                onClick = onClick
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Barra indicadora lateral (Visible si està seleccionat o té el focus)
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(42.dp)
                .background(
                    when {
                        isFocused -> Color.White
                        selected -> Color(0xFFD4AF37)
                        else -> Color.Transparent
                    }
                )
        )

        Spacer(Modifier.width(7.dp))

        // Icona del menú
        Icon(
            imageVector = item.icon,
            contentDescription = item.title,
            tint = when {
                isFocused -> Color(0xFFB2B2B2)
                selected -> Color(0xFFD4AF37)
                else -> NavIconInactive
            },
            modifier = Modifier.size(20.dp)
        )

        Spacer(Modifier.width(6.dp))

        // Text del menú
        Text(
            text = item.title,
            fontSize = 15.sp,
            fontWeight = if (selected || isFocused) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                isFocused -> Color(0xFFB2B2B2)
                selected -> Color(0xFFD4AF37)
                else -> NavIconInactive
            },
            maxLines = 1
        )
    }
}

/**
 * Model de dades per als ítems de navegació.
 */
data class NavigationItem(val title: String, val route: String, val icon: ImageVector)
