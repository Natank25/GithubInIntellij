package io.github.natank25.api

import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.NotificationsPage
import io.github.natank25.api.model.RunState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/** The notification inbox, through REST (GraphQL has no notifications). Needs the `notifications` or `repo` scope. */
class NotificationsApi(private val client: GitHubRestClient) {
    /**
     * The newest threads, [all] including read ones, [participating] only those the user takes part in, up to
     * [MAX_PAGES] pages. With [ifModifiedSince] (a previous [NotificationsPage.lastModified]), an unchanged inbox
     * answers with no threads.
     */
    suspend fun list(all: Boolean, participating: Boolean, ifModifiedSince: String? = null): NotificationsPage {
        val threads = mutableListOf<GitHubNotification>()
        var lastModified: String? = null
        var pollInterval: Int? = null
        for (page in 1..MAX_PAGES) {
            val response = client.call(
                "GET", "/notifications",
                query = mapOf("all" to all.toString(), "participating" to participating.toString(), "per_page" to PAGE_SIZE.toString(), "page" to page.toString()),
                headers = if (page == 1 && ifModifiedSince != null) mapOf("If-Modified-Since" to ifModifiedSince) else emptyMap(),
            )
            if (page == 1) {
                pollInterval = response.header("x-poll-interval")?.toIntOrNull()
                lastModified = response.header("last-modified") ?: ifModifiedSince
                if (response.status == GitHubRestClient.NOT_MODIFIED) return NotificationsPage(null, ifModifiedSince, pollInterval)
            }
            threads += client.decode(response, ListSerializer(NotificationDto.serializer())).map { it.toModel() }
            if (response.header("link")?.contains("rel=\"next\"") != true) break
        }
        return NotificationsPage(threads.distinctBy { it.id }, lastModified, pollInterval)
    }

    suspend fun markRead(threadId: String) {
        client.call("PATCH", "/notifications/threads/$threadId")
    }

    /** Takes the thread out of the inbox; it comes back with new activity. */
    suspend fun markDone(threadId: String) {
        client.call("DELETE", "/notifications/threads/$threadId")
    }

    /** No more notifications for the thread until the user is mentioned again; doesn't remove it from the inbox. */
    suspend fun unsubscribe(threadId: String) {
        client.call("DELETE", "/notifications/threads/$threadId/subscription")
    }

    /** Marks everything updated before [before] read, in [repository] ("owner/name") only when given. */
    suspend fun markAllRead(repository: String?, before: Instant) {
        val body = buildJsonObject {
            put("last_read_at", before.toString())
            put("read", true)
        }
        client.call("PUT", if (repository == null) "/notifications" else "/repos/$repository/notifications", body = body)
    }

    companion object {
        const val PAGE_SIZE = 50
        const val MAX_PAGES = 2

        private val NUMBERED = Regex("""/(?:issues|pulls)/(\d+)$""")
        private val COMMIT = Regex("""/commits/([0-9a-fA-F]+)$""")

        internal fun subjectOf(type: String): NotificationSubject = when (type) {
            "Issue" -> NotificationSubject.ISSUE
            "PullRequest" -> NotificationSubject.PULL_REQUEST
            "Release" -> NotificationSubject.RELEASE
            "Discussion" -> NotificationSubject.DISCUSSION
            "Commit" -> NotificationSubject.COMMIT
            "CheckSuite" -> NotificationSubject.CHECK_SUITE
            "RepositoryVulnerabilityAlert", "RepositoryDependabotAlertsThread", "SecurityAdvisory", "RepositoryAdvisory" ->
                NotificationSubject.SECURITY_ALERT
            else -> NotificationSubject.OTHER
        }

        private val RUN_RESULT = Regex("""\bworkflow run (?:was )?(succeeded|failed|cancell?ed|skipped)\b""", RegexOption.IGNORE_CASE)

        /** A CI notification's run result, from its title; null when the title doesn't say. */
        internal fun runStateOf(title: String): RunState? = when (RUN_RESULT.find(title)?.groupValues?.get(1)?.lowercase()) {
            "succeeded" -> RunState.SUCCESS
            "failed" -> RunState.FAILURE
            "cancelled", "canceled" -> RunState.CANCELLED
            "skipped" -> RunState.SKIPPED
            else -> null
        }

        /** The subject's page, from its API address ([apiUrl]) and the repository's page. */
        internal fun webUrl(subject: NotificationSubject, apiUrl: String?, repositoryUrl: String): String {
            val number = apiUrl?.let { NUMBERED.find(it) }?.groupValues?.get(1)
            val base = repositoryUrl.trimEnd('/')
            return when (subject) {
                NotificationSubject.ISSUE -> number?.let { "$base/issues/$it" } ?: "$base/issues"
                NotificationSubject.PULL_REQUEST -> number?.let { "$base/pull/$it" } ?: "$base/pulls"
                NotificationSubject.COMMIT -> apiUrl?.let { COMMIT.find(it) }?.groupValues?.get(1)?.let { "$base/commit/$it" } ?: "$base/commits"
                NotificationSubject.RELEASE -> "$base/releases"
                NotificationSubject.DISCUSSION -> "$base/discussions"
                NotificationSubject.CHECK_SUITE -> "$base/actions"
                NotificationSubject.SECURITY_ALERT -> "$base/security"
                NotificationSubject.OTHER -> base
            }
        }

        internal fun numberOf(apiUrl: String?): Int? = apiUrl?.let { NUMBERED.find(it) }?.groupValues?.get(1)?.toIntOrNull()
    }
}

@Serializable
internal data class NotificationDto(
    val id: String,
    val unread: Boolean = false,
    val reason: String = "",
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("last_read_at") val lastReadAt: String? = null,
    val subject: SubjectDto,
    val repository: NotificationRepositoryDto,
) {
    fun toModel(): GitHubNotification {
        val kind = NotificationsApi.subjectOf(subject.type)
        return GitHubNotification(
            id = id,
            unread = unread,
            reason = reason,
            updatedAt = Instant.parse(updatedAt),
            title = subject.title,
            subject = kind,
            repository = repository.fullName,
            number = if (kind == NotificationSubject.ISSUE || kind == NotificationSubject.PULL_REQUEST) NotificationsApi.numberOf(subject.url) else null,
            webUrl = NotificationsApi.webUrl(kind, subject.url, repository.htmlUrl),
            runState = if (kind == NotificationSubject.CHECK_SUITE) NotificationsApi.runStateOf(subject.title) else null,
            lastReadAt = lastReadAt?.let(Instant::parse),
        )
    }
}

@Serializable
internal data class SubjectDto(val title: String = "", val url: String? = null, val type: String = "")

@Serializable
internal data class NotificationRepositoryDto(
    @SerialName("full_name") val fullName: String,
    @SerialName("html_url") val htmlUrl: String,
)
