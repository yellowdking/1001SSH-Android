package com.ssh1001.app.features.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ssh1001.app.core.DockerUpdateSummary
import com.ssh1001.app.features.ops.formatDockerImageName
import com.ssh1001.app.features.ops.formatDockerVersionDiff
import com.ssh1001.app.shared.theme.AgBorder
import com.ssh1001.app.shared.theme.AgCyan
import com.ssh1001.app.shared.theme.AgElevated
import com.ssh1001.app.shared.theme.AgMuted
import com.ssh1001.app.shared.theme.AgPanel
import com.ssh1001.app.shared.theme.AgSuccess
import com.ssh1001.app.shared.theme.AgText
import com.ssh1001.app.shared.theme.AgWarning
import com.ssh1001.app.shared.theme.MonoFontFamily

@Composable
internal fun DockerUpdateFloatingPopup(
    summary: DockerUpdateSummary?,
    updatingImage: String,
    onUpdateImage: (String, String, String) -> Unit,
    onOpenContainers: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (summary == null || !summary.dockerAvailable || summary.totalChecked <= 0) return

    val outdatedItems = summary.items.filter { it.hasUpdate || it.localTagNewer }
    if (summary.updatableCount == 0 && outdatedItems.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = AgPanel.copy(alpha = 0.95f),
            border = BorderStroke(1.dp, AgSuccess.copy(alpha = 0.45f)),
            shadowElevation = 4.dp,
            modifier = modifier.widthIn(max = 320.dp)
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(AgSuccess)
                )
                Text(
                    text = "全部镜像已是最新 · ${summary.totalChecked} 个容器",
                    color = AgText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                TextButton(
                    onClick = { onOpenContainers() },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("容器", color = AgCyan, fontSize = 11.sp)
                }
                IconButton(
                    onClick = { onDismiss() },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = AgMuted, modifier = Modifier.size(13.dp))
                }
            }
        }
        return
    }

    val hasRemoteUpdate = outdatedItems.any { it.hasUpdate }
    val titleText = if (hasRemoteUpdate) {
        "发现 ${outdatedItems.size} 个镜像可更新"
    } else {
        "发现 ${outdatedItems.size} 个容器待重建"
    }
    val visibleItems = outdatedItems.take(3)
    val extraCount = (outdatedItems.size - visibleItems.size).coerceAtLeast(0)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = AgPanel.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, AgWarning.copy(alpha = 0.45f)),
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(min = 250.dp, max = 330.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(AgWarning)
                    )
                    Text(
                        text = titleText,
                        color = AgText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TextButton(
                        onClick = { onOpenContainers() },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text("容器", color = AgCyan, fontSize = 11.sp)
                    }
                    IconButton(
                        onClick = { onDismiss() },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = AgMuted, modifier = Modifier.size(13.dp))
                    }
                }
            }

            visibleItems.forEach { item ->
                val diff = formatDockerVersionDiff(
                    localCreated = item.localCreated,
                    remoteCreated = item.remoteCreated,
                    hasUpdate = item.hasUpdate,
                    localTagNewer = item.localTagNewer,
                    checked = true
                )
                val isUpdating = updatingImage == item.image ||
                    (item.composeDir.isNotBlank() && updatingImage == "compose:${item.composeDir}")
                val canUpdate = updatingImage.isEmpty() && (item.image.isNotBlank() || item.composeDir.isNotBlank())
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AgElevated,
                    border = BorderStroke(1.dp, AgBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = item.containerName.ifBlank { item.containerId },
                                    color = AgText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 110.dp)
                                )
                                Text(
                                    text = formatDockerImageName(item.image),
                                    color = AgMuted,
                                    fontFamily = MonoFontFamily,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                            }
                            if (diff.detail.isNotEmpty()) {
                                Text(
                                    text = diff.detail,
                                    color = AgMuted,
                                    fontFamily = MonoFontFamily,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (isUpdating) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp,
                                    color = AgCyan
                                )
                                Text("更新中", color = AgCyan, fontSize = 11.sp)
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                TextButton(
                                    onClick = { onUpdateImage(item.image, "direct", item.composeDir) },
                                    enabled = canUpdate,
                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                                ) {
                                    Text("直接", color = AgSuccess, fontSize = 11.sp)
                                }
                                TextButton(
                                    onClick = { onUpdateImage(item.image, "proxy", item.composeDir) },
                                    enabled = canUpdate,
                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                                ) {
                                    Text("代理", color = AgCyan, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (extraCount > 0) {
                Text(
                    text = "另有 $extraCount 个容器",
                    color = AgMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
    }
}
