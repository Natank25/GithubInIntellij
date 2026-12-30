package io.github.natank25.api

import io.github.natank25.api.model.SubjectInfo
import io.github.natank25.api.model.SubjectState
import io.github.natank25.api.model.SubjectsRead
import io.github.natank25.api.model.ThreadEvent
import io.github.natank25.api.model.ThreadEventKind
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * What GitHub's notifications don't say about their issues and pull requests: their state (closed, merged) and
 * what happened on them lately. The list reads [BATCH] per GraphQL request without comment text; an expanded
 * notification reads its own with it.
 */
class SubjectsApi(private val client: GitHubGraphQLClient) {
    /**
     * The state and last [LIST_EVENTS] events of each of [numbers] (at most [BATCH]) in [repository] ("owner/name");
     * a number GitHub doesn't know is left out.
     */
    suspend fun subjects(repository: String, numbers: List<Int>): SubjectsRead {
        require(numbers.size in 1..BATCH) { "1 to $BATCH numbers, not ${numbers.size}" }
        return read("notifications/subjects", repository, LIST_EVENTS, bodies = false) {
            for (i in 0..<BATCH) put("n$i", numbers.getOrElse(i) { numbers[0] })
        }
    }

    /** One issue's or pull request's state and last [THREAD_EVENTS] events, with the first line of comments and reviews. */
    suspend fun thread(repository: String, number: Int): Pair<String?, SubjectInfo?> {
        val read = read("notifications/thread", repository, THREAD_EVENTS, bodies = true) { put("number", number) }
        return read.viewer to read.subjects[number]
    }

    private suspend fun read(
        query: String,
        repository: String,
        events: Int,
        bodies: Boolean,
        numbers: JsonObjectBuilder.() -> Unit,
    ): SubjectsRead {
        val variables = buildJsonObject {
            put("owner", repository.substringBefore('/'))
            put("name", repository.substringAfter('/'))
            put("events", events)
            put("bodies", bodies)
            numbers()
        }
        val data = client.query(query, variables, SubjectsData.serializer(), partial = true)
        val found = data.repository ?: throw GitHubApiException(GitHubApiError.NotFound("Repository $repository not found"))
        val subjects = found.values.filterNotNull().mapNotNull { dto -> dto.number?.let { it to infoOf(dto) } }.toMap()
        return SubjectsRead(data.viewer?.login, subjects)
    }

