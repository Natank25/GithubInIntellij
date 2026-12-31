package io.github.natank25.actions.artifacts

import io.github.natank25.api.model.Artifact
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream

/** Where an artifact goes, and its ZIP extracted. No Swing. */
object ArtifactZips {
    /** [artifact]'s folder (extracted) or ZIP file in [folder]; its name made safe as a file name. */
    fun targetOf(folder: Path, artifact: Artifact, extract: Boolean): Path {
        val name = safeName(artifact.name)
        return folder.resolve(if (extract) name else "$name.zip")
    }

    fun safeName(name: String): String = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim().trim('.').ifEmpty { "artifact" }

    /**
     * Extracts [zip] into [folder] (created; files there are replaced). An entry that would land outside it
     * (`../`) fails the whole extraction.
     */
    fun extract(zip: Path, folder: Path) {
        val root = folder.toAbsolutePath().normalize()
        Files.createDirectories(root)
        ZipInputStream(Files.newInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val target = root.resolve(entry.name).normalize()
                if (!target.startsWith(root)) throw IOException("Unsafe path in the ZIP: ${entry.name}")
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                } else {
                    target.parent?.let(Files::createDirectories)
                    Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }
}
