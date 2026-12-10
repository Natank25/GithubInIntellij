package io.github.natank25.auth

import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import kotlinx.coroutines.runBlocking

class GitHubTokenStoreTest : BasePlatformTestCase() {
    private val store get() = service<GitHubTokenStore>()

    override fun tearDown() {
        try {
            store.set("github.com", null)
            store.set("ghe.example.com", null)
        } finally {
            super.tearDown()
        }
    }

    fun testSavesReadsAndRemovesTokensPerHost() {
        store.set("github.com", "  ghp_one  ")
        store.set("GHE.example.com", "ghp_two")

        assertEquals("ghp_one", store.get("github.com"))
        assertEquals("ghp_two", store.get("ghe.example.com"))

        store.set("github.com", "")
        assertNull(store.get("github.com"))
    }

    fun testStoredTokenProviderReadsTheStore() = runBlocking {
        store.set("github.com", "ghp_stored")
        assertEquals("ghp_stored", StoredTokenProvider { store }.token(GitHubServer.GITHUB_COM))
    }
}
