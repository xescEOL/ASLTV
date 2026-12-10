package com.xesc.asltv

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import com.xesc.asltv.acestream.ExternalEnginePackages
import com.xesc.asltv.acestream.InstalledExternalEngine
import com.xesc.asltv.data.repository.ChannelRepository
import com.xesc.asltv.ui.navigation.NavGraph
import com.xesc.asltv.ui.components.*
import com.xesc.asltv.ui.themes.*
import com.xesc.asltv.utils.DeviceDetector
import com.xesc.asltv.warp.WarpTunnelManager
import dagger.hilt.android.AndroidEntryPoint
import com.xesc.asltv.ui.navigation.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject
import com.xesc.asltv.data.model.AppUpdate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.gestures.animateScrollBy
import kotlinx.coroutines.launch

/**
 * Activitat principal de l'aplicació ASL TV.
 * Gestiona la navegació, les actualitzacions de fons i els diàlegs d'informació global.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    
    @Inject
    lateinit var channelRepository: ChannelRepository

    private var navController: NavController? = null

    companion object {
        // Estat global per controlar si el reproductor ocupa tota la pantalla
        var isPlayerFullScreen by mutableStateOf(false)
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isTV = DeviceDetector.isAndroidTV(this)
        val appContext = applicationContext

        // Només en obrir l'app: si el túnel està activat i no hi ha cap VPN
        // externa, s'inicia el wireproxy selectiu. No es comprova per canal.
        WarpTunnelManager.startIfEnabled()

        setContent {
            AceStreamTVTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    val currentNavController = rememberNavController()
                    navController = currentNavController

                    var showInfoDialog by remember { mutableStateOf(false) }
                    var infoMessage by remember { mutableStateOf("") }
                    val pendingUpdate = remember { mutableStateOf<AppUpdate?>(null) }

                    var externalEngines by remember {
                        mutableStateOf<List<InstalledExternalEngine>>(emptyList())
                    }
                    var showExternalEngineDialog by remember { mutableStateOf(false) }
                    var uninstallQueue by remember { mutableStateOf<List<String>>(emptyList()) }
                    var activeUninstall by remember { mutableStateOf<String?>(null) }

                    val uninstallLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartActivityForResult()
                    ) {
                        val target = activeUninstall
                        activeUninstall = null
                        val stillInstalled = target != null &&
                                ExternalEnginePackages.isInstalled(appContext, target)

                        if (stillInstalled) {
                            // L'usuari ha cancel·lat la desinstal·lació: no insistim
                            // dins d'aquesta sessió.
                            uninstallQueue = emptyList()
                            showExternalEngineDialog = false
                        } else {
                            val remaining = uninstallQueue.drop(1)
                            uninstallQueue = remaining
                            if (remaining.isEmpty()) {
                                val left = ExternalEnginePackages.detect(appContext)
                                externalEngines = left
                                showExternalEngineDialog = left.isNotEmpty()
                            }
                        }
                    }

                    // Comprovació silenciosa a cada arrencada de l'activitat.
                    LaunchedEffect(Unit) {
                        val detected = withContext(Dispatchers.IO) {
                            ExternalEnginePackages.detect(appContext)
                        }
                        if (detected.isNotEmpty()) {
                            externalEngines = detected
                            showExternalEngineDialog = true
                        }
                    }

                    // Desinstal·la els motors detectats un rere l'altre, amb la
                    // confirmació del sistema per a cada paquet.
                    LaunchedEffect(uninstallQueue, activeUninstall) {
                        if (activeUninstall == null && uninstallQueue.isNotEmpty()) {
                            val next = uninstallQueue.first()
                            activeUninstall = next
                            try {
                                uninstallLauncher.launch(
                                    Intent(Intent.ACTION_DELETE, Uri.parse("package:$next"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (_: Exception) {
                                activeUninstall = null
                                uninstallQueue = emptyList()
                                showExternalEngineDialog = false
                            }
                        }
                    }

                    // Gestió d'Intents externs (p. ex. obrir un enllaç de video)
                    LaunchedEffect(Unit) {
                        intent?.let { handleIntent(it) }
                    }

                    // Procés d'inicialització: Refresc de llistes -> MsgInfo -> AppUpdate
                    LaunchedEffect(Unit) {
                        try {
                            val lists = channelRepository.getAllSavedLists().first()
                            lists.forEach { list ->
                                try {
                                    channelRepository.refreshList(list.userUrl, force = true)
                                } catch (_: Exception) {
                                    // Ignorem errors individuals de llista per no bloquejar l'inici
                                }
                            }
                            
                            // Comprovem si hi ha un missatge informatiu del servidor
                            val msg = channelRepository.getMsgInfo()
                            if (!msg.isNullOrBlank()) {
                                infoMessage = msg
                                showInfoDialog = true
                            }

                            // Comprovem si hi ha una actualització de l'app disponible
                            val appUpdate = channelRepository.checkForAppUpdate()
                            if (appUpdate != null) {
                                if (!showInfoDialog) {
                                    saveUpdateToPrefs(appUpdate)
                                } else {
                                    // Si hi ha un msginfo, guardem l'update per mostrar-la després
                                    pendingUpdate.value = appUpdate
                                }
                            }
                        } catch (e: Exception) {
                            // Error silenciós en release per no degradar l'experiència d'usuari
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            // Navegació lateral (oculta en mode FullScreen)
                            if (!isPlayerFullScreen) {
                                SideNav(navController = currentNavController, isTV = isTV)
                            }
                            // Graf de navegació principal
                            NavGraph(navController = currentNavController, isTV = isTV)
                        }

                        // Rellotge superior dret
                        if (!isPlayerFullScreen) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 14.dp, end = 18.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = currentTime(),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    letterSpacing = 1.sp
                                )
                            }
                        }

                        // Diàleg modal d'informació prioritària
                        if (showInfoDialog) {
                            InfoDialog(
                                message = infoMessage,
                                onDismiss = {
                                    showInfoDialog = false
                                    // Si hi havia una actualització pendent, la processem ara
                                    pendingUpdate.value?.let { 
                                        saveUpdateToPrefs(it)
                                    }
                                }
                            )
                        }

                        // Avís d'inici per desinstal·lar motors externs.
                        if (showExternalEngineDialog && !showInfoDialog &&
                            externalEngines.isNotEmpty()
                        ) {
                            ExternalEngineDialog(
                                engines = externalEngines,
                                onLater = { showExternalEngineDialog = false },
                                onUninstall = {
                                    showExternalEngineDialog = false
                                    uninstallQueue = externalEngines.map { it.packageName }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Composable que gestiona l'estat del rellotge en temps real.
     */
    @Composable
    private fun currentTime(): String {
        var time by remember { mutableStateOf(getFormattedTime()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(1000)
                time = getFormattedTime()
            }
        }
        return time
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * Gestiona els Intents per reproduir URLs directes.
     */
    private fun handleIntent(intent: Intent) {
        val action = intent.action
        val data: Uri? = intent.data
        if (Intent.ACTION_VIEW == action && data != null) {
            val url = data.toString()
            navController?.navigate(Screen.Player.createRoute(url)) {
                popUpTo(Screen.Channels.route) { inclusive = false }
                launchSingleTop = true
            }
        }
    }

    private fun getFormattedTime(): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    /**
     * Guarda la informació de l'actualització per ser processada per la pantalla de paràmetres.
     */
    private fun saveUpdateToPrefs(appUpdate: AppUpdate) {
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        prefs.edit()
            .putString("app_update_version", appUpdate.version)
            .putString("app_update_description", appUpdate.description)
            .putString("app_update_url", appUpdate.url)
            .apply()
    }

    /**
     * Finestra modal d'informació obligatòria per a l'usuari (TV Optimized).
     */
    @Composable
    fun InfoDialog(message: String, onDismiss: () -> Unit) {
        val buttonFocusRequester = remember { FocusRequester() }
        val textFocusRequester = remember { FocusRequester() }
        val scrollState = rememberScrollState()
        val coroutineScope = rememberCoroutineScope()
        var isTextFocused by remember { mutableStateOf(false) }

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = true,
                dismissOnClickOutside = false
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.95f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .fillMaxHeight(0.85f),
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF1A1A1A),
                    border = androidx.compose.foundation.BorderStroke(2.dp, AccentGold.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .padding(32.dp)
                            .fillMaxSize()
                    ) {
                        Text(
                            text = "INFORMACIÓ",
                            color = AccentGold,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp
                        )
                        
                        Spacer(modifier = Modifier.height(20.dp))
                        
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .onFocusChanged { isTextFocused = it.isFocused }
                                .focusRequester(textFocusRequester)
                                .focusable()
                                .onKeyEvent { keyEvent ->
                                    if (keyEvent.type == KeyEventType.KeyDown) {
                                        when (keyEvent.key) {
                                            Key.DirectionDown -> {
                                                if (scrollState.value < scrollState.maxValue) {
                                                    coroutineScope.launch {
                                                        scrollState.animateScrollBy(350f)
                                                    }
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            Key.DirectionUp -> {
                                                if (scrollState.value > 0) {
                                                    coroutineScope.launch {
                                                        scrollState.animateScrollBy(-350f)
                                                    }
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            else -> false
                                        }
                                    } else false
                                }
                                .verticalScroll(scrollState)
                                .border(
                                    width = 2.dp,
                                    color = if (isTextFocused) AccentGold.copy(alpha = 0.4f) else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .background(
                                    if (isTextFocused) Color.White.copy(alpha = 0.05f) else Color.Transparent,
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(12.dp)
                        ) {
                            Text(
                                text = parseHtmlTags(message),
                                color = Color.White,
                                fontSize = 19.sp,
                                lineHeight = 32.sp
                            )
                        }
                        
                        Spacer(modifier = Modifier.height(24.dp))
                        
                        PrimaryButton(
                            text = "TANCAR",
                            onClick = onDismiss,
                            modifier = Modifier
                                .align(Alignment.End)
                                .focusRequester(buttonFocusRequester)
                        )
                    }
                }
            }
            
            LaunchedEffect(Unit) {
                delay(500)
                try { 
                    textFocusRequester.requestFocus() 
                } catch (_: Exception) {
                    buttonFocusRequester.requestFocus()
                }
            }
        }
    }

    private fun parseHtmlTags(text: String): AnnotatedString {
        val normalizedText = text.replace("/n", "\n")
        return buildAnnotatedString {
            val parts = normalizedText.split("<b>", "</b>")
            parts.forEachIndexed { index, part ->
                if (index % 2 != 0) {
                    withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(part)
                    }
                } else {
                    append(part)
                }
            }
        }
    }
}
