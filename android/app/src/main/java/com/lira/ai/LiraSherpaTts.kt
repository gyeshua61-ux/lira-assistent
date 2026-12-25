package com.lira.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.ArrayDeque

class LiraSherpaTts(context: Context) {

    companion object {
        private const val MODEL_DIRECTORY_NAME =
            "sherpa-onnx-supertonic-3-tts-int8"

        private const val MODEL_ASSET_DIRECTORY =
            "lira/voice/tts/$MODEL_DIRECTORY_NAME"

        private const val DURATION_PREDICTOR =
            "duration_predictor.int8.onnx"

        private const val TEXT_ENCODER =
            "text_encoder.int8.onnx"

        private const val VECTOR_ESTIMATOR =
            "vector_estimator.int8.onnx"

        private const val VOCODER =
            "vocoder.int8.onnx"

        private const val TTS_JSON = "tts.json"
        private const val UNICODE_INDEXER = "unicode_indexer.bin"
        private const val VOICE_STYLE = "voice.bin"

        private const val MIN_MODEL_FILE_BYTES = 1024L

        private const val NUM_THREADS = 2
        private const val NUM_STEPS = 8
        private const val SPEAKER_ID = 0
        private const val SPEECH_SPEED = 1.0f
        private const val MAX_TEXT_CHARACTERS = 10000
    }

    private val appContext = context.applicationContext

    private val mainHandler =
        Handler(Looper.getMainLooper())

    private val executor =
        Executors.newSingleThreadExecutor()

    private val modelDirectory = File(
        appContext.filesDir,
        "lira/voice/tts/$MODEL_DIRECTORY_NAME"
    )

    private val voiceModelManager =
        LiraVoiceModelManager(appContext)

    private val openVoiceLock = Any()

    @Volatile
    private var tts: OfflineTts? = null

    @Volatile
    private var openVoiceConverter: LiraOpenVoiceOnnx? = null

    @Volatile
    private var loadedVoicePath: String? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var released = false

    private val streamLock = Object()
    private val streamQueue = ArrayDeque<String>()
    private var streamBuffer = StringBuilder()
    @Volatile private var streamActive = false
    private var streamFinished = false
    private var streamStarted = false
    private var streamOnStarted: () -> Unit = {}
    private var streamOnCompleted: () -> Unit = {}
    private var streamOnError: (String) -> Unit = {}

    fun isModelInstalled(): Boolean {
        return try {
            findModelFiles(modelDirectory) != null
        } catch (_: Exception) {
            false
        }
    }

    fun speak(
        text: String,
        onStarted: () -> Unit = {},
        onCompleted: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val cleanText = text.trim()

        if (cleanText.isBlank()) {
            postError(onError, "No hay texto para convertir en voz.")
            return
        }

        if (cleanText.length > MAX_TEXT_CHARACTERS) {
            postError(
                onError,
                "El texto supera el límite permitido."
            )
            return
        }

        if (released) {
            postError(
                onError,
                "El motor de voz ya fue cerrado."
            )
            return
        }

        try {
            executor.execute {
                stopRequested = false

                try {
                    val engine = getOrCreateEngine()

                    if (stopRequested || released) {
                        return@execute
                    }

                    val generationConfig = GenerationConfig(
                        sid = SPEAKER_ID,
                        speed = SPEECH_SPEED,
                        numSteps = NUM_STEPS,
                        extra = mapOf("lang" to "es")
                    )

                    val generated = engine.generateWithConfig(
                        cleanText,
                        generationConfig
                    )

                    if (generated.samples.isEmpty()) {
                        throw IllegalStateException(
                            "Supertonic no generó audio."
                        )
                    }

                    if (generated.sampleRate <= 0) {
                        throw IllegalStateException(
                            "La frecuencia de audio no es válida."
                        )
                    }

                    if (stopRequested || released) {
                        return@execute
                    }

                    val targetEmbedding =
                        voiceModelManager.getActiveVoiceEmbedding()

                    val playback = if (targetEmbedding != null) {
                        val converter = getOrCreateOpenVoice()

                        converter.convert(
                            sourceSamples = generated.samples,
                            sourceSampleRate = generated.sampleRate,
                            targetEmbedding = targetEmbedding
                        )
                    } else {
                        null
                    }

                    if (stopRequested || released) {
                        return@execute
                    }

                    if (playback != null) {
                        playAudio(
                            samples = playback.samples,
                            sampleRate = playback.sampleRate,
                            onStarted = onStarted,
                            onCompleted = onCompleted,
                            onError = onError
                        )
                    } else {
                        playAudio(
                            samples = generated.samples,
                            sampleRate = generated.sampleRate,
                            onStarted = onStarted,
                            onCompleted = onCompleted,
                            onError = onError
                        )
                    }
                } catch (error: Exception) {
                    if (!stopRequested && !released) {
                        postError(
                            onError,
                            error.localizedMessage
                                ?: "No se pudo generar la voz de LIRA."
                        )
                    }
                }
            }
        } catch (_: Exception) {
            postError(
                onError,
                "No se pudo iniciar el motor de voz."
            )
        }
    }

