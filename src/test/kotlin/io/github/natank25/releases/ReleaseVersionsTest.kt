package io.github.natank25.releases

import io.github.natank25.api.model.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ReleaseVersionsTest {
    private fun release(id: Long, tag: String, published: String?, prerelease: Boolean = false) = Release(
        id = id, tag = tag, name = "", body = "", draft = published == null, prerelease = prerelease,
        createdAt = Instant.EPOCH, publishedAt = published?.let(Instant::parse), url = "", author = null,
    )

    @Test
    fun `the next tag raises the last number`() {
        assertEquals("v1.2.4", ReleaseVersions.next("v1.2.3"))
        assertEquals("1.10", ReleaseVersions.next("1.9"))
        assertEquals("release-8", ReleaseVersions.next("release-7"))
        assertEquals("v2.0.1", ReleaseVersions.next("v2.0.0-beta.1"))
        assertEquals("v0.1.0", ReleaseVersions.next(null))
        assertNull(ReleaseVersions.next("stable"))
    }

    @Test
    fun `the latest release is the newest published one that isn't a pre-release`() {
        val releases = listOf(
            release(3, "v1.3.0", null),
            release(2, "v1.2.0", "2026-04-01T00:00:00Z"),
            release(1, "v1.3.0-beta.1", "2026-05-01T00:00:00Z", prerelease = true),
            release(0, "v1.1.0", "2026-01-01T00:00:00Z"),
        )
        assertEquals(2L, ReleaseVersions.latest(releases)?.id)
        assertEquals(1L, ReleaseVersions.latest(releases.filter { it.id in setOf(1L, 3L) })?.id)
        assertNull(ReleaseVersions.latest(releases.filter { it.draft }))
    }
}
