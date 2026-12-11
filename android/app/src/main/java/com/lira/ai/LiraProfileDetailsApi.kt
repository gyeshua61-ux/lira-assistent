package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class LiraProfileDetails(
    val bio: String = "",
    val externalLink: String = "",
    val pronouns: String = ""
)

object LiraProfileDetailsApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val PROFILE_PATH =
        "/api/accounts/profile/details"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getDetails(
        callback: (Result<LiraProfileDetails>) -> Unit
    ) {
        request("GET", null, callback)
    }

    fun saveDetails(
        details: LiraProfileDetails,
        callback: (Result<LiraProfileDetails>) -> Unit
    ) {
        if (details.bio.length > 300) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "La biografía no puede superar los 300 caracteres."
                    )
                )
            )
            return
        }

        if (details.pronouns.length > 60) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "Los pronombres no pueden superar los 60 caracteres."
                    )
                )
            )
            return
        }

        if (details.externalLink.length > 200) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El enlace no puede superar los 200 caracteres."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("bio", details.bio.trim())
            put("externalLink", details.externalLink.trim())
            put("pronouns", details.pronouns.trim())
        }

        request("PUT", body, callback)
    }

    private fun request(
        method: String,
        body: JSONObject?,
        callback: (Result<LiraProfileDetails>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val connection = (
                        URL("$BASE_URL$PROFILE_PATH")
                            .openConnection() as HttpURLConnection
                        )

                    val details = try {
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

                            OutputStreamWriter(
                                connection.outputStream,
                                Charsets.UTF_8
                            ).use { writer ->
                                writer.write(body.toString())
                            }
                        }

                        val status = connection.responseCode
                        val stream = if (status in 200..299) {
                            connection.inputStream
                        } else {
                            connection.errorStream
                        }

                        val responseText = stream?.use {
                            BufferedReader(
                                InputStreamReader(it, Charsets.UTF_8)
                            ).use { reader ->
                                reader.readText()
                            }
                        } ?: ""

                        val response = JSONObject(responseText)

                        if (status !in 200..299 ||
                            !response.optBoolean("success", false)
                        ) {
                            throw Exception(
                                response.optString(
                                    "error",
                                    "No se pudieron guardar los datos del perfil."
                                )
                            )
                        }

                        val data = response.getJSONObject("result")

                        LiraProfileDetails(
                            bio = data.optString("bio", ""),
                            externalLink = data.optString(
                                "externalLink", ""
                            ),
                            pronouns = data.optString("pronouns", "")
                        )
                    } finally {
                        connection.disconnect()
                    }

                    mainHandler.post {
                        callback(Result.success(details))
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }
}
