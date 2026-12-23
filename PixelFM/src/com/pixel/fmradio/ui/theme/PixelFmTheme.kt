package com.pixel.fmradio.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.pixel.fmradio.data.StationPaletteColors

private val FallbackDarkColorScheme = darkColorScheme(
    primary = Color(0xFFA6D38E),
    onPrimary = Color(0xFF143805),
    primaryContainer = Color(0xFF285018),
    onPrimaryContainer = Color(0xFFC1F0A8),
    secondary = Color(0xFFBCCBB0),
    onSecondary = Color(0xFF273421),
    secondaryContainer = Color(0xFF3E4B36),
    onSecondaryContainer = Color(0xFFD8E7CB),
    tertiary = Color(0xFFA0CFD0),
    onTertiary = Color(0xFF003738),
    background = Color(0xFF11140F),
    onBackground = Color(0xFFE1E4DA),
    surface = Color(0xFF11140F),
    onSurface = Color(0xFFE1E4DA),
    surfaceVariant = Color(0xFF43483E),
    onSurfaceVariant = Color(0xFFC3C8BC),
)

private val FallbackLightColorScheme = lightColorScheme(
    primary = Color(0xFF3F682C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC1F0A8),
    onPrimaryContainer = Color(0xFF0A2000),
    secondary = Color(0xFF55624C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8E7CB),
    onSecondaryContainer = Color(0xFF131F0D),
    tertiary = Color(0xFF386667),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF8FAF0),
    onBackground = Color(0xFF191D17),
    surface = Color(0xFFF8FAF0),
    onSurface = Color(0xFF191D17),
    surfaceVariant = Color(0xFFDFE4D7),
    onSurfaceVariant = Color(0xFF43483E),
)

val PixelFmShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

data class SystemFontConfig(
    val headlineFamily: String,
    val headlineMediumFamily: String,
    val bodyFamily: String,
    val bodyMediumFamily: String,
    val headlineFeatureSettings: String,
    val useGoogleSansFlex: Boolean,
)

object SystemFontResolver {
    fun resolve(context: Context): SystemFontConfig {
        val headline = getSystemString(context, "config_headlineFontFamily", "sans-serif")
        val headlineMedium = getSystemString(context, "config_headlineFontFamilyMedium", headline)
        val body = getSystemString(context, "config_bodyFontFamily", "sans-serif")
        val bodyMedium = getSystemString(context, "config_bodyFontFamilyMedium", body)
        val features = getSystemString(context, "config_headlineFontFeatureSettings", "")

        // Use Google Sans Flex variable families when PixelOS Google Sans is active
        val useGoogleSansFlex =
            body == "google-sans-text" ||
                body == "google-sans-flex" ||
                headline == "google-sans" ||
                headline == "google-sans-flex"

        return SystemFontConfig(
            headlineFamily = headline,
            headlineMediumFamily = headlineMedium,
            bodyFamily = body,
            bodyMediumFamily = bodyMedium,
            headlineFeatureSettings = features,
            useGoogleSansFlex = useGoogleSansFlex,
        )
    }

    fun createPlatformTypeface(context: Context, headline: Boolean, style: Int): Typeface {
        val config = resolve(context)
        val familyName = when {
            config.useGoogleSansFlex -> "google-sans-flex"
            headline -> config.headlineFamily
            else -> config.bodyFamily
        }
        return Typeface.create(familyName, style)
    }

