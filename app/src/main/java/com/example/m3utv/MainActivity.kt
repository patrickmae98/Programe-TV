package com.example.m3utv

import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF101620)) {
                    App(applicationContext)
                }
            }
        }
    }
}

@Composable
fun App(ctx: Context) {
    val prefs = remember { ctx.getSharedPreferences("m3utv", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    var url by remember { mutableStateOf(prefs.getString("url", "") ?: "") }
    var channels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var playingList by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var playingIndex by remember { mutableIntStateOf(-1) }

    fun load(u: String) {
        scope.launch {
            loading = true
            error = null
            try {
                val list = withContext(Dispatchers.IO) { M3u.parse(M3u.download(u.trim())) }
                if (list.isEmpty()) {
                    error = "La lista no contiene canales válidos."
                } else {
                    channels = list
                    prefs.edit().putString("url", u.trim()).apply()
                }
            } catch (e: Exception) {
                error = "No se pudo cargar la lista: ${e.message}"
            }
            loading = false
        }
    }

    val playlistFile = remember { File(ctx.filesDir, "playlist.m3u") }

    fun loadText(text: String, save: Boolean) {
        scope.launch {
            loading = true
            error = null
            try {
                val list = withContext(Dispatchers.IO) { M3u.parse(text) }
                if (list.isEmpty()) {
                    error = "La lista no contiene canales válidos."
                } else {
                    channels = list
                    if (save) withContext(Dispatchers.IO) {
                        playlistFile.writeText(text)
                        prefs.edit().putString("url", "").apply()
                    }
                }
            } catch (e: Exception) {
                error = "No se pudo leer la lista: ${e.message}"
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        if (url.isNotBlank()) {
            load(url)
        } else if (playlistFile.exists()) {
            loadText(withContext(Dispatchers.IO) { playlistFile.readText() }, save = false)
        }
    }

    val showSetup = channels.isEmpty() && playingIndex < 0
    var address by remember { mutableStateOf<String?>(null) }
    DisposableEffect(showSetup) {
        if (showSetup) {
            val server = LocalServer(
                onUrl = { u -> scope.launch { url = u; load(u) } },
                onText = { t -> scope.launch { loadText(t, save = true) } }
            )
            address = server.start()
            onDispose { server.stop(); address = null }
        } else {
            onDispose { }
        }
    }

    when {
        playingIndex >= 0 -> PlayerScreen(
            list = playingList,
            startIndex = playingIndex,
            onExit = { playingIndex = -1 }
        )
        channels.isEmpty() -> SetupScreen(
            url = url,
            onUrlChange = { url = it },
            loading = loading,
            error = error,
            address = address,
            onLoad = { load(url) }
        )
        else -> BrowserScreen(
            channels = channels,
            onPlay = { list, i -> playingList = list; playingIndex = i },
            onChangeList = { channels = emptyList() }
        )
    }
}

@Composable
fun SetupScreen(
    url: String,
    onUrlChange: (String) -> Unit,
    loading: Boolean,
    error: String?,
    address: String?,
    onLoad: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().padding(64.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("M3U TV", fontSize = 40.sp)
        Spacer(Modifier.height(8.dp))
        Text("Introduce la URL de tu lista M3U", fontSize = 18.sp, color = Color.LightGray)
        if (address != null) {
            Spacer(Modifier.height(16.dp))
            Text("O envíala desde tu móvil (misma wifi) abriendo:", fontSize = 16.sp, color = Color.LightGray)
            Text(address, fontSize = 28.sp, color = Color(0xFF8C9EFF))
        }
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            singleLine = true,
            label = { Text("https://.../lista.m3u") },
            modifier = Modifier.fillMaxWidth(0.7f)
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onLoad, enabled = !loading && url.isNotBlank()) {
            Text(if (loading) "Cargando..." else "Cargar lista")
        }
        if (error != null) {
            Spacer(Modifier.height(16.dp))
            Text(error, color = Color(0xFFFF8A80))
        }
    }
}

@Composable
fun BrowserScreen(
    channels: List<Channel>,
    onPlay: (List<Channel>, Int) -> Unit,
    onChangeList: () -> Unit
) {
    val groups = remember(channels) { listOf("Todos") + channels.map { it.group }.distinct() }
    var selected by remember { mutableStateOf("Todos") }
    val visible = remember(channels, selected) {
        if (selected == "Todos") channels else channels.filter { it.group == selected }
    }

    Row(Modifier.fillMaxSize().padding(24.dp)) {
        LazyColumn(Modifier.weight(0.3f).fillMaxHeight()) {
            item {
                FocusItem("⚙ Cambiar lista", false, onChangeList)
                Spacer(Modifier.height(8.dp))
            }
            items(groups) { g ->
                FocusItem(g, selected == g) { selected = g }
            }
        }
        Spacer(Modifier.width(24.dp))
        LazyColumn(Modifier.weight(0.7f).fillMaxHeight()) {
            items(visible.size) { i ->
                val ch = visible[i]
                FocusItem(
                    text = ch.name,
                    selected = false,
                    onClick = { onPlay(visible, i) },
                    logo = ch.logo
                )
            }
        }
    }
}

@Composable
fun FocusItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    logo: String? = null
) {
    var focused by remember { mutableStateOf(false) }
    val bg = when {
        focused -> Color(0xFF3D5AFE)
        selected -> Color(0x553D5AFE)
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .onFocusChanged { focused = it.isFocused }
            .background(bg)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (logo != null) {
            AsyncImage(model = logo, contentDescription = null, modifier = Modifier.size(40.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, fontSize = 18.sp, maxLines = 1)
    }
}

@Composable
fun PlayerScreen(list: List<Channel>, startIndex: Int, onExit: () -> Unit) {
    val ctx = LocalContext.current
    var index by remember { mutableIntStateOf(startIndex) }
    val player = remember { ExoPlayer.Builder(ctx).build() }

    DisposableEffect(Unit) { onDispose { player.release() } }

    LaunchedEffect(index) {
        player.setMediaItem(MediaItem.fromUri(list[index].url))
        player.prepare()
        player.playWhenReady = true
    }

    BackHandler(onBack = onExit)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                val k = ev.nativeKeyEvent
                if (k.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (k.keyCode) {
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                        index = (index + 1) % list.size; true
                    }
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                        index = (index - 1 + list.size) % list.size; true
                    }
                    else -> false
                }
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = true
                    keepScreenOn = true
                }
            }
        )
        Text(
            list[index].name,
            modifier = Modifier.align(Alignment.TopStart).padding(24.dp),
            fontSize = 20.sp
        )
    }
}
