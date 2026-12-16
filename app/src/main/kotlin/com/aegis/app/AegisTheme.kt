package com.aegis.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

@Immutable
data class AegisExtendedColors(
    val canvas: Color,
    val surfaceCard: Color,
    val subtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val borderSoft: Color,
    val accent: Color,
    val accentSoft: Color,
    val cyan: Color,
    val cyanSoft: Color,
    val okText: Color,
    val okSoft: Color,
    val warnText: Color,
    val warnSoft: Color,
    val dangerText: Color,
    val dangerSoft: Color,
    val heroGradient: Brush,
    val navBackground: Color,
)

val LightAegisColors = AegisExtendedColors(
    canvas = Color(0xFFF3F6FB),
    surfaceCard = Color(0xFFFFFFFF),
    subtle = Color(0xFFEDF2FA),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF64748B),
    borderSoft = Color(0x140F172A),
    accent = Color(0xFF2563EB),
    accentSoft = Color(0x1C2563EB),
    cyan = Color(0xFF0284C7),
    cyanSoft = Color(0x1F0284C7),
    okText = Color(0xFF15803D),
    okSoft = Color(0x2416A34A),
    warnText = Color(0xFFD97706),
    warnSoft = Color(0x21D97706),
    dangerText = Color(0xFFDC2626),
    dangerSoft = Color(0x1FDC2626),
    heroGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF2D5BE3), Color(0xFF172B63))
    ),
    navBackground = Color(0xEBFFFFFF),
)

val DarkAegisColors = AegisExtendedColors(
    canvas = Color(0xFF080C14),
    surfaceCard = Color(0xFF111827),
    subtle = Color(0xFF1B2436),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    borderSoft = Color(0x14FFFFFF),
    accent = Color(0xFF4F7CFF),
    accentSoft = Color(0x294F7CFF),
    cyan = Color(0xFF38BDF8),
    cyanSoft = Color(0x2638BDF8),
    okText = Color(0xFF4ADE80),
    okSoft = Color(0x2922C55E),
    warnText = Color(0xFFFBBF24),
    warnSoft = Color(0x26FBBF24),
    dangerText = Color(0xFFF87171),
    dangerSoft = Color(0x26F87171),
    heroGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF254BC2), Color(0xFF0E1838))
    ),
    navBackground = Color(0xEB111827),
)

val LocalAegisColors = staticCompositionLocalOf { LightAegisColors }

@Composable
fun AegisTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val extended = if (darkTheme) DarkAegisColors else LightAegisColors
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = extended.accent,
            secondary = extended.cyan,
            background = extended.canvas,
            surface = extended.surfaceCard,
            onPrimary = Color.White,
            onBackground = extended.textPrimary,
            onSurface = extended.textPrimary,
        )
    } else {
        lightColorScheme(
            primary = extended.accent,
            secondary = extended.cyan,
            background = extended.canvas,
            surface = extended.surfaceCard,
            onPrimary = Color.White,
            onBackground = extended.textPrimary,
            onSurface = extended.textPrimary,
        )
    }

    CompositionLocalProvider(LocalAegisColors provides extended) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}
