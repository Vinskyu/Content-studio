package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.contentstudio.app.runtime.ExtensionMcpItem
import com.contentstudio.app.runtime.ExtensionSkillItem
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSegmentedControl
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun ExtensionsScreen(onBack: () -> Unit) {
    var segment by remember { mutableStateOf(0) }
    var skills by remember { mutableStateOf<List<ExtensionSkillItem>>(emptyList()) }
    var mcp by remember { mutableStateOf<List<ExtensionMcpItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        val (loadedSkills, loadedMcp) = withContext(Dispatchers.IO) {
            LinuxRuntimeManager.listExtensionSkills() to LinuxRuntimeManager.listExtensionMcp()
        }
        skills = loadedSkills
        mcp = loadedMcp
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(title = "Ekstensi", onBack = onBack)
        StudioRowDivider()

        Box(modifier = Modifier.padding(DS.Space16)) {
            StudioSegmentedControl(
                options = listOf("Skill", "MCP"),
                selectedIndex = segment,
                onSelect = { segment = it },
            )
        }

        if (segment == 0) {
            if (skills.isEmpty()) {
                StudioEmptyState(
                    text = "Belum ada skill.",
                    actionLabel = "Kembali",
                    onAction = onBack,
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(skills, key = { it.id }) { skill ->
                        StudioListRow(
                            title = skill.name,
                            subtitle = skill.description,
                        )
                        StudioRowDivider()
                    }
                }
            }
        } else {
            if (mcp.isEmpty()) {
                StudioEmptyState(
                    text = "Belum ada server.",
                    actionLabel = "Kembali",
                    onAction = onBack,
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(mcp, key = { it.name }) { server ->
                        StudioListRow(
                            title = server.name,
                            subtitle = server.target,
                            done = server.status == "connected" || server.status == "ok",
                        )
                        StudioRowDivider()
                    }
                }
            }
        }
    }
}
