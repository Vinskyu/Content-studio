package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.BranchSummary
import com.contentstudio.app.runtime.ProjectSummary
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.ui.components.IdeaComposer
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/** Layar Proyek induk: niche, aturan, referensi, daftar Cabang, dan kolom ide. */
@Composable
fun ProjectScreen(
    project: String,
    onBack: () -> Unit,
    onOpenBranch: (String) -> Unit,
    onOpenIdea: (String, List<String>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val allProjects by StudioProjectsRepository.projects.collectAsState()
    val branchesMap by StudioProjectsRepository.branches.collectAsState()
    var detail by remember { mutableStateOf<ProjectSummary?>(null) }
    var branches by remember { mutableStateOf<List<BranchSummary>>(emptyList()) }
    var ideaText by remember { mutableStateOf("") }
    var ideaUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var showAddBranch by remember { mutableStateOf(false) }
    var branchName by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(project, allProjects) {
        detail = allProjects.firstOrNull { it.name == project }
        branches = withContext(Dispatchers.IO) { StudioProjectsRepository.loadBranches(project) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        StudioTopBar(
            title = project,
            subtitle = detail?.niche?.ifBlank { "Proyek" },
            onBack = onBack,
            actions = {
                StudioTextAction(
                    text = "Cabang",
                    onClick = { showAddBranch = true },
                )
            },
        )
        StudioRowDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            detail?.let { p ->
                if (p.rules.isNotBlank()) {
                    Column(modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space10)) {
                        Text(text = "ATURAN", style = DS.TypeLabel, color = DS.TextSecondary)
                        Text(text = p.rules, style = DS.TypeBodySmall)
                    }
                    StudioRowDivider()
                }
                if (p.references.isNotEmpty()) {
                    Column(modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space10)) {
                        Text(text = "REFERENSI", style = DS.TypeLabel, color = DS.TextSecondary)
                        p.references.forEach { ref ->
                            Text(
                                text = "${ref.title.ifBlank { ref.url }}${if (ref.summary.isBlank()) "" else " · ${ref.summary}"}",
                                style = DS.TypeMeta,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(vertical = DS.Space2),
                            )
                        }
                    }
                    StudioRowDivider()
                }
            }

            Text(
                text = "CABANG",
                style = DS.TypeLabel,
                color = DS.TextSecondary,
                modifier = Modifier.padding(start = DS.Space16, top = DS.Space14, bottom = DS.Space6),
            )
            if (branches.isEmpty()) {
                Text(
                    text = "Belum ada cabang.",
                    style = DS.TypeBodySmall,
                    modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space8),
                )
            }
            branches.forEach { branch ->
                StudioListRow(
                    title = branch.branch,
                    subtitle = branch.progressLabel,
                    onClick = { onOpenBranch(branch.workspace) },
                )
                StudioRowDivider()
            }
        }

        StudioRowDivider()
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = DS.Space16, vertical = DS.Space10)) {
            Text(text = "Ide konten baru", style = DS.TypeLabel, color = DS.TextSecondary)
            IdeaComposer(
                value = ideaText,
                onValueChange = { ideaText = it },
                urls = ideaUrls,
                onUrlsChange = { ideaUrls = it },
                placeholder = "Ide untuk cabang baru di proyek ini",
                modifier = Modifier.padding(top = DS.Space6),
                onSend = { text, urls ->
                    ideaText = ""
                    ideaUrls = emptyList()
                    onOpenIdea(text, urls)
                },
            )
        }
    }

    if (showAddBranch) {
        StudioSheet(onDismiss = { showAddBranch = false }) {
            StudioSheetTitle(title = "Cabang baru", subtitle = "Mewarisi niche, aturan, dan referensi induk")
            StudioTextField(
                value = branchName,
                onValueChange = { branchName = it },
                placeholder = "Nama cabang",
            )
            StudioPrimaryButton(
                text = if (saving) "Membuat" else "Buat cabang",
                enabled = branchName.isNotBlank() && !saving,
                modifier = Modifier.fillMaxWidth().padding(top = DS.Space4),
                onClick = {
                    saving = true
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            StudioProjectsRepository.createBranch(project, branchName.trim())
                        }
                        saving = false
                        if (res.optString("status") != "error") {
                            branchName = ""
                            showAddBranch = false
                            StudioProjectsRepository.loadBranches(project)
                        }
                    }
                },
            )
        }
    }
}
