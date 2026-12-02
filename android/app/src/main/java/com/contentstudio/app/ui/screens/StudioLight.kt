package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
import com.contentstudio.app.ui.theme.StudioPrimary
import com.contentstudio.app.ui.theme.StudioPrimaryText
import com.contentstudio.app.ui.theme.StudioRadius
import com.contentstudio.app.ui.theme.StudioRadiusSmall
import com.contentstudio.app.ui.theme.StudioSurface
import com.contentstudio.app.ui.theme.StudioSurfaceElevated
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary
import com.contentstudio.app.ui.theme.TextSecondary

/**
 * Potongan UI bersama untuk tema Clean Flat Light.
 * Semua warna berasal dari token theme (putih / abu muda / garis tipis).
 */

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(StudioBorder)
    )
}

@Composable
fun LightCard(
    modifier: Modifier = Modifier,
    background: Color = StudioSurface,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .background(background, RoundedCornerShape(StudioRadius))
            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
    ) {
        content()
    }
}

@Composable
fun FlatButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true
) {
    val bg = when {
        !enabled -> StudioSurfaceElevated
        primary -> StudioPrimary
        else -> StudioBg
    }
    val fg = when {
        !enabled -> TextMuted
        primary -> StudioPrimaryText
        else -> TextPrimary
    }
    Box(
        modifier = modifier
            .background(bg, RoundedCornerShape(StudioRadiusSmall))
            .border(
                width = if (primary) 0.dp else 0.5.dp,
                color = if (primary) Color.Transparent else StudioBorder,
                shape = RoundedCornerShape(StudioRadiusSmall)
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LightChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null
) {
    Row(
        modifier = modifier
            .background(
                if (selected) StudioSurfaceElevated else StudioBg,
                RoundedCornerShape(StudioRadiusSmall)
            )
            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (selected) TextPrimary else TextSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) TextPrimary else TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Baris pengaturan sederhana: label + nilai + aksi kanan. */
@Composable
fun LightRow(
    title: String,
    subtitle: String = "",
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = TextMuted,
                    lineHeight = 15.sp
                )
            }
        }
        trailing()
    }
}

@Composable
fun EmptyState(title: String, subtitle: String = "") {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = TextMuted,
                lineHeight = 16.sp
            )
        }
    }
}

/** Pesan status netral (bukan banner error merah prematur). */
@Composable
fun StatusNote(text: String, isError: Boolean = false) {
    if (text.isBlank()) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isError) Color(0xFFFDF3F3) else StudioSurface,
                RoundedCornerShape(StudioRadiusSmall)
            )
            .border(
                0.5.dp,
                if (isError) Color(0xFFF0C7C2) else StudioBorder,
                RoundedCornerShape(StudioRadiusSmall)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = if (isError) Color(0xFFB42318) else TextSecondary
        )
    }
}

/** Label kecil berhuruf kapital untuk judul blok. */
@Composable
fun BlockLabel(text: String) {
    Text(
        text = text.uppercase(),
        fontFamily = FontFamily.SansSerif,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = TextMuted
    )
}
