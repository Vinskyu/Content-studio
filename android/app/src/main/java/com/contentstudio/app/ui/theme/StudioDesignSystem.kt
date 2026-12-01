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

    // ── Warna: Light Mode Flat Minimalis ─────────────────────────────────────
    val BgCanvas = Color(0xFFF7F8FA)
    val BgSurface = Color(0xFFFFFFFF)
    val BgElevated = Color(0xFFF1F3F6)
    val BgPressed = Color(0xFFE9ECF0)
    val DividerSubtle = Color(0xFFE4E6EB)
    val DividerStrong = Color(0xFFD0D4DC)

    // ── Warna: teks ──────────────────────────────────────────────────────────
    val TextPrimary = Color(0xFF111315)
    val TextSecondary = Color(0xFF4B5563)
    val TextMuted = Color(0xFF687076)
    val TextOnLight = Color(0xFFFFFFFF)

    // ── Warna: aksen semantik nyata ──────────────────────────────────────────
    val Accent = Color(0xFF111315)
    val AccentSoft = Color(0xFFF1F3F6)
    val AccentSuccess = Color(0xFF16A34A)
    val AccentDanger = Color(0xFFDC2626)
    val AccentWarn = Color(0xFFD97706)
    val StatusGray = Color(0xFF9CA3AF)
    val DangerSurface = Color(0xFFFEF2F2)

    // ── Bentuk: radius kecil 6dp-8dp, flat tanpa bayangan ────────────────────
    val ShapeMicro = RoundedCornerShape(6.dp)
    val ShapeInner = RoundedCornerShape(6.dp)
    val ShapeButton = RoundedCornerShape(8.dp)
    val ShapeInput = RoundedCornerShape(8.dp)
    val ShapeCard = RoundedCornerShape(8.dp)
    val ShapeSheet = RoundedCornerShape(12.dp)
    val ShapeMedia = RoundedCornerShape(8.dp)

    // ── Jarak ────────────────────────────────────────────────────────────────
    val Space2 = 2.dp
    val Space3 = 3.dp
    val Space4 = 4.dp
    val Space6 = 6.dp
    val Space8 = 8.dp
    val Space9 = 9.dp
    val Space10 = 10.dp
    val Space12 = 12.dp
    val Space14 = 14.dp
    val Space16 = 16.dp
    val Space20 = 20.dp
    val Space24 = 24.dp
    val Space32 = 32.dp

    // ── Ukuran tetap ─────────────────────────────────────────────────────────
    val CardRadius = 8.dp
    val BottomBarHeight = 56.dp
    val TouchTarget = 48.dp
    val CoverAspect = 4f / 5f
    val TopBarHeight = 56.dp
    val TabStripHeight = 40.dp
    val RowHeight = 56.dp
    val ButtonHeight = 48.dp
    val IconButtonSize = 48.dp
    val IconSize = 20.dp
    val IconSizeSmall = 16.dp
    val DotSize = 8.dp
    val AvatarSize = 30.dp
    val DividerThickness = 1.dp
    val MediaTileAspect = 0.75f
    val BubbleMaxWidth = 300.dp
    val AttachmentChipMaxWidth = 120.dp
    val TabIndicatorWidth = 18.dp
    val TabIndicatorHeight = 2.dp
    val SelectionBoxSize = 18.dp
    val SelectionIconSize = 12.dp
    val SheetMaxHeight = 420.dp
    val SmallButtonHeight = 48.dp
    val SheetHandleWidth = 32.dp
    val SheetHandleHeight = 3.dp
    val ProgressHeight = 6.dp
    val LogPanelHeight = 180.dp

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
    // ── Tipografi onboarding ─────────────────────────────────────────────────
    val TypeOnboardTitle = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 15.sp,
        lineHeight = 20.sp, color = TextPrimary,
    )
    val TypeOnboardBody = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 13.sp,
        lineHeight = 19.sp, color = TextSecondary,
    )
    val TypeOnboardBodyStrong = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 13.sp,
        lineHeight = 19.sp, color = TextPrimary,
    )
    val TypeOnboardText = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.sp,
        lineHeight = 17.sp, color = TextPrimary,
    )
    val TypeOnboardCaption = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.sp,
        lineHeight = 17.sp, color = TextSecondary,
    )
    val TypeOnboardMeta = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 11.sp,
        lineHeight = 15.sp, color = TextSecondary,
    )
    val TypeOnboardMetaPrimary = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 11.sp,
        lineHeight = 15.sp, color = TextPrimary,
    )
    val TypeOnboardMetaStrong = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 11.sp,
        lineHeight = 15.sp, color = TextPrimary,
    )
    val TypeOnboardMetaMuted = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 11.sp,
        lineHeight = 15.sp, color = TextMuted,
    )
    val TypeOnboardLog = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 10.sp,
        lineHeight = 14.sp, color = TextSecondary,
    )
    val TypeOnboardTinyMuted = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 10.sp,
        lineHeight = 14.sp, color = TextSecondary,
    )
    val TypeOnboardTinyDanger = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 10.sp,
        lineHeight = 14.sp, color = AccentDanger,
    )
    val TypeOnboardDangerMeta = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 11.sp,
        lineHeight = 15.sp, color = AccentDanger,
    )
    val TypeOnboardDangerBody = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.sp,
        lineHeight = 17.sp, color = AccentDanger,
    )
    val TypeOnboardButton = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 12.sp,
    )
    val TypeOnboardActionSoft = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
    )
    val TypeOnboardActionSmall = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp,
    )
    val TypeOnboardTinyButton = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 10.sp,
    )
    val TypeCoverInitial = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        color = TextMuted,
    )
    val TypeTab = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        color = TextMuted,
    )
}
