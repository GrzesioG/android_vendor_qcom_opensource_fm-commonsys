package com.pixel.fmradio.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.core.graphics.ColorUtils
import androidx.graphics.shapes.RoundedPolygon
import com.pixel.fmradio.R

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
enum class ExpressiveTileShape(
    val id: String,
    val label: String,
    val useCenteredLayout: Boolean,
    val padLeftDp: Int,
    val padTopDp: Int,
    val padRightDp: Int,
    val padBottomDp: Int,
) {
    CARD("card", "Card", false, 14, 14, 14, 14),
    SQUARE("square", "Square", false, 14, 14, 14, 14),
    ARCH("arch", "Arch", false, 16, 22, 16, 14),
    CIRCLE("circle", "Circle", true, 24, 22, 24, 22),
    OVAL("oval", "Oval", true, 22, 22, 22, 22),
    CLOVER_4("clover_4", "Clover", true, 28, 26, 28, 26),
    COOKIE_7("cookie_7", "Cookie 7", true, 26, 24, 26, 24),
    COOKIE_9("cookie_9", "Cookie 9", true, 25, 23, 25, 23),
    SUNNY("sunny", "Sunny", true, 27, 25, 27, 25),
    FLOWER("flower", "Flower", true, 27, 25, 27, 25),
    PUFFY("puffy", "Cloud", true, 26, 24, 26, 24),
    GEM("gem", "Gem", true, 24, 24, 24, 24),
    ;

    fun polygon(): RoundedPolygon = when (this) {
        CARD -> MaterialShapes.Square
        SQUARE -> MaterialShapes.Square
        ARCH -> MaterialShapes.Arch
        CIRCLE -> MaterialShapes.Circle
        OVAL -> MaterialShapes.Oval
        CLOVER_4 -> MaterialShapes.Clover4Leaf
        COOKIE_7 -> MaterialShapes.Cookie7Sided
        COOKIE_9 -> MaterialShapes.Cookie9Sided
        SUNNY -> MaterialShapes.Sunny
        FLOWER -> MaterialShapes.Flower
        PUFFY -> MaterialShapes.Puffy
        GEM -> MaterialShapes.Gem
    }

    companion object {
        fun fromId(id: String?): ExpressiveTileShape =
            entries.firstOrNull { it.id == id } ?: CARD
    }
}

enum class TileColorPreset(
    val id: String,
    val label: String,
    val customArgb: Int?,
) {
    SYSTEM("system", "System", null),
    PRIMARY_CONTAINER("primary_container", "Accent", null),
    SECONDARY_CONTAINER("secondary_container", "Muted", null),
    TERTIARY_CONTAINER("tertiary_container", "Tone", null),
    CHARCOAL("charcoal", "Charcoal", Color.parseColor("#1E2028")),
    CRIMSON("crimson", "Crimson", Color.parseColor("#6E1D2F")),
    AMBER("amber", "Amber", Color.parseColor("#5C3C00")),
    SAGE("sage", "Sage", Color.parseColor("#1E4627")),
    COBALT("cobalt", "Cobalt", Color.parseColor("#1B3B72")),
    PLUM("plum", "Plum", Color.parseColor("#472C68")),
    CREAM("cream", "Cream", Color.parseColor("#F5EDE0")),
    MIST("mist", "Mist", Color.parseColor("#E6ECF8")),
    ;

    companion object {
        fun fromId(id: String?): TileColorPreset =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

data class TileWidgetConfig(
    val shape: ExpressiveTileShape = ExpressiveTileShape.CARD,
    val colorPreset: TileColorPreset = TileColorPreset.SYSTEM,
)

data class ResolvedTileColors(
    val bgColor: Int,
    val fgColor: Int,
    val mutedFgColor: Int,
    val accentBtnBg: Int,
    val accentBtnFg: Int,
    val secondaryBtnBg: Int,
    val secondaryBtnFg: Int,
    val activeChipBg: Int,
    val activeChipFg: Int,
)

object FmTileWidgetPrefs {
    private const val PREFS_NAME = "pixel_fm_tile_widget_prefs"
    private const val KEY_SHAPE_PREFIX = "shape_"
    private const val KEY_COLOR_PREFIX = "color_"

    fun getConfig(context: Context, appWidgetId: Int): TileWidgetConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val shapeId = prefs.getString(KEY_SHAPE_PREFIX + appWidgetId, null)
        val colorId = prefs.getString(KEY_COLOR_PREFIX + appWidgetId, null)
        return TileWidgetConfig(
            shape = ExpressiveTileShape.fromId(shapeId),
            colorPreset = TileColorPreset.fromId(colorId),
        )
    }

    fun saveConfig(context: Context, appWidgetId: Int, config: TileWidgetConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SHAPE_PREFIX + appWidgetId, config.shape.id)
            .putString(KEY_COLOR_PREFIX + appWidgetId, config.colorPreset.id)
            .apply()
    }

    fun deleteConfig(context: Context, appWidgetId: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SHAPE_PREFIX + appWidgetId)
            .remove(KEY_COLOR_PREFIX + appWidgetId)
            .apply()
    }
}

