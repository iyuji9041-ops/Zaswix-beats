package dev.lelonio.square.ui.lockscreen

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.LockSimple
import com.adamglin.phosphoricons.fill.Pause
import com.adamglin.phosphoricons.fill.Play
import com.adamglin.phosphoricons.fill.SkipBack
import com.adamglin.phosphoricons.fill.SkipForward
import com.adamglin.phosphoricons.regular.CaretUp
import dev.lelonio.square.R
import dev.lelonio.square.SquareApplication
import dev.lelonio.square.backend.lyrics.LyricsLibrary
import dev.lelonio.square.data.Lyrics
import dev.lelonio.square.data.PreferencesStore
import dev.lelonio.square.playback.PlaybackService
import dev.lelonio.square.ui.components.AmbientArtworkBackground
import dev.lelonio.square.ui.library.formatDuration
import dev.lelonio.square.ui.player.ClassicLyricsView
import dev.lelonio.square.ui.player.LyricsView
import dev.lelonio.square.ui.player.PlaybackState
import dev.lelonio.square.ui.player.rememberPlaybackState
import dev.lelonio.square.ui.player.rememberPositionMs
import dev.lelonio.square.ui.theme.ChosenTheme
import dev.lelonio.square.ui.theme.rememberArtworkColor
import kotlin.math.roundToInt

@UnstableApi
class LockscreenActivity : ComponentActivity() {

    private var controller by mutableStateOf<MediaController?>(null)

    private val userPresentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                // Device was unlocked: close lockscreen lyrics immediately
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Show over keyguard & turn screen on
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }

        // Apply wallpaper window flag if wallpaper mode is preferred
        val app = application as SquareApplication
        val isWallpaper = app.preferences.lockscreenBackground.value == PreferencesStore.LockscreenBackground.WALLPAPER
        if (isWallpaper) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        }

        enableEdgeToEdge()

        // Handle back press to exit lockscreen activity smoothly
        onBackPressedDispatcher.addCallback(this) {
            finish()
        }

        setContent {
            ChosenTheme {
                LockscreenRoot(
                    controller = controller,
                    onUnlock = ::unlockAndDismiss,
                    onPauseAndDismiss = {
                        controller?.pause()
                        finish()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && !km.isKeyguardLocked) {
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        ContextCompat.registerReceiver(
            this,
            userPresentReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            controller = runCatching { future.get() }.getOrNull()
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(userPresentReceiver) }
        controller?.release()
        controller = null
    }

    fun unlockAndDismiss() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    finish()
                }
                override fun onDismissCancelled() {
                    // Stays on lockscreen
                }
                override fun onDismissError() {
                    finish()
                }
            }) ?: finish()
        } else {
            finish()
        }
    }
}

