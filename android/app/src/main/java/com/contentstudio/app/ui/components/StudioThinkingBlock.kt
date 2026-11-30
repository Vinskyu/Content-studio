package com.contentstudio.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.ui.theme.StudioDesignSystem

private val DS = StudioDesignSystem

data class ThinkingEntry(
    val kind: String,
    val text: String,
    val timestampMs: Long,
)

/**
 * Strip status kerja agen: satu baris aktivitas terakhir, tanpa panel melayang.
 */
@Composable
fun StudioThinkingBlock(
    entries: List<ThinkingEntry>,
    liveStatus: String,
    modifier: Modifier = Modifier,
) {
    val lastLine = entries.lastOrNull { it.kind == "step" }?.text
        ?: entries.lastOrNull()?.text
        ?: liveStatus
    if (lastLine.isBlank()) return
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DS.Space8),
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(DS.DotSize)
                .clip(CircleShape)
                .background(DS.Accent),
        )
        Text(
            text = lastLine,
            style = DS.TypeMeta,
            color = DS.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

