package io.github.natank25.api

import io.github.natank25.api.model.GeneratedNotes
import io.github.natank25.api.model.NewRelease
import io.github.natank25.api.model.Release
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/** A repository's releases, through REST. */
class ReleasesApi(private val client: GitHubRestClient) {
    /** The newest releases, drafts included for those who may see them. */
    suspend fun releases(repo: RepoCoordinates, count: Int = PAGE_SIZE): List<Release> {
        val response = client.call("GET", "/repos/${repo.fullName}/releases", mapOf("per_page" to count.toString()))
        return client.decode(response, ListSerializer(ReleaseDto.serializer())).map { it.toModel() }
    }

    /** The newest tag names. */
    suspend fun tags(repo: RepoCoordinates, count: Int = PAGE_SIZE): List<String> {
        val response = client.call("GET", "/repos/${repo.fullName}/tags", mapOf("per_page" to count.toString()))
        return client.decode(response, ListSerializer(TagDto.serializer())).map { it.name }
    }

    suspend fun defaultBranch(repo: RepoCoordinates): String =
        client.decode(client.call("GET", "/repos/${repo.fullName}"), RepositoryRestDto.serializer()).defaultBranch

    /**
     * GitHub's notes for a release at [tag]: the pull requests merged since [previousTag] (since the latest release
     * when null), grouped as the repository's `.github/release.yml` says.
     */
    suspend fun generateNotes(repo: RepoCoordinates, tag: String, target: String?, previousTag: String?): GeneratedNotes {
        val body = buildJsonObject {
            put("tag_name", tag)
            target?.let { put("target_commitish", it) }
            previousTag?.let { put("previous_tag_name", it) }
        }
        val response = client.call("POST", "/repos/${repo.fullName}/releases/generate-notes", body = body)
        return client.decode(response, NotesDto.serializer()).let { GeneratedNotes(it.name, it.body) }
    }

    suspend fun create(repo: RepoCoordinates, release: NewRelease): Release {
        val body = buildJsonObject {
            put("tag_name", release.tag)
            release.target?.let { put("target_commitish", it) }
            put("name", release.name)
            put("body", release.body)
            put("draft", release.draft)
            put("prerelease", release.prerelease)
        }
        return client.decode(client.call("POST", "/repos/${repo.fullName}/releases", body = body), ReleaseDto.serializer()).toModel()
    }

    /** Publishes a draft. */
    suspend fun publish(repo: RepoCoordinates, releaseId: Long): Release {
        val response = client.call("PATCH", "/repos/${repo.fullName}/releases/$releaseId", body = buildJsonObject { put("draft", false) })
        return client.decode(response, ReleaseDto.serializer()).toModel()
    }

    suspend fun delete(repo: RepoCoordinates, releaseId: Long) {
        client.call("DELETE", "/repos/${repo.fullName}/releases/$releaseId")
    }

    companion object {
        const val PAGE_SIZE = 30
    }
}

@Serializable
internal data class ReleaseAuthorDto(val login: String)

@Serializable
internal data class ReleaseDto(
    val id: Long,
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("created_at") val createdAt: String,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val author: ReleaseAuthorDto? = null,
) {
    fun toModel() = Release(
        id = id, tag = tagName, name = name.orEmpty(), body = body.orEmpty(), draft = draft, prerelease = prerelease,
        createdAt = Instant.parse(createdAt), publishedAt = publishedAt?.let(Instant::parse), url = htmlUrl, author = author?.login,
    )
}

@Serializable
internal data class TagDto(val name: String)

@Serializable
internal data class NotesDto(val name: String = "", val body: String = "")
