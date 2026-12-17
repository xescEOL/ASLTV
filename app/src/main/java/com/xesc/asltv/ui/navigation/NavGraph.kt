package com.xesc.asltv.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.xesc.asltv.ui.screens.apk.ApksScreen
import com.xesc.asltv.ui.screens.channels.ChannelsScreen
import com.xesc.asltv.ui.screens.player.PlayerScreen
import com.xesc.asltv.ui.screens.settings.SettingsScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument

/**
 * Graf de navegació principal de l'aplicació.
 * Defineix totes les rutes i les pantalles corresponents de l'app.
 *
 * @param navController Controlador de navegació de Jetpack Compose.
 * @param isTV Indica si l'aplicació s'està executant en un dispositiu Android TV.
 */
@Composable
fun NavGraph(navController: NavHostController, isTV: Boolean) {
    NavHost(navController, startDestination = Screen.Channels.route) {
        // Pantalla principal de llistat de canals i categories
        composable(Screen.Channels.route) {
            ChannelsScreen(navController = navController, isTV = isTV)
        }
        
        // Pantalla de descàrrega d'aplicacions complementàries (AceStream, etc.)
        composable(Screen.Apks.route) {
            ApksScreen(navController = navController, isTV = isTV)
        }
        
        // Pantalla de configuració i gestió de llistes
        composable(Screen.Settings.route) {
            SettingsScreen(navController = navController, isTV = isTV)
        }
        
        // Pantalla del reproductor de vídeo
        composable(
            route = Screen.Player.route,
            arguments = listOf(
                navArgument("url") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("logo") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("source") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("signal") { type = NavType.IntType; defaultValue = 0 }
            )
        ) { backStackEntry ->
            val url = backStackEntry.arguments?.getString("url") ?: ""
            val name = backStackEntry.arguments?.getString("name")
            val logo = backStackEntry.arguments?.getString("logo")
            val source = backStackEntry.arguments?.getString("source")
            val signal = backStackEntry.arguments?.getInt("signal", 0)?.takeIf { it > 0 }

            PlayerScreen(
                url = url,
                initialName = name,
                initialLogo = logo,
                initialSource = source,
                initialSignalNumber = signal,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
