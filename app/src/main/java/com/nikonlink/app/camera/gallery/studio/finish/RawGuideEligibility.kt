package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Capability checks for the Aes + guided tone pass. Source identity is verified
 * per job in FinishIo, independently of whether the user selected a LUT or face. */
internal object RawGuideEligibility {
    private val digest = Regex("[a-fA-F0-9]{64}")
    fun supported(name: String, recipe: FinishRecipe, route: AesColorRoute, allowPointwise: Boolean=false): Boolean {
        val c = recipe.color
        if (!route.ready || !route.gpu || route.quantMilliCode <= 0 ||
            !name.endsWith(".nef", ignoreCase = true) || recipe.export.sizeMode != SizeMode.SOURCE ||
            recipe.export.ultraHdr || c.rawDevelop != RawDevelopMode.LINEAR ||
            c.aes?.active != true || c.staticBase?.active == true || c.portrait?.nativeTexture == true ||
            (!BasicTone.SelectiveScalar12.supports(c.adjust.basic) &&
                !(allowPointwise && !BasicTone.needsGuide(c.adjust.basic)))) return false
        return when (c.source) {
            ColorSource.NONE -> true
            ColorSource.CUBE -> digest.matches(c.cubeSha256)
            else -> false
        }
    }

    fun importedFile(file: File, journal: File): Boolean = try {
        val path = file.toPath()
        val root = journal.toPath()
        file.isAbsolute && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) &&
            !path.normalize().startsWith(root.normalize()) &&
            !file.canonicalFile.toPath().startsWith(journal.canonicalFile.toPath())
    } catch (_: java.io.IOException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