    fun startStreaming(
        onStarted: () -> Unit = {},
        onCompleted: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (released) {
            postError(onError, "El motor de voz ya fue cerrado.")
            return
        }

        synchronized(streamLock) {
            streamQueue.clear()
            streamBuffer = StringBuilder()
            streamFinished = false
            streamStarted = false
            streamOnStarted = onStarted
            streamOnCompleted = onCompleted
            streamOnError = onError
            streamActive = true
            stopRequested = false
        }

        try {
            executor.execute { runStreamingQueue() }
        } catch (_: Exception) {
            failStreaming("No se pudo iniciar la reproducción progresiva.")
        }
    }

    fun appendStreamingText(chunk: String) {
        if (chunk.isBlank() || released) return

        synchronized(streamLock) {
            if (!streamActive || streamFinished || stopRequested) return

            streamBuffer.append(chunk)
            enqueueReadySegmentsLocked()
            streamLock.notifyAll()
        }
    }

    fun finishStreaming() {
        synchronized(streamLock) {
            if (!streamActive || streamFinished) return

            val remainder = streamBuffer.toString().trim()
            streamBuffer = StringBuilder()

            if (remainder.isNotEmpty()) {
                streamQueue.addLast(remainder)
            }

            streamFinished = true
            streamLock.notifyAll()
        }
    }

    private fun enqueueReadySegmentsLocked() {
        while (true) {
            val value = streamBuffer.toString()

            if (value.isBlank()) {
                streamBuffer = StringBuilder()
                return
            }

            var splitAt = -1

            for (index in value.indices) {
                val character = value[index]

                if (
                    (character == '.' || character == '!' ||
                     character == '?' || character == ';' ||
                     character == ':') &&
                    index + 1 < value.length &&
                    value[index + 1].isWhitespace()
                ) {
                    splitAt = index + 1
                    break
                }
            }

            if (splitAt < 0 && value.length >= 180) {
                splitAt = value.lastIndexOf(
                    ' ',
                    minOf(180, value.length - 1)
                )
            }

            if (splitAt <= 0) return

            val segment = value.substring(0, splitAt).trim()
            val remainder = value.substring(splitAt).trimStart()

            if (segment.isNotEmpty()) {
                streamQueue.addLast(segment)
            }

            streamBuffer = StringBuilder(remainder)
        }
    }
        private fun runStreamingQueue() {
        while (true) {
            val segment = synchronized(streamLock) {
                if (stopRequested || released) {
                    streamQueue.clear()
                    streamActive = false
                    return
                }

                if (streamQueue.isNotEmpty()) {
                    streamQueue.removeFirst()
                } else {
                    if (streamFinished) {
                        streamActive = false
                        mainHandler.post {
                            completeStreaming()
                        }
                        return
                    }

                    streamActive = false
                    return
                }
            }

            try {
                synthesizeStreamingSegment(segment)
            } catch (error: Exception) {
                failStreaming(error.message ?: "Error al generar audio")
                return
            }
        }
    }

    private fun synthesizeStreamingSegment(text: String) {
        val engine = getOrCreateEngine()
        val config = GenerationConfig(
            sid = 0,
            speed = 1.0f,
            silenceScale = 1.0f
        )

        val audio = engine.generate(text, config)
        if (audio.samples.isEmpty()) return

        playAudio(audio.samples, audio.sampleRate)
    }

    private fun completeStreaming() {
        val callback = synchronized(streamLock) {
            if (stopRequested || released) return
            streamStarted = false
            streamFinished = false
            streamBuffer.clear()
            onCompleted
        }

        callback?.invoke()
    }

    private fun failStreaming(message: String) {
        val callback = synchronized(streamLock) {
            streamQueue.clear()
            streamBuffer.clear()
            streamActive = false
            streamStarted = false
            streamFinished = false
            onError
        }

        callback?.invoke(message)
    }

    private fun getOrCreateOpenVoice(): LiraOpenVoiceOnnx {
        synchronized(openVoiceLock) {
            val existing = openVoiceConverter
            if (existing != null) return existing

            val converter = LiraOpenVoiceOnnx(appContext)
            openVoiceConverter = converter
            return converter
        }
    }

