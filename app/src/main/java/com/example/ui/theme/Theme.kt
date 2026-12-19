package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.storage.AppThemeMode

@Immutable
data class VpnSemanticColors(
    val disconnected: Color = StateDisconnected,
    val connecting: Color = StateConnecting,
    val connected: Color = StateConnected,
    val degraded: Color = StateDegraded,
    val disconnecting: Color = StateDisconnecting,
    val error: Color = StateError,
    val downloadSeries: Color = DownloadSeriesColor,
    val uploadSeries: Color = UploadSeriesColor,
    val isDark: Boolean = true
)

val LocalVpnColors = staticCompositionLocalOf { VpnSemanticColors() }

private val DarkColors = darkColorScheme(
    primary = BluePrimaryDark,
    onPrimary = Color.White,
    primaryContainer = BluePrimaryContainerDark,
    onPrimaryContainer = Color(0xFFBFDBFE),
    secondary = BlueAccentCyan,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = DarkSurfaceVariant,
    onSecondaryContainer = DarkOnSurface,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutline,
    error = StateError,
    onError = Color.White
)

private val AmoledColors = darkColorScheme(
    primary = BluePrimaryDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0E1B3B),
    onPrimaryContainer = Color(0xFFBFDBFE),
    secondary = BlueAccentCyan,
    onSecondary = Color.Black,
    secondaryContainer = AmoledSurfaceVariant,
    onSecondaryContainer = DarkOnSurface,
    background = AmoledBackground,
    onBackground = Color(0xFFF1F5F9),
    surface = AmoledSurface,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = AmoledSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = AmoledOutline,
    outlineVariant = AmoledOutline,
    error = StateError,
    onError = Color.White
)

private val LightColors = lightColorScheme(
    primary = BluePrimaryLight,
    onPrimary = Color.White,
    primaryContainer = BluePrimaryContainerLight,
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceVariant,
    onSecondaryContainer = LightOnSurface,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline,
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color.White
)

val SshVpnShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp)
)

@Composable
fun SshVpnTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        AppThemeMode.DARK -> DarkColors
        AppThemeMode.AMOLED -> AmoledColors
        AppThemeMode.LIGHT -> LightColors
    }
    val semantics = VpnSemanticColors(
        downloadSeries = if (themeMode == AppThemeMode.LIGHT) Color(0xFF2563EB) else DownloadSeriesColor,
        uploadSeries = if (themeMode == AppThemeMode.LIGHT) Color(0xFF059669) else UploadSeriesColor,
        isDark = themeMode != AppThemeMode.LIGHT
    )

    CompositionLocalProvider(LocalVpnColors provides semantics) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SshVpnTypography,
            shapes = SshVpnShapes,
            content = content
        )
    }
}
