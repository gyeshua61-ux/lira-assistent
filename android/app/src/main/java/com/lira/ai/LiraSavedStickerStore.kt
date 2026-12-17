package com.lira.ai

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class LiraSavedSticker(
    val id: String,
    val mediaUrl: String,
    val contentType: String,
    val savedAt: Long
)

object LiraSavedStickerStore {

    const val SAVED_STICKER_ID_PREFIX = "received_"

    private const val PREFERENCES_NAME = "lira_received_stickers"
    private const val DATA_KEY_PREFIX = "stickers_"

    private val lock = Any()

    private val allowedVideoTypes = setOf(
        "video/mp4",
        "video/quicktime",
        "video/webm",
        "video/3gpp"
    )

    fun isSavedStickerId(stickerId: String): Boolean {
        return stickerId.startsWith(SAVED_STICKER_ID_PREFIX)
    }

    fun load(
        context: Context,
        userId: String
    ): List<LiraSavedSticker> {
        if (userId.isBlank()) {
            return emptyList()
        }

        return synchronized(lock) {
            readUnlocked(
                context = context,
                userId = userId
            )
        }
    }

    fun find(
        context: Context,
        userId: String,
        stickerId: String
    ): LiraSavedSticker? {
        if (
            userId.isBlank() ||
            !isSavedStickerId(stickerId)
        ) {
            return null
        }

        return load(context, userId)
            .firstOrNull { it.id == stickerId }
    }

    fun contains(
        context: Context,
        userId: String,
        mediaUrl: String
    ): Boolean {
        if (userId.isBlank() || mediaUrl.isBlank()) {
            return false
        }

        return load(context, userId)
            .any { it.mediaUrl == mediaUrl }
    }

    fun save(
        context: Context,
        userId: String,
        mediaUrl: String,
        contentType: String
    ): Boolean {
        if (
            userId.isBlank() ||
            !isValidMediaUrl(mediaUrl)
        ) {
            return false
        }

        val normalizedContentType = contentType
            .substringBefore(";")
            .trim()
            .lowercase()

        if (normalizedContentType !in allowedVideoTypes) {
            return false
        }

        return synchronized(lock) {
            val currentItems = readUnlocked(
                context = context,
                userId = userId
            )

            if (currentItems.any { it.mediaUrl == mediaUrl }) {
                return@synchronized true
            }

            val updatedItems = currentItems + LiraSavedSticker(
                id = createId(mediaUrl),
                mediaUrl = mediaUrl,
                contentType = normalizedContentType,
                savedAt = System.currentTimeMillis()
            )

            val jsonArray = JSONArray()

            updatedItems.forEach { sticker ->
                jsonArray.put(
                    JSONObject()
                        .put("mediaUrl", sticker.mediaUrl)
                        .put("contentType", sticker.contentType)
                        .put("savedAt", sticker.savedAt)
                )
            }

            preferences(context)
                .edit()
                .putString(storageKey(userId), jsonArray.toString())
                .commit()
        }
    }

    private fun readUnlocked(
        context: Context,
        userId: String
    ): List<LiraSavedSticker> {
        val raw = preferences(context)
            .getString(storageKey(userId), null)
            ?: return emptyList()

        val jsonArray = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return emptyList()
        }

        val stickers = mutableListOf<LiraSavedSticker>()

        for (index in 0 until jsonArray.length()) {
            val item = jsonArray.optJSONObject(index) ?: continue
            val mediaUrl = item.optString("mediaUrl", "")
            val contentType = item
                .optString("contentType", "video/mp4")
                .substringBefore(";")
                .trim()
                .lowercase()

            if (
                !isValidMediaUrl(mediaUrl) ||
                contentType !in allowedVideoTypes
            ) {
                continue
            }

            stickers.add(
                LiraSavedSticker(
                    id = createId(mediaUrl),
                    mediaUrl = mediaUrl,
                    contentType = contentType,
                    savedAt = item.optLong("savedAt", 0L)
                )
            )
        }

        return stickers.sortedByDescending { it.savedAt }
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )

    private fun storageKey(userId: String): String {
        return DATA_KEY_PREFIX + userId
    }

    private fun isValidMediaUrl(mediaUrl: String): Boolean {
        return try {
            val uri = Uri.parse(mediaUrl)

            uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null
        } catch (_: Exception) {
            false
        }
    }

    private fun createId(mediaUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(mediaUrl.toByteArray(Charsets.UTF_8))

        val hash = digest.joinToString("") { byte ->
            (byte.toInt() and 0xFF)
                .toString(16)
                .padStart(2, '0')
        }

        return SAVED_STICKER_ID_PREFIX + hash
    }
}
