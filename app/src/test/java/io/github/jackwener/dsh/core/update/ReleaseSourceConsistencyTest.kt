package io.github.jackwener.dsh.core.update

import io.github.jackwener.dsh.core.extensions.MarketIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source guard: the places that name this fork's repository, package or curated index must all
 * agree. Changing one and forgetting the sibling (e.g. `UpdateManifest.SOURCES` on our repo while
 * `make-update-manifest.py` still writes upstream APK URLs into `update.json`) compiles cleanly and
 * only fails after a release is published.
 */
class ReleaseSourceConsistencyTest {
    private val root = File("../")

    private fun scriptConst(text: String, name: String): String =
        Regex("""^$name\s*=\s*"([^"]+)"\s*$""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
            ?: error("$name not found in tools/make-update-manifest.py")

    @Test fun packageAndReleaseRepoAgreeEverywhere() {
        val py = File(root, "tools/make-update-manifest.py").readText()
        val releaseRepo = Regex("""https://github\.com/([^/]+/[^/]+)/releases/latest/download/update\.json""")
            .find(UpdateManifest.SOURCES.first())?.groupValues?.get(1)
            ?: error("unrecognized first update source: ${UpdateManifest.SOURCES.first()}")

        val gradleKts = File(root, "app/build.gradle.kts").readText()
        val appId = Regex("""applicationId\s*=\s*"([^"]+)"\s*$""", RegexOption.MULTILINE)
            .find(gradleKts)?.groupValues?.get(1) ?: error("applicationId not found")
        assertEquals(appId, scriptConst(py, "PACKAGE"))
        assertEquals(releaseRepo, scriptConst(py, "DEFAULT_REPO"))
        assertEquals("qqpoiu123456/dsh-xd", releaseRepo)

        // Every jsDelivr mirror for update/latest.json points at the same repository.
        val jsdMirrors = UpdateManifest.SOURCES.filter { it.contains("jsdelivr") }
        assertTrue(jsdMirrors.isNotEmpty())
        jsdMirrors.forEach { assertTrue("$it is not for $releaseRepo", it.contains("/gh/$releaseRepo@main/update/latest.json")) }

        // docs/RELEASE.md's cache purge step must purge our own manifest, not upstream's.
        val doc = File(root, "docs/RELEASE.md").readText()
        assertTrue(doc.contains("purge.jsdelivr.net/gh/$releaseRepo@main/update/latest.json"))
    }

    @Test fun curatedIndexAgreesBetweenAppAndEngine() {
        val boot = File(root, "js/packages/plugin-extensions/boot.js").readText()
        val engineUrl = Regex("""export const CURATED_INDEX = '([^']+)'""").find(boot)?.groupValues?.get(1)
            ?: error("CURATED_INDEX not found in boot.js")
        assertEquals(MarketIndex.CURATED_URL, engineUrl)
    }
}
