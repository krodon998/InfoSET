package me.rerere.rikkahub.ui.components.message

import android.content.Context
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.VolumeHigh
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Pause
import me.rerere.rikkahub.data.files.GeneratedSpeechStore
import me.rerere.rikkahub.data.files.decodeSpeechWaveform
import me.rerere.rikkahub.data.files.validGeneratedSpeechId
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

internal fun generatedSpeechId(tool: UIMessagePart.Tool): String? {
    if (tool.forToolDisplay().toolName != "text_to_speech" || !tool.isExecuted) return null
    val receipt = tool.resultJson() as? JsonObject ?: return null
    if (receipt["success"] != JsonPrimitive(true)) return null
    return ((receipt["audio_id"] as? JsonPrimitive)?.contentOrNull)
        ?.takeIf(::validGeneratedSpeechId)
}

internal fun generatedSpeechSeekPosition(fraction: Float, duration: Long): Long =
    if (duration <= 0L || !fraction.isFinite()) 0L
    else (fraction.coerceIn(0f, 1f).toDouble() * duration).toLong().coerceIn(0L, duration)

internal data class GeneratedSpeechPlayback(
    val id: String? = null, val playing: Boolean = false, val buffering: Boolean = false,
    val ended: Boolean = false, val position: Long = 0L, val duration: Long = 0L,
    val item: Int = 0, val count: Int = 0, val speed: Float = 1f, val error: String? = null,
)

/** One Activity-owned player, one stored clip (possibly several generated audio chunks).
 * No network/TTS provider access. Media3 supplies real progress, not an animation clock. */
internal class GeneratedSpeechPlayer(context: Context, private val stopOther: () -> Unit) {
    private val store = GeneratedSpeechStore(context)
    private val player = ExoPlayer.Builder(context).build().apply {
        setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
    }
    var state by mutableStateOf(GeneratedSpeechPlayback())
        private set
    private var id: String? = null
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { refresh() }
    }
    init { player.addListener(listener) }

    fun available(audioId: String) = store.files(audioId).isNotEmpty()
    suspend fun waveform(audioId: String, item: Int): List<Float> = withContext(Dispatchers.IO) {
        store.files(audioId).getOrNull(item)?.let { decodeSpeechWaveform(it) }.orEmpty()
    }

    fun play(audioId: String) {
        if (id == audioId && state.error == null && player.playerError == null) {
            if (state.ended) player.seekTo(0, 0L)
            if (!state.playing) player.play()
            return
        }
        stopOther()
        player.stop()
        player.clearMediaItems()
        id = audioId
        state = GeneratedSpeechPlayback(id = audioId)
        val files = store.files(audioId)
        if (files.isEmpty()) {
            state = state.copy(error = "本机没有已保存的语音")
            return
        }
        player.setMediaItems(files.map { MediaItem.fromUri(android.net.Uri.fromFile(it)) })
        player.prepare()
        player.play()
        refresh()
    }

    fun toggle(audioId: String) {
        if (id == audioId && state.error == null && !state.ended && player.playWhenReady) player.pause() else play(audioId)
        refresh()
    }

    fun seek(position: Long) {
        if (id == null || state.duration <= 0L) return
        player.seekTo(position.coerceIn(0L, state.duration))
        refresh()
    }

    fun skip(delta: Long) = seek(state.position + delta)
    fun speed(next: Float) {
        player.setPlaybackSpeed(next.coerceIn(.5f, 2f))
        refresh()
    }

    fun close() {
        id = null
        player.stop()
        player.clearMediaItems()
        state = GeneratedSpeechPlayback(speed = player.playbackParameters.speed)
    }

    fun refresh() {
        val active = id ?: return
        val duration = player.duration.takeIf { it > 0L } ?: 0L
        state = GeneratedSpeechPlayback(
            id = active, playing = player.isPlaying, buffering = player.playbackState == Player.STATE_BUFFERING,
            ended = player.playbackState == Player.STATE_ENDED,
            position = player.currentPosition.coerceAtLeast(0L), duration = duration,
            item = player.currentMediaItemIndex, count = player.mediaItemCount,
            speed = player.playbackParameters.speed,
            error = player.playerError?.localizedMessage ?: state.error,
        )
    }

    fun release() {
        player.removeListener(listener)
        player.release()
    }
}

internal val LocalGeneratedSpeechPlayer = staticCompositionLocalOf<GeneratedSpeechPlayer?> { null }

@Composable
internal fun rememberGeneratedSpeechPlayer(stopOther: () -> Unit): GeneratedSpeechPlayer {
    val context = LocalContext.current.applicationContext
    val callback by rememberUpdatedState(stopOther)
    val player = remember(context) { GeneratedSpeechPlayer(context) { callback() } }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player) {
        while (true) { if (player.state.id != null) player.refresh(); delay(150) }
    }
    return player
}