object FmTileShapeRenderer {
    private val bitmapCache = object : LruCache<String, Bitmap>(16) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun resolveColors(context: Context, preset: TileColorPreset): ResolvedTileColors {
        if (preset == TileColorPreset.SYSTEM) {
            return ResolvedTileColors(
                bgColor = context.getColor(R.color.widget_surface),
                fgColor = context.getColor(R.color.widget_on_surface),
                mutedFgColor = context.getColor(R.color.widget_on_surface_variant),
                accentBtnBg = context.getColor(R.color.widget_primary),
                accentBtnFg = context.getColor(R.color.widget_on_primary),
                secondaryBtnBg = context.getColor(R.color.widget_secondary_container),
                secondaryBtnFg = context.getColor(R.color.widget_primary),
                activeChipBg = context.getColor(R.color.widget_primary_container),
                activeChipFg = context.getColor(R.color.widget_on_primary_container),
            )
        }

        val isNight = (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

        val bg = when (preset) {
            TileColorPreset.PRIMARY_CONTAINER -> context.getColor(
                if (isNight) android.R.color.system_primary_container_dark
                else android.R.color.system_primary_container_light
            )
            TileColorPreset.SECONDARY_CONTAINER -> context.getColor(
                if (isNight) android.R.color.system_secondary_container_dark
                else android.R.color.system_secondary_container_light
            )
            TileColorPreset.TERTIARY_CONTAINER -> context.getColor(
                if (isNight) android.R.color.system_tertiary_container_dark
                else android.R.color.system_tertiary_container_light
            )
            else -> preset.customArgb ?: context.getColor(R.color.widget_surface)
        }

        val isLightBg = ColorUtils.calculateLuminance(bg) > 0.44
        return if (isLightBg) {
            val fg = ColorUtils.blendARGB(bg, Color.BLACK, 0.82f)
            val muted = ColorUtils.blendARGB(bg, Color.BLACK, 0.56f)
            val accentBg = ColorUtils.blendARGB(bg, Color.BLACK, 0.72f)
            val secBg = ColorUtils.blendARGB(bg, Color.BLACK, 0.12f)
            ResolvedTileColors(
                bgColor = bg,
                fgColor = fg,
                mutedFgColor = muted,
                accentBtnBg = accentBg,
                accentBtnFg = Color.WHITE,
                secondaryBtnBg = secBg,
                secondaryBtnFg = fg,
                activeChipBg = accentBg,
                activeChipFg = Color.WHITE,
            )
        } else {
            val fg = ColorUtils.blendARGB(bg, Color.WHITE, 0.90f)
            val muted = ColorUtils.blendARGB(bg, Color.WHITE, 0.68f)
            val accentBg = ColorUtils.blendARGB(bg, Color.WHITE, 0.84f)
            val accentFg = ColorUtils.blendARGB(bg, Color.BLACK, 0.78f)
            val secBg = ColorUtils.blendARGB(bg, Color.WHITE, 0.16f)
            ResolvedTileColors(
                bgColor = bg,
                fgColor = fg,
                mutedFgColor = muted,
                accentBtnBg = accentBg,
                accentBtnFg = accentFg,
                secondaryBtnBg = secBg,
                secondaryBtnFg = fg,
                activeChipBg = accentBg,
                activeChipFg = accentFg,
            )
        }
    }

    fun getOrRenderBackground(shape: ExpressiveTileShape, bgColor: Int): Bitmap {
        val key = "${shape.id}_$bgColor"
        bitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val size = 384
        val inset = 6f
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val path = buildAndroidPath(shape.polygon(), size.toFloat(), inset)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = bgColor
        }
        canvas.drawPath(path, fillPaint)

        val isLight = ColorUtils.calculateLuminance(bgColor) > 0.44
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = if (isLight) Color.argb(26, 0, 0, 0) else Color.argb(36, 255, 255, 255)
        }
        canvas.drawPath(path, borderPaint)

        bitmapCache.put(key, bmp)
        return bmp
    }

    fun buildAndroidPath(
        polygon: RoundedPolygon,
        sizePx: Float,
        insetPx: Float,
    ): Path {
        val path = Path()
        val cubics = polygon.cubics
        if (cubics.isEmpty()) return path

        var first = true
        for (c in cubics) {
            if (first) {
                path.moveTo(c.anchor0X, c.anchor0Y)
                first = false
            }
            path.cubicTo(
                c.control0X, c.control0Y,
                c.control1X, c.control1Y,
                c.anchor1X, c.anchor1Y,
            )
        }
        path.close()

        // MaterialShapes polygons are normalized in canonical upright orientation.
        // Scale uniformly and center inside the bitmap without rotating vertices.
        val bounds = android.graphics.RectF()
        path.computeBounds(bounds, true)
        val targetSpan = (sizePx - insetPx * 2f).coerceAtLeast(1f)
        val maxDim = maxOf(bounds.width(), bounds.height()).coerceAtLeast(0.001f)
        val uniformScale = targetSpan / maxDim
        val scaledWidth = bounds.width() * uniformScale
        val scaledHeight = bounds.height() * uniformScale
        val offsetX = (sizePx - scaledWidth) / 2f
        val offsetY = (sizePx - scaledHeight) / 2f
        val scaleMatrix = Matrix().apply {
            postTranslate(-bounds.left, -bounds.top)
            postScale(uniformScale, uniformScale)
            postTranslate(offsetX, offsetY)
        }
        path.transform(scaleMatrix)
        return path
    }
}
