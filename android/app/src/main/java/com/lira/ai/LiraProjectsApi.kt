package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class LiraProject(
    val id: String,
    val name: String,
    val description: String,
    val status: String,
    val repository: String?,
    val createdAt: String?,
    val updatedAt: String?,
    val isPublic: Boolean = false,
    val publishedAt: String? = null,
    val ownerLiraId: String? = null,
    val ownerDisplayName: String? = null,
    val ownerPhotoUrl: String? = null
)

data class LiraProjectsResult(
    val projects: List<LiraProject>,
    val total: Int
)

data class LiraProjectDeleteResult(
    val deleted: Boolean,
    val projectId: String
)

object LiraProjectsApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_NAME_LENGTH = 200
    private const val MAX_DESCRIPTION_LENGTH = 5000
    private const val MAX_STATUS_LENGTH = 50
    private const val MAX_REPOSITORY_LENGTH = 500
    private const val MAX_SEARCH_LENGTH = 200
    private const val MAX_PROJECT_ID_LENGTH = 128
    private const val MAX_DISCOVER_LIMIT = 50

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun deliverResult(
        callback: (Result<LiraProject>) -> Unit,
        result: Result<LiraProject>
    ) {
        mainHandler.post {
            callback(result)
        }
    }

    private fun <T> deliver(
        callback: (Result<T>) -> Unit,
        result: Result<T>
    ) {
        mainHandler.post {
            callback(result)
        }
    }

    private fun normalizeProjectId(
        value: String
    ): String? {
        val clean = value.trim()

        return clean.takeIf {
            it.isNotBlank() &&
                it.length <= MAX_PROJECT_ID_LENGTH
        }
    }

    private fun encode(value: String): String {
        return URLEncoder.encode(value, "UTF-8")
    }

    private fun nullableString(
        json: JSONObject,
        key: String
    ): String? {
        val value = json.opt(key)

        if (
            value == null ||
            value == JSONObject.NULL
        ) {
            return null
        }

        return value.toString().takeIf {
            it.isNotBlank() && it != "null"
        }
    }

    private fun parseProject(
        json: JSONObject
    ): LiraProject {
        val id = json.optString("id")
        val name = json.optString("name")

        if (id.isBlank() || name.isBlank()) {
            throw Exception(
                "Los datos del proyecto están incompletos."
            )
        }

        return LiraProject(
            id = id,
            name = name,
            description = json.optString("description"),
            status = json.optString("status", "active"),
            repository = nullableString(
                json,
                "repository"
            ),
            createdAt = nullableString(
                json,
                "createdAt"
            ),
            updatedAt = nullableString(
                json,
                "updatedAt"
            ),
            isPublic = json.optBoolean("isPublic", false),
            publishedAt = nullableString(
                json,
                "publishedAt"
            ),
            ownerLiraId = nullableString(
                json,
                "ownerLiraId"
            ),
            ownerDisplayName = json.optString(
                "ownerDisplayName"
            ).takeIf { it.isNotBlank() },
            ownerPhotoUrl = nullableString(
                json,
                "ownerPhotoUrl"
            )
        )
    }

    private fun parseProjectList(
        value: Any?
    ): LiraProjectsResult {
        val array = value as? JSONArray
            ?: throw Exception(
                "El servidor no devolvió la lista de proyectos."
            )

        val projects = mutableListOf<LiraProject>()

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: continue

            projects.add(parseProject(item))
        }

        return LiraProjectsResult(
            projects = projects,
            total = projects.size
        )
    }

    private fun parseSingleProject(
        value: Any?
    ): LiraProject {
        val json = value as? JSONObject
            ?: throw Exception(
                "El servidor no devolvió los datos del proyecto."
            )

        return parseProject(json)
    }

    /**
     * Consulta todos los proyectos de la cuenta autenticada.
     */
    fun getProjects(
        callback: (Result<LiraProjectsResult>) -> Unit
    ) {
        authenticatedRequest(
            method = "GET",
            path = "/api/projects",
            body = null,
            parser = ::parseProjectList,
            callback = callback
        )
    }

    /**
     * Busca proyectos por nombre o descripción.
     */
    fun searchProjects(
        query: String,
        callback: (Result<LiraProjectsResult>) -> Unit
    ) {
        val cleanQuery = query.trim()

        if (cleanQuery.isBlank()) {
            deliver(
                callback,
                Result.success(
                    LiraProjectsResult(
                        projects = emptyList(),
                        total = 0
                    )
                )
            )
            return
        }

        if (cleanQuery.length > MAX_SEARCH_LENGTH) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "La búsqueda no puede superar los 200 caracteres."
                    )
                )
            )
            return
        }

        authenticatedRequest(
            method = "GET",
            path = "/api/projects?q=${encode(cleanQuery)}",
            body = null,
            parser = ::parseProjectList,
            callback = callback
        )
    }

    /**
     * Descubre proyectos públicos de otras cuentas LIRA.
     *
     * La búsqueda es opcional y se realiza por nombre o descripción.
     * El servidor vuelve a comprobar la privacidad y existencia del proyecto.
     */
    fun discoverProjects(
        query: String = "",
        limit: Int = 24,
        callback: (Result<LiraProjectsResult>) -> Unit
    ) {
        val cleanQuery = query.trim()

        if (cleanQuery.length > MAX_SEARCH_LENGTH) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "La búsqueda no puede superar los 200 caracteres."
                    )
                )
            )
            return
        }

        val safeLimit = limit.coerceIn(1, MAX_DISCOVER_LIMIT)
        val queryParameters = buildString {
            append("limit=")
            append(safeLimit)

            if (cleanQuery.isNotBlank()) {
                append("&q=")
                append(encode(cleanQuery))
            }
        }

        authenticatedRequest(
            method = "GET",
            path = "/api/projects/discover?$queryParameters",
            body = null,
            parser = ::parseProjectList,
            callback = callback
        )
    }

    /**
     * Consulta un proyecto específico.
     */
    fun getProject(
        projectId: String,
        callback: (Result<LiraProject>) -> Unit
    ) {
        val id = normalizeProjectId(projectId)

        if (id == null) {
                    deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del proyecto no es válido."
                    )
                )
            )
            return
        }

        authenticatedRequest(
            method = "GET",
            path = "/api/projects/${encode(id)}",
            body = null,
            parser = ::parseSingleProject,
            callback = callback
        )
    }

    /**
     * Cambia la visibilidad de un proyecto propio.
     *
     * Los proyectos se crean privados. Para publicarlos,
     * el backend exige que la cuenta sea pública y tenga
     * un identificador LIRA válido.
     */
    fun setProjectPublic(
        projectId: String,
        isPublic: Boolean,
        callback: (Result<LiraProject>) -> Unit
    ) {
        val id = normalizeProjectId(projectId)

        if (id == null) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del proyecto no es válido."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("isPublic", isPublic)
        }

        authenticatedRequest(
            method = "PATCH",
            path = "/api/projects/${encode(id)}/publication",
            body = body,
            parser = ::parseSingleProject,
            callback = callback
        )
    }

    /**
     * Crea un proyecto.
     *
     * El nombre es obligatorio.
     * La descripción, el estado y el repositorio son opcionales.
     */
    fun createProject(
        name: String,
        description: String = "",
        status: String = "active",
        repository: String? = null,
        callback: (Result<LiraProject>) -> Unit
    ) {
        val cleanName = name.trim()
        val cleanDescription = description.trim()
        val cleanStatus = status.trim()
        val cleanRepository = repository
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        if (
            cleanName.isBlank() ||
            cleanName.length > MAX_NAME_LENGTH
        ) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El nombre debe tener entre 1 y 200 caracteres."
                    )
                )
            )
            return
        }

        if (
            cleanDescription.length >
            MAX_DESCRIPTION_LENGTH
        ) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "La descripción no puede superar los 5000 caracteres."
                    )
                )
            )
            return
        }

        if (cleanStatus.length > MAX_STATUS_LENGTH) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El estado no puede superar los 50 caracteres."
                    )
                )
            )
            return
        }

        if (
            cleanRepository != null &&
            cleanRepository.length > MAX_REPOSITORY_LENGTH
        ) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El repositorio no puede superar los 500 caracteres."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("name", cleanName)
            put("description", cleanDescription)
            put("status", cleanStatus)
            put(
                "repository",
                cleanRepository ?: JSONObject.NULL
            )
        }

        authenticatedRequest(
            method = "POST",
            path = "/api/projects",
            body = body,
            parser = ::parseSingleProject,
            callback = callback
        )
    }

    /**
     * Actualiza un proyecto existente.
     *
     * Solo se modifican los campos proporcionados.
     * Usa clearRepository = true para desvincular el repositorio.
     */
    fun updateProject(
        projectId: String,
        name: String? = null,
        description: String? = null,
        status: String? = null,
        repository: String? = null,
        clearRepository: Boolean = false,
        callback: (Result<LiraProject>) -> Unit
    ) {
        val id = normalizeProjectId(projectId)

        if (id == null) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del proyecto no es válido."
                    )
                )
            )
            return
        }

        if (clearRepository && repository != null) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "No puedes establecer y limpiar el repositorio al mismo tiempo."
                    )
                )
            )
            return
        }

        val body = JSONObject()

        if (name != null) {
            val clean = name.trim()

            if (
                clean.isBlank() ||
                clean.length > MAX_NAME_LENGTH
            ) {
                deliverResult(
                    callback,
                    Result.failure(
                        IllegalArgumentException(
                            "El nombre debe tener entre 1 y 200 caracteres."
                        )
                    )
                )
                return
            }

            body.put("name", clean)
        }

        if (description != null) {
            val clean = description.trim()

            if (clean.length > MAX_DESCRIPTION_LENGTH) {
                deliverResult(
                    callback,
                    Result.failure(
                        IllegalArgumentException(
                            "La descripción no puede superar los 5000 caracteres."
                        )
                    )
                )
                return
            }

            body.put("description", clean)
        }

        if (status != null) {
            val clean = status.trim()

            if (
                clean.isBlank() ||
                clean.length > MAX_STATUS_LENGTH
            ) {
                deliverResult(
                    callback,
                    Result.failure(
                        IllegalArgumentException(
                            "El estado no es válido."
                        )
                    )
                )
                return
            }

            body.put("status", clean)
        }

        if (repository != null) {
            val clean = repository.trim()

            if (clean.length > MAX_REPOSITORY_LENGTH) {
                deliverResult(
                    callback,
                    Result.failure(
                        IllegalArgumentException(
                            "El repositorio no puede superar los 500 caracteres."
                        )
                    )
                )
                return
            }

            body.put(
                "repository",
                clean.ifBlank { JSONObject.NULL }
            )
        } else if (clearRepository) {
            body.put("repository", JSONObject.NULL)
        }

        if (body.length() == 0) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "Debes indicar al menos un campo para actualizar."
                    )
                )
            )
            return
        }

        authenticatedRequest(
            method = "PATCH",
            path = "/api/projects/${encode(id)}",
            body = body,
            parser = ::parseSingleProject,
            callback = callback
        )
            }

    /**
     * Elimina un proyecto propio.
     *
     * El backend rechazará la operación si existen
     * tareas, notas o recuerdos vinculados.
     */
    fun deleteProject(
        projectId: String,
        callback: (Result<LiraProjectDeleteResult>) -> Unit
    ) {
        val id = normalizeProjectId(projectId)

        if (id == null) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del proyecto no es válido."
                    )
                )
            )
            return
        }

        authenticatedRequest(
            method = "DELETE",
            path = "/api/projects/${encode(id)}",
            body = null,
            parser = { value ->

                val result = value as? JSONObject
                    ?: throw Exception(
                        "El servidor no devolvió el resultado de la eliminación."
                    )

                val deleted = result.optBoolean(
                    "deleted",
                    false
                )

                val returnedId = result.optString(
                    "projectId",
                    id
                )

                if (!deleted) {
                    throw Exception(
                        "El servidor no confirmó la eliminación del proyecto."
                    )
                }

                LiraProjectDeleteResult(
                    deleted = true,
                    projectId = returnedId
                )
            },
            callback = callback
        )
    }

    /**
     * Ejecuta solicitudes autenticadas.
     * Las respuestas y errores se entregan en el hilo principal.
     */
    private fun <T> authenticatedRequest(
        method: String,
        path: String,
        body: JSONObject?,
        parser: (Any?) -> T,
        callback: (Result<T>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                deliver(
                    callback,
                    Result.failure(error)
                )
                return@getToken
            }

            executor.execute {
                try {
                    val result = executeRequest(
                        method = method,
                        path = path,
                        body = body,
                        token = token,
                        parser = parser
                    )

                    deliver(
                        callback,
                        Result.success(result)
                    )

                } catch (error: Exception) {
                    deliver(
                        callback,
                        Result.failure(error)
                    )
                }
            }
        }
    }

    /**
     * Comunicación HTTPS con el backend de LIRA.
     */
    private fun <T> executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String,
        parser: (Any?) -> T
    ): T {
        val connection = (
            URL("$BASE_URL$path").openConnection()
                as HttpURLConnection
            )

        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = 30000

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            if (body != null) {
                connection.doOutput = true

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json; charset=utf-8"
                )

                connection.outputStream.use { output ->
                    output.write(
                        body.toString().toByteArray(
                            Charsets.UTF_8
                        )
                    )
                    output.flush()
                }
            }

            val statusCode = connection.responseCode

            val stream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText = stream?.use {
                BufferedReader(
                    InputStreamReader(
                        it,
                        Charsets.UTF_8
                    )
                ).use { reader ->
                    reader.readText()
                }
            } ?: ""

            val response = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida.",
                    error
                )
            }

            if (statusCode !in 200..299) {
                throw Exception(
                    "Error HTTP $statusCode: " +
                        response.optString(
                            "error",
                            "No se pudo completar la operación."
                        )
                )
            }

            if (
                !response.optBoolean(
                    "success",
                    false
                )
            ) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo completar la operación."
                    )
                )
            }

            if (!response.has("result")) {
                throw Exception(
                    "El servidor no devolvió los datos esperados."
                )
            }

            return parser(response.opt("result"))

        } finally {
            connection.disconnect()
        }
    }
}
