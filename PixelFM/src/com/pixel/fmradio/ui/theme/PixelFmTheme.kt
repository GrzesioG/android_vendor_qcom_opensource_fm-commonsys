package com.pixel.fmradio.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowCompat
import com.pixel.fmradio.R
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
            headlineFamily = "google-sans-flex",
            headlineMediumFamily = "google-sans-flex",
            bodyFamily = "google-sans-flex",
            bodyMediumFamily = "google-sans-flex",
            headlineFeatureSettings = features,
            useGoogleSansFlex = true,
        )
    }

    fun createPlatformTypeface(context: Context, headline: Boolean, style: Int): Typeface {
        val base = runCatching {
            ResourcesCompat.getFont(context, R.font.google_sans_flex)
        }.getOrNull() ?: Typeface.create("google-sans-flex", Typeface.NORMAL)
        return if (style == Typeface.NORMAL) base else Typeface.create(base, style)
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
private fun googleSansFlexFont(
    weight: FontWeight,
    axisWeight: Int,
    opticalSize: Float? = null,
    axisWidth: Float? = null,
): Font =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val settings = buildList {
            add(FontVariation.weight(axisWeight))
            add(FontVariation.Setting("ROND", 100f))
            if (opticalSize != null) {
                add(FontVariation.Setting("opsz", opticalSize))
            }
            if (axisWidth != null) {
                add(FontVariation.Setting("wdth", axisWidth))
            }
        }.toTypedArray()
        Font(
            resId = R.font.google_sans_flex_var,
            weight = weight,
            variationSettings = FontVariation.Settings(*settings),
        )
    } else {
        Font(resId = R.font.google_sans_flex_var, weight = weight)
    }

private fun buildGoogleSansFlexFamily(
    opticalSize: Float? = null,
    axisWidth: Float? = null,
): FontFamily = FontFamily(
    googleSansFlexFont(FontWeight.Light, 450, opticalSize, axisWidth),
    googleSansFlexFont(FontWeight.Normal, 500, opticalSize, axisWidth),
    googleSansFlexFont(FontWeight.Medium, 580, opticalSize, axisWidth),
    googleSansFlexFont(FontWeight.SemiBold, 640, opticalSize, axisWidth),
    googleSansFlexFont(FontWeight.Bold, 700, opticalSize, axisWidth),
    googleSansFlexFont(FontWeight.ExtraBold, 760, opticalSize, axisWidth),
)

val GoogleSansFlexFontFamily = buildGoogleSansFlexFamily()
val GoogleSansFlexDisplayFontFamily = buildGoogleSansFlexFamily(opticalSize = 52f)
val GoogleSansFlexFrequencyFontFamily = FontFamily(
    googleSansFlexFont(FontWeight.SemiBold, axisWeight = 640, opticalSize = 52f, axisWidth = 76f),
)

val HeroFrequencyTextStyle = TextStyle(
    fontFamily = GoogleSansFlexFrequencyFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 54.sp,
    lineHeight = 60.sp,
    letterSpacing = (-0.5).sp,
    fontFeatureSettings = "tnum",
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun createPixelFmTypography(context: Context): Typography {
    val displayLargeStyle = TextStyle(
        fontFamily = GoogleSansFlexDisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 54.sp,
        lineHeight = 60.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum",
    )
    val displayMediumStyle = TextStyle(
        fontFamily = GoogleSansFlexDisplayFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 42.sp,
        lineHeight = 48.sp,
    )
    val displaySmallStyle = TextStyle(
        fontFamily = GoogleSansFlexDisplayFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 34.sp,
        lineHeight = 40.sp,
    )
    val headlineLargeStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
    )
    val headlineMediumStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
    )
    val headlineSmallStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
    )
    val titleLargeStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    )
    val titleMediumStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    )
    val titleSmallStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
    val bodyLargeStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    )
    val bodyMediumStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
    val bodySmallStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
    val labelLargeStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
    val labelMediumStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    )
    val labelSmallStyle = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    )

    return Typography(
        displayLarge = displayLargeStyle,
        displayMedium = displayMediumStyle,
        displaySmall = displaySmallStyle,
        headlineLarge = headlineLargeStyle,
        headlineMedium = headlineMediumStyle,
        headlineSmall = headlineSmallStyle,
        titleLarge = titleLargeStyle,
        titleMedium = titleMediumStyle,
        titleSmall = titleSmallStyle,
        bodyLarge = bodyLargeStyle,
        bodyMedium = bodyMediumStyle,
        bodySmall = bodySmallStyle,
        labelLarge = labelLargeStyle,
        labelMedium = labelMediumStyle,
        labelSmall = labelSmallStyle,
        displayLargeEmphasized = displayLargeStyle.copy(fontWeight = FontWeight.Bold),
        displayMediumEmphasized = displayMediumStyle.copy(fontWeight = FontWeight.SemiBold),
        displaySmallEmphasized = displaySmallStyle.copy(fontWeight = FontWeight.SemiBold),
        headlineLargeEmphasized = headlineLargeStyle.copy(fontWeight = FontWeight.Bold),
        headlineMediumEmphasized = headlineMediumStyle.copy(fontWeight = FontWeight.Bold),
        headlineSmallEmphasized = headlineSmallStyle.copy(fontWeight = FontWeight.Bold),
        titleLargeEmphasized = titleLargeStyle.copy(fontWeight = FontWeight.Bold),
        titleMediumEmphasized = titleMediumStyle.copy(fontWeight = FontWeight.SemiBold),
        titleSmallEmphasized = titleSmallStyle.copy(fontWeight = FontWeight.SemiBold),
        bodyLargeEmphasized = bodyLargeStyle.copy(fontWeight = FontWeight.Medium),
        bodyMediumEmphasized = bodyMediumStyle.copy(fontWeight = FontWeight.Medium),
        bodySmallEmphasized = bodySmallStyle.copy(fontWeight = FontWeight.Medium),
        labelLargeEmphasized = labelLargeStyle.copy(fontWeight = FontWeight.SemiBold),
        labelMediumEmphasized = labelMediumStyle.copy(fontWeight = FontWeight.SemiBold),
        labelSmallEmphasized = labelSmallStyle.copy(fontWeight = FontWeight.SemiBold),
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PixelFmTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    artworkPalette: StationPaletteColors? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val typography = remember(context, configuration) { createPixelFmTypography(context) }

    // Always preserve the system's Material Expressive 3 dynamic accent palette
    val colorScheme: ColorScheme = remember(context, configuration, darkTheme) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } catch (_: Exception) {
                if (darkTheme) FallbackDarkColorScheme else FallbackLightColorScheme
            }
        } else {
            if (darkTheme) FallbackDarkColorScheme else FallbackLightColorScheme
        }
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

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = typography,
        shapes = PixelFmShapes,
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides LocalTextStyle.current.copy(
                fontFamily = GoogleSansFlexFontFamily,
                fontWeight = FontWeight.Normal,
            ),
            content = content,
        )
    }
}
