package io.github.natank25.actions.artifacts

import io.github.natank25.api.model.Artifact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArtifactZipsTest {
    private fun zip(vararg entries: Pair<String, String>): Path {
        val file = Files.createTempFile("artifact", ".zip")
        ZipOutputStream(Files.newOutputStream(file)).use { out ->
            for ((name, text) in entries) {
                out.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) out.write(text.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `an artifact is extracted into its folder`() {
        val dir = Files.createTempDirectory("artifacts")
        val zip = zip("lib/" to "", "lib/plugin.jar" to "jar", "README.md" to "hello")
        try {
            ArtifactZips.extract(zip, dir.resolve("plugin"))
            assertEquals("jar", Files.readString(dir.resolve("plugin/lib/plugin.jar")))
            assertEquals("hello", Files.readString(dir.resolve("plugin/README.md")))
        } finally {
            dir.toFile().deleteRecursively()
            Files.deleteIfExists(zip)
        }
    }

    @Test
    fun `an entry escaping the folder fails the extraction`() {
        val dir = Files.createTempDirectory("artifacts")
        val zip = zip("../evil.txt" to "x")
        try {
            ArtifactZips.extract(zip, dir.resolve("a"))
            fail("extracted outside the folder")
        } catch (e: IOException) {
            assertFalse(Files.exists(dir.resolve("evil.txt")))
        } finally {
            dir.toFile().deleteRecursively()
            Files.deleteIfExists(zip)
        }
    }

    @Test
    fun `targets are safe file names`() {
        val folder = Path.of("/tmp/x")
        val artifact = Artifact(1, "results: linux/x64", 1, false, null)
        assertEquals(folder.resolve("results_ linux_x64"), ArtifactZips.targetOf(folder, artifact, extract = true))
        assertEquals(folder.resolve("results_ linux_x64.zip"), ArtifactZips.targetOf(folder, artifact, extract = false))
        assertEquals("artifact", ArtifactZips.safeName(".."))
        assertTrue(ArtifactZips.safeName("ok-name_1.2").startsWith("ok-name"))
    }
}
