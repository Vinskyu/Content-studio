package com.contentstudio.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextField

private val DS = StudioDesignSystem

private val URL_REGEX = Regex("""https?://[^\s]+""")

fun extractUrls(text: String): List<String> =
    URL_REGEX.findAll(text).map { it.value.trimEnd('.', ',', ')') }.distinct().take(3).toList()

/** Kolom "Ide konten baru": lampiran tautan (1-3 chip), teks, kirim. */
@Composable
fun IdeaComposer(
    value: String,
    onValueChange: (String) -> Unit,
    urls: List<String>,
    onUrlsChange: (List<String>) -> Unit,
    onSend: (String, List<String>) -> Unit,
    placeholder: String = "Ide konten baru",
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var showLinkSheet by remember { mutableStateOf(false) }
    var linkDraft by remember { mutableStateOf("") }
    val canSend = enabled && value.isNotBlank()

    fun submit() {
        if (!canSend) return
        val found = (urls + extractUrls(value)).distinct().take(3)
        onSend(value.trim(), found)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (urls.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = DS.Space6),
                horizontalArrangement = Arrangement.spacedBy(DS.Space6),
            ) {
                urls.take(3).forEach { url ->
                    Row(
                        modifier = Modifier
                            .clip(DS.ShapeInner)
                            .background(DS.BgSurface)
                            .padding(start = DS.Space8, end = DS.Space4, top = DS.Space2, bottom = DS.Space2),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DS.Space4),
                    ) {
                        Text(
                            text = url.removePrefix("https://").removePrefix("http://"),
                            style = DS.TypeMeta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = DS.AttachmentChipMaxWidth),
                        )
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Hapus tautan",
                            tint = DS.TextMuted,
                            modifier = Modifier
                                .size(DS.IconSizeSmall)
                                .clickable { onUrlsChange(urls.filterNot { it == url }) },
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(DS.Space8),
        ) {
            StudioIconButton(
                icon = Icons.Outlined.Link,
                contentDescription = "Lampirkan tautan",
                onClick = { showLinkSheet = true },
            )
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .weight(1f)
                    .clip(DS.ShapeInput)
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space12, vertical = DS.Space12),
                textStyle = DS.TypeBody,
                cursorBrush = SolidColor(DS.TextPrimary),
                maxLines = 5,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Default,
                ),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(text = placeholder, style = DS.TypeBody, color = DS.TextMuted)
                        }
                        inner()
                    }
                },
            )
            Box(
                modifier = Modifier
                    .size(DS.IconButtonSize)
                    .clip(DS.ShapeButton)
                    .background(if (canSend) DS.TextPrimary else DS.BgElevated)
                    .clickable(enabled = canSend) { submit() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "Kirim",
                    tint = if (canSend) DS.TextOnLight else DS.TextMuted,
                    modifier = Modifier.size(DS.IconSize),
                )
            }
        }
    }

    if (showLinkSheet) {
        StudioSheet(onDismiss = { showLinkSheet = false }) {
            StudioSheetTitle(title = "Lampiran tautan", subtitle = "Maksimal 3 tautan referensi")
            StudioTextField(
                value = linkDraft,
                onValueChange = { linkDraft = it },
                placeholder = "https://...",
            )
            StudioPrimaryButton(
                text = "Tambah tautan",
                enabled = linkDraft.startsWith("http") && urls.size < 3,
                modifier = Modifier.fillMaxWidth().padding(top = DS.Space4),
                onClick = {
                    onUrlsChange((urls + linkDraft.trim()).distinct().take(3))
                    linkDraft = ""
                    showLinkSheet = false
                },
            )
        }
    }
}
