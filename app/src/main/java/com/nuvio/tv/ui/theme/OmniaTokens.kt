package com.nuvio.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Omnia "Quiet Cinema" identity tokens.
 *
 * Single source for the O1 palette, spacing, shape, type roles and motion. Components in this
 * slice read these values instead of literals so the shared cross-platform module can adopt them
 * later. The legacy [NuvioTheme] tokens stay in place until every call site is migrated.
 */
object OmniaPalette {
    val Room = Color(0xFF0B0A09)
    val RoomRaised = Color(0xFF15120F)
    val Paper = Color(0xFFF4EFE6)
    val PaperDim = Color(0xFFCFC8BC)
    val Muted = Color(0xFF918A7F)
    val Hairline = Paper.copy(alpha = 0.14f)
    val HairlineStrong = Paper.copy(alpha = 0.24f)
    val SurfaceVariant = Color(0xFF1E1C1B)
    val BrandRed = Color(0xFFFF454F)
    /** Owner note 2026-12-07: the focus/selection ring is a brighter red than the brand action red.
     *  Owner note 2026-12-09: both stops must hold 3:1 on white artwork; #FF5A63 is the light end,
     *  the second stop is darker rather than lighter. */
    val BrandRedBright = Color(0xFFFF5A63)
    val BrandRedBrightStop = Color(0xFFE84A55)
    val RedDeep = Color(0xFFB3121B)
    val LiveAmber = Color(0xFFF0A63C)
    val OkGreen = Color(0xFF8FD3A3)
    val Error = Color(0xFFFF8A8A)
    val ErrorContainer = Color(0xFF2D0C0D)
    val ErrorContent = Color(0xFFFFDAD6)
    val NewEpisode = SurfaceVariant
    val NewSeason = RedDeep
    val SelectedContainer = SurfaceVariant
    val SelectedContent = Paper
}

/**
 * The single palette flip. Off resolves the legacy [ThemeColorPalette] path exactly as it does
 * today; on makes every screen read the same warm room through [NuvioTheme].
 */
object OmniaIdentity {
    const val enabled = true
}

object OmniaSpacing {
    /** 5% side margin: 96 px at 1920, 64 px at 1280. */
    const val screenMarginFraction = 0.05f
    val screenMargin = 96.dp
    val topBottom = 60.dp
    val shelfGap = 40.dp
    val cardGap = 32.dp
    val metaGap = 20.dp
    val stageColumnGap = 24.dp
    val actionGap = 16.dp
}

/**
 * One root frame. The side margin is 5% of the full screen width, measured inside the rail, not
 * 5% of the already-inset content box. That is 96 dp at 1080p and 64 dp at 720p. Screens inside
 * the persistent 88 dp rail use [start]; sign-in uses [outsideStart] so its left edge is still
 * 184 dp total at 1080p.
 */
object OmniaFrame {
    val start: androidx.compose.ui.unit.Dp
        @Composable get() {
            val widthPx = LocalWindowInfo.current.containerSize.width
            val density = LocalDensity.current
            val width = if (widthPx > 0) with(density) { widthPx.toDp() }
            else LocalConfiguration.current.screenWidthDp.dp
            return width * 0.05f
        }
    val end: androidx.compose.ui.unit.Dp
        @Composable get() = start
    val top: androidx.compose.ui.unit.Dp = 48.dp
    val bottom: androidx.compose.ui.unit.Dp = 40.dp
    val outsideStart: androidx.compose.ui.unit.Dp
        @Composable get() = 88.dp + start
}

object OmniaRadii {
    val card = 6.dp
    val panel = 10.dp
    val button = 8.dp
    val avatar = 10.dp
}

object OmniaSizes {
    val railWidth = 80.dp
    val railInset = 8.dp
    val railIcon = 24.dp
    val railLeadingVisual = 40.dp
    val railItemHeight = 56.dp
    val railActiveEdge = 3.dp
    val focusHairline = 3.dp
    val stageArtRatio = 16f / 9f
    /** Copy column share of the framed content width: 623 / 1640 at 1080p. */
    const val stageCopyWidthFraction = 623f / 1640f
    /** Art panel share of the framed content width: 910 / 1640 at 1080p. */
    const val stageArtWidthFraction = 910f / 1640f
    val stageShadow = 24.dp
    val actionHeight = 48.dp
    val actionMinWidth = 116.dp
    val iconActionSize = 48.dp
}

/**
 * Device tier for the performance contract. Same design everywhere; low-RAM drops the light pool
 * and blur but keeps the hairline and scale cues. The UI threshold is the 1 GB class (heap below
 * 256 MB), which is stricter than the player's 512 MB buffer tier so a Fire Stick 4K keeps the
 * full focus treatment.
 */
object OmniaDevice {
    private const val LOW_HEAP_THRESHOLD_MB = 256L
    val isLowRam: Boolean = Runtime.getRuntime().maxMemory() / (1024L * 1024L) < LOW_HEAP_THRESHOLD_MB
}

object OmniaMotion {
    const val focusMs = 200
    const val releaseMs = 140
    const val artMs = 500
    const val shelfMs = 240
    const val modeMs = 240

    /** Card focus spring: damping 0.9, gentle settle. */
    const val focusDamping = 0.9f
    const val focusStiffness = 380f
    const val focusScale = 1.05f

    /** Focus halo: paper at 18%, 28 dp. Skipped on the low-RAM tier. */
    val focusPool = OmniaPalette.Paper.copy(alpha = 0.18f)
    val focusPoolElevation = 28.dp
}

object OmniaType {
    /** Badge/legal 18/24: the floor of the type ladder. */
    val shelfCount = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    )

    /** Body / synopsis 24/34. */
    val body = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 24.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.25.sp
    )

    /** Meta / buttons 20/28. */
    val meta = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.5.sp
    )

    /** Legal / captions 18/24. */
    val legal = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.4.sp
    )

    /** Kicker: 18 sp tracked caps. */
    val kicker = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 1.4.sp
    )

    /** Three-line synopsis clamp. */
    const val synopsisMaxLines = 3

    /** UI roles keep the app's chosen UI face; only size/weight/leading come from the scale. */
    fun body(base: TextStyle): TextStyle = base.copy(
        fontWeight = FontWeight.Normal,
        fontSize = 24.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.25.sp
    )

    fun meta(base: TextStyle): TextStyle = base.copy(
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.5.sp
    )

    fun legal(base: TextStyle): TextStyle = base.copy(
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.4.sp
    )

    fun kicker(base: TextStyle): TextStyle = base.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 1.4.sp
    )

    fun shelfCount(base: TextStyle): TextStyle = base.copy(
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    )
}
