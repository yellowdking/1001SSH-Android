package com.gravityssh.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VersionConsistencyTest {

    @Test
    fun versionFileAndGradleConfigMatchV222() {
        val root = sequenceOf(File(".."), File(".")).firstOrNull { File(it, "VERSION").isFile }
            ?: error("Could not locate repository root containing VERSION")
        val versionName = File(root, "VERSION").readText().trim()
        assertEquals("2.2.2", versionName)

        val parts = versionName.substringBefore('+').substringBefore('-').split('.').map { it.toInt() }
        assertEquals(3, parts.size)
        val versionCode = parts[0] * 10000 + parts[1] * 100 + parts[2]
        assertEquals(20202, versionCode)

        val gradleText = File(root, "app/build.gradle.kts").readText()
        assertTrue(gradleText.contains("versionCode = appVersionCode"))
        assertTrue(gradleText.contains("versionName = appVersionName"))

        val ciText = File(root, ".github/workflows/android-ci-release.yml").readText()
        assertTrue(ciText.contains("""'^(v1\.|v2\.0\.|v2\.1\.|v2\.2\.[01]($|-))'"""))
    }
}
