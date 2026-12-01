package com.contentstudio.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioProgressBar
import com.contentstudio.app.ui.theme.StudioRowDivider

private val DS = StudioDesignSystem

/** Tiga tujuan navigasi utama; bilah hanya tampil di layar induk ini. */
enum class StudioRootTab(val label: String) {
    PROJECTS("Beranda"),
    GALLERY("Galeri"),
    SETTINGS("Pengaturan"),
}

/**
 * Bilah navigasi bawah 3 item. Hanya dipakai layar induk; layar berinput dan
 * layar penuh tidak memasangnya (L1).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StudioBottomBar(
    selected: StudioRootTab,
    onSelect: (StudioRootTab) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bottom_bar")
            .background(DS.BgSurface)
            .navigationBarsPadding(),
    ) {
        StudioRowDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(DS.BottomBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioRootTab.entries.forEach { tab ->
                val active = tab == selected
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(DS.BottomBarHeight)
                        .clip(RoundedCornerShape(0.dp))
                        .combinedClickable(onClick = { onSelect(tab) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = when (tab) {
                            StudioRootTab.PROJECTS -> Icons.Outlined.VideoLibrary
                            StudioRootTab.GALLERY -> Icons.Outlined.Collections
                            StudioRootTab.SETTINGS -> Icons.Outlined.Settings
                        },
                        contentDescription = tab.label,
                        tint = if (active) DS.TextPrimary else DS.TextMuted,
                        modifier = Modifier.size(DS.IconSize),
                    )
                    Text(
                        text = tab.label,
                        style = if (active) DS.TypeTab.copy(color = DS.TextPrimary) else DS.TypeTab,
                        modifier = Modifier.padding(top = DS.Space2),
                    )
                }
            }
        }
    }
}

/** Sampul: gambar bila ada, kalau tidak blok warna + huruf awal (tanpa emoji). */
@Composable
fun StudioCover(
    imageUrl: String?,
    initial: String,
    modifier: Modifier = Modifier,
    cornerRadius: androidx.compose.ui.unit.Dp = DS.CardRadius,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(DS.BgElevated),
    ) {
        val url = (imageUrl ?: "").trim()
        if (url.isNotEmpty()) {
            AsyncImage(
                model = url,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = initial.take(1).uppercase().ifBlank { "?" },
                style = DS.TypeCoverInitial,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

/** Kartu besar 2 kolom dengan sampul, judul satu baris, niche, progres tipis. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StudioMediaCard(
    imageUrl: String?,
    initial: String,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 4f / 5f,
    progress: Float? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    topOverlay: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DS.CardRadius))
            .background(if (selected) DS.BgPressed else DS.BgSurface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(DS.Space6),
    ) {
        StudioCover(
            imageUrl = imageUrl,
            initial = initial,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio),
            contentDescription = title,
        )
        if (topOverlay != null) topOverlay()
        Text(
            text = title,
            style = DS.TypeHeader,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = DS.Space8, start = DS.Space2, end = DS.Space2),
        )
        Text(
            text = subtitle,
            style = DS.TypeMeta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = DS.Space2, start = DS.Space2, end = DS.Space2),
        )
        if (progress != null) {
            StudioProgressBar(
                progress = progress.coerceIn(0f, 1f),
                modifier = Modifier.padding(top = DS.Space8, start = DS.Space2, end = DS.Space2),
            )
        }
        Box(modifier = Modifier.padding(bottom = DS.Space2))
    }
}

/** Chip filter satu baris (niche/cabang). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StudioFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(DS.ShapeButton)
            .background(if (selected) DS.TextPrimary else DS.BgSurface)
            .combinedClickable(onClick = onClick)
            .padding(horizontal = DS.Space12, vertical = DS.Space8),
    ) {
        Text(
            text = label,
            style = DS.TypeMeta,
            color = if (selected) DS.TextOnLight else DS.TextSecondary,
        )
    }
}

/** Kerangka memuat: blok abu tanpa spinner berputar. */
@Composable
fun StudioSkeletonGrid(rows: Int = 3, columns: Int = 2) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(DS.Space16),
        verticalArrangement = Arrangement.spacedBy(DS.Space12),
    ) {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(DS.Space12)) {
                repeat(columns) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(4f / 5f)
                            .clip(RoundedCornerShape(DS.CardRadius))
                            .background(DS.BgSurface),
                    )
                }
            }
        }
    }
}

/** Warna aksen lembut untuk blok sampul pengganti. */
internal fun coverTint(seed: String): Color {
    val palette = listOf(DS.AccentSoft, DS.BgElevated, DS.BgPressed, DS.AccentSoft)
    if (seed.isEmpty()) return palette.first()
    return palette[Math.floorMod(seed.hashCode(), palette.size)]
}
