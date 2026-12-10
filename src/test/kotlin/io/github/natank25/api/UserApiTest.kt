package io.github.natank25.api

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class UserApiTest {
    @Test
    fun `viewer login`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"viewer":{"login":"octocat"}}}""") }
        assertEquals("octocat", UserApi(testClient(http)).viewerLogin())
        assertEquals("{}", http.requests.single().variables.toString())
    }
}
