package com.contentstudio.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.ChatMessageItem
import com.contentstudio.app.ui.theme.StudioCard
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioDesignSystem

private val DS = StudioDesignSystem

/** Satu kartu hasil kerja agen di dalam chat. */
data class ChatStageCard(
    val stage: StudioStage,
    val summary: String,
    val status: String,
    val pendingApproval: Boolean,
)

/**
 * Kartu diturunkan dari action plan dan log langkah agen yang sudah ada di pesan.
 * Tidak ada tebakan di luar jejak eksekusi tersebut.
 */
fun buildChatCards(message: ChatMessageItem): List<ChatStageCard> {
    if (message.isUser) return emptyList()
    val plan = message.actionPlan
    val planPending = plan?.status == "pending"
    val planSteps = plan?.steps.orEmpty()
    val steps = planSteps + message.processSteps
    if (steps.isEmpty()) return emptyList()

    val status = when {
        planPending -> "Menunggu"
        message.isStreaming -> "Berjalan"
        else -> "Selesai"
    }
    val grouped = linkedMapOf<StudioStage, String>()
    steps.forEach { step ->
        val stage = StudioStage.fromStep(step)
        if (stage != null && grouped[stage] == null) {
            grouped[stage] = step.trim()
        }
    }
    // Render dan voiceover hanya muncul bila benar-benar disentuh langkah agen.
    return grouped.map { (stage, summary) ->
        ChatStageCard(
            stage = stage,
            summary = summary,
            status = status,
            pendingApproval = planPending && planSteps.any { StudioStage.fromStep(it) == stage },
        )
    }
}

@Composable
fun ChatStageCardView(
    card: ChatStageCard,
    onOpen: () -> Unit,
    onApprove: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    StudioCard(modifier = modifier, onClick = null) {
        Column(verticalArrangement = Arrangement.spacedBy(DS.Space6)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                StudioStatusDot(done = card.status == "Selesai")
                Text(
                    text = card.stage.title,
                    style = DS.TypeHeader,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                Text(
                    text = card.status,
                    style = DS.TypeLabel,
                )
            }
            Text(
                text = card.summary,
                style = DS.TypeBodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                if (card.pendingApproval && onApprove != null) {
                    StudioTextAction(text = "Jalankan", onClick = onApprove)
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DS.Space2),
                    ) {
                        StudioTextAction(text = "Buka", onClick = onOpen)
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = DS.TextMuted,
                            modifier = Modifier.size(DS.IconSizeSmall),
                        )
                    }
                }
            }
        }
    }
}
