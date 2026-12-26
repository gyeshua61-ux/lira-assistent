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
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong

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

        private const val WARMUP_TEXT = "Hola."
    }

    private val appContext = context.applicationContext

    private val mainHandler =
        Handler(Looper.getMainLooper())

    private val synthesisExecutor = Executors.newSingleThreadExecutor()
    private val playbackExecutor = Executors.newSingleThreadExecutor()
    private val synthesisSlots = Semaphore(3)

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

    private val playbackGeneration = AtomicLong(0L)

    /*
     * El motor se carga y ejecuta una síntesis breve en segundo plano.
     * Así se evita que la primera respuesta hablada tenga que pagar
     * todo el coste de inicialización del modelo.
     *
     * El executor es único: la preparación queda delante de las
     * solicitudes de voz y no ejecuta dos inferencias simultáneas.
     */
    init {
        try {
            synthesisExecutor.execute {
                if (released) {
                    return@execute
                }

                try {
                    val engine = getOrCreateEngine()

                    if (released) {
                        return@execute
                    }

                    engine.generateWithConfig(
                        WARMUP_TEXT,
                        createGenerationConfig()
                    )
                } catch (_: Exception) {
                    /*
                     * La preparación es preventiva.
                     * Si falla, speak() volverá a intentar cargar
                     * el motor y comunicará el error real al usuario.
                     */
                }
            }
        } catch (_: Exception) {
            // La instancia puede cerrarse antes de iniciar la preparación.
        }
    }

    private fun createGenerationConfig(): GenerationConfig {
        return GenerationConfig(
            sid = SPEAKER_ID,
            speed = SPEECH_SPEED,
            numSteps = NUM_STEPS,
            extra = mapOf("lang" to "es")
        )
    }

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

        val generation = playbackGeneration.get()
        stopRequested = false

        try {
            synthesisExecutor.execute {
                if (generation != playbackGeneration.get() || released) return@execute
                var slotAcquired = false
                var slotTransferred = false
                try {
                    /*
                     * OfflineTts y OpenVoice conservan un solo hilo de síntesis.
                     * La reproducción se ejecuta en otro hilo: la siguiente
                     * frase puede sintetizarse mientras suena la anterior.
                     * Tres espacios limitan la memoria de audio pendiente.
                     */
                    synthesisSlots.acquire()
                    slotAcquired = true
                    if (stopRequested || released || generation != playbackGeneration.get()) return@execute

                    val engine = getOrCreateEngine()
                    val generated = engine.generateWithConfig(cleanText, createGenerationConfig())
                    if (generated.samples.isEmpty()) throw IllegalStateException("Supertonic no generó audio.")
                    if (generated.sampleRate <= 0) throw IllegalStateException("La frecuencia de audio no es válida.")
                    if (stopRequested || released || generation != playbackGeneration.get()) return@execute

                    val targetEmbedding = voiceModelManager.getActiveVoiceEmbedding()
                    val preparedAudio = if (targetEmbedding != null) {
                        getOrCreateOpenVoice().convert(
                            sourceSamples = generated.samples,
                            sourceSampleRate = generated.sampleRate,
                            targetEmbedding = targetEmbedding
                        )
                    } else null

                    if (stopRequested || released || generation != playbackGeneration.get()) return@execute

                    val samples = preparedAudio?.samples ?: generated.samples
                    val sampleRate = preparedAudio?.sampleRate ?: generated.sampleRate
                    playbackExecutor.execute {
                        try {
                            if (!stopRequested && !released && generation == playbackGeneration.get()) {
                                playAudio(
                                    samples = samples,
                                    sampleRate = sampleRate,
                                    onStarted = onStarted,
                                    onCompleted = onCompleted,
                                    onError = onError,
                                    generation = generation
                                )
                            }
                        } catch (error: Exception) {
                            if (!stopRequested && !released && generation == playbackGeneration.get()) {
                                postError(onError, error.localizedMessage ?: "No se pudo reproducir la voz de LIRA.")
                            }
                        } finally {
                            synthesisSlots.release()
                        }
                    }
                    slotTransferred = true
                } catch (error: Exception) {
                    if (!stopRequested && !released && generation == playbackGeneration.get()) {
                        postError(onError, error.localizedMessage ?: "No se pudo generar la voz de LIRA.")
                    }
                } finally {
                    if (slotAcquired && !slotTransferred) synthesisSlots.release()
                }
            }
        } catch (_: Exception) {
            postError(onError, "No se pudo iniciar el motor de voz.")
        }
    }

    private fun getOrCreateOpenVoice(): LiraOpenVoiceOnnx {
        if (released) {
            throw IllegalStateException(
                "El motor de voz ya fue cerrado."
            )
        }

        synchronized(openVoiceLock) {
            if (released) {
                throw IllegalStateException(
                    "El motor de voz ya fue cerrado."
                )
            }

            val current = openVoiceConverter

            if (current != null) {
                return current
            }

            val converter = LiraOpenVoiceOnnx(appContext)

            try {
                converter.initialize()
                openVoiceConverter = converter
                return converter
            } catch (error: Exception) {
                try {
                    converter.close()
                } catch (_: Exception) {
                    // Se libera cualquier recurso parcialmente creado.
                }

                throw error
            }
        }
    }

    private fun postError(
        callback: (String) -> Unit,
        message: String
    ) {
        mainHandler.post {
            callback(message)
        }
    }
        private data class ModelFiles(
        val durationPredictor: File,
                 val textEncoder: File,
        val vectorEstimator: File,
        val vocoder: File,
        val ttsJson: File,
        val unicodeIndexer: File,
        val voiceStyle: File
    )

    private fun findModelFiles(root: File): ModelFiles? {
        if (!root.isDirectory) return null

        val durationPredictor =
            findFile(root, DURATION_PREDICTOR) ?: return null

        val textEncoder =
            findFile(root, TEXT_ENCODER) ?: return null

        val vectorEstimator =
            findFile(root, VECTOR_ESTIMATOR) ?: return null

        val vocoder =
            findFile(root, VOCODER) ?: return null

        val ttsJson =
            findFile(root, TTS_JSON) ?: return null

        val unicodeIndexer =
            findFile(root, UNICODE_INDEXER) ?: return null

        val voiceStyle =
            findFile(root, VOICE_STYLE) ?: return null

        val requiredFiles = listOf(
            durationPredictor,
            textEncoder,
            vectorEstimator,
            vocoder,
            ttsJson,
            unicodeIndexer,
            voiceStyle
        )

        if (requiredFiles.any {
            !it.isFile || it.length() < MIN_MODEL_FILE_BYTES
        }) {
            return null
        }

        return ModelFiles(
            durationPredictor = durationPredictor,
            textEncoder = textEncoder,
            vectorEstimator = vectorEstimator,
            vocoder = vocoder,
            ttsJson = ttsJson,
            unicodeIndexer = unicodeIndexer,
            voiceStyle = voiceStyle
        )
    }

    private fun findFile(
        root: File,
        name: String
    ): File? {
        val entries = root.listFiles() ?: return null

        for (entry in entries) {
            if (entry.isFile && entry.name == name) {
                return entry
            }

            if (entry.isDirectory) {
                val result = findFile(entry, name)

                if (result != null) {
                    return result
                }
            }
        }

        return null
    }

    private fun getOrCreateEngine(): OfflineTts {
        if (released) {
            throw IllegalStateException(
                "El motor de voz ya fue cerrado."
            )
        }

        if (!isModelInstalled()) {
            installModelFromAssets()
        }

        val files = findModelFiles(modelDirectory)
            ?: throw IllegalStateException(
                "El modelo Supertonic 3 no está instalado correctamente."
            )

        /*
         * Para perfiles Supertonic se utiliza su voice.bin.
         * Para perfiles OpenVoice se utiliza el estilo base incluido
         * en Supertonic; el cambio de timbre ocurre después.
         */
        val selectedVoice = voiceModelManager
            .getActiveVoiceStyleFile()

        val voiceFile = selectedVoice
            ?.takeIf {
                it.isFile &&
                    it.length() >= MIN_MODEL_FILE_BYTES
            }
            ?: files.voiceStyle

        val voicePath = voiceFile.canonicalPath

        val currentEngine = tts

        if (
            currentEngine != null &&
            loadedVoicePath == voicePath
        ) {
            return currentEngine
        }

        if (currentEngine != null) {
            try {
                currentEngine.release()
            } catch (_: Exception) {
                // Se recreará el motor con el nuevo estilo.
            }

            tts = null
            loadedVoicePath = null
        }

        val supertonicConfig =
            OfflineTtsSupertonicModelConfig(
                durationPredictor =
                    files.durationPredictor.absolutePath,
                textEncoder =
                    files.textEncoder.absolutePath,
                vectorEstimator =
                    files.vectorEstimator.absolutePath,
                vocoder =
                    files.vocoder.absolutePath,
                ttsJson =
                    files.ttsJson.absolutePath,
                unicodeIndexer =
                    files.unicodeIndexer.absolutePath,
                voiceStyle =
                    voicePath
            )

        val modelConfig = OfflineTtsModelConfig(
            supertonic = supertonicConfig,
            numThreads = NUM_THREADS,
            debug = false,
            provider = "cpu"
        )

        val config = OfflineTtsConfig(
            model = modelConfig,
            maxNumSentences = 1
        )

        val engine = OfflineTts(config = config)

        tts = engine
        loadedVoicePath = voicePath

        return engine
    }

    private fun installModelFromAssets() {
        if (isModelInstalled()) return

        val parentDirectory = modelDirectory.parentFile
            ?: throw IOException(
                "No se pudo localizar la carpeta del motor de voz."
            )

        if (
            !parentDirectory.exists() &&
            !parentDirectory.mkdirs()
        ) {
            throw IOException(
                "No se pudo preparar la carpeta del modelo."
            )
        }

        val temporaryDirectory = File(
            parentDirectory,
            "$MODEL_DIRECTORY_NAME.tmp"
        )

        val backupDirectory = File(
            parentDirectory,
            "$MODEL_DIRECTORY_NAME.backup"
        )

        try {
            if (temporaryDirectory.exists()) {
                temporaryDirectory.deleteRecursively()
            }

            if (
                !temporaryDirectory.mkdirs() &&
                !temporaryDirectory.isDirectory
            ) {
                throw IOException(
                    "No se pudo crear la carpeta temporal del modelo."
                )
            }

            copyAssetDirectory(
                MODEL_ASSET_DIRECTORY,
                temporaryDirectory
            )

            if (findModelFiles(temporaryDirectory) == null) {
                throw IOException(
                    "Faltan archivos del modelo Supertonic 3 dentro del APK."
                )
            }

            if (backupDirectory.exists()) {
                backupDirectory.deleteRecursively()
            }

            if (
                modelDirectory.exists() &&
                !modelDirectory.renameTo(backupDirectory)
            ) {
                throw IOException(
                    "No se pudo respaldar el modelo anterior."
                )
            }

            if (!temporaryDirectory.renameTo(modelDirectory)) {
                if (backupDirectory.exists()) {
                    backupDirectory.renameTo(modelDirectory)
                }

                throw IOException(
                    "No se pudo instalar el modelo desde el APK."
                )
            }

            if (!isModelInstalled()) {
                modelDirectory.deleteRecursively()

                if (backupDirectory.exists()) {
                    backupDirectory.renameTo(modelDirectory)
                }

                throw IOException(
                    "La verificación del modelo instalado falló."
                )
            }

            if (backupDirectory.exists()) {
                backupDirectory.deleteRecursively()
            }
        } catch (error: Exception) {
            if (temporaryDirectory.exists()) {
                temporaryDirectory.deleteRecursively()
            }

            if (
                !modelDirectory.exists() &&
                backupDirectory.exists()
            ) {
                backupDirectory.renameTo(modelDirectory)
            }

            throw error
        }
    }

    private fun copyAssetDirectory(
        assetPath: String,
        destination: File
    ) {
        val entries = try {
            appContext.assets.list(assetPath)
        } catch (error: Exception) {
            throw IOException(
                "No se encontraron los recursos de voz dentro del APK.",
                error
            )
        } ?: emptyArray()

        if (entries.isEmpty()) {
            throw IOException(
                "La carpeta de recursos del modelo está vacía: $assetPath"
            )
        }

        if (
            !destination.exists() &&
                         !destination.mkdirs()
        ) {
            throw IOException(
                "No se pudo crear una carpeta de recursos del modelo."
            )
        }

        for (entry in entries) {
            val childAssetPath = "$assetPath/$entry"
            val childDestination = File(destination, entry)

            val children = appContext.assets.list(childAssetPath)
                ?: emptyArray()

            if (children.isNotEmpty()) {
                copyAssetDirectory(
                    childAssetPath,
                    childDestination
                )
            } else {
                copyAssetFile(
                    childAssetPath,
                    childDestination
                )
            }
        }
    }

    private fun copyAssetFile(
        assetPath: String,
        destination: File
    ) {
        destination.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs()) {
                throw IOException(
                    "No se pudo crear la carpeta de un archivo del modelo."
                )
            }
        }

        appContext.assets.open(assetPath).use { input ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(64 * 1024)

                while (true) {
                    val count = input.read(buffer)

                    if (count == -1) break

                    output.write(buffer, 0, count)
                }

                output.fd.sync()
            }
        }

        if (
            !destination.isFile ||
            destination.length() < MIN_MODEL_FILE_BYTES
        ) {
            throw IOException(
                "Un archivo del modelo está incompleto: ${destination.name}"
            )
        }
    }
        private fun playAudio(
        samples: FloatArray,
        sampleRate: Int,
        onStarted: () -> Unit,
        onCompleted: () -> Unit,
        onError: (String) -> Unit,
        generation: Long
    ) {
        if (stopRequested || released || generation != playbackGeneration.get()) return

        val minBufferSize = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minBufferSize <= 0) {
            throw IllegalStateException(
                "Android no admite el formato de audio generado."
            )
        }

        val bufferSize = maxOf(
            minBufferSize,
            sampleRate * 2 / 5
        )

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(
                        AudioAttributes.CONTENT_TYPE_SPEECH
                    )
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(
                        AudioFormat.ENCODING_PCM_16BIT
                    )
                    .setChannelMask(
                        AudioFormat.CHANNEL_OUT_MONO
                    )
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track

        try {
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                throw IllegalStateException(
                    "No se pudo inicializar la salida de audio."
                )
            }

            track.play()

            mainHandler.post {
                if (!stopRequested && !released && generation == playbackGeneration.get()) {
                    onStarted()
                }
            }

            val pcmBuffer = ShortArray(4096)
            var sampleIndex = 0

            while (
                sampleIndex < samples.size &&
                !stopRequested &&
                !released &&
                generation == playbackGeneration.get()
            ) {
                val count = minOf(
                    pcmBuffer.size,
                    samples.size - sampleIndex
                )

                for (index in 0 until count) {
                    val normalized =
                        samples[sampleIndex + index]
                            .coerceIn(-1.0f, 1.0f)

                    pcmBuffer[index] =
                        (normalized * Short.MAX_VALUE)
                            .toInt()
                            .toShort()
                }

                var written = 0

                while (
                    written < count &&
                    !stopRequested &&
                    !released &&
                    generation == playbackGeneration.get()
                ) {
                    val result = track.write(
                        pcmBuffer,
                        written,
                        count - written
                    )

                    if (result < 0) {
                        throw IllegalStateException(
                            "Error escribiendo el audio: $result"
                        )
                    }

                    if (result == 0) {
                        Thread.yield()
                    } else {
                        written += result
                    }
                }

                sampleIndex += count
            }

            if (!stopRequested && !released && generation == playbackGeneration.get()) {
                track.stop()

                mainHandler.post {
                    if (!stopRequested && !released && generation == playbackGeneration.get()) {
                        onCompleted()
                    }
                }
            }
        } finally {
            if (activeTrack === track) {
                activeTrack = null
            }

            try {
                track.release()
            } catch (_: Exception) {
                // La salida puede haberse liberado durante una interrupción.
            }
        }
    }

    fun stop() {
        playbackGeneration.incrementAndGet()
        stopRequested = true

        try {
            activeTrack?.let { track ->
                if (
                    track.playState ==
                    AudioTrack.PLAYSTATE_PLAYING
                ) {
                    track.pause()
                    track.flush()
                }
            }
        } catch (_: Exception) {
            // La interrupción no debe bloquear la conversación.
        }
    }

    fun release() {
        if (released) return

        released = true
        playbackGeneration.incrementAndGet()
        stopRequested = true

        try {
            activeTrack?.let { track ->
                track.pause()
                track.flush()
                track.release()
            }
        } catch (_: Exception) {
            // El recurso puede haberse cerrado previamente.
        } finally {
            activeTrack = null
        }

        try {
            tts?.release()
        } catch (_: Exception) {
            // El motor puede haberse cerrado previamente.
        } finally {
            tts = null
            loadedVoicePath = null
        }

        synchronized(openVoiceLock) {
            try {
                openVoiceConverter?.close()
            } catch (_: Exception) {
                // Se liberan los recursos del conversor.
            } finally {
                openVoiceConverter = null
            }
        }

        synthesisExecutor.shutdownNow()
        playbackExecutor.shutdownNow()
    }
}   
