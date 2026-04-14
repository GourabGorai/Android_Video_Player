package com.example.myapplication

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.ui.PlayerView
import com.example.myapplication.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class VideoFolder(val name: String, val id: String, val videoCount: Int)
data class VideoFile(val id: Long, val name: String, val uri: Uri, val duration: Long)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                MainScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(mainViewModel: MainViewModel = viewModel()) {
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var lastPlaybackPosition by remember { mutableStateOf(0L) }
    val subtitleText by mainViewModel.subtitleText.collectAsState()
    val statusText by mainViewModel.statusText.collectAsState()
    var isFullScreen by remember { mutableStateOf(false) }
    val context = LocalContext.current

    var folders by remember { mutableStateOf<List<VideoFolder>>(emptyList()) }
    var selectedFolder by remember { mutableStateOf<VideoFolder?>(null) }
    var videosInFolder by remember { mutableStateOf<List<VideoFile>>(emptyList()) }
    var hasPermission by remember { mutableStateOf(false) }
    var isScanning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val sharedPrefs = remember { context.getSharedPreferences("video_prefs", Context.MODE_PRIVATE) }
    var lastVideoUriString by remember { mutableStateOf(sharedPrefs.getString("last_video_uri", null)) }
    var lastVideoPosition by remember { mutableStateOf(sharedPrefs.getLong("last_video_pos", 0L)) }
    var lastVideoName by remember { mutableStateOf(sharedPrefs.getString("last_video_name", "")) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasPermission = isGranted
        if (isGranted) {
            scope.launch {
                isScanning = true
                folders = withContext(Dispatchers.IO) { queryVideoFolders(context) }
                isScanning = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
            hasPermission = true
        } else {
            permissionLauncher.launch(permission)
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            isScanning = true
            folders = withContext(Dispatchers.IO) { queryVideoFolders(context) }
            isScanning = false
        }
    }

    BackHandler(enabled = isFullScreen || selectedFolder != null || videoUri != null) {
        if (isFullScreen) {
            isFullScreen = false
        } else if (videoUri != null) {
            videoUri = null
            mainViewModel.cancelAllRequests()
        } else if (selectedFolder != null) {
            selectedFolder = null
        }
    }

    // Handle Orientation and System Bars for Fullscreen
    LaunchedEffect(isFullScreen) {
        val activity = context as? Activity ?: return@LaunchedEffect
        val window = activity.window
        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        
        if (isFullScreen) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
            windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            windowInsetsController.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Scaffold(
        topBar = {
            if (!isFullScreen && (selectedFolder != null || videoUri != null)) {
                Surface(tonalElevation = 3.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            if (videoUri != null) {
                                videoUri = null
                                mainViewModel.cancelAllRequests()
                            } else {
                                selectedFolder = null
                            }
                        }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                        }
                        Text(
                            text = if (videoUri != null) "Playing Video" else selectedFolder?.name ?: "Folders",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize()
    ) { innerPadding ->
        Column(modifier = Modifier.padding(if (isFullScreen) PaddingValues(0.dp) else innerPadding).fillMaxSize()) {
            if (isScanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (!hasPermission) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Permission required to access videos")
                    }
                } else if (videoUri == null) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (selectedFolder == null) {
                            // Folder List
                            if (lastVideoUriString != null) {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp)
                                        .clickable {
                                            videoUri = lastVideoUriString?.toUri()
                                            lastPlaybackPosition = lastVideoPosition
                                        },
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Continue Watching", style = MaterialTheme.typography.titleMedium)
                                        Text(lastVideoName ?: "Last Video", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("At ${formatDuration(lastVideoPosition)}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }

                            Text("Folders with videos > 25 mins", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                            
                            if (folders.isEmpty() && !isScanning) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("No long videos found")
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Button(onClick = { 
                                            scope.launch {
                                                isScanning = true
                                                folders = withContext(Dispatchers.IO) { queryVideoFolders(context) }
                                                isScanning = false
                                            }
                                        }) {
                                            Text("Refresh")
                                        }
                                    }
                                }
                            }

                            LazyColumn {
                                items(folders) { folder ->
                                    ListItem(
                                        headlineContent = { Text(folder.name) },
                                        supportingContent = { Text("${folder.videoCount} long videos") },
                                        leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
                                        modifier = Modifier.clickable {
                                            selectedFolder = folder
                                            scope.launch {
                                                isScanning = true
                                                videosInFolder = withContext(Dispatchers.IO) { queryVideosInFolder(context, folder.id) }
                                                isScanning = false
                                            }
                                        }
                                    )
                                }
                            }
                        } else {
                            // Video List
                            Text("Videos in ${selectedFolder?.name}", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                            LazyColumn {
                                items(videosInFolder) { video ->
                                    ListItem(
                                        headlineContent = { Text(video.name) },
                                        supportingContent = { Text(formatDuration(video.duration)) },
                                        leadingContent = { Icon(Icons.Default.Movie, contentDescription = null) },
                                        modifier = Modifier.clickable {
                                            videoUri = video.uri
                                            lastPlaybackPosition = 0L
                                            // Save as last video
                                            sharedPrefs.edit().apply {
                                                putString("last_video_uri", video.uri.toString())
                                                putString("last_video_name", video.name)
                                                apply()
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Video Player UI
                    Box(modifier = Modifier.fillMaxSize()) {
                        VideoPlayer(
                            uri = videoUri!!, 
                            mainViewModel = mainViewModel,
                            startPosition = lastPlaybackPosition,
                            onFullScreenToggle = { isFullScreen = !isFullScreen },
                            onProgress = { pos ->
                                sharedPrefs.edit().putLong("last_video_pos", pos).apply()
                                lastVideoPosition = pos
                            }
                        )
                        
                        // Subtitle Overlay
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = if (isFullScreen) 48.dp else 96.dp)
                                .fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (!isFullScreen) {
                                Text(
                                    text = statusText,
                                    color = Color.LightGray,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier
                                        .background(Color.Black.copy(alpha = 0.5f))
                                        .padding(4.dp)
                                )
                            }
                            if (subtitleText.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = subtitleText,
                                    color = Color.White,
                                    style = if (isFullScreen) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier
                                        .background(Color.Black.copy(alpha = 0.7f))
                                        .padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun queryVideoFolders(context: Context): List<VideoFolder> {
    val foldersMap = mutableMapOf<String, VideoFolder>()
    val projection = arrayOf(
        MediaStore.Video.Media.BUCKET_ID,
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.DATA
    )

    try {
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
            val nameIndex = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val durationIndex = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
            val dataIndex = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
            
            android.util.Log.d("VideoScan", "MediaStore found ${cursor.count} total videos")
            
            while (cursor.moveToNext()) {
                val duration = if (durationIndex != -1) cursor.getLong(durationIndex) else 0L
                val path = if (dataIndex != -1) cursor.getString(dataIndex) ?: "" else ""
                
                // Be very lenient: include if duration > 25 mins OR duration is 0 (not indexed yet)
                val isLong = duration >= (25 * 60 * 1000) || duration == 0L 
                
                if (isLong) {
                    val bucketId = if (idIndex != -1) cursor.getString(idIndex) ?: "root" else "root"
                    val bucketName = if (nameIndex != -1) cursor.getString(nameIndex) ?: "Internal Storage" else "Internal Storage"
                    
                    val existing = foldersMap[bucketId]
                    if (existing == null) {
                        foldersMap[bucketId] = VideoFolder(name = bucketName, id = bucketId, videoCount = 1)
                    } else {
                        foldersMap[bucketId] = existing.copy(videoCount = existing.videoCount + 1)
                    }
                }
            }
        }
    } catch (e: Exception) {
        android.util.Log.e("MainActivity", "Error querying folders", e)
    }

    if (foldersMap.isEmpty()) {
        android.util.Log.w("VideoScan", "No folders found in MediaStore. Force rescanning common paths...")
        val moviesDir = File("/storage/emulated/0/Movies")
        val downloadDir = File("/storage/emulated/0/Download")
        val rootDir = File("/storage/emulated/0/")
        
        listOf(moviesDir, downloadDir, rootDir).forEach { dir ->
            if (dir.exists()) {
                android.media.MediaScannerConnection.scanFile(context, arrayOf(dir.absolutePath), null, null)
            }
        }
    }

    return foldersMap.values.toList().sortedBy { it.name }
}

private fun queryVideosInFolder(context: Context, bucketId: String): List<VideoFile> {
    val videos = mutableListOf<VideoFile>()
    val projection = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION
    )
    
    val selection = if (bucketId == "root") {
        "${MediaStore.Video.Media.BUCKET_ID} IS NULL"
    } else {
        "${MediaStore.Video.Media.BUCKET_ID} = ?"
    }
    val selectionArgs = if (bucketId == "root") null else arrayOf(bucketId)

    context.contentResolver.query(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        projection,
        selection,
        selectionArgs,
        "${MediaStore.Video.Media.DISPLAY_NAME} ASC"
    )?.use { cursor ->
        val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
        val durationIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idIndex)
            val name = cursor.getString(nameIndex)
            val duration = cursor.getLong(durationIndex)
            val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
            videos.add(VideoFile(id, name, uri, duration))
        }
    }
    return videos
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    uri: Uri, 
    mainViewModel: MainViewModel, 
    startPosition: Long,
    onFullScreenToggle: () -> Unit,
    onProgress: (Long) -> Unit
) {
    val context = LocalContext.current
    val cacheDir = context.cacheDir
    val lifecycleOwner = LocalLifecycleOwner.current

    val exoPlayer = remember(uri) {
        val subtitleAudioProcessor = SubtitleAudioProcessor { chunk, sampleRate, channelCount ->
            mainViewModel.processAudioChunk(chunk, sampleRate, channelCount, cacheDir)
        }

        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(subtitleAudioProcessor))
                    .build()
            }
        }

        val player = ExoPlayer.Builder(context, renderersFactory)
            .setSeekBackIncrementMs(10000)
            .setSeekForwardIncrementMs(10000)
            .build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            setSeekParameters(SeekParameters.CLOSEST_SYNC)
            prepare()
            seekTo(startPosition)
            playWhenReady = true
        }
        player
    }

    // Explicitly handle seek buttons in the UI or let ExoPlayer handle it
    // For MKV files with seek issues, we might need to ensure the PlayerView is configured correctly
    
    val scope = rememberCoroutineScope()

    LaunchedEffect(exoPlayer) {
        // Increments are set in Builder
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            onProgress(exoPlayer.currentPosition)
            delay(1000)
        }
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    exoPlayer.pause()
                    mainViewModel.cancelAllRequests()
                }
                Lifecycle.Event.ON_RESUME -> {
                    exoPlayer.play()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
            mainViewModel.cancelAllRequests()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                    PlayerView(context).apply {
                        player = exoPlayer
                        useController = true
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        setShowFastForwardButton(true)
                        setShowRewindButton(true)
                        controllerAutoShow = true
                        controllerHideOnTouch = true
                        
                        setFullscreenButtonClickListener {
                            onFullScreenToggle()
                        }
                    }
            },
            update = {
                it.player = exoPlayer
            },
            modifier = Modifier.fillMaxSize()
        )

        // Custom Overlay for Seek Buttons if standard ones fail for MKV
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .padding(horizontal = 48.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SeekButton(icon = Icons.Default.FastRewind) {
                val newPos = (exoPlayer.currentPosition - 10000).coerceAtLeast(0)
                exoPlayer.seekTo(newPos)
            }
            
            SeekButton(icon = Icons.Default.FastForward) {
                val newPos = (exoPlayer.currentPosition + 10000).coerceAtMost(exoPlayer.duration)
                exoPlayer.seekTo(newPos)
            }
        }
    }
}

@Composable
fun SeekButton(icon: ImageVector, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .size(56.dp)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.3f)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}
