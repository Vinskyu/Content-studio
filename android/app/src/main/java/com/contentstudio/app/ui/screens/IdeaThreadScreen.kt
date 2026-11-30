package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.IdeaBrief
import com.contentstudio.app.runtime.IdeaBriefResult
import com.contentstudio.app.runtime.ReferenceJobState
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.ui.theme.StudioActionProgress
import com.contentstudio.app.ui.theme.StudioCard
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSecondaryButton
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/** Thread ide: balasan agen berupa kartu Brief, lalu keputusan pengguna. */
@Composable
fun IdeaThreadScreen(
    initialIdea: String,
    initialUrls: List<String>,
    projectHint: String,
    niche: String,
    draftId: String = "",
    onBack: () -> Unit,
    onOpenBranch: (String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var idea by remember { mutableStateOf(initialIdea) }
    var editText by remember { mutableStateOf(initialIdea) }
    var editing by remember { mutableStateOf(false) }
    var briefResult by remember { mutableStateOf<IdeaBriefResult?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var applying by remember { mutableStateOf(false) }
    var referenceJob by remember { mutableStateOf<ReferenceJobState?>(null) }
    var referenceApplied by remember { mutableStateOf(false) }
    var targetProject by remember { mutableStateOf("") }
    var briefJob by remember { mutableStateOf<Job?>(null) }

    fun cancelBrief() {
        briefJob?.cancel()
        briefJob = null
        loading = false
        error = "Brief dibatalkan."
    }

    fun loadBrief(ideaText: String, urls: List<String>) {
        briefJob?.cancel()
        loading = true
        error = null
        briefJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                StudioProjectsRepository.ideaBrief(ideaText, urls, niche)
            }
            loading = false
            if (result.brief.title.isBlank()) {
                error = result.suggestion.ifBlank { "Brief tidak dapat dibuat." }
            } else {
                briefResult = result
                targetProject = if (projectHint.isNotBlank()) projectHint else result.sameNicheProject
            }
        }
    }

    LaunchedEffect(initialIdea) {
        loadBrief(initialIdea, initialUrls)
        if (initialUrls.isNotEmpty()) {
            val jobId = withContext(Dispatchers.IO) {
                StudioProjectsRepository.startReferenceJob(initialUrls, projectHint)
            }
            if (jobId.isNotBlank()) {
                val state = StudioProjectsRepository.awaitReferenceJob(jobId, 45_000L) { referenceJob = it }
                referenceJob = state
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        StudioTopBar(
            title = "Ide baru",
            subtitle = projectHint.ifBlank { "Agent" }.let { if (it == "Agent") "Agent · Auto" else it },
            onBack = onBack,
        )
        StudioRowDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(DS.Space16),
            verticalArrangement = Arrangement.spacedBy(DS.Space12),
        ) {
            Text(text = idea, style = DS.TypeBody)

            if (referenceJob != null) {
                val job = referenceJob!!
                when (job.state) {
                    "running", "queued" -> Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Menganalisis referensi…",
                            style = DS.TypeMeta,
                            color = DS.TextSecondary,
                        )
                        StudioTextAction(
                            text = "Lewati",
                            onClick = {
                                StudioProjectsRepository.cancelReferenceJob(job.id)
                                referenceJob = job.copy(state = "cancelled")
                            },
                        )
                    }
                    "done" -> {
                        if (job.items.isNotEmpty() && !referenceApplied) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = job.items.first().summary,
                                    style = DS.TypeMeta,
                                    color = DS.TextSecondary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                StudioTextAction(
                                    text = "Terapkan referensi",
                                    onClick = {
                                        referenceApplied = true
                                        loadBrief(idea, initialUrls)
                                    },
                                )
                            }
                        }
                    }
                    "cancelled", "timeout" -> Text(
                        text = "Referensi dilewati. Brief tetap bisa dipakai.",
                        style = DS.TypeMeta,
                        color = DS.TextSecondary,
                    )
                    "error" -> Column {
                        Text(
                            text = job.errors.firstOrNull() ?: "Referensi gagal dianalisis.",
                            style = DS.TypeMeta,
                            color = DS.AccentDanger,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(DS.Space12)) {
                            StudioTextAction(text = "Lanjut tanpa referensi", onClick = {
                                referenceJob = job.copy(state = "cancelled")
                            })
                            if (job.canUpdateYtdlp) {
                                StudioTextAction(text = "Perbarui yt-dlp", onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { StudioProjectsRepository.updateYtdlp() }
                                    }
                                })
                            }
                        }
                    }
                }
            }

            if (loading) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    StudioActionProgress()
                    StudioTextAction(text = "Batal", onClick = { cancelBrief() })
                }
            }
            error?.let { StudioInlineMessage(text = it) }

            briefResult?.let { result ->
                BriefCard(
                    brief = result.brief,
                    suggestion = result.suggestion,
                    sameNicheProject = result.sameNicheProject,
                    applying = applying,
                    onEdit = { editing = true },
                    onCreate = { useProject ->
                        applying = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                StudioProjectsRepository.acceptBrief(
                                    brief = result.brief,
                                    projectId = useProject.ifBlank { null },
                                    projectName = if (useProject.isBlank() && projectHint.isBlank()) result.brief.title else null,
                                    niche = result.brief.niche,
                                )
                            }
                            applying = false
                            val project = res.optString("project_id")
                            val workspace = res.optString("workspace")
                            if (project.isNotBlank() && workspace.isNotBlank()) {
                                if (draftId.isNotBlank()) StudioProjectsRepository.removeDraft(draftId)
                                onOpenBranch(project, workspace)
                            } else {
                                error = res.optString("error").ifBlank { "Gagal membuat proyek" }
                            }
                        }
                    },
                )
            }

            if (editing) {
                StudioTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    placeholder = "Ubah ide atau arahan brief",
                )
                StudioSecondaryButton(
                    text = "Buat ulang brief",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        idea = editText
                        editing = false
                        loadBrief(editText, initialUrls)
                    },
                )
            }
        }

        StudioRowDivider()
        Column(modifier = Modifier.fillMaxWidth().padding(DS.Space16)) {
            Text(
                text = if (targetProject.isBlank()) "Keputusan: proyek baru" else "Keputusan: $targetProject",
                style = DS.TypeMeta,
                color = DS.TextSecondary,
            )
        }
    }
}