    private fun getSystemString(context: Context, name: String, fallback: String): String {
        val resId = context.resources.getIdentifier(name, "string", "android")
        if (resId == 0) return fallback
        return runCatching { context.getString(resId) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: fallback
    }
}

@OptIn(ExperimentalTextApi::class)
private fun buildDeviceFontFamily(
    regularName: String,
    mediumName: String,
    variableEmphasizedName: String? = null,
    variableBaselineName: String? = null,
    useGoogleSansFlex: Boolean = false,
): FontFamily {
    if (useGoogleSansFlex) {
        val primaryVar = variableEmphasizedName ?: variableBaselineName ?: "google-sans-flex"
        val gsfFlex = DeviceFontFamilyName("google-sans-flex")
        val sysRegular = DeviceFontFamilyName(regularName)
        return FontFamily(
            Font(DeviceFontFamilyName(primaryVar), weight = FontWeight.Medium),
            Font(DeviceFontFamilyName(variableBaselineName ?: "google-sans-flex"), weight = FontWeight.Normal),
            Font(gsfFlex, weight = FontWeight.SemiBold),
            Font(gsfFlex, weight = FontWeight.Bold),
            Font(sysRegular, weight = FontWeight.Normal),
        )
    }

    val reg = DeviceFontFamilyName(regularName)
    val med = DeviceFontFamilyName(mediumName)
    return FontFamily(
        Font(reg, weight = FontWeight.Normal),
        Font(med, weight = FontWeight.Medium),
        Font(med, weight = FontWeight.SemiBold),
        Font(med, weight = FontWeight.Bold),
    )
}

fun createPixelFmTypography(context: Context): Typography {
    val cfg = SystemFontResolver.resolve(context)

    val displayLargeFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableEmphasizedName = "variable-display-large-emphasized",
        variableBaselineName = "variable-display-large",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val displayMediumFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableEmphasizedName = "variable-display-medium-emphasized",
        variableBaselineName = "variable-display-medium",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val displaySmallFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableEmphasizedName = "variable-display-small-emphasized",
        variableBaselineName = "variable-display-small",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val headlineLargeFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableEmphasizedName = "variable-headline-large-emphasized",
        variableBaselineName = "variable-headline-large",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val headlineMediumFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableEmphasizedName = "variable-headline-medium-emphasized",
        variableBaselineName = "variable-headline-medium",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val headlineSmallFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableEmphasizedName = "variable-headline-small-emphasized",
        variableBaselineName = "variable-headline-small",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val titleLargeFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableEmphasizedName = "variable-title-large-emphasized",
        variableBaselineName = "variable-title-large",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val titleMediumFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableBaselineName = "variable-title-medium",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val titleSmallFont = buildDeviceFontFamily(
        regularName = cfg.headlineFamily,
        mediumName = cfg.headlineMediumFamily,
        variableBaselineName = "variable-title-small",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val bodyLargeFont = buildDeviceFontFamily(
        regularName = cfg.bodyFamily,
        mediumName = cfg.bodyMediumFamily,
        variableBaselineName = "variable-body-large",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val bodyMediumFont = buildDeviceFontFamily(
        regularName = cfg.bodyFamily,
        mediumName = cfg.bodyMediumFamily,
        variableBaselineName = "variable-body-medium",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val bodySmallFont = buildDeviceFontFamily(
        regularName = cfg.bodyFamily,
        mediumName = cfg.bodyMediumFamily,
        variableBaselineName = "variable-body-small",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val labelLargeFont = buildDeviceFontFamily(
        regularName = cfg.bodyFamily,
        mediumName = cfg.bodyMediumFamily,
        variableBaselineName = "variable-label-large",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val labelMediumFont = buildDeviceFontFamily(
        regularName = cfg.bodyFamily,
        mediumName = cfg.bodyMediumFamily,
        variableBaselineName = "variable-label-medium",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )
    val labelSmallFont = buildDeviceFontFamily(
        regularName = cfg.bodyFamily,
        mediumName = cfg.bodyMediumFamily,
        variableBaselineName = "variable-label-small",
        useGoogleSansFlex = cfg.useGoogleSansFlex,
    )

    val headlineFeatures = cfg.headlineFeatureSettings.takeIf { it.isNotBlank() }
    val tabularHeadlineFeatures = if (headlineFeatures != null) "$headlineFeatures, tnum" else "tnum"

    return Typography(
        displayLarge = TextStyle(
            fontFamily = displayLargeFont,
            fontWeight = FontWeight.Bold,
            fontSize = 54.sp,
            lineHeight = 60.sp,
            letterSpacing = (-1.5).sp,
            fontFeatureSettings = tabularHeadlineFeatures,
        ),
        displayMedium = TextStyle(
            fontFamily = displayMediumFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = 42.sp,
            lineHeight = 48.sp,
            fontFeatureSettings = headlineFeatures,
        ),
        displaySmall = TextStyle(
            fontFamily = displaySmallFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            fontFeatureSettings = headlineFeatures,
        ),
        headlineLarge = TextStyle(
            fontFamily = headlineLargeFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 40.sp,
            fontFeatureSettings = headlineFeatures,
        ),
        headlineMedium = TextStyle(
            fontFamily = headlineMediumFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = 26.sp,
            lineHeight = 32.sp,
            fontFeatureSettings = headlineFeatures,
        ),
        headlineSmall = TextStyle(
            fontFamily = headlineSmallFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontFeatureSettings = headlineFeatures,
        ),
        titleLarge = TextStyle(
            fontFamily = titleLargeFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontFeatureSettings = headlineFeatures,
        ),
        titleMedium = TextStyle(
            fontFamily = titleMediumFont,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 22.sp,
        ),
        titleSmall = TextStyle(
            fontFamily = titleSmallFont,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        bodyLarge = TextStyle(
            fontFamily = bodyLargeFont,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 24.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = bodyMediumFont,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        bodySmall = TextStyle(
            fontFamily = bodySmallFont,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
        labelLarge = TextStyle(
            fontFamily = labelLargeFont,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = labelMediumFont,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.4.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = labelSmallFont,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.4.sp,
        ),
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun PixelFmTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    artworkPalette: StationPaletteColors? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val typography = remember(context, configuration) { createPixelFmTypography(context) }

    val baseScheme: ColorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        try {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } catch (_: Exception) {
            if (darkTheme) FallbackDarkColorScheme else FallbackLightColorScheme
        }
    } else {
        if (darkTheme) FallbackDarkColorScheme else FallbackLightColorScheme
    }

    val colorScheme = if (artworkPalette != null) {
        val artPrimary = Color(artworkPalette.primaryColor)
        val artSecondary = Color(artworkPalette.secondaryColor)
        if (darkTheme) {
            baseScheme.copy(
                primaryContainer = lerp(baseScheme.primaryContainer, artPrimary, 0.35f),
                secondaryContainer = lerp(baseScheme.secondaryContainer, artSecondary, 0.28f),
            )
        } else {
            baseScheme.copy(
                primaryContainer = lerp(baseScheme.primaryContainer, artPrimary, 0.22f),
                secondaryContainer = lerp(baseScheme.secondaryContainer, artSecondary, 0.18f),
            )
        }
    } else {
        baseScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        shapes = PixelFmShapes,
        content = content,
    )
}