    private fun postError(message: String) {
        mainHandler.post {
            onError?.invoke(message)
        }
    }

    private data class ModelFiles(
        val model: File,
        val tokens: File,
        val dataDir: File
    )

    private fun findModelFiles(): ModelFiles? {
        val model = findFile(modelDirectory, listOf("model.onnx", "model.int8.onnx"))
            ?: return null

        val tokens = findFile(modelDirectory, listOf("tokens.txt"))
            ?: return null

        val dataDir = File(modelDirectory, "espeak-ng-data")
        if (!dataDir.exists()) return null

        return ModelFiles(
            model = model,
            tokens = tokens,
            dataDir = dataDir
        )
    }

    private fun findFile(directory: File, names: List<String>): File? {
        for (name in names) {
            val candidate = File(directory, name)
            if (candidate.isFile && candidate.length() > 0L) {
                return candidate
            }
        }

        directory.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                val result = findFile(child, names)
                if (result != null) return result
            }
        }

        return null
    }

    private fun getOrCreateEngine(): OfflineTts {
        synchronized(streamLock) {
            tts?.let { return it }

            val files = findModelFiles()
                ?: throw IllegalStateException("No se encontraron los archivos del modelo Sherpa")

            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = files.model.absolutePath,
                        lexicon = "",
                        tokens = files.tokens.absolutePath,
                        dataDir = files.dataDir.absolutePath
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                maxNumSen = 1,
                silenceScale = 1.0f
            )

            val engine = OfflineTts(
                assetManager = appContext.assets,
                config = config
            )

            tts = engine
            return engine
        }
    }

    private fun installModelFromAssets(): Boolean {
        return try {
            val destination = modelDirectory
            if (!destination.exists() && !destination.mkdirs()) {
                return false
            }

            copyAssetDirectory(MODEL_ASSET_DIRECTORY, destination)
            findModelFiles() != null
        } catch (_: Exception) {
            false
        }
    }

    private fun copyAssetDirectory(assetPath: String, destination: File) {
        val children = appContext.assets.list(assetPath) ?: return

        for (child in children) {
            val childAssetPath = "$assetPath/$child"
            val childDestination = File(destination, child)

            val nested = appContext.assets.list(childAssetPath)
            if (!nested.isNullOrEmpty()) {
                if (!childDestination.exists()) childDestination.mkdirs()
                copyAssetDirectory(childAssetPath, childDestination)
            } else {
                copyAssetFile(childAssetPath, childDestination)
            }
        }
    }

    private fun copyAssetFile(assetPath: String, destination: File) {
        if (destination.exists() && destination.length() > 0L) return

        destination.parentFile?.mkdirs()

        appContext.assets.open(assetPath).use { input ->
            destination.outputStream().use { output ->
                input.copyTo(output)
            }
        }
    }

    private fun playAudio(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty() || sampleRate <= 0) return

        val minBufferSize = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        )

        if (minBufferSize <= 0) {
            throw IllegalStateException("No se pudo inicializar la reproducción de audio")
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBufferSize, samples.size * 4))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        synchronized(streamLock) {
            if (stopRequested || released) {
                track.release()
                return
            }

            activeTrack = track
        }

        try {
            track.write(
                samples,
                0,
                samples.size,
                AudioTrack.WRITE_BLOCKING
            )

            track.play()

            while (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                synchronized(streamLock) {
                    if (stopRequested || released) {
                        track.pause()
                        track.flush()
                        return
                    }
                }

                Thread.sleep(20)

                if (track.playbackHeadPosition >= samples.size) {
                    break
                }
            }
        } finally {
            synchronized(streamLock) {
                if (activeTrack === track) activeTrack = null
            }

            try {
                track.stop()
            } catch (_: Exception) {
            }

            track.release()
        }
    }

    fun stop() {
        val track = synchronized(streamLock) {
            stopRequested = true
            streamQueue.clear()
            streamBuffer.clear()
            streamActive = false
            streamStarted = false
            streamFinished = false

            val current = activeTrack
            activeTrack = null
            current
        }

        try {
            track?.pause()
            track?.flush()
            track?.stop()
            track?.release()
        } catch (_: Exception) {
        }
    }

    fun release() {
        stop()

        synchronized(streamLock) {
            if (released) return
            released = true
        }

        executor.shutdownNow()

        synchronized(streamLock) {
            tts = null
        }

        synchronized(openVoiceLock) {
            openVoiceConverter = null
            loadedVoicePath = null
        }
    }
}
