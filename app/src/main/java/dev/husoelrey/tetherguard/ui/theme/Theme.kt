package dev.husoelrey.tetherguard.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val DarkColors = darkColorScheme(
  primary = Color(0xFF38BDF8),
  onPrimary = Color(0xFF062030),
  primaryContainer = Color(0xFF0C3A52),
  onPrimaryContainer = Color(0xFFC9ECFF),
  secondary = Color(0xFF818CF8),
  onSecondary = Color(0xFF10153A),
  secondaryContainer = Color(0xFF232B54),
  onSecondaryContainer = Color(0xFFDEE1FF),
  tertiary = Color(0xFF34D399),
  onTertiary = Color(0xFF062A1E),
  background = Color(0xFF0B111B),
  onBackground = Color(0xFFE6EDF6),
  surface = Color(0xFF0B111B),
  onSurface = Color(0xFFE6EDF6),
  surfaceContainerLowest = Color(0xFF080D15),
  surfaceContainerLow = Color(0xFF111926),
  surfaceContainer = Color(0xFF151F2E),
  surfaceContainerHigh = Color(0xFF1B273A),
  surfaceContainerHighest = Color(0xFF223148),
  onSurfaceVariant = Color(0xFF9FB0C7),
  outline = Color(0xFF33445E),
  error = Color(0xFFF87171),
  errorContainer = Color(0xFF4A181B),
  onErrorContainer = Color(0xFFFFDAD9)
)

private val LightColors = lightColorScheme(
  primary = Color(0xFF0284C7),
  onPrimary = Color.White,
  primaryContainer = Color(0xFFD6F0FF),
  onPrimaryContainer = Color(0xFF00263B),
  secondary = Color(0xFF4F46E5),
  tertiary = Color(0xFF059669),
  background = Color(0xFFF5F8FC),
  surface = Color(0xFFF5F8FC),
  surfaceContainerLow = Color(0xFFEDF2F8),
  surfaceContainer = Color(0xFFE4ECF5),
  surfaceContainerHigh = Color(0xFFDCE6F2)
)

@Composable
fun TetherGuardTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit
) {
  val context = LocalContext.current
  val colors = when {
    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
      if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    darkTheme -> DarkColors
    else -> LightColors
  }
  MaterialTheme(
    colorScheme = colors,
    content = content
  )
}
