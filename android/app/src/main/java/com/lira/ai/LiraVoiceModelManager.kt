package com.lira.ai

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.ZipInputStream

data class LiraVoiceProfile(
    val id: String,
    val name: String,
    val engine: String,
    val language: String,
    val voiceFile: File,
    val directory: File
) {
    val isOpenVoice: Boolean
        get() = engine == LiraVoiceModelManager.ENGINE_OPENVOICE
}

class LiraVoiceModelManager(context: Context) {

    companion object {
        const val PACKAGE_FORMAT = "lira-voice-pack"
        const val PACKAGE_VERSION = 1

        const val ENGINE_SUPERTONIC =
            "sherpa-onnx-supertonic-3"

        const val ENGINE_OPENVOICE =
            "lira-openvoice-v2-onnx"

        const val OPENVOICE_EMBEDDING_SIZE = 256
        const val OPENVOICE_EMBEDDING_BYTES =
            OPENVOICE_EMBEDDING_SIZE * 4

        private const val MANIFEST_FILE = "lira-voice.json"
        private const val VOICE_FILE = "voice.bin"
        private const val ACTIVE_FILE = "active_voice.txt"

        private const val MAX_ENTRIES = 8
        private const val MAX_MANIFEST_BYTES = 64L * 1024L
        private const val MAX_VOICE_BYTES = 256L * 1024L * 1024L
        private const val MIN_VOICE_BYTES = 1024L
    }

    private val appContext = context.applicationContext

    private val voicesDirectory = File(
        appContext.filesDir,
        "lira/voice/custom"
    )

    private val activeVoiceFile = File(
        voicesDirectory,
        ACTIVE_FILE
    )

    init {
        if (!voicesDirectory.exists()) {
            voicesDirectory.mkdirs()
        }
    }

