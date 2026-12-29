package com.lira.ai

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Acceso local al catálogo público de servicios musicales.
 *
 * No utiliza Railway, OAuth, credenciales privadas ni tokens.
 * La reproducción queda a cargo de la aplicación o web oficial.
 */
object LiraPublicMusicCatalog {

    enum class Provider(
        val displayName: String
    ) {
        SPOTIFY("Spotify"),
        SOUNDCLOUD("SoundCloud")
    }

    private const val MAX_QUERY_LENGTH = 120

    private val allowedMusicHosts = setOf(
        "open.spotify.com",
        "spotify.link",
        "soundcloud.com",
        "www.soundcloud.com",
        "on.soundcloud.com"
    )

    /**
     * Abre la búsqueda pública del proveedor seleccionado.
     */
    fun search(
        context: Context,
        provider: Provider,
        query: String
    ): Result<Unit> {
        val cleanQuery = query
            .trim()
            .take(MAX_QUERY_LENGTH)

        if (cleanQuery.isBlank()) {
            return Result.failure(
                IllegalArgumentException(
                    "Escribe el nombre de una canción o artista."
                )
            )
        }

        val encodedQuery = Uri.encode(cleanQuery)

        val searchUri = when (provider) {
            Provider.SPOTIFY -> {
                Uri.parse(
                    "https://open.spotify.com/search/$encodedQuery"
                )
            }

            Provider.SOUNDCLOUD -> {
                Uri.parse(
                    "https://soundcloud.com/search/sounds?q=$encodedQuery"
                )
            }
        }

        return openHttpsUri(
            context = context,
            uri = searchUri
        )
    }

    /**
     * Abre un enlace musical público y verifica su dominio.
     */
    fun openMusicLink(
        context: Context,
        rawUrl: String
    ): Result<Unit> {
        val cleanUrl = rawUrl.trim()

        if (cleanUrl.isBlank() || cleanUrl.length > 2048) {
            return Result.failure(
                IllegalArgumentException(
                    "El enlace musical no es válido."
                )
            )
        }

        val uri = try {
            Uri.parse(cleanUrl)
        } catch (_: Exception) {
            return Result.failure(
                IllegalArgumentException(
                    "No se pudo interpretar el enlace musical."
                )
            )
        }

        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()

        if (
            scheme != "https" ||
            host !in allowedMusicHosts ||
            uri.userInfo != null
        ) {
            return Result.failure(
                SecurityException(
                    "Solo se permiten enlaces oficiales de Spotify y SoundCloud."
                )
            )
        }

        return openHttpsUri(
            context = context,
            uri = uri
        )
    }

    private fun openHttpsUri(
        context: Context,
        uri: Uri
    ): Result<Unit> {
        if (
            uri.scheme != "https" ||
            uri.host.isNullOrBlank()
        ) {
            return Result.failure(
                IllegalArgumentException(
                    "La dirección musical no es segura."
                )
            )
        }

        val intent = Intent(
            Intent.ACTION_VIEW,
            uri
        ).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }

        return try {
            context.startActivity(intent)
            Result.success(Unit)
        } catch (_: ActivityNotFoundException) {
            Result.failure(
                IllegalStateException(
                    "No hay una aplicación o navegador disponible para abrir este servicio."
                )
            )
        } catch (_: Exception) {
            Result.failure(
                IllegalStateException(
                    "No se pudo abrir el servicio musical."
                )
            )
        }
    }
}
