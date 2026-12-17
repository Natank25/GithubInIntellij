# Notifications

The GitHub inbox in a "GitHub Notifications" tool window, with the unread count on its button. One milestone (N1).

## What GitHub offers

- Notifications are only in the REST API: `GET /notifications` (`all`, `participating`, `per_page`, `page`; answers
  `Last-Modified` and `X-Poll-Interval`, and 304 to `If-Modified-Since`, which doesn't count against the rate
  limit), `PATCH /notifications/threads/{id}` (read), `DELETE /notifications/threads/{id}` (done),
  `PUT /notifications` and `PUT /repos/{owner}/{repo}/notifications` (all read, `last_read_at`),
  `DELETE /notifications/threads/{id}/subscription` (unsubscribe). GraphQL has none of these (checked by
  introspection).
- They need a classic token with the `notifications` or `repo` scope (the GitHub CLI's token has `repo`);
  fine-grained tokens can't read them. A 403 says so.
- The platform's `HttpRequests` can't send PATCH (it uses `X-HTTP-Method-Override`, which GitHub ignores: tested),
  so REST calls go through the JDK's `java.net.http.HttpClient` with the IDE's proxy (`JdkProxyProvider`) and
  certificates (`CertificateManager`). `PlatformHttpClient` would do this but is experimental.

## N1

Written (2026-12-17) on the `notifications` branch, waiting for a manual check in `runIde`. As planned; the tool
window sits on the right, and its button title also shows the count ("GitHub Notifications (3)").

- API: `HttpExecutor.send` (any method), `GitHubRestClient` (base URL per server: `https://api.github.com`, or
  `/api/v3` on GitHub Enterprise; the same error mapping as GraphQL, plus a 403 naming the scopes it accepts),
  `NotificationsApi` (list with paging and `If-Modified-Since`, read, done, all read, unsubscribe), models with
  the subject's kind, number and web address (issues and pull requests to their page; releases, discussions and
  check suites to the repository's list, since the API gives no page for them).
- `NotificationsViewModel` (no Swing): the threads, filters (unread or all, participating only, one repository),
  polling at GitHub's interval with `If-Modified-Since`, read / done / unsubscribe / all read shown at once and
  undone when GitHub refuses, a poll answer older than a local change doesn't undo it.
- A project service runs it from startup for the selected repository's server, so the tool window's button shows
  a dot while there are unread notifications.
- Tool window: filters, "Mark All as Read", refresh, the list (kind icon, title, bold when unread, repository,
  reason, time). Double-click or Enter opens issues and pull requests in their tab and the rest in the browser,
  and marks the thread read. Menu: Open, Open in Browser, Mark as Read, Mark as Done, Unsubscribe.
- Tests: the REST client (URL, headers, methods, errors, 304), the API (parsing, links, paging), the view model.

## Popups (2026-12-17)

New notifications pop up: `NewNotifications` (no Swing) compares each read with the last one (the first read of
an inbox, or after a filter or server change, is only remembered; a thread is new when unread with activity newer
than last seen); `NotificationPopups` (app-level, so several open projects show each one once) shows a balloon of
the "GitHub Inbox" group per notification, or one summary past 3, and the same through
`SystemNotifications`, which the IDE shows on the desktop only while it is in the background and its system
notifications are on (balloons alone don't reach the desktop). `GitHubNotificationsSettings` (app-level):
popups on or off, only direct reasons (review requested, mention, team mention, assign, approval requested), on the
main settings page.
