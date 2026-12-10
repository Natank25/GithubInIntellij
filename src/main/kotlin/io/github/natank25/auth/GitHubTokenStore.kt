package io.github.natank25.auth

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.Service
import io.github.natank25.api.GitHubServer

/** Personal access tokens per GitHub host, kept only in the IDE's password store. */
@Service(Service.Level.APP)
class GitHubTokenStore {
    fun get(host: String): String? = PasswordSafe.instance.getPassword(attributes(host))?.takeIf { it.isNotBlank() }

    /** Saves [token] for [host]; a blank or null token removes it. */
    fun set(host: String, token: String?) {
        val value = token?.trim()?.takeIf { it.isNotEmpty() }
        PasswordSafe.instance.set(attributes(host), value?.let { Credentials(host, it) })
    }

    private fun attributes(host: String) =
        CredentialAttributes(generateServiceName("GH InPlace", host.lowercase()), host.lowercase())
}

/** Tokens saved in GH InPlace's settings. */
class StoredTokenProvider(private val store: () -> GitHubTokenStore) : GitHubTokenProvider {
    override suspend fun token(server: GitHubServer): String? = store().get(server.host)
}
