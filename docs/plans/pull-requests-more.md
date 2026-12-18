# More for pull requests

Stacked pull requests, asking a reviewer again, and the merge queue. One milestone (P6), after P1 to P5
([plan](pull-requests.md)).

## What GitHub offers

- Stacks: `repository.pullRequests(headRefName:)` (the pull requests this one targets) and
  `pullRequests(baseRefName:)` (those targeting its head), open ones, with `headRepository` to skip forks'
  same-named branches.
- `requestReviews(union: true)` asks reviewers again without dropping the other requests.
- Merge queue: `PullRequest.isMergeQueueEnabled`, `isInMergeQueue`, `mergeQueueEntry { position state }`;
  `enqueuePullRequest(pullRequestId, expectedHeadOid)`, `dequeuePullRequest(id)`.
- Older GitHub Enterprise servers lack the merge queue fields, so the stack and the queue are read in queries of
  their own (`pullRequests/pullRequestStack`, `pullRequests/mergeQueue`) after the pull request; a failure leaves
  that part out.

## P6

Written (2026-12-17) on the `pr-more` branch, waiting for a manual check in `runIde`.

- API: `PullRequestExtrasApi` (stack, merge queue, enqueue, dequeue, re-request), models `PullRequestStack`,
  `StackedPullRequest`, `MergeQueueInfo`, `PullRequestExtras`; `PullRequestsRepository` methods.
- `PullRequestDetailViewModel`: `PullRequestDetailState.extras`, read after the pull request (the tab shows at
  once); `enqueue`, `dequeue`, `rerequestReview`.
- The pull request tab: under the header, "Stacked on #12 …" and "Stacked on this: #15 …" (fork pull requests
  show only what is below), each opening its tab. In the status box, "This branch uses a merge queue" or "In the
  merge queue, position 2: waiting for checks"; "Add to Merge Queue" replaces "Merge" on such branches, "Remove
  from Merge Queue" while queued (`PullRequestAvailability.queueAction`). Reviewers who reviewed get a "Re-request
  review" button, for the author and whoever may edit reviewers, while the pull request is open.
- New Pull Request: when the checked-out branch sits on the branch of one of the viewer's open pull requests
  (`StackedBase`: its remote head is an ancestor of HEAD, the nearest one), "This branch is on top of #12 …" with
  "Use 'feature-a' as base".
- Tests: the API, `PullRequestStatus.mergeQueue`, `queueAction`, `StackedBase` with a fake git, the view model.
