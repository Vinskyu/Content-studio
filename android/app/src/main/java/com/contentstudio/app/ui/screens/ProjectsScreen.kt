package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.contentstudio.app.runtime.IdeaDraft
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.ProjectSummary
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.ui.components.IdeaComposer
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioTextAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val DS = StudioDesignSystem

@Composable
fun ProjectsScreen(
    onSelectTab: (StudioTab) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProject: (String, String, Int) -> Unit,
    onOpenIdea: (String, List<String>, String, String) -> Unit,
) {
    val projects by StudioProjectsRepository.projects.collectAsState()
    val niches by StudioProjectsRepository.niches.collectAsState()
    val drafts by StudioProjectsRepository.drafts.collectAsState()
    val agentReady by LinuxRuntimeManager.agentReady.collectAsState()
    val agentStatus by LinuxRuntimeManager.agentStatus.collectAsState()
    val setupError by LinuxRuntimeManager.setupError.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current

    var ideaText by remember { mutableStateOf("") }
    var ideaUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var nicheFilter by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { StudioProjectsRepository.refreshProjects() }
    }

    val shown = if (nicheFilter.isBlank()) projects else projects.filter { it.niche == nicheFilter }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        StudioTabHeader(
            selectedTab = StudioTab.PROJECTS,
            onSelectTab = onSelectTab,
            onOpenSettings = onOpenSettings,
        )

        if (!agentReady && (agentStatus.isNotBlank() || setupError != null)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                Text(
                    text = setupError ?: agentStatus,
                    style = DS.TypeMeta,
                    color = DS.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                StudioTextAction(
                    text = "Coba lagi",
                    onClick = { LinuxRuntimeManager.prepareAgentHub(context, forceRetry = true) },
                )
            }
            StudioRowDivider()
        }

        if (niches.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = DS.Space16,
                    vertical = DS.Space8,
                ),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                item {
                    FilterChip(
                        label = "Semua",
                        selected = nicheFilter.isBlank(),
                        onClick = { nicheFilter = "" },
                    )
                }
                items(niches, key = { it }) { niche ->
                    FilterChip(
                        label = niche,
                        selected = nicheFilter == niche,
                        onClick = { nicheFilter = if (nicheFilter == niche) "" else niche },
                    )
                }
            }
        }

        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (shown.isEmpty()) {
                item {
                    StudioEmptyState(
                        text = "Belum ada proyek.",
                        actionLabel = "Muat ulang",
                        onAction = {
                            kotlinx.coroutines.MainScope().launch {
                                withContext(Dispatchers.IO) { StudioProjectsRepository.refreshProjects() }
                            }
                        },
                    )
                }
            }
            items(shown, key = { it.name }) { project ->
                ProjectRow(project = project) {
                    onOpenProject(
                        project.name,
                        project.branchNames.firstOrNull().orEmpty(),
                        project.branchCount,
                    )
                }
                StudioRowDivider()
            }

            if (drafts.isNotEmpty()) {
                item {
                    Text(
                        text = "DRAF",
                        style = DS.TypeLabel,
                        color = DS.TextSecondary,
                        modifier = Modifier.padding(start = DS.Space16, top = DS.Space16, bottom = DS.Space6),
                    )
                }
                items(drafts, key = { it.id }) { draft ->
                    SwipeToDeleteRow(onDelete = { StudioProjectsRepository.removeDraft(draft.id) }) {
                        StudioListRow(
                            title = draft.text.take(60),
                            subtitle = buildString {
                                append("Draf")
                                if (draft.urls.isNotEmpty()) append(" · ${draft.urls.size} tautan")
                            },
                            onClick = {
                                onOpenIdea(draft.text, draft.urls, draft.projectHint, draft.id)
                            },
                        )
                    }
                }
            }
        }

        StudioRowDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DS.BgCanvas)
                .padding(horizontal = DS.Space16, vertical = DS.Space10),
        ) {
            Text(text = "Ide konten baru", style = DS.TypeLabel, color = DS.TextSecondary)
            Box(modifier = Modifier.padding(top = DS.Space6)) {
                IdeaComposer(
                    value = ideaText,
                    onValueChange = { ideaText = it },
                    urls = ideaUrls,
                    onUrlsChange = { ideaUrls = it },
                    placeholder = "Tulis ide atau tempel tautan referensi",
                    onSend = { text, urls ->
                        ideaText = ""
                        ideaUrls = emptyList()
                        val draft = StudioProjectsRepository.addDraft(text, urls)
                        onOpenIdea(text, urls, "", draft.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(DS.ShapeButton)
            .background(if (selected) DS.TextPrimary else DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space12, vertical = DS.Space6),
    ) {
        Text(
            text = label,
            style = DS.TypeMeta,
            color = if (selected) DS.TextOnLight else DS.TextSecondary,
        )
    }
}

@Composable
private fun ProjectRow(project: ProjectSummary, onClick: () -> Unit) {
    StudioListRow(
        title = project.name,
        subtitle = buildString {
            if (project.niche.isNotBlank()) append(project.niche).append(" · ")
            append("${project.branchCount} cabang · ").append(project.progressLabel)
        },
        onClick = onClick,
    )
}

/** Baris yang bisa digeser ke kiri untuk menghapus draf. */
@Composable
internal fun SwipeToDeleteRow(onDelete: () -> Unit, content: @Composable () -> Unit) {
    var offsetX by remember { mutableStateOf(0f) }
    val threshold = with(LocalDensity.current) { 96.dp.toPx() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(offsetX.roundToInt(), 0) }
            .background(DS.BgCanvas)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, dragAmount ->
                        offsetX = (offsetX + dragAmount).coerceIn(-300f, 0f)
                    },
                    onDragEnd = {
                        if (offsetX < -threshold) {
                            offsetX = 0f
                            onDelete()
                        } else {
                            offsetX = 0f
                        }
                    },
                )
            },
    ) {
        content()
    }
}