@Composable
internal fun GeneratedSpeechEntry(audioId: String) {
    val player = LocalGeneratedSpeechPlayer.current ?: return
    val current = player.state
    val active = current.id == audioId
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    val touchSize by animateDpAsState(
        targetValue = if (active) 48.dp else 32.dp,
        animationSpec = if (still) snap() else tween(180),
        label = "语音按钮触区",
    )
    val glyphSize by animateDpAsState(
        targetValue = if (active) 27.dp else 18.dp,
        animationSpec = if (still) snap() else tween(180),
        label = "语音图标",
    )
    var present by remember(audioId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(audioId, player) {
        present = withContext(Dispatchers.IO) { player.available(audioId) }
    }
    val layout = if (active) Modifier.widthIn(max = 276.dp).fillMaxWidth() else Modifier
    Row(layout, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier.size(touchSize).testTag("chat.generatedSpeech")
                .clickable(enabled = present == true) { if (active) player.toggle(audioId) else player.play(audioId) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                HugeIcons.VolumeHigh,
                contentDescription = when {
                    present == false -> "语音文件已缺失"
                    !active -> "播放已保存语音"
                    current.playing -> "暂停语音"
                    else -> "继续播放语音"
                },
                tint = if (present == false) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(glyphSize),
            )
            // The large speaker remains the control. A small mark distinguishes play from pause.
            if (active) Surface(
                modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).size(16.dp),
                shape = CircleShape, color = MaterialTheme.colorScheme.surface,
            ) {
                Icon(
                    if (current.playing) HugeIcons.Pause else HugeIcons.Play, null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(2.dp),
                )
            }
        }
        if (active) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                GeneratedSpeechWaveform(audioId, current, player)
                val stamp: (Long) -> String = { ms -> "%d:%02d".format(ms / 60000, ms / 1000 % 60) }
                Text(
                    current.error ?: if (current.buffering) "缓冲中" else
                        "${if (current.count > 1) "${current.item + 1}/${current.count} · " else ""}${stamp(current.position)} / ${stamp(current.duration)}",
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "${current.speed}×",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.clickable {
                    val speeds = listOf(.8f, 1f, 1.2f, 1.5f, 2f)
                    player.speed(speeds[(speeds.indexOf(current.speed) + 1) % speeds.size])
                }.padding(horizontal = 3.dp, vertical = 10.dp)
                    .semantics { contentDescription = "语音倍速 ${current.speed} 倍" },
            )
            Box(
                Modifier.size(28.dp).clickable { player.close() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(HugeIcons.Cancel01, "收起语音", modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun GeneratedSpeechWaveform(audioId: String, current: GeneratedSpeechPlayback, player: GeneratedSpeechPlayer) {
    var waveform by remember(audioId, current.item) { mutableStateOf<List<Float>>(emptyList()) }
    LaunchedEffect(audioId, current.item) { waveform = player.waveform(audioId, current.item) }
    var draft by remember(audioId, current.item) { mutableStateOf<Float?>(null) }
    val duration = current.duration
    val progress = draft ?: if (duration > 0) (current.position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    if (waveform.isEmpty()) {
        // No decoded samples (loading/unsupported format). A real ordinary seek bar remains available.
        Slider(
            value = progress, enabled = duration > 0L,
            onValueChange = { draft = it },
            onValueChangeFinished = { draft?.let { player.seek(generatedSpeechSeekPosition(it, duration)) }; draft = null },
            modifier = Modifier.fillMaxWidth().height(34.dp).testTag("chat.generatedSpeech.seek"),
        )
        return
    }
    val ink = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .42f)
    val gestures = if (duration > 0L) Modifier
        .pointerInput(audioId, current.item, duration) {
            detectTapGestures { point ->
                player.seek(generatedSpeechSeekPosition(point.x / size.width.coerceAtLeast(1), duration))
            }
        }
        .pointerInput(audioId, current.item, duration) {
            detectHorizontalDragGestures(
                onDragStart = { point -> draft = (point.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) },
                onDragEnd = { draft?.let { player.seek(generatedSpeechSeekPosition(it, duration)) }; draft = null },
                onDragCancel = { draft = null },
            ) { change, _ ->
                change.consume()
                draft = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            }
        } else Modifier
    Canvas(
        Modifier.fillMaxWidth().height(34.dp).testTag("chat.generatedSpeech.seek").then(gestures)
            .semantics {
                contentDescription = "语音进度"
                progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                if (duration > 0L) setProgress { target ->
                    player.seek(generatedSpeechSeekPosition(target, duration))
                    true
                }
            }
    ) {
        // Peaks are decoded from real samples. Preserve silent peaks instead of inventing a waveform.
        val maxHeight = size.height * .42f
        waveform.forEachIndexed { index, amplitude ->
            val x = (index + .5f) * size.width / waveform.size
            val half = (amplitude.coerceIn(0f, 1f) * maxHeight).coerceAtLeast(.5.dp.toPx())
            drawLine(
                if (index.toFloat() / waveform.size < progress) ink else track,
                Offset(x, center.y - half), Offset(x, center.y + half),
                strokeWidth = (size.width / waveform.size * .62f).coerceIn(.6.dp.toPx(), 1.6.dp.toPx()),
                cap = StrokeCap.Round,
            )
        }
    }
}
