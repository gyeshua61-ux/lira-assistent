                        }

                        output.write(buffer, 0, count)
                    }

                    output.flush()
                }

                if (totalBytes == 0L) {
                    throw IllegalArgumentException(
                        "El vídeo seleccionado está vacío."
                    )
                }

                val statusCode = connection.responseCode
                val responseText = readResponse(connection)
                val response = parseResponse(responseText)

                val jobJson = response.optJSONObject("job")

                if (jobJson == null) {
                    throw Exception(
                        response.optString(
                            "error",
                            "El servidor no devolvió el trabajo de stickers."
                        )
                    )
                }

                if (statusCode !in 200..299 && statusCode != 422) {
                    throw Exception(
                        response.optString(
                            "error",
                            "No se pudo procesar el vídeo."
                        )
                    )
                }

                return parseJob(
                    jobJson = jobJson,
                    published = response.optBoolean(
                        "published",
                        false
                    )
                )

            } finally {
                connection.disconnect()
            }
        }
    }

    private fun executeStartModeration(
        jobId: String,
        token: String
    ): LiraStickerJob {
        val connection = URL(
            "$BASE_URL$DRAFT_PATH/$jobId/moderate"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT
            connection.doOutput = false
            connection.useCaches = false
            setAuthHeaders(connection, token)

            val statusCode = connection.responseCode
            val response = parseResponse(readResponse(connection))
            val jobJson = response.optJSONObject("job")
                ?: throw Exception(
                    response.optString(
                        "error",
                        "El servidor no devolvió el resultado de moderación."
                    )
                )

            if (statusCode !in 200..299 && statusCode != 422) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo iniciar la moderación."
                    )
                )
            }

            return parseJob(
                jobJson = jobJson,
                published = response.optBoolean("published", false)
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun executeGetJob(
        jobId: String,
        token: String
    ): LiraStickerJob {

        val connection = URL(
            "$BASE_URL/api/stickers/jobs/$jobId"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT

            setAuthHeaders(connection, token)

            val statusCode = connection.responseCode
            val responseText = readResponse(connection)
            val response = parseResponse(responseText)

            if (statusCode !in 200..299) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo consultar el trabajo."
                    )
                )
            }

            val jobJson = response.optJSONObject("job")
                ?: throw Exception(
                    "El servidor no devolvió el trabajo solicitado."
                )

            return parseJob(
                jobJson = jobJson,
                published = response.optBoolean(
                    "published",
                    false
                )
            )

        } finally {
            connection.disconnect()
        }
    }

    private fun executeDeleteJob(
        jobId: String,
        token: String
    ): LiraStickerJob {

        val connection = URL(
            "$BASE_URL/api/stickers/jobs/$jobId"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "DELETE"
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT

            setAuthHeaders(connection, token)

            val statusCode = connection.responseCode
            val responseText = readResponse(connection)
            val response = parseResponse(responseText)

            if (statusCode !in 200..299) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo eliminar el trabajo."
                    )
                )
            }

            val jobJson = response.optJSONObject("job")
                ?: throw Exception(
                    "El servidor no confirmó la eliminación."
                )

            return parseJob(
                jobJson = jobJson,
                published = response.optBoolean(
                    "published",
                    false
                )
            )

        } finally {
            connection.disconnect()
        }
    }

    private fun setAuthHeaders(
        connection: HttpURLConnection,
        token: String
    ) {
        connection.setRequestProperty(
            "Authorization",
            "Bearer $token"
        )

        connection.setRequestProperty(
            "Accept",
            "application/json"
        )
    }

    private fun readResponse(
        connection: HttpURLConnection
    ): String {
        val statusCode = connection.responseCode

        val stream = if (statusCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        }

        return stream?.use {
            BufferedReader(
                InputStreamReader(it, Charsets.UTF_8)
            ).use { reader ->
                reader.readText()
            }
        }.orEmpty()
    }

    private fun parseResponse(
        responseText: String
    ): JSONObject {
        return try {
            JSONObject(responseText)
        } catch (error: Exception) {
            throw Exception(
                "El servidor devolvió una respuesta no válida.",
                error
            )
        }
    }

    private fun parseJob(
        jobJson: JSONObject,
        published: Boolean
    ): LiraStickerJob {

        val jobId = jobJson.optString("id")

        if (jobId.isBlank()) {
            throw Exception(
                "El servidor devolvió un trabajo sin identificador."
            )
        }

        return LiraStickerJob(
            id = jobId,
            state = jobJson.optString(
                "state",
                "UNKNOWN"
            ),
            sha256 = nullableString(
                jobJson,
                "sha256"
            ),
            sizeBytes = jobJson.optLong(
                "sizeBytes",
                0L
            ),
            createdAt = nullableString(
                jobJson,
                "createdAt"
            ),
            updatedAt = nullableString(
                jobJson,
                "updatedAt"
            ),
            expiresAt = nullableString(
                jobJson,
                "expiresAt"
            ),
            moderation = nullableJsonString(
                jobJson,
                "moderation"
            ),
            error = nullableString(
                jobJson,
                "error"
            ),
            published = published
        )
    }

    private fun nullableString(
        json: JSONObject,
        key: String
    ): String? {
        val value = json.opt(key)

        return if (
            value == null ||
            value == JSONObject.NULL ||
            value.toString().isBlank()
        ) {
            null
        } else {
            value.toString()
        }
    }

    private fun nullableJsonString(
        json: JSONObject,
        key: String
    ): String? {
        val value = json.opt(key)

        return if (
            value == null ||
            value == JSONObject.NULL
        ) {
            null
        } else {
            value.toString()
        }
    }

    private fun isValidJobId(
        jobId: String
    ): Boolean {
        return jobId.isNotBlank() &&
            jobId.length <= 128 &&
            jobId.matches(
                Regex("^[a-zA-Z0-9_-]+$")
            )
    }
}
