
package com.lira.ai

import org.json.JSONArray
import org.json.JSONObject

data class LiraRemoteGroup(
    val id: String,
    val name: String,
    val description: String,
    val visibility: String,
    val memberCount: Int,
    val createdAt: String
) {
    val isPublic: Boolean
        get() = visibility == "public"

    val initial: String
        get() = name.firstOrNull()?.uppercase() ?: "L"
}

data class LiraRemoteMember(
    val userId: String,
    val role: String,
    val joinedAt: String
)

data class LiraRemoteJoinRequestProfile(
    val displayName: String,
    val liraId: String,
    val photoUrl: String?
)

data class LiraRemoteJoinRequest(
    val id: String,
    val userId: String,
    val status: String,
    val createdAt: String,
    val profile: LiraRemoteJoinRequestProfile
)

data class LiraRemoteInvitation(
    val id: String,
    val groupId: String,
    val groupName: String,
    val groupDescription: String,
    val invitedBy: String,
    val createdAt: String
)

object LiraGroupsModels {

    fun groups(response: LiraGroupsResponse): List<LiraRemoteGroup> {
        val array = response.result as? JSONArray ?: return emptyList()

        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val group = parseGroup(item) ?: continue
                add(group)
            }
        }
    }

    fun group(response: LiraGroupsResponse): LiraRemoteGroup? {
        val item = response.result as? JSONObject ?: return null
        return parseGroup(item)
    }

    fun members(response: LiraGroupsResponse): List<LiraRemoteMember> {
        val array = response.result as? JSONArray ?: return emptyList()

        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val userId = item.optString("userId")

                if (userId.isBlank()) continue

                add(
                    LiraRemoteMember(
                        userId = userId,
                        role = item.optString("role", "MEMBER"),
                        joinedAt = item.optString("joinedAt")
                    )
                )
            }
        }
    }

    fun joinRequests(
        response: LiraGroupsResponse
    ): List<LiraRemoteJoinRequest> {
        val array = response.result as? JSONArray ?: return emptyList()

        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id")
                val userId = item.optString("userId")

                if (id.isBlank() || userId.isBlank()) continue

                val profileJson = item.optJSONObject("profile")

                val photoUrl = profileJson
                    ?.takeIf { it.has("photoUrl") && !it.isNull("photoUrl") }
                    ?.optString("photoUrl")
                    ?.takeIf { it.isNotBlank() }

                val profile = LiraRemoteJoinRequestProfile(
                    displayName = profileJson
                        ?.optString("displayName")
                        ?.takeIf { it.isNotBlank() }
                        ?: "",
                    liraId = profileJson
                        ?.optString("liraId")
                        ?.takeIf { it.isNotBlank() }
                        ?: "",
                    photoUrl = photoUrl
                )

                add(
                    LiraRemoteJoinRequest(
                        id = id,
                        userId = userId,
                        status = item.optString("status"),
                        createdAt = item.optString("createdAt"),
                        profile = profile
                    )
                )
            }
        }
    }

    fun invitations(
        response: LiraGroupsResponse
    ): List<LiraRemoteInvitation> {
        val array = response.result as? JSONArray ?: return emptyList()

        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id")
                val groupId = item.optString("groupId")

                if (id.isBlank() || groupId.isBlank()) continue

                add(
                    LiraRemoteInvitation(
                        id = id,
                        groupId = groupId,
                        groupName = item.optString("groupName"),
                        groupDescription = item.optString("groupDescription"),
                        invitedBy = item.optString("invitedBy"),
                        createdAt = item.optString("createdAt")
                    )
                )
            }
        }
    }

    private fun parseGroup(item: JSONObject): LiraRemoteGroup? {
        val id = item.optString("id")
        val name = item.optString("name")

        if (id.isBlank() || name.isBlank()) return null

        return LiraRemoteGroup(
            id = id,
            name = name,
            description = item.optString("description"),
            visibility = item.optString("visibility", "public"),
            memberCount = item.optInt("memberCount", 0),
            createdAt = item.optString("createdAt")
        )
    }
}
