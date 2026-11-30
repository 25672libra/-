package app.yuliang.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import app.yuliang.android.data.prefs.ThemeMode
import app.yuliang.android.data.prefs.ThemeSkin

val LocalYuliangThemeSkin = staticCompositionLocalOf { ThemeSkin.DEFAULT }
val LocalYuliangAnimationsEnabled = staticCompositionLocalOf { true }

object YuliangTheme {
    val colors: YuliangColors
        @Composable
        @ReadOnlyComposable
        get() = LocalYuliangColors.current

    val skin: ThemeSkin
        @Composable
        @ReadOnlyComposable
        get() = LocalYuliangThemeSkin.current

    val animationsEnabled: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalYuliangAnimationsEnabled.current

    val typography: YuliangTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalYuliangTypography.current

    val spacing: YuliangSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalYuliangSpacing.current

    val radius: YuliangRadius
        @Composable
        @ReadOnlyComposable
        get() = LocalYuliangRadius.current
}

@Composable
fun YuliangTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    themeSkin: ThemeSkin = ThemeSkin.DEFAULT,
    animationsEnabled: Boolean = true,
    typography: YuliangTypography = DefaultYuliangTypography,
    spacing: YuliangSpacing = YuliangSpacing(),
    radius: YuliangRadius = YuliangRadius(),
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = when (themeSkin) {
        ThemeSkin.DEFAULT -> if (darkTheme) DarkYuliangColors else LightYuliangColors
        ThemeSkin.CIRNO -> if (darkTheme) DarkCirnoYuliangColors else LightCirnoYuliangColors
    }

    val m3Colors = if (colors.isDark) {
        darkColorScheme(
            primary = colors.primaryAction,
            onPrimary = colors.onPrimaryAction,
            primaryContainer = colors.statusSafeSoft,
            onPrimaryContainer = colors.statusSafe,
            secondary = colors.statusInfo,
            onSecondary = colors.onPrimaryAction,
            background = colors.background,
            onBackground = colors.textPrimary,
            surface = colors.surface,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceVariant,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.outlineSubtle,
            error = colors.statusDanger,
            errorContainer = colors.statusDangerSoft,
            onErrorContainer = colors.statusDanger,
        )
    } else {
        lightColorScheme(
            primary = colors.primaryAction,
            onPrimary = colors.onPrimaryAction,
            primaryContainer = colors.statusSafeSoft,
            onPrimaryContainer = colors.statusSafe,
            secondary = colors.statusInfo,
            onSecondary = colors.onPrimaryAction,
            background = colors.background,
            onBackground = colors.textPrimary,
            surface = colors.surface,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceVariant,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.outlineSubtle,
            error = colors.statusDanger,
            errorContainer = colors.statusDangerSoft,
            onErrorContainer = colors.statusDanger,
        )
    }

    val m3Typography = Typography(
        headlineMedium = typography.pageTitle,
        titleMedium = typography.sectionTitle,
        titleSmall = typography.cardTitle,
        bodyLarge = typography.body,
        bodyMedium = typography.bodySecondary,
        labelMedium = typography.label,
        labelSmall = typography.caption,
    )

    CompositionLocalProvider(
        LocalYuliangColors provides colors,
        LocalYuliangThemeSkin provides themeSkin,
        LocalYuliangAnimationsEnabled provides animationsEnabled,
        LocalYuliangTypography provides typography,
        LocalYuliangSpacing provides spacing,
        LocalYuliangRadius provides radius,
    ) {
        MaterialTheme(
            colorScheme = m3Colors,
            typography = m3Typography,
            content = content,
        )
    }
}
