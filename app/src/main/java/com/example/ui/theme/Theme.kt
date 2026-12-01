package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.model.BubbleStyle
import com.example.model.ThemeMode

private val LightOceanColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    outline = LightOutline,
    error = LightError,
    onError = LightOnError
)

private val DarkOceanColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    outline = DarkOutline,
    error = DarkError,
    onError = DarkOnError
)

@Immutable
data class CobaltExtendedColors(
    val outgoingBubble: Color,
    val onOutgoingBubble: Color,
    val incomingBubble: Color,
    val onIncomingBubble: Color,
    val verifiedBadge: Color,
    val verifiedContainer: Color,
    val awayIndicator: Color,
    val busyIndicator: Color,
    val readCheckBlue: Color,
    val callGradientStart: Color,
    val callGradientEnd: Color,
    val isDark: Boolean
)

val LocalCobaltColors = staticCompositionLocalOf {
    CobaltExtendedColors(
        outgoingBubble = BubbleCobaltLight,
        onOutgoingBubble = Color.White,
        incomingBubble = LightSurfaceVariant,
        onIncomingBubble = LightTextPrimary,
        verifiedBadge = EmeraldVerified,
        verifiedContainer = EmeraldVerifiedContainerLight,
        awayIndicator = AmberAway,
        busyIndicator = RoseBusy,
        readCheckBlue = ReadReceiptBlue,
        callGradientStart = LightPrimary,
        callGradientEnd = LightSecondary,
        isDark = false
    )
}

@Composable
fun CobaltChatTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    bubbleStyle: BubbleStyle = BubbleStyle.COBALT,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = if (isDark) DarkOceanColorScheme else LightOceanColorScheme

    val outgoingBubbleColor = when (bubbleStyle) {
        BubbleStyle.COBALT -> if (isDark) BubbleCobaltDark else BubbleCobaltLight
        BubbleStyle.CYAN -> if (isDark) BubbleCyanDark else BubbleCyanLight
        BubbleStyle.OCEANIC -> if (isDark) BubbleOceanicDark else BubbleOceanicLight
    }

    val extendedColors = CobaltExtendedColors(
        outgoingBubble = outgoingBubbleColor,
        onOutgoingBubble = if (isDark) DarkTextPrimary else Color.White,
        incomingBubble = if (isDark) DarkSurfaceVariant else LightSurfaceVariant,
        onIncomingBubble = if (isDark) DarkTextPrimary else LightTextPrimary,
        verifiedBadge = EmeraldVerified,
        verifiedContainer = if (isDark) EmeraldVerifiedContainerDark else EmeraldVerifiedContainerLight,
        awayIndicator = AmberAway,
        busyIndicator = RoseBusy,
        readCheckBlue = ReadReceiptBlue,
        callGradientStart = if (isDark) DarkBackground else LightPrimary,
        callGradientEnd = if (isDark) DarkPrimaryContainer else LightTertiary,
        isDark = isDark
    )

    CompositionLocalProvider(LocalCobaltColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CobaltTypography,
            content = content
        )
    }
}
