package com.facesweep

import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Face Sweep design tokens.
 *
 * Ground: deep spruce ink, so the camera view sits in a dark frame and the OLED panel stays cheap to light.
 * Glow: apricot, the colour of a ring light on skin. It marks guidance and the one main action.
 * Mint marks an accepted angle; coral marks something to fix. Nothing else carries colour.
 */
object Fs {
    val Ground = Color(0xFF0D1A1E)
    val Surface = Color(0xFF13252A)
    val Raised = Color(0xFF1A3036)
    val Line = Color(0xFF29434A)
    val Ink = Color(0xFFEAF1EE)
    val Muted = Color(0xFF98AEAB)
    val Faint = Color(0xFF5E7A7A)
    val Glow = Color(0xFFF5B48A)
    val GlowDeep = Color(0xFFE08C5E)
    val OnGlow = Color(0xFF2A1408)
    val Mint = Color(0xFF8FD9C4)
    val Coral = Color(0xFFFF8E7E)
    val Viewport = Color(0xFF081215)

    val Small = RoundedCornerShape(12.dp)
    val Card = RoundedCornerShape(24.dp)
    val Pill = RoundedCornerShape(50)
}

object FsType {
    private val Family = FontFamily.SansSerif
    val Hero = TextStyle(fontFamily = Family, fontWeight = FontWeight.Light, fontSize = 38.sp,
        lineHeight = 42.sp, letterSpacing = (-1.2).sp, color = Fs.Ink)
    val Title = TextStyle(fontFamily = Family, fontWeight = FontWeight.Normal, fontSize = 26.sp,
        lineHeight = 31.sp, letterSpacing = (-0.6).sp, color = Fs.Ink)
    val Section = TextStyle(fontFamily = Family, fontWeight = FontWeight.Medium, fontSize = 18.sp,
        lineHeight = 24.sp, letterSpacing = (-0.2).sp, color = Fs.Ink)
    val Body = TextStyle(fontFamily = Family, fontWeight = FontWeight.Normal, fontSize = 15.sp,
        lineHeight = 22.sp, color = Fs.Muted)
    val Label = TextStyle(fontFamily = Family, fontWeight = FontWeight.Medium, fontSize = 15.sp,
        lineHeight = 20.sp, color = Fs.Ink)
    val Small = TextStyle(fontFamily = Family, fontWeight = FontWeight.Normal, fontSize = 13.sp,
        lineHeight = 18.sp, color = Fs.Muted)
    val Number = TextStyle(fontFamily = Family, fontWeight = FontWeight.Light, fontSize = 44.sp,
        lineHeight = 46.sp, letterSpacing = (-1.5).sp, color = Fs.Ink)
}

/** True when the phone's "Remove animations" setting is on. Loops stop and transitions cut. */
val LocalReduceMotion = staticCompositionLocalOf { false }

@Composable
fun FaceSweepTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val reduce = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Fs.Glow, onPrimary = Fs.OnGlow,
            secondary = Fs.Mint, onSecondary = Fs.Ground,
            background = Fs.Ground, onBackground = Fs.Ink,
            surface = Fs.Surface, onSurface = Fs.Ink,
            surfaceVariant = Fs.Raised, onSurfaceVariant = Fs.Muted,
            outline = Fs.Line, outlineVariant = Fs.Line,
            error = Fs.Coral, onError = Fs.Ground
        ),
        typography = Typography(bodyLarge = FsType.Label, bodyMedium = FsType.Body, labelLarge = FsType.Label)
    ) {
        CompositionLocalProvider(LocalReduceMotion provides reduce, content = content)
    }
}
