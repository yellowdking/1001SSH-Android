package com.ssh1001.app.features.ops

import org.junit.Assert.assertEquals
import org.junit.Test

class DockerFormatTest {

    @Test
    fun formatsBuildDatesAndZeroDates() {
        assertEquals("2026-10-15", formatDockerDate("2026-10-15T14:22:10Z"))
        assertEquals("2026-12-10", formatDockerDate("2026-12-10 08:00:00 +0000 UTC"))
        assertEquals("", formatDockerDate("0001-01-01T00:00:00Z"))
        assertEquals("", formatDockerDate(""))
    }

    @Test
    fun shortensRawShaImagesAndKeepsRepoTagsReadable() {
        assertEquals(
            "sha256:6b906b29aee0",
            formatDockerImageName("sha256:6b906b29aee05da90feb85cd2bb1e4473df2d6b4498fd8a23abcdef123456")
        )
        assertEquals(
            "sha256:6b906b29aee0",
            formatDockerImageName("6b906b29aee05da90feb85cd2bb1e4473df2d6b4498fd8a23")
        )
        assertEquals("jc21/nginx-proxy-manager:latest", formatDockerImageName("jc21/nginx-proxy-manager:latest"))
        assertEquals(
            "nginx:latest",
            formatDockerImageName("nginx:latest@sha256:6b906b29aee05da90feb85cd2bb1e4473df2d6b4498fd8a23")
        )
    }

    @Test
    fun formatsVersionDiffStates() {
        assertEquals(
            DockerVersionDiff(
                label = "可更新",
                detail = "当前 2026-10-15 → 最新 2026-12-10",
                tone = DockerDiffTone.AMBER
            ),
            formatDockerVersionDiff(
                localCreated = "2026-10-15T00:00:00Z",
                remoteCreated = "2026-12-10T00:00:00Z",
                hasUpdate = true,
                checked = true
            )
        )
        assertEquals(
            DockerVersionDiff(
                label = "待重建",
                detail = "当前 2026-10-15",
                tone = DockerDiffTone.CYAN
            ),
            formatDockerVersionDiff(
                imageStale = true,
                localCreated = "2026-10-15T00:00:00Z",
                localTagNewer = true,
                checked = true
            )
        )
        assertEquals(
            DockerVersionDiff(
                label = "最新",
                detail = "最新 2026-12-10",
                tone = DockerDiffTone.EMERALD
            ),
            formatDockerVersionDiff(
                remoteCreated = "2026-12-10T00:00:00Z",
                hasUpdate = false,
                checked = true
            )
        )
    }
}
