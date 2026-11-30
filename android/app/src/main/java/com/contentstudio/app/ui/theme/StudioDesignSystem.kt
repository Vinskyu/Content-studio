package com.contentstudio.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Satu-satunya sumber warna, tipografi, radius, dan jarak untuk seluruh lapisan UI.
 * Tidak ada nilai visual yang ditulis di luar object ini.
 */
object StudioDesignSystem {

    // ── Warna: permukaan matte gelap ─────────────────────────────────────────
    val BgCanvas = Color(0xFF0B0C0E)
    val BgSurface = Color(0xFF14161A)
    val BgElevated = Color(0xFF1C1F25)
    val BgPressed = Color(0xFF23272F)
    val DividerSubtle = Color(0xFF23262D)
    val DividerStrong = Color(0xFF32363F)

    // ── Warna: teks ──────────────────────────────────────────────────────────
    val TextPrimary = Color(0xFFF2F4F8)
    val TextSecondary = Color(0xFF9AA1AC)
    val TextMuted = Color(0xFF666D7A)
    val TextOnLight = Color(0xFF0B0C0E)

    // ── Warna: aksen semantik ────────────────────────────────────────────────
    val Accent = Color(0xFF5E81AC)
    val AccentSoft = Color(0xFF17222F)
    val AccentSuccess = Color(0xFF4ADE80)
    val AccentDanger = Color(0xFFF87171)
    val AccentWarn = Color(0xFFFBBF24)
    val DangerSurface = Color(0xFF2A1416)

    // ── Bentuk: radius tegas, tanpa bayangan ─────────────────────────────────
    val ShapeInner = RoundedCornerShape(6.dp)
    val ShapeButton = RoundedCornerShape(8.dp)
    val ShapeInput = RoundedCornerShape(10.dp)
    val ShapeCard = RoundedCornerShape(10.dp)
    val ShapeSheet = RoundedCornerShape(16.dp)
    val ShapeMedia = RoundedCornerShape(8.dp)

    // ── Jarak ────────────────────────────────────────────────────────────────
    val Space2 = 2.dp
    val Space4 = 4.dp
    val Space6 = 6.dp
    val Space8 = 8.dp
    val Space10 = 10.dp
    val Space12 = 12.dp
    val Space16 = 16.dp
    val Space20 = 20.dp
    val Space24 = 24.dp
    val Space32 = 32.dp

    // ── Ukuran tetap ─────────────────────────────────────────────────────────
    val TopBarHeight = 52.dp
    val TabStripHeight = 40.dp
    val RowHeight = 56.dp
    val ButtonHeight = 44.dp
    val IconButtonSize = 36.dp
    val IconSize = 20.dp
    val IconSizeSmall = 16.dp
    val DotSize = 7.dp
    val AvatarSize = 30.dp
    val DividerThickness = 0.5.dp
    val MediaTileAspect = 0.75f
    val BubbleMaxWidth = 300.dp
    val AttachmentChipMaxWidth = 120.dp
    val TabIndicatorWidth = 18.dp
    val TabIndicatorHeight = 2.dp
    val SelectionBoxSize = 18.dp
    val SelectionIconSize = 12.dp
    val SheetMaxHeight = 420.dp
    val SmallButtonHeight = 38.dp
    val SheetHandleWidth = 32.dp
    val SheetHandleHeight = 3.dp
    val ProgressHeight = 4.dp

    // ── Tipografi terapan ────────────────────────────────────────────────────
    val TypeCodeLineHeight = 18.sp

    // ── Tipografi ────────────────────────────────────────────────────────────
    private val Sans = FontFamily.SansSerif
    private val Mono = FontFamily.Monospace

    val TypeTitle = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp,
        color = TextPrimary,
    )
    val TypeHeader = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        color = TextPrimary,
    )
    val TypeBody = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        color = TextPrimary,
    )
    val TypeBodySmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = TextSecondary,
    )
    val TypeMeta = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = TextMuted,
    )
    val TypeLabel = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.6.sp,
        color = TextMuted,
    )
    val TypeButton = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        color = TextPrimary,
    )
    val TypeTab = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        color = TextMuted,
    )
}
