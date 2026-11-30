package com.contentstudio.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp

private val DS = StudioDesignSystem

// ── Top bar ──────────────────────────────────────────────────────────────────

@Composable
fun StudioTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable (RowScope.() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth().background(DS.BgCanvas)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(DS.TopBarHeight)
                .padding(horizontal = DS.Space16),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DS.Space8),
        ) {
            if (onBack != null) {
                StudioIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Kembali",
                    onClick = onBack,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = DS.TypeTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = DS.TypeMeta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (actions != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DS.Space4),
                    content = actions,
                )
            }
        }
    }
}

@Composable
fun StudioHeaderDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DS.DividerThickness)
            .background(DS.DividerSubtle),
    )
}

// ── Tombol ───────────────────────────────────────────────────────────────────

@Composable
fun StudioIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = DS.TextSecondary,
) {
    Box(
        modifier = modifier
            .size(DS.IconButtonSize)
            .clip(DS.ShapeButton)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else DS.TextMuted,
            modifier = Modifier.size(DS.IconSize),
        )
    }
}

@Composable
fun StudioPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = DS.ButtonHeight,
) {
    StudioButtonSurface(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        height = height,
        container = DS.TextPrimary,
        content = DS.TextOnLight,
        horizontalPadding = DS.Space20,
    )
}

@Composable
fun StudioSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = DS.ButtonHeight,
) {
    StudioButtonSurface(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        height = height,
        container = DS.BgElevated,
        content = DS.TextPrimary,
        horizontalPadding = DS.Space20,
    )
}

@Composable
fun StudioDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = DS.ButtonHeight,
) {
    StudioButtonSurface(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        height = height,
        container = DS.DangerSurface,
        content = DS.AccentDanger,
        horizontalPadding = DS.Space20,
    )
}

@Composable
private fun StudioButtonSurface(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    height: Dp,
    container: Color,
    content: Color,
    horizontalPadding: Dp,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(DS.ShapeButton)
            .background(if (enabled) container else DS.BgElevated)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = DS.TypeButton,
            color = if (enabled) content else DS.TextMuted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun StudioTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = DS.TextPrimary,
) {
    Box(
        modifier = modifier
            .clip(DS.ShapeButton)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = DS.Space8, vertical = DS.Space6),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = DS.TypeButton,
            color = if (enabled) tint else DS.TextMuted,
            maxLines = 1,
            softWrap = false,
        )
    }
}

// ── Baris & kartu ────────────────────────────────────────────────────────────

@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = DS.Space12,
    content: @Composable ColumnScope.() -> Unit,
) {
    val base = modifier
        .fillMaxWidth()
        .clip(DS.ShapeCard)
        .background(DS.BgSurface)
    val clickable = if (onClick != null) base.clickable(onClick = onClick) else base
    Column(modifier = clickable.padding(padding), content = content)
}

@Composable
fun StudioListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    done: Boolean? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val base = modifier
        .fillMaxWidth()
        .height(DS.RowHeight)
        .background(DS.BgCanvas)
    val clickable = if (onClick != null) base.clickable(onClick = onClick) else base
    Row(
        modifier = clickable.padding(horizontal = DS.Space16),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DS.Space10),
    ) {
        if (done != null) StudioStatusDot(done = done)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = DS.TypeHeader,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = DS.TypeMeta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun StudioStatusDot(done: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(DS.DotSize)
            .clip(DS.ShapeInner)
            .background(if (done) DS.AccentSuccess else DS.DividerStrong),
    )
}

@Composable
fun StudioRowDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DS.DividerThickness)
            .background(DS.DividerSubtle),
    )
}

@Composable
fun StudioSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = DS.TypeLabel,
        modifier = modifier.padding(horizontal = DS.Space16, vertical = DS.Space8),
    )
}

// ── Segmen ───────────────────────────────────────────────────────────────────

@Composable
fun StudioSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(DS.ShapeInput)
            .background(DS.BgSurface)
            .padding(DS.Space4),
        horizontalArrangement = Arrangement.spacedBy(DS.Space4),
    ) {
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(DS.IconButtonSize)
                    .clip(DS.ShapeInner)
                    .background(if (selected) DS.BgPressed else Color.Transparent)
                    .clickable { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option,
                    style = DS.TypeTab,
                    color = if (selected) DS.TextPrimary else DS.TextMuted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ── Input ────────────────────────────────────────────────────────────────────

@Composable
fun StudioTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        textStyle = DS.TypeBody,
        cursorBrush = SolidColor(DS.TextPrimary),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(DS.ShapeInput)
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space12, vertical = DS.Space12),
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(text = placeholder, style = DS.TypeBodySmall, color = DS.TextMuted)
                }
                innerTextField()
            }
        },
    )
}

// ── Empty state ──────────────────────────────────────────────────────────────

@Composable
fun StudioEmptyState(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DS.Space24)
            .padding(top = DS.Space32),
        verticalArrangement = Arrangement.spacedBy(DS.Space12),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(text = text, style = DS.TypeBodySmall)
        StudioSecondaryButton(text = actionLabel, onClick = onAction, height = DS.SmallButtonHeight)
    }
}

@Composable
fun StudioInlineMessage(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = DS.TypeMeta,
        color = DS.AccentDanger,
        modifier = modifier.padding(horizontal = DS.Space16, vertical = DS.Space8),
    )
}

/** Galat kunci provider kosong: satu pesan pendek + satu aksi ke API Keys. */
@Composable
fun StudioKeyError(
    provider: String,
    onOpenApiKeys: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = provider.replaceFirstChar { it.uppercase() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DS.Space16, vertical = DS.Space8),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Kunci $label belum diisi",
            style = DS.TypeMeta,
            color = DS.AccentDanger,
            modifier = Modifier.weight(1f),
        )
        StudioTextAction(text = "API Keys", onClick = onOpenApiKeys)
    }
}

// ── Sheet ────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DS.BgSurface,
        shape = DS.ShapeSheet,
        dragHandle = {
            Spacer(
                modifier = Modifier
                    .padding(top = DS.Space10, bottom = DS.Space4)
                    .size(width = DS.SheetHandleWidth, height = DS.SheetHandleHeight)
                    .clip(DS.ShapeInner)
                    .background(DS.DividerStrong),
            )
        },
    ) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = DS.Space16)
                .padding(bottom = DS.Space24),
            verticalArrangement = Arrangement.spacedBy(DS.Space12),
            content = content,
        )
    }
}

@Composable
fun StudioSheetTitle(title: String, subtitle: String? = null) {
    Column {
        Text(text = title, style = DS.TypeHeader)
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(DS.Space2))
            Text(text = subtitle, style = DS.TypeMeta)
        }
    }
}

@Composable
fun StudioActionProgress(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "actionProgress")
    val fraction by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "actionProgressFraction",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DS.ProgressHeight)
            .background(DS.BgElevated),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(DS.ProgressHeight)
                .background(DS.Accent),
        )
    }
}

@Composable
fun StudioProgressBar(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DS.ProgressHeight)
            .clip(DS.ShapeInner)
            .background(DS.BgElevated),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(DS.ProgressHeight)
                .background(DS.Accent),
        )
    }
}

@Composable
fun StudioChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(DS.ShapeInput)
            .background(if (selected) DS.BgPressed else DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space12, vertical = DS.Space12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DS.Space10),
    ) {
        StudioStatusDot(done = selected)
        Text(
            text = label,
            style = DS.TypeBody,
            color = if (selected) DS.TextPrimary else DS.TextSecondary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

