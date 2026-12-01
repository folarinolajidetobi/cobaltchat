package com.example.media

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.min

data class VoiceRecordingResult(
    val bytes: ByteArray,
    val durationMs: Long,
    val waveform: List<Long>
)

data class PlaybackState(
    val activeMessageId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

class VoiceRecorderPlayer(context: Context) {
    private val appContext = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordStartMs: Long = 0L
    private var amplitudeJob: Job? = null
    private val collectedSamples = mutableListOf<Long>()

    private val _isRecording = MutableStateFlow(false)
    val isRecording = _isRecording.asStateFlow()

    private val _recordingDurationMs = MutableStateFlow(0L)
    val recordingDurationMs = _recordingDurationMs.asStateFlow()

    private val _liveAmplitudes = MutableStateFlow<List<Long>>(emptyList())
    val liveAmplitudes = _liveAmplitudes.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var playbackJob: Job? = null
    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState = _playbackState.asStateFlow()

    fun startRecording(scope: CoroutineScope): Result<Unit> {
        return try {
            stopPlayback()
            cancelRecording()
            val outFile = File(appContext.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(96000)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            recorder = mr
            recordFile = outFile
            recordStartMs = System.currentTimeMillis()
            collectedSamples.clear()
            _isRecording.value = true
            _recordingDurationMs.value = 0L
            _liveAmplitudes.value = emptyList()

            amplitudeJob = scope.launch(Dispatchers.Main) {
                while (isActive && _isRecording.value) {
                    val elapsed = System.currentTimeMillis() - recordStartMs
                    _recordingDurationMs.value = elapsed
                    val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                    val normalized = min(100L, (amp / 327.0).toLong().coerceAtLeast(8L))
                    collectedSamples.add(normalized)
                    _liveAmplitudes.value = collectedSamples.takeLast(36)
                    delay(90L)
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            cancelRecording()
            Result.failure(e)
        }
    }

    fun stopAndFinalizeRecording(): Result<VoiceRecordingResult> {
        return try {
            amplitudeJob?.cancel()
            amplitudeJob = null
            _isRecording.value = false
            val duration = (System.currentTimeMillis() - recordStartMs).coerceAtLeast(500L)
            recorder?.apply {
                runCatching { stop() }
                runCatching { release() }
            }
            recorder = null
            val file = recordFile ?: return Result.failure(IllegalStateException("No audio recorded"))
            if (!file.exists() || file.length() == 0L) {
                return Result.failure(IllegalStateException("Empty voice recording"))
            }
            val bytes = file.readBytes()
            file.delete()
            recordFile = null

            val downsampled = downsampleWaveform(collectedSamples, 32)
            Result.success(VoiceRecordingResult(bytes, duration, downsampled))
        } catch (e: Exception) {
            cancelRecording()
            Result.failure(e)
        }
    }

    fun cancelRecording() {
        amplitudeJob?.cancel()
        amplitudeJob = null
        _isRecording.value = false
        _recordingDurationMs.value = 0L
        _liveAmplitudes.value = emptyList()
        recorder?.apply {
            runCatching { stop() }
            runCatching { release() }
        }
        recorder = null
        recordFile?.delete()
        recordFile = null
    }

    fun playAudioBytes(messageId: String, audioBytes: ByteArray, scope: CoroutineScope): Result<Unit> {
        return try {
            val current = _playbackState.value
            if (current.activeMessageId == messageId && mediaPlayer != null) {
                if (current.isPlaying) {
                    mediaPlayer?.pause()
                    _playbackState.value = current.copy(isPlaying = false)
                } else {
                    mediaPlayer?.start()
                    _playbackState.value = current.copy(isPlaying = true)
                    startPlaybackTicker(messageId, scope)
                }
                return Result.success(Unit)
            }

            stopPlayback()
            val tempFile = File(appContext.cacheDir, "play_${messageId}_${System.currentTimeMillis()}.m4a")
            tempFile.writeBytes(audioBytes)
            val player = MediaPlayer().apply {
                setDataSource(tempFile.absolutePath)
                prepare()
                setOnCompletionListener {
                    tempFile.delete()
                    stopPlayback()
                }
                start()
            }
            mediaPlayer = player
            _playbackState.value = PlaybackState(
                activeMessageId = messageId,
                isPlaying = true,
                positionMs = 0L,
                durationMs = player.duration.toLong().coerceAtLeast(1L)
            )
            startPlaybackTicker(messageId, scope)
            Result.success(Unit)
        } catch (e: Exception) {
            stopPlayback()
            Result.failure(e)
        }
    }

    fun seekTo(positionMs: Long) {
        runCatching {
            mediaPlayer?.seekTo(positionMs.toInt())
            _playbackState.value = _playbackState.value.copy(positionMs = positionMs)
        }
    }

    fun stopPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        mediaPlayer?.apply {
            runCatching { stop() }
            runCatching { release() }
        }
        mediaPlayer = null
        _playbackState.value = PlaybackState()
    }

    private fun startPlaybackTicker(messageId: String, scope: CoroutineScope) {
        playbackJob?.cancel()
        playbackJob = scope.launch(Dispatchers.Main) {
            while (isActive && mediaPlayer != null && _playbackState.value.activeMessageId == messageId) {
                val mp = mediaPlayer ?: break
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                val dur = runCatching { mp.duration.toLong() }.getOrDefault(1L)
                _playbackState.value = _playbackState.value.copy(
                    isPlaying = playing,
                    positionMs = pos,
                    durationMs = dur.coerceAtLeast(1L)
                )
                if (!playing) break
                delay(80L)
            }
        }
    }

    private fun downsampleWaveform(samples: List<Long>, targetSize: Int): List<Long> {
        if (samples.isEmpty()) return List(targetSize) { 25L }
        if (samples.size <= targetSize) return samples
        val step = samples.size.toDouble() / targetSize
        return List(targetSize) { idx ->
            val start = (idx * step).toInt()
            val end = ((idx + 1) * step).toInt().coerceAtMost(samples.size)
            val slice = samples.subList(start, end.coerceAtLeast(start + 1))
            slice.average().toLong().coerceIn(10L, 100L)
        }
    }
}
