package io.github.ezn24.droidcar.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private val body =
        """
        ## What's changed

        ### Issue forms for connection problems

        - New issue forms ask for **protocol**, car and the `log`
        - Clearer log lines

        **Full changelog**: https://github.com/ezn24/DroidCar/compare/v1.44.251...v1.44.252

        ## Download and verify

        - APK SHA-256: `03ac297d4b998922daf2662a27b330cdeb4528f7c52bc85c69b57abaae150cec`
        """.trimIndent()

    @Test
    fun versionsCompareNumerically() {
        assertTrue(UpdateCheck.compareVersions("1.44.252", "1.44.99") > 0)
        assertTrue(UpdateCheck.compareVersions("1.45.1", "1.44.280") > 0)
        assertTrue(UpdateCheck.compareVersions("1.44", "1.44.252") < 0)
        assertEquals(0, UpdateCheck.compareVersions("1.44.252", "1.44.252"))
    }

    @Test
    fun notesKeepOnlyWhatChanged() {
        assertEquals(
            "Issue forms for connection problems\n\n• New issue forms ask for protocol, car and the log\n• Clearer log lines",
            UpdateCheck.notesOf(body),
        )
    }

    @Test
    fun shaComesFromTheBody() {
        assertEquals("03ac297d4b998922daf2662a27b330cdeb4528f7c52bc85c69b57abaae150cec", UpdateCheck.sha256Of(body))
        assertNull(UpdateCheck.sha256Of("no hash here"))
    }

    @Test
    fun newestReleaseWithApkWinsAndListsEveryNewerRelease() {
        val releases =
            listOf(
                UpdateCheck.Release("1.44.252", "## What's changed\n- c", "https://x/252.apk", 3),
                UpdateCheck.Release("1.44.251", "## What's changed\n- b", "https://x/251.apk", 2),
                UpdateCheck.Release("1.44.250", "## What's changed\n- a", "https://x/250.apk", 1),
            )
        val u = UpdateCheck.newestOf(releases, "1.44.250")!!
        assertEquals("1.44.252", u.version)
        assertEquals("https://x/252.apk", u.apkUrl)
        assertEquals("1.44.252\n• c\n\n1.44.251\n• b", u.notes)
        assertNull(UpdateCheck.newestOf(releases, "1.44.280"))
    }

    @Test
    fun draftsAndPrereleasesAreSkipped() {
        val json =
            """
            [{"tag_name":"v1.45.300","draft":false,"prerelease":true,"body":"","assets":[]},
             {"tag_name":"v1.44.252","draft":false,"prerelease":false,"body":"x",
              "assets":[{"name":"DroidCar-v1.44.252-release.apk","size":5,"browser_download_url":"https://e/a.apk"}]}]
            """.trimIndent()
        val list = UpdateCheck.parseReleases(json)
        assertEquals(listOf("1.44.252"), list.map { it.version })
        assertEquals("https://e/a.apk", list[0].apkUrl)
    }
}