@Composable
private fun BriefCard(
    brief: IdeaBrief,
    suggestion: String,
    sameNicheProject: String,
    applying: Boolean,
    onEdit: () -> Unit,
    onCreate: (String) -> Unit,
) {
    StudioCard {
        Column(verticalArrangement = Arrangement.spacedBy(DS.Space8)) {
            Text(text = "BRIEF", style = DS.TypeLabel, color = DS.TextSecondary)
            Text(text = brief.title, style = DS.TypeHeader)
            Text(
                text = "${brief.platform} · ${brief.format} ${brief.aspectRatio} · ${brief.duration}",
                style = DS.TypeMeta,
                color = DS.TextSecondary,
            )
            Text(text = "Gaya: ${brief.style}", style = DS.TypeBodySmall)
            val modelLabel = when {
                brief.model.isNotBlank() && brief.automatic -> "Model: ${brief.model} · Draf otomatis"
                brief.model.isNotBlank() -> "Model: ${brief.model}"
                brief.automatic -> "Draf otomatis"
                else -> ""
            }
            if (modelLabel.isNotBlank()) {
                Text(text = modelLabel, style = DS.TypeMeta, color = DS.TextSecondary)
            }
            brief.points.forEachIndexed { index, point ->
                Text(text = "${index + 1}. $point", style = DS.TypeBodySmall)
            }
            if (brief.references.isNotEmpty()) {
                Text(text = "REFERENSI", style = DS.TypeLabel, color = DS.TextSecondary)
                brief.references.forEach { ref ->
                    Text(
                        text = "${ref.title.ifBlank { ref.url }}${if (ref.summary.isBlank()) "" else " · ${ref.summary}"}",
                        style = DS.TypeMeta,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (suggestion.isNotBlank()) {
                Text(text = suggestion, style = DS.TypeMeta, color = DS.TextMuted)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DS.Space12),
            ) {
                StudioPrimaryButton(
                    text = if (applying) "Membuat" else "Buat proyek",
                    enabled = !applying,
                    modifier = Modifier.weight(1f),
                    onClick = { onCreate("") },
                )
                StudioSecondaryButton(
                    text = "Ubah",
                    enabled = !applying,
                    modifier = Modifier.weight(1f),
                    onClick = onEdit,
                )
            }
            if (sameNicheProject.isNotBlank()) {
                StudioSecondaryButton(
                    text = "Tambahkan ke $sameNicheProject",
                    enabled = !applying,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onCreate(sameNicheProject) },
                )
            }
        }
    }
}