@Composable
private fun LockscreenRoot(
    controller: MediaController?,
    onUnlock: () -> Unit,
    onPauseAndDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = remember(context) { context.applicationContext as SquareApplication }
    val playback by rememberPlaybackState(controller)
    val positionMs = rememberPositionMs(controller, playback.isPlaying)

    val backgroundMode by app.preferences.lockscreenBackground.collectAsStateWithLifecycle()
    val lyricsStyle by app.preferences.lyricsStyle.collectAsStateWithLifecycle()

    var lyrics by remember(playback.mediaId) { mutableStateOf<Lyrics?>(null) }
    var loadingLyrics by remember(playback.mediaId) { mutableStateOf(true) }

    LaunchedEffect(playback.mediaId, playback.title) {
        val uri = playback.mediaId
        val title = playback.title
        if (uri.isNullOrEmpty() || title.isEmpty()) return@LaunchedEffect

        loadingLyrics = true
        lyrics = runCatching {
            app.activeBackend.lyrics(
                uri = uri,
                title = title,
                artist = playback.artist,
                durationMs = playback.durationMs,
            )
        }.getOrNull()
        loadingLyrics = false
    }

    LaunchedEffect(playback.mediaId) {
        LyricsLibrary.upgrades.collect { (uri, better) ->
            if (uri == playback.mediaId) {
                lyrics = better
            }
        }
    }

    // Vertical drag gesture to unlock
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dragOffsetY.roundToInt().coerceAtMost(0)) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragOffsetY < -140f) {
                            onUnlock()
                        } else {
                            dragOffsetY = 0f
                        }
                    },
                    onDragCancel = { dragOffsetY = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragOffsetY += dragAmount
                    },
                )
            },
    ) {
        // Background layer
        if (backgroundMode == PreferencesStore.LockscreenBackground.BLURRED_ART) {
            val artworkColor by rememberArtworkColor(playback.artworkUrl)
            AmbientArtworkBackground(
                artworkModel = playback.artworkUrl,
                tone = artworkColor ?: Color.Black,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
            )
        } else {
            // Wallpaper mode with translucent gradient scrim for maximum readability
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.40f),
                                Color.Black.copy(alpha = 0.60f),
                            ),
                        ),
                    ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top Header: Lock icon & Song Info
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    PhosphorIcons.Fill.LockSimple,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = playback.title.ifEmpty { stringResource(R.string.app_name) },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (playback.artist.isNotEmpty()) {
                    Text(
                        text = " · ${playback.artist}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Middle Section: Synchronized Scrolling Lyrics
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loadingLyrics -> {
                        CircularProgressIndicator(
                            color = Color.White.copy(alpha = 0.7f),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    lyrics != null -> {
                        if (lyricsStyle == PreferencesStore.LyricsStyle.CLASSIC) {
                            ClassicLyricsView(
                                lyrics = lyrics!!,
                                positionMs = positionMs,
                                onSeek = { pos -> controller?.seekTo(pos) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            LyricsView(
                                lyrics = lyrics!!,
                                positionMs = positionMs,
                                isPlaying = playback.isPlaying,
                                onSeek = { pos -> controller?.seekTo(pos) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.no_lyrics),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.6f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // Bottom Section: Frosted Liquid Glass Controls & Swipe Hint
            LockscreenBottomBar(
                playback = playback,
                positionMs = positionMs.value,
                onPrevious = { controller?.seekToPreviousMediaItem() },
                onTogglePlay = {
                    if (playback.isPlaying) {
                        onPauseAndDismiss()
                    } else {
                        controller?.play()
                    }
                },
                onNext = { controller?.seekToNextMediaItem() },
                onUnlock = onUnlock,
            )
        }
    }
}

@Composable
private fun LockscreenBottomBar(
    playback: PlaybackState,
    positionMs: Long,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onUnlock: () -> Unit,
) {
    val duration = playback.durationMs.coerceAtLeast(1L)
    val progress = (positionMs.toFloat() / duration).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Frosted Glass Floating Card
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.Black.copy(alpha = 0.38f),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Seek progress bar
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.2f),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        formatDuration(positionMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.6f),
                    )
                    Text(
                        formatDuration(duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.6f),
                    )
                }

                Spacer(Modifier.height(8.dp))

                // Media Controls Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onPrevious,
                        enabled = playback.hasPrevious,
                    ) {
                        Icon(
                            PhosphorIcons.Fill.SkipBack,
                            contentDescription = stringResource(R.string.previous),
                            tint = if (playback.hasPrevious) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    // Circular Glass Play/Pause Button
                    // Pressing pause stops music and instantly finishes lockscreen activity!
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.22f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .size(58.dp)
                            .clickable(onClick = onTogglePlay),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (playback.isPlaying) PhosphorIcons.Fill.Pause else PhosphorIcons.Fill.Play,
                                contentDescription = stringResource(if (playback.isPlaying) R.string.pause else R.string.play),
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = onNext,
                        enabled = playback.hasNext,
                    ) {
                        Icon(
                            PhosphorIcons.Fill.SkipForward,
                            contentDescription = stringResource(R.string.next),
                            tint = if (playback.hasNext) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Unlock Hint
        Row(
            modifier = Modifier
                .clickable(onClick = onUnlock)
                .padding(vertical = 4.dp, horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                PhosphorIcons.Regular.CaretUp,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.size(14.dp),
            )
            Text(
                stringResource(R.string.lockscreen_unlock_hint),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.6f),
            )
        }
    }
}
