package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * API exclusiva del panel administrativo de LIRA Grupos.
 *
 * No utiliza las rutas del canal público #lira.
 * El servidor vuelve a comprobar los permisos administrativos
 * en cada operación.
 */
object LiraGroupAdminApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_MESSAGE_LENGTH = 10000
    private const val MAX_MEMBER_ID_LENGTH = 128

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun fail(
        callback: (Result<LiraGroupsResponse>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }

    private fun encode(
        value: String,
        fieldName: String,
        maxLength: Int,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ): String? {
        val clean = value.trim()

        if (clean.isBlank() || clean.length > maxLength) {
            fail(
                callback,
                IllegalArgumentException(
                    "El campo $fieldName no es válido."
                )
            )
            return null
        }

        return URLEncoder.encode(clean, "UTF-8")
    }

    /**
     * Recupera el historial privado del panel administrativo.
     * No consulta ni modifica el historial público de #lira.
     */
    fun getAdminHistory(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(
            groupId,
            "groupId",
            200,
            callback
        ) ?: return

        request(
            method = "GET",
            path = "/api/groups/$id/lira/admin/messages",
            callback = callback
        )
    }

    /**
     * Envía una consulta desde el panel administrativo.
     * El backend conserva este historial separado de #lira.
     */
    fun sendAdminMessage(
        groupId: String,
        message: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(
            groupId,
            "groupId",
            200,
            callback
        ) ?: return

        val cleanMessage = message.trim()

        if (
            cleanMessage.isBlank() ||
            cleanMessage.length > MAX_MESSAGE_LENGTH
        ) {
            fail(
                callback,
                IllegalArgumentException(
                    "El mensaje debe tener entre 1 y " +
                        "$MAX_MESSAGE_LENGTH caracteres."
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("message", cleanMessage)
        }

        request(
            method = "POST",
            path = "/api/groups/$id/lira/admin/messages",
            body = body,
            callback = callback
        )
    }

    /**
     * Autoriza a un miembro existente para administrar LIRA.
     * No modifica su rol general dentro de la comunidad.
     */
    fun addAdmin(
        groupId: String,
        memberId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(
            groupId,
            "groupId",
            200,
            callback
        ) ?: return

        val newAdminId = memberId.trim()

        if (
            newAdminId.isBlank() ||
            newAdminId.length > MAX_MEMBER_ID_LENGTH
        ) {
            fail(
                callback,
                IllegalArgumentException(
                    "El identificador del miembro no es válido."
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("newAdminId", newAdminId)
        }

        request(
            method = "POST",
            path = "/api/groups/$id/lira/admins",
            body = body,
            callback = callback
        )
    }

    /**
     * Retira la autorización administrativa de LIRA.
     * No elimina a la persona de la comunidad.
     */
    fun removeAdmin(
        groupId: String,
        memberId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(
            groupId,
            "groupId",
            200,
            callback
        ) ?: return

        val adminId = encode(
            memberId,
            "adminId",
            MAX_MEMBER_ID_LENGTH,
            callback
        ) ?: return

        request(
            method = "DELETE",
            path = "/api/groups/$id/lira/admins/$adminId",
            callback = callback
        )
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                fail(callback, error)
                return@getToken
            }

            executor.execute {
                try {
                    val response = executeRequest(
                        method = method,
                        path = path,
                        body = body,
                        token = token
                    )

                    mainHandler.post {
                        callback(Result.success(response))
                    }
                } catch (error: Exception) {
                    fail(callback, error)
                }
            }
        }
    }

    private fun executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String
    ): LiraGroupsResponse {
        val connection = (
            URL("$BASE_URL$path").openConnection()
                as HttpURLConnection
        )

        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = 60000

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

                OutputStreamWriter(
                    connection.outputStream,
                    Charsets.UTF_8
                ).use { writer ->
                    writer.write(body.toString())
                    writer.flush()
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

            val responseJson = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida."
                )
            }

            if (statusCode !in 200..299) {
                throw Exception(
                    "Error HTTP $statusCode: " +
                        responseJson.optString(
                            "error",
                            "No se pudo completar la operación."
                        )
                )
            }

            if (!responseJson.optBoolean("success", false)) {
                throw Exception(
                    responseJson.optString(
                        "error",
                        "No se pudo completar la operación."
                    )
                )
            }

            return LiraGroupsResponse(
                success = true,
                result = responseJson.opt("result")
            )
        } finally {
            connection.disconnect()
        }
    }
}
