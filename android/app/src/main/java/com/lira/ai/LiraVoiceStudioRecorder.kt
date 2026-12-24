package com.lira.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

class LiraVoiceStudioRecorder(context: Context) {

    companion object {
        const val SAMPLE_RATE = 16000
        const val CHANNEL_COUNT = 1
        const val MAX_RECORDING_SECONDS = 60

        private const val BITS_PER_SAMPLE = 16
        private const val WAV_HEADER_SIZE = 44
    }

    private val appContext = context.applicationContext

    private val samplesDirectory = File(
        appContext.filesDir,
        "lira/voice/samples"
    )

    private val recording = AtomicBoolean(false)

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var recordingThread: Thread? = null

    @Volatile
    private var currentFile: File? = null

    @Volatile
    private var completedFile: File? = null

    @Volatile
    var lastError: String? = null
        private set

    val isRecording: Boolean
        get() = recording.get()

    @Synchronized
    fun startRecording(sampleName: String): Boolean {
        if (recording.get()) {
            lastError = "Ya existe una grabación activa."
            return false
        }

        if (appContext.checkSelfPermission(
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            lastError = "El permiso del micrófono no está concedido."
            return false
        }

        val safeName = sampleName.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9_-]"), "_")
            .take(40)

        if (safeName.isBlank()) {
            lastError = "El nombre de la muestra no es válido."
            return false
        }

        if (!samplesDirectory.exists() &&
            !samplesDirectory.mkdirs()
        ) {
            lastError = "No se pudo crear la carpeta de muestras."
            return false
        }

        val minimumBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minimumBuffer <= 0) {
            lastError = "El dispositivo no admite esta configuración de audio."
            return false
        }

        val bufferSize = maxOf(
            minimumBuffer,
            SAMPLE_RATE * 2
        )

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (error: Exception) {
            lastError = error.localizedMessage
                ?: "No se pudo inicializar el micrófono."
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            lastError = "El micrófono no pudo inicializarse."
            return false
        }

        val outputFile = File(
            samplesDirectory,
            "${safeName}_${System.currentTimeMillis()}.wav"
        )

        try {
            recorder.startRecording()

            if (recorder.recordingState !=
                AudioRecord.RECORDSTATE_RECORDING
            ) {
                recorder.release()
                lastError = "No se pudo iniciar la grabación."
                return false
            }

            completedFile = null
            currentFile = outputFile
            audioRecord = recorder
            lastError = null
            recording.set(true)

            recordingThread = Thread {
                captureAudio(
                    recorder,
                    outputFile,
                    bufferSize
                )
            }.apply {
                name = "LIRA-Voice-Sample-Recorder"
                start()
            }

            return true

        } catch (error: Exception) {
            recording.set(false)
            audioRecord = null
            currentFile = null

            try {
                recorder.release()
            } catch (_: Exception) {
            }

            outputFile.delete()

            lastError = error.localizedMessage
                ?: "No se pudo comenzar la grabación."

            return false
        }
    }

    private fun captureAudio(
        recorder: AudioRecord,
        outputFile: File,
        bufferSize: Int
    ) {
        var audioBytes = 0L
        val startedAt = System.currentTimeMillis()
        val buffer = ByteArray(bufferSize)

        try {
            BufferedOutputStream(
                FileOutputStream(outputFile)
            ).use { output ->

                output.write(ByteArray(WAV_HEADER_SIZE))

                while (recording.get()) {
                    val elapsed =
                        System.currentTimeMillis() - startedAt

                    if (elapsed >= MAX_RECORDING_SECONDS * 1000L) {
                        break
                    }

                    val count = recorder.read(
                        buffer,
                        0,
                        buffer.size
                    )

                    if (count > 0) {
                        output.write(buffer, 0, count)
                        audioBytes += count
                    } else if (count < 0) {
                        throw IllegalStateException(
                            "Error al leer el audio del micrófono."
                        )
                    }
                }

                output.flush()
            }

            if (audioBytes > 0L) {
                writeWavHeader(
                    outputFile,
                    audioBytes
                )

                completedFile = outputFile
            } else {
                outputFile.delete()
                lastError = "La grabación no contiene audio."
            }

        } catch (error: Exception) {
            outputFile.delete()

            lastError = error.localizedMessage
                ?: "Ocurrió un error durante la grabación."

        } finally {
            recording.set(false)

            try {
                recorder.release()
            } catch (_: Exception) {
            }

            audioRecord = null
            currentFile = null
            recordingThread = null
        }
    }

    @Synchronized
    fun stopRecording(): File? {
        if (!recording.get()) {
            return completedFile?.takeIf { it.isFile }
        }

        recording.set(false)

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }

        try {
            recordingThread?.join(5000L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        if (recordingThread?.isAlive == true) {
            lastError = "La grabación todavía está finalizando."
            return null
        }

        return completedFile?.takeIf { it.isFile }
    }

    @Synchronized
    fun cancelRecording(): Boolean {
        recording.set(false)

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }

        try {
            recordingThread?.join(5000L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        if (recordingThread?.isAlive == true) {
            lastError = "No se pudo finalizar la grabación."
            return false
        }

        val file = completedFile ?: currentFile
        val deleted = file?.delete() ?: true

        completedFile = null
        currentFile = null

        return deleted
    }

    private fun writeWavHeader(
        file: File,
        audioLength: Long
    ) {
        val byteRate =
            SAMPLE_RATE * CHANNEL_COUNT * BITS_PER_SAMPLE / 8

        val header = ByteBuffer.allocate(WAV_HEADER_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)

        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((audioLength + 36L).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(CHANNEL_COUNT.toShort())
        header.putInt(SAMPLE_RATE)
        header.putInt(byteRate)
        header.putShort((CHANNEL_COUNT * BITS_PER_SAMPLE / 8).toShort())
        header.putShort(BITS_PER_SAMPLE.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(audioLength.toInt())

        RandomAccessFile(file, "rw").use { output ->
            output.seek(0)
            output.write(header.array())
            output.fd.sync()
        }
    }

    fun listSamples(): List<File> {
        return samplesDirectory.listFiles()
            ?.filter {
                it.isFile &&
                    it.extension.equals("wav", ignoreCase = true)
            }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun deleteSample(file: File): Boolean {
        val canonicalDirectory = samplesDirectory.canonicalFile
        val canonicalFile = file.canonicalFile

        if (canonicalFile.parentFile != canonicalDirectory) {
            return false
        }

        if (recording.get() && currentFile == canonicalFile) {
            return false
        }

        if (completedFile == canonicalFile) {
            completedFile = null
        }

        return canonicalFile.delete()
    }
}
