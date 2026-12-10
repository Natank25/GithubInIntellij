package io.github.natank25.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

class UserApi(private val client: GitHubGraphQLClient) {
    /** The login of the token's owner; also a cheap way to check that a token works. */
    suspend fun viewerLogin(): String = client.query("user/viewer", JsonObject(emptyMap()), ViewerData.serializer()).viewer.login
}

@Serializable
private data class ViewerDto(val login: String)

@Serializable
private data class ViewerData(val viewer: ViewerDto)
