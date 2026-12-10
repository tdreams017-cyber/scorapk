package com.orbitcontrol.shared.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object OrbitColors {
  val ObsidianBlack = Color(0xFF07090F)
  val DeepSpace = Color(0xFF0B0F1A)
  val GlassSurface = Color(0xCC121828)
  val GlassSurfaceHigh = Color(0xE61A2236)
  val ElectricBlue = Color(0xFF2979FF)
  val ElectricBlueGlow = Color(0xFF5393FF)
  val RoyalViolet = Color(0xFF8B5CF6)
  val CyanPulse = Color(0xFF00E5FF)
  val EmeraldOnline = Color(0xFF10B981)
  val AmberWarning = Color(0xFFF59E0B)
  val CrimsonAlert = Color(0xFFEF4444)
  val TextPrimary = Color(0xFFF3F6FC)
  val TextSecondary = Color(0xFF9AA7C0)
  val GlassBorder = Color(0x3360A5FA)
  val VioletBorder = Color(0x448B5CF6)
}

val SpaceGroteskFamily = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal))
val PlusJakartaFamily = FontFamily(Font(R.font.plus_jakarta_sans, FontWeight.Normal))
val JetBrainsMonoFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))

private val OrbitDarkColorScheme = darkColorScheme(
  primary = OrbitColors.ElectricBlue,
  onPrimary = Color.White,
  primaryContainer = Color(0xFF14346B),
  onPrimaryContainer = Color(0xFFD6E4FF),
  secondary = OrbitColors.RoyalViolet,
  onSecondary = Color.White,
  secondaryContainer = Color(0xFF2E1E59),
  onSecondaryContainer = Color(0xFFE9DDFF),
  tertiary = OrbitColors.CyanPulse,
  onTertiary = OrbitColors.ObsidianBlack,
  background = OrbitColors.ObsidianBlack,
  onBackground = OrbitColors.TextPrimary,
  surface = OrbitColors.DeepSpace,
  onSurface = OrbitColors.TextPrimary,
  surfaceVariant = Color(0xFF151C2C),
  onSurfaceVariant = OrbitColors.TextSecondary,
  outline = OrbitColors.GlassBorder,
  error = OrbitColors.CrimsonAlert,
  onError = Color.White
)

val OrbitTypography = Typography(
  displaySmall = TextStyle(
    fontFamily = SpaceGroteskFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 32.sp,
    lineHeight = 38.sp,
    letterSpacing = (-0.5).sp
  ),
  headlineMedium = TextStyle(
    fontFamily = SpaceGroteskFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 24.sp,
    lineHeight = 30.sp
  ),
  headlineSmall = TextStyle(
    fontFamily = SpaceGroteskFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 20.sp,
    lineHeight = 26.sp
  ),
  titleLarge = TextStyle(
    fontFamily = SpaceGroteskFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 18.sp,
    lineHeight = 24.sp
  ),
  titleMedium = TextStyle(
    fontFamily = PlusJakartaFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 15.sp,
    lineHeight = 21.sp
  ),
  bodyLarge = TextStyle(
    fontFamily = PlusJakartaFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 15.sp,
    lineHeight = 22.sp
  ),
  bodyMedium = TextStyle(
    fontFamily = PlusJakartaFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 19.sp
  ),
  labelLarge = TextStyle(
    fontFamily = PlusJakartaFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 13.sp,
    lineHeight = 18.sp
  ),
  labelSmall = TextStyle(
    fontFamily = JetBrainsMonoFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 15.sp
  )
)

val OrbitShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(22.dp),
  extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun OrbitControlTheme(content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    MaterialTheme(
      colorScheme = OrbitDarkColorScheme,
      typography = OrbitTypography,
      shapes = OrbitShapes,
      content = content
    )
  }
}
