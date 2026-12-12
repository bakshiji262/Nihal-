package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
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
import com.example.model.AppThemeMode

@Immutable
data class SplitSemanticColors(
    val verified: Color,
    val verifiedContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val cardBorder: Color
)

val LocalSplitSemanticColors = staticCompositionLocalOf {
    SplitSemanticColors(
        verified = StatusVerifiedGreen,
        verifiedContainer = StatusVerifiedContainerDark,
        warning = StatusWarningAmber,
        warningContainer = StatusWarningContainerDark,
        danger = StatusDangerCoral,
        dangerContainer = StatusDangerContainerDark,
        cardBorder = ObsidianOutline
    )
}

private val OledDarkColorScheme = darkColorScheme(
    primary = ElectricBlueDark,
    onPrimary = PureWhite,
    primaryContainer = ElectricBlueContainerDark,
    onPrimaryContainer = Color(0xFFB3D2FF),
    secondary = Color(0xFF7CAEFF),
    onSecondary = OledBlack,
    secondaryContainer = ObsidianSurfaceHigh,
    onSecondaryContainer = OnDarkPrimary,
    background = OledBlack,
    onBackground = OnDarkPrimary,
    surface = ObsidianSurface,
    onSurface = OnDarkPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = OnDarkSecondary,
    surfaceContainerLowest = OledBlack,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurface,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = Color(0xFF1F2631),
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineSubtle,
    error = StatusDangerCoral,
    onError = PureWhite,
    errorContainer = StatusDangerContainerDark,
    onErrorContainer = Color(0xFFFFB4AE)
)

private val CleanLightColorScheme = lightColorScheme(
    primary = ElectricBlueLight,
    onPrimary = PureWhite,
    primaryContainer = ElectricBlueContainerLight,
    onPrimaryContainer = Color(0xFF002D75),
    secondary = Color(0xFF3366CC),
    onSecondary = PureWhite,
    secondaryContainer = CoolMistSurfaceHigh,
    onSecondaryContainer = OnLightPrimary,
    background = PureWhite,
    onBackground = OnLightPrimary,
    surface = CoolMistSurface,
    onSurface = OnLightPrimary,
    surfaceVariant = CoolMistSurfaceHigh,
    onSurfaceVariant = OnLightSecondary,
    surfaceContainerLowest = PureWhite,
    surfaceContainerLow = CoolMistSurface,
    surfaceContainer = CoolMistSurface,
    surfaceContainerHigh = CoolMistSurfaceHigh,
    surfaceContainerHighest = Color(0xFFDFE6F0),
    outline = CoolLightOutline,
    outlineVariant = Color(0xFFE7ECF3),
    error = StatusDangerCoral,
    onError = PureWhite,
    errorContainer = StatusDangerContainerLight,
    onErrorContainer = Color(0xFF7A0D07)
)

private val SplitAudioShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SplitAudioTheme(
    themeMode: AppThemeMode = AppThemeMode.OLED_DARK,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.OLED_DARK -> true
        AppThemeMode.CLEAN_LIGHT -> false
    }

    val colorScheme = if (isDark) OledDarkColorScheme else CleanLightColorScheme
    val semanticColors = if (isDark) {
        SplitSemanticColors(
            verified = StatusVerifiedGreen,
            verifiedContainer = StatusVerifiedContainerDark,
            warning = StatusWarningAmber,
            warningContainer = StatusWarningContainerDark,
            danger = StatusDangerCoral,
            dangerContainer = StatusDangerContainerDark,
            cardBorder = ObsidianOutline
        )
    } else {
        SplitSemanticColors(
            verified = Color(0xFF009944),
            verifiedContainer = StatusVerifiedContainerLight,
            warning = Color(0xFFD98A00),
            warningContainer = StatusWarningContainerLight,
            danger = StatusDangerCoral,
            dangerContainer = StatusDangerContainerLight,
            cardBorder = CoolLightOutline
        )
    }

    CompositionLocalProvider(LocalSplitSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SplitAudioTypography,
            shapes = SplitAudioShapes,
            content = content
        )
    }
}