    @Synchronized
    fun listVoices(): List<LiraVoiceProfile> {
        if (!voicesDirectory.isDirectory) {
            return emptyList()
        }

        return voicesDirectory.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { readProfile(it) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }

    @Synchronized
    fun getActiveVoice(): LiraVoiceProfile? {
        if (!activeVoiceFile.isFile) {
            return null
        }

        val id = try {
            activeVoiceFile.readText().trim()
        } catch (_: Exception) {
            return null
        }

        if (!isValidId(id)) {
            return null
        }

        return readProfile(
            File(voicesDirectory, id)
        )
    }

    @Synchronized
    fun getActiveVoiceStyleFile(): File? {
        val profile = getActiveVoice() ?: return null

        if (profile.engine != ENGINE_SUPERTONIC) {
            return null
        }

        return profile.voiceFile
    }

    @Synchronized
    fun getActiveVoiceEmbedding(): FloatArray? {
        val profile = getActiveVoice() ?: return null

        if (profile.engine != ENGINE_OPENVOICE) {
            return null
        }

        return readEmbedding(profile.voiceFile)
    }

    @Synchronized
    fun getVoiceEmbedding(
        profile: LiraVoiceProfile
    ): FloatArray? {
        if (profile.engine != ENGINE_OPENVOICE) {
            return null
        }

        return readEmbedding(profile.voiceFile)
    }

    @Synchronized
    @Throws(IOException::class)
    fun createClonedVoiceProfile(
        name: String,
        language: String,
        embedding: FloatArray
    ): LiraVoiceProfile {

        val cleanName = name.trim().take(60)

        if (cleanName.isBlank()) {
            throw IOException(
                "Escribe un nombre para la voz."
            )
        }

        validateEmbedding(embedding)

        if (!voicesDirectory.exists() &&
            !voicesDirectory.mkdirs()
        ) {
            throw IOException(
                "No se pudo preparar el almacenamiento de voces."
            )
        }

        val cleanLanguage = language.trim()
            .take(12)
            .ifBlank { "es" }

        val baseId = cleanName
            .lowercase()
            .replace(Regex("[^a-z0-9_-]"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
            .take(32)
            .ifBlank { "voz" }

        val id = "$baseId-${UUID.randomUUID().toString().take(8)}"

        val temporaryDirectory = File(
            voicesDirectory,
            "clone-${UUID.randomUUID()}.tmp"
        )

        if (!temporaryDirectory.mkdirs()) {
            throw IOException(
                "No se pudo crear la carpeta de la voz."
            )
        }

        try {
            val voiceFile = File(
                temporaryDirectory,
                VOICE_FILE
            )

            val byteBuffer = ByteBuffer
                .allocate(OPENVOICE_EMBEDDING_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)

            embedding.forEach { value ->
                byteBuffer.putFloat(value)
            }

            FileOutputStream(voiceFile).use { output ->
                output.write(byteBuffer.array())
                output.flush()
                output.fd.sync()
            }

            val manifest = JSONObject().apply {
                put("format", PACKAGE_FORMAT)
                put("formatVersion", PACKAGE_VERSION)
                put("id", id)
                put("name", cleanName)
                put("engine", ENGINE_OPENVOICE)
                put("language", cleanLanguage)
                put("voiceFile", VOICE_FILE)
            }

            File(
                temporaryDirectory,
                MANIFEST_FILE
            ).writeText(manifest.toString(2))

            val finalDirectory = File(
                voicesDirectory,
                id
            )

            if (!temporaryDirectory.renameTo(finalDirectory)) {
                throw IOException(
                    "No se pudo guardar el perfil clonado."
                )
            }

            return LiraVoiceProfile(
                id = id,
                name = cleanName,
                engine = ENGINE_OPENVOICE,
                language = cleanLanguage,
                voiceFile = File(finalDirectory, VOICE_FILE),
                directory = finalDirectory
            )

        } catch (error: Exception) {
            temporaryDirectory.deleteRecursively()

            if (error is IOException) {
                throw error
            }

            throw IOException(
                error.localizedMessage
                    ?: "No se pudo crear el perfil vocal.",
                error
            )
        }
    }

    @Synchronized
    fun setActiveVoice(id: String): Boolean {
        if (!isValidId(id)) {
            return false
        }

        val profile = readProfile(
            File(voicesDirectory, id)
        ) ?: return false

        return try {
            if (!voicesDirectory.exists() &&
                !voicesDirectory.mkdirs()
            ) {
                return false
            }

            val temporary = File(
                voicesDirectory,
                "$ACTIVE_FILE.tmp"
            )

            temporary.writeText(profile.id)

            if (activeVoiceFile.exists() &&
                !activeVoiceFile.delete()
            ) {
                temporary.delete()
                return false
            }

            if (!temporary.renameTo(activeVoiceFile)) {
                temporary.delete()
                return false
            }

            true
        } catch (_: Exception) {
            false
        }
    }
        @Synchronized
    @Throws(IOException::class)
    fun importVoicePackage(uri: Uri): LiraVoiceProfile {
        if (!voicesDirectory.exists() &&
            !voicesDirectory.mkdirs()
        ) {
            throw IOException(
                "No se pudo preparar el almacenamiento de voces."
            )
        }

        val temporaryDirectory = File(
            voicesDirectory,
            "import-${UUID.randomUUID()}.tmp"
        )

        if (!temporaryDirectory.mkdirs()) {
            throw IOException(
                "No se pudo crear la carpeta temporal."
            )
        }

        try {
            var manifestBytes: ByteArray? = null

            val voiceDestination = File(
                temporaryDirectory,
                VOICE_FILE
            )

            var manifestFound = false
            var voiceFound = false
            var entryCount = 0
            var totalBytes = 0L

            val input = appContext.contentResolver
                .openInputStream(uri)
                ?: throw IOException(
                    "No se pudo abrir el paquete seleccionado."
                )

            input.use { source ->
                ZipInputStream(
                    BufferedInputStream(source)
                ).use { zip ->

                    while (true) {
                        val entry = zip.nextEntry ?: break

                        entryCount++

                        if (entryCount > MAX_ENTRIES) {
                            throw IOException(
                                "El paquete contiene demasiados archivos."
                            )
                        }

                        if (entry.isDirectory) {
                            zip.closeEntry()
                            continue
                        }

                        val entryName = entry.name

                        if (entryName.contains("..") ||
                            entryName.contains("/") ||
                            entryName.contains("\\") ||
                            entryName.startsWith("/")
                        ) {
                            throw IOException(
                                "El paquete contiene una ruta no permitida."
                            )
                        }

                        when (entryName) {
                            MANIFEST_FILE -> {
                                if (manifestFound) {
                                    throw IOException(
                                        "El manifiesto está duplicado."
                                    )
                                }

                                val output = ByteArrayOutputStream()
                                val buffer = ByteArray(8192)

                                while (true) {
                                    val count = zip.read(buffer)

                                    if (count == -1) break

                                    totalBytes += count

                                    if (totalBytes > MAX_MANIFEST_BYTES) {
                                        throw IOException(
                                            "El manifiesto supera el tamaño permitido."
                                        )
                                    }

                                    output.write(buffer, 0, count)
                                }

                                manifestBytes = output.toByteArray()
                                manifestFound = true
                            }

                            VOICE_FILE -> {
                                if (voiceFound) {
                                    throw IOException(
                                        "El archivo de voz está duplicado."
                                    )
                                }

                                FileOutputStream(
                                    voiceDestination
                                ).use { output ->

                                    val buffer = ByteArray(64 * 1024)

                                    while (true) {
                                        val count = zip.read(buffer)

                                        if (count == -1) break

                                        totalBytes += count

                                        if (totalBytes >
                                            MAX_VOICE_BYTES +
                                            MAX_MANIFEST_BYTES
                                        ) {
                                            throw IOException(
                                                "El paquete supera el tamaño permitido."
                                            )
                                        }

                                        output.write(buffer, 0, count)
                                    }

                                    output.flush()
                                    output.fd.sync()
                                }

                                voiceFound = true
                            }

                            else -> {
                                throw IOException(
                                    "Archivo no admitido en el paquete: $entryName"
                                )
                            }
                        }

                        zip.closeEntry()
                    }
                }
            }

            if (!manifestFound || !voiceFound) {
                throw IOException(
                    "El paquete debe incluir lira-voice.json y voice.bin."
                )
            }

            val manifestData = manifestBytes
                ?: throw IOException(
                    "No se encontró el manifiesto de voz."
                )

            val manifest = try {
                JSONObject(
                    String(manifestData, Charsets.UTF_8)
                )
            } catch (error: Exception) {
                throw IOException(
                    "El manifiesto de voz no contiene JSON válido.",
                    error
                )
            }

            validateManifest(manifest)

            val engine = manifest.optString("engine").trim()

            validateVoiceFile(
                engine,
                voiceDestination
            )

            val id = sanitizeId(
                manifest.optString("id")
            )

            val name = manifest.optString("name")
                .trim()
                .take(60)

            val language = manifest.optString(
                "language",
                "es"
            ).trim().take(12)

            val finalId = if (
                File(voicesDirectory, id).exists()
            ) {
                "$id-${UUID.randomUUID().toString().take(8)}"
            } else {
                id
            }

            val finalDirectory = File(
                voicesDirectory,
                finalId
            )

            val finalManifest = JSONObject(manifest.toString())
            finalManifest.put("id", finalId)

            File(
                temporaryDirectory,
                MANIFEST_FILE
            ).writeText(
                finalManifest.toString(2)
            )

            if (!temporaryDirectory.renameTo(finalDirectory)) {
                throw IOException(
                    "No se pudo guardar la voz importada."
                )
            }

            return LiraVoiceProfile(
                id = finalId,
                name = name,
                engine = engine,
                language = language,
                voiceFile = File(finalDirectory, VOICE_FILE),
                directory = finalDirectory
            )

        } catch (error: Exception) {
            temporaryDirectory.deleteRecursively()

            if (error is IOException) {
                throw error
            }

            throw IOException(
                error.localizedMessage
                    ?: "No se pudo importar el paquete de voz.",
                error
            )
        }
    }

    @Synchronized
    fun removeVoice(id: String): Boolean {
        if (!isValidId(id)) {
            return false
        }

        val directory = File(voicesDirectory, id)

        if (!directory.isDirectory) {
            return false
        }

        val activeId = try {
            activeVoiceFile.takeIf { it.isFile }
                ?.readText()
                ?.trim()
        } catch (_: Exception) {
            null
        }

        if (activeId == id && activeVoiceFile.exists()) {
            activeVoiceFile.delete()
        }

        return directory.deleteRecursively()
    }

    private fun validateManifest(
        manifest: JSONObject
    ) {
        val format = manifest.optString("format")
        val version = manifest.optInt("formatVersion", -1)
        val engine = manifest.optString("engine")
        val name = manifest.optString("name").trim()
        val voiceFile = manifest.optString("voiceFile")

        if (format != PACKAGE_FORMAT) {
            throw IOException(
                "El paquete no utiliza el formato de voces de LIRA."
            )
        }

        if (version != PACKAGE_VERSION) {
            throw IOException(
                "La versión del paquete no es compatible."
            )
        }

        if (engine != ENGINE_SUPERTONIC &&
            engine != ENGINE_OPENVOICE
        ) {
            throw IOException(
                "El motor de voz del paquete no es compatible."
            )
        }

        if (name.isBlank() || name.length > 60) {
            throw IOException(
                "El nombre de la voz no es válido."
            )
        }

        if (voiceFile != VOICE_FILE) {
            throw IOException(
                "El paquete declara un archivo de voz no admitido."
            )
        }

        val id = sanitizeId(
            manifest.optString("id")
        )

        if (!isValidId(id)) {
            throw IOException(
                "El identificador de la voz no es válido."
            )
        }
    }

    private fun validateVoiceFile(
        engine: String,
        file: File
    ) {
        if (!file.isFile) {
            throw IOException(
                "No se encontró el archivo de voz."
            )
        }

        if (file.length() > MAX_VOICE_BYTES) {
            throw IOException(
                "El archivo de voz supera el tamaño permitido."
            )
        }

        when (engine) {
            ENGINE_SUPERTONIC -> {
                if (file.length() < MIN_VOICE_BYTES) {
                    throw IOException(
                        "El archivo de estilo Supertonic es demasiado pequeño."
                    )
                }
            }

            ENGINE_OPENVOICE -> {
                if (file.length() != OPENVOICE_EMBEDDING_BYTES.toLong()) {
                    throw IOException(
                        "El embedding OpenVoice debe contener exactamente 256 valores."
                    )
                }

                readEmbedding(file)
                    ?: throw IOException(
                        "El embedding OpenVoice contiene datos inválidos."
                    )
            }

            else -> {
                throw IOException(
                    "El motor de voz no es compatible."
                )
            }
        }
    }

    private fun validateEmbedding(
        embedding: FloatArray
    ) {
        if (embedding.size != OPENVOICE_EMBEDDING_SIZE) {
            throw IOException(
                "El embedding debe contener exactamente 256 valores."
            )
        }

        if (embedding.any { !it.isFinite() }) {
            throw IOException(
                "El embedding contiene valores no válidos."
            )
        }
    }

    private fun readEmbedding(
        file: File
    ): FloatArray? {
        return try {
            if (!file.isFile ||
                file.length() != OPENVOICE_EMBEDDING_BYTES.toLong()
            ) {
                return null
            }

            val bytes = file.readBytes()

            if (bytes.size != OPENVOICE_EMBEDDING_BYTES) {
                return null
            }

            val buffer = ByteBuffer.wrap(bytes)
                .order(ByteOrder.LITTLE_ENDIAN)

            val embedding = FloatArray(OPENVOICE_EMBEDDING_SIZE) {
                buffer.getFloat()
            }

            if (embedding.any { !it.isFinite() }) {
                return null
            }

            embedding
        } catch (_: Exception) {
            null
        }
    }

    private fun readProfile(
        directory: File
    ): LiraVoiceProfile? {
        if (!directory.isDirectory) {
            return null
        }

        return try {
            val manifestFile = File(
                directory,
                MANIFEST_FILE
            )

            val voiceFile = File(
                directory,
                VOICE_FILE
            )

            if (!manifestFile.isFile || !voiceFile.isFile) {
                return null
            }

            if (manifestFile.length() > MAX_MANIFEST_BYTES) {
                return null
            }

            val manifest = JSONObject(
                manifestFile.readText()
            )

            validateManifest(manifest)

            val engine = manifest.optString("engine")

            validateVoiceFile(
                engine,
                voiceFile
            )

            val id = manifest.optString("id")

            if (id != directory.name) {
                return null
            }

            LiraVoiceProfile(
                id = id,
                name = manifest.optString("name"),
                engine = engine,
                language = manifest.optString(
                    "language",
                    "es"
                ),
                voiceFile = voiceFile,
                directory = directory
            )

        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeId(value: String): String {
        return value.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9_-]"), "")
            .take(48)
    }

    private fun isValidId(value: String): Boolean {
        return value.isNotBlank() &&
            value.length <= 60 &&
            value.matches(
                Regex("[a-zA-Z0-9_-]+")
            )
    }
}
