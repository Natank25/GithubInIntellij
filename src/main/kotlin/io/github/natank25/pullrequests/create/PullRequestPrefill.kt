package io.github.natank25.pullrequests.create

/** A commit the new pull request will contain. */
data class BranchCommit(val hash: String, val subject: String, val body: String)

/** What "New Pull Request" fills in before the user writes anything. */
object PullRequestPrefill {
    /** One commit: its subject, as GitHub does. Several: the branch name made readable ("17-dark-mode" → "Dark mode"). */
    fun title(commits: List<BranchCommit>, branch: String): String =
        commits.singleOrNull()?.subject?.takeIf { it.isNotBlank() } ?: readable(branch)

    /**
     * The repository's template if there is one, else the single commit's message body; then "Closes #N" for the
     * issue the branch belongs to, unless the text already closes it.
     */
    fun body(commits: List<BranchCommit>, template: String?, closesIssue: Int?): String {
        val main = template?.trimEnd()?.takeIf { it.isNotBlank() } ?: commits.singleOrNull()?.body?.trim().orEmpty()
        val closes = closesIssue?.takeUnless { closes(main, it) }?.let { "Closes #$it" }
        return listOfNotNull(main.takeIf { it.isNotEmpty() }, closes).joinToString("\n\n")
    }

    /** Whether [text] already has a closing keyword for #[number] (close, closes, fixed, resolves, ...). */
    fun closes(text: String, number: Int): Boolean =
        Regex("""(?i)\b(close[sd]?|fix(e[sd])?|resolve[sd]?)\s*:?\s+#$number\b""").containsMatchIn(text)

    /** The last part of the branch name, without a leading issue number, as a sentence. */
    fun readable(branch: String): String {
        val words = branch.substringAfterLast('/')
            .replace(Regex("""^\d+[-_.]"""), "")
            .replace(Regex("""[-_.]+"""), " ")
            .trim()
        return words.replaceFirstChar { it.uppercaseChar() }.ifBlank { branch }
    }
}

/** Reads the git commands "New Pull Request" runs. */
object BranchGitOutput {
    const val FIELD = '\u001f'
    const val RECORD = '\u001e'

    /** `git log` arguments for the commits of [head] not on [base], oldest first, in the format [commits] reads. */
    fun logArgs(base: String, head: String): List<String> =
        listOf("--reverse", "--format=%H$FIELD%s$FIELD%b$RECORD", "$base..$head")

    fun commits(output: List<String>): List<BranchCommit> =
        output.joinToString("\n").split(RECORD).mapNotNull { record ->
            val fields = record.trim('\n').split(FIELD)
            if (fields.size < 3 || fields[0].isBlank()) null else BranchCommit(fields[0].trim(), fields[1], fields[2].trim())
        }

    /** `git rev-list --left-right --count upstream...HEAD` prints "behind<TAB>ahead". */
    fun aheadBehind(output: List<String>): Pair<Int, Int>? {
        val numbers = output.firstOrNull()?.trim()?.split(Regex("""\s+"""))?.mapNotNull { it.toIntOrNull() } ?: return null
        return if (numbers.size == 2) numbers[1] to numbers[0] else null
    }

    /** The head as `createPullRequest` wants it: the branch name, prefixed with the fork's owner when it is not [baseOwner]'s. */
    fun headRefName(branch: String, headOwner: String, baseOwner: String): String =
        if (headOwner.equals(baseOwner, ignoreCase = true)) branch else "$headOwner:$branch"
}

/**
 * The new pull request's title and body. Each is re-filled when what it is made from changes (another base branch,
 * another template), but only while the user hasn't edited what was filled in before.
 */
class PullRequestText {
    var title = ""
    var body = ""
    private var filledTitle = ""
    private var filledBody = ""

    fun refill(commits: List<BranchCommit>, branch: String, template: String?, closesIssue: Int?) {
        val newTitle = PullRequestPrefill.title(commits, branch)
        if (title == filledTitle) title = newTitle
        filledTitle = newTitle
        val newBody = PullRequestPrefill.body(commits, template, closesIssue)
        if (body == filledBody) body = newBody
        filledBody = newBody
    }
}

/** What the head branch's state means for creating the pull request. */
enum class HeadWarning { DETACHED, NOT_PUSHED, UNPUSHED_COMMITS, BEHIND_REMOTE, NO_COMMITS, SAME_AS_BASE }

/** The checked-out branch as "New Pull Request" sees it. [upstreamBranch] is its name on [upstreamOwner]'s repository. */
data class HeadState(
    val localBranch: String?,
    val upstreamOwner: String?,
    val upstreamBranch: String?,
    val ahead: Int,
    val behind: Int,
    val commits: List<BranchCommit>,
) {
    fun warnings(base: String?, baseOwner: String): List<HeadWarning> = buildList {
        if (localBranch == null) return listOf(HeadWarning.DETACHED)
        if (upstreamBranch == null) add(HeadWarning.NOT_PUSHED)
        else if (upstreamBranch == base && upstreamOwner.equals(baseOwner, ignoreCase = true)) add(HeadWarning.SAME_AS_BASE)
        if (ahead > 0) add(HeadWarning.UNPUSHED_COMMITS)
        if (behind > 0) add(HeadWarning.BEHIND_REMOTE)
        if (commits.isEmpty()) add(HeadWarning.NO_COMMITS)
    }

    /** The head for `createPullRequest`, or null when there is none on GitHub yet. */
    fun headRefName(baseOwner: String): String? {
        val branch = upstreamBranch ?: return null
        return BranchGitOutput.headRefName(branch, upstreamOwner ?: baseOwner, baseOwner)
    }

    companion object {
        /** Only these stop the creation; the others are worth a look but GitHub accepts the pull request. */
        val BLOCKING = setOf(HeadWarning.DETACHED, HeadWarning.NOT_PUSHED, HeadWarning.SAME_AS_BASE, HeadWarning.NO_COMMITS)
    }
}
