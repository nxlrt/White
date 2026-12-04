package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val PureWhiteColorScheme = lightColorScheme(
    primary = InkCharcoal,
    onPrimary = VoidWhite,
    primaryContainer = SurfaceMuted,
    onPrimaryContainer = InkCharcoal,
    secondary = SubtleInk,
    onSecondary = VoidWhite,
    secondaryContainer = SoftWhite,
    onSecondaryContainer = InkCharcoal,
    background = VoidWhite,
    onBackground = InkCharcoal,
    surface = VoidWhite,
    onSurface = InkCharcoal,
    surfaceVariant = SurfaceMuted,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLowest = VoidWhite,
    surfaceContainerLow = SoftWhite,
    surfaceContainer = SurfaceMuted,
    outline = HairlineGray,
    outlineVariant = HairlineGray,
    error = ErrorInk,
    onError = VoidWhite,
    errorContainer = ErrorSurface,
    onErrorContainer = ErrorInk
)

@Composable
fun WhiteVoidTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PureWhiteColorScheme,
        typography = WhiteVoidTypography,
        content = content
    )
}
