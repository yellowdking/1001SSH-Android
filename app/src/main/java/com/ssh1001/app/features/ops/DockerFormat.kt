package com.ssh1001.app.features.ops

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class DockerDiffTone {
    AMBER,
    CYAN,
    EMERALD,
    NEUTRAL
}

data class DockerVersionDiff(
    val label: String = "",
    val detail: String = "",
    val tone: DockerDiffTone = DockerDiffTone.NEUTRAL
)

private val DOCKER_DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC)
private val ISO_DATE_PREFIX = Regex("^(\\d{4}-\\d{2}-\\d{2})")
private val HEX_ID_REGEX = Regex("^[0-9a-fA-F]{32,}$")

fun formatDockerDate(raw: String?): String {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty() || s.startsWith("0001-01-01")) return ""
    val instant = runCatching { Instant.parse(s) }.getOrNull()
    if (instant != null) {
        return DOCKER_DATE_FMT.format(instant)
    }
    val m = ISO_DATE_PREFIX.find(s)
    if (m != null) {
        return m.groupValues[1]
    }
    return ""
}

fun isRawDockerImageId(image: String?): Boolean {
    val s = image?.trim().orEmpty()
    if (s.isEmpty()) return false
    return s.startsWith("sha256:", ignoreCase = true) || HEX_ID_REGEX.matches(s)
}

fun pickPreferredDockerImage(itemImage: String?, updateImage: String?): String {
    val upd = updateImage?.trim().orEmpty()
    if (upd.isNotEmpty() && !isRawDockerImageId(upd)) {
        return upd
    }
    return itemImage?.trim().orEmpty()
}

fun formatDockerImageName(image: String?): String {
    val s = image?.trim().orEmpty()
    if (s.isEmpty()) return ""
    if (s.startsWith("sha256:")) {
        val hex = s.removePrefix("sha256:").trim()
        return if (hex.isNotEmpty()) "sha256:${hex.take(12)}" else s
    }
    if (HEX_ID_REGEX.matches(s)) {
        return "sha256:${s.take(12)}"
    }
    val atIdx = s.indexOf("@sha256:")
    if (atIdx > 0) {
        val base = s.substring(0, atIdx)
        val lastSlash = base.lastIndexOf('/')
        val lastColon = base.lastIndexOf(':')
        if (lastColon > lastSlash) {
            return base
        }
        val hex = s.substring(atIdx + 8)
        return "$base@sha256:${hex.take(12)}"
    }
    return s
}

fun formatDockerVersionDiff(
    imageStale: Boolean = false,
    localCreated: String? = null,
    remoteCreated: String? = null,
    hasUpdate: Boolean = false,
    localTagNewer: Boolean = false,
    checkError: String? = null,
    checked: Boolean = false
): DockerVersionDiff {
    val localDate = formatDockerDate(localCreated)
    val remoteDate = formatDockerDate(remoteCreated)

    if (hasUpdate) {
        val detail = when {
            localDate.isNotEmpty() && remoteDate.isNotEmpty() -> "当前 $localDate → 最新 $remoteDate"
            remoteDate.isNotEmpty() -> "最新 $remoteDate"
            localDate.isNotEmpty() -> "当前 $localDate"
            else -> "有新版本"
        }
        return DockerVersionDiff(label = "可更新", detail = detail, tone = DockerDiffTone.AMBER)
    }

    if (imageStale || localTagNewer) {
        val detail = when {
            localDate.isNotEmpty() && remoteDate.isNotEmpty() && localDate != remoteDate ->
                "当前 $localDate → 本地 $remoteDate"
            localDate.isNotEmpty() -> "当前 $localDate"
            else -> "本地已有新镜像"
        }
        return DockerVersionDiff(label = "待重建", detail = detail, tone = DockerDiffTone.CYAN)
    }

    if (!checkError.isNullOrBlank()) {
        return DockerVersionDiff(
            label = "未检查",
            detail = if (localDate.isNotEmpty()) "当前 $localDate" else "",
            tone = DockerDiffTone.NEUTRAL
        )
    }

    if (checked) {
        val detail = when {
            remoteDate.isNotEmpty() -> "最新 $remoteDate"
            localDate.isNotEmpty() -> "当前 $localDate"
            else -> ""
        }
        return DockerVersionDiff(label = "最新", detail = detail, tone = DockerDiffTone.EMERALD)
    }

    return DockerVersionDiff(
        label = "",
        detail = if (localDate.isNotEmpty()) "当前 $localDate" else "",
        tone = DockerDiffTone.NEUTRAL
    )
}