    companion object {
        const val BATCH = 25
        const val LIST_EVENTS = 10
        const val THREAD_EVENTS = 20
        private const val EXCERPT = 140

        internal fun infoOf(dto: SubjectNodeDto): SubjectInfo {
            val timeline = dto.timelineItems
            return SubjectInfo(stateOf(dto), eventsOf(timeline?.nodes.orEmpty()), timeline?.totalCount ?: 0)
        }

        internal fun stateOf(dto: SubjectNodeDto): SubjectState? = when (dto.typename) {
            "Issue" -> when (dto.state) {
                "OPEN" -> SubjectState.OPEN
                "CLOSED" -> if (dto.stateReason == "NOT_PLANNED" || dto.stateReason == "DUPLICATE") SubjectState.NOT_PLANNED else SubjectState.CLOSED
                else -> null
            }
            "PullRequest" -> when (dto.state) {
                "OPEN" -> if (dto.isDraft) SubjectState.DRAFT else SubjectState.OPEN
                "MERGED" -> SubjectState.MERGED
                "CLOSED" -> SubjectState.CLOSED
                else -> null
            }
            else -> null
        }

        /** Timeline [nodes] (oldest first, as GitHub gives them) as events, newest first; a run of one author's commits is one event. */
        internal fun eventsOf(nodes: List<EventTimelineNodeDto>): List<ThreadEvent> {
            val events = mutableListOf<ThreadEvent>()
            for (node in nodes) {
                val event = eventOf(node) ?: continue
                val last = events.lastOrNull()
                if (event.kind == ThreadEventKind.COMMITS && last?.kind == ThreadEventKind.COMMITS && last.actor == event.actor) {
                    events[events.lastIndex] = last.copy(count = last.count + 1, at = maxOf(last.at, event.at))
                } else {
                    events += event
                }
            }
            return events.sortedByDescending { it.at }
        }

        private fun eventOf(node: EventTimelineNodeDto): ThreadEvent? {
            if (node.typename == "PullRequestCommit") {
                val commit = node.commit ?: return null
                val at = instantOf(commit.committedDate) ?: return null
                return ThreadEvent(ThreadEventKind.COMMITS, at, actor = commit.author?.user?.login ?: commit.author?.name)
            }
            val at = instantOf(node.createdAt) ?: return null
            val actor = node.actor?.login ?: node.author?.login
            val excerpt = node.bodyText?.let(::excerptOf)
            return when (node.typename) {
                "CrossReferencedEvent" -> {
                    val source = node.source ?: return null
                    ThreadEvent(ThreadEventKind.MENTIONED, at, actor, reference = source.number,
                        referenceRepository = source.repository?.nameWithOwner, referenceTitle = source.title)
                }
                "IssueComment" -> ThreadEvent(ThreadEventKind.COMMENTED, at, actor, excerpt = excerpt)
                "PullRequestReview" -> when (node.state) {
                    "APPROVED" -> ThreadEvent(ThreadEventKind.APPROVED, at, actor, excerpt = excerpt)
                    "CHANGES_REQUESTED" -> ThreadEvent(ThreadEventKind.CHANGES_REQUESTED, at, actor, excerpt = excerpt)
                    "COMMENTED", "DISMISSED" -> ThreadEvent(ThreadEventKind.REVIEWED, at, actor, excerpt = excerpt)
                    else -> null
                }
                "ClosedEvent" -> ThreadEvent(ThreadEventKind.CLOSED, at, actor)
                "ReopenedEvent" -> ThreadEvent(ThreadEventKind.REOPENED, at, actor)
                "MergedEvent" -> ThreadEvent(ThreadEventKind.MERGED, at, actor)
                "AssignedEvent" -> ThreadEvent(ThreadEventKind.ASSIGNED, at, actor, target = node.assignee?.login)
                "ReviewRequestedEvent" -> ThreadEvent(ThreadEventKind.REVIEW_REQUESTED, at, actor,
                    target = node.requestedReviewer?.login ?: node.requestedReviewer?.name)
                "ReadyForReviewEvent" -> ThreadEvent(ThreadEventKind.READY_FOR_REVIEW, at, actor)
                "ConvertToDraftEvent" -> ThreadEvent(ThreadEventKind.CONVERTED_TO_DRAFT, at, actor)
                "HeadRefForcePushedEvent" -> ThreadEvent(ThreadEventKind.FORCE_PUSHED, at, actor)
                else -> null
            }
        }

        private fun instantOf(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

        /** The first line of text that isn't blank or a quote, shortened; null when there is none. */
        internal fun excerptOf(body: String): String? {
            val line = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith(">") } ?: return null
            return if (line.length <= EXCERPT) line else line.take(EXCERPT - 1).trimEnd() + "…"
        }
    }
}

@Serializable
internal data class SubjectsData(val viewer: EventLoginDto? = null, val repository: Map<String, SubjectNodeDto?>? = null)

@Serializable
internal data class SubjectNodeDto(
    @SerialName("__typename") val typename: String = "",
    val number: Int? = null,
    val state: String? = null,
    val stateReason: String? = null,
    val isDraft: Boolean = false,
    val timelineItems: EventTimelineDto? = null,
)

@Serializable
internal data class EventTimelineDto(val totalCount: Int = 0, val nodes: List<EventTimelineNodeDto> = emptyList())

/** Any timeline event the queries ask for; each type fills its own fields. */
@Serializable
internal data class EventTimelineNodeDto(
    @SerialName("__typename") val typename: String = "",
    val createdAt: String? = null,
    val actor: EventLoginDto? = null,
    val author: EventLoginDto? = null,
    val source: EventReferenceDto? = null,
    val bodyText: String? = null,
    val state: String? = null,
    val stateReason: String? = null,
    val assignee: EventLoginDto? = null,
    val requestedReviewer: EventReviewerDto? = null,
    val commit: EventCommitDto? = null,
)

@Serializable
internal data class EventLoginDto(val login: String? = null)

@Serializable
internal data class EventReviewerDto(val login: String? = null, val name: String? = null)

@Serializable
internal data class EventReferenceDto(val number: Int? = null, val title: String? = null, val repository: EventNameWithOwnerDto? = null)

@Serializable
internal data class EventNameWithOwnerDto(val nameWithOwner: String? = null)

@Serializable
internal data class EventCommitDto(val committedDate: String? = null, val author: EventCommitAuthorDto? = null)

@Serializable
internal data class EventCommitAuthorDto(val name: String? = null, val user: EventLoginDto? = null)

