package com.pixel.fmradio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.pixel.fmradio.FMRadioService
import com.pixel.fmradio.FmSharedPreferences
import com.pixel.fmradio.R
import com.pixel.fmradio.data.RadioStation
import com.pixel.fmradio.data.StationLogoManager
import com.pixel.fmradio.data.StationRepository
import com.pixel.fmradio.ui.PixelFmActivity

object FmWidgetManager {

    const val ACTION_PLAY_PAUSE = "com.pixel.fmradio.widget.ACTION_PLAY_PAUSE"
    const val ACTION_PREV = "com.pixel.fmradio.widget.ACTION_PREV"
    const val ACTION_NEXT = "com.pixel.fmradio.widget.ACTION_NEXT"
    const val ACTION_TOGGLE_FAVORITE = "com.pixel.fmradio.widget.ACTION_TOGGLE_FAVORITE"
    const val ACTION_TUNE_FREQ = "com.pixel.fmradio.widget.ACTION_TUNE_FREQ"
    const val EXTRA_FREQ_KHZ = "extra_freq_khz"

    private const val RDS_WIDGET_DEBOUNCE_MS = 1000L

    private enum class WidgetType { HERO, COMPACT, TILE }

    data class WidgetStateSnapshot(
        val isFmOn: Boolean,
        val isPlaying: Boolean,
        val freqKhz: Int,
        val rdsPs: String,
        val rdsRt: String,
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var pendingAppContext: Context? = null

    private val rdsRefreshRunnable = Runnable {
        pendingAppContext?.let { ctx ->
            updateAllWidgets(ctx)
        }
    }

    @JvmStatic
    fun requestRdsWidgetRefresh(context: Context) {
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) {
            return
        }
        val appCtx = context.applicationContext
        pendingAppContext = appCtx
        mainHandler.removeCallbacks(rdsRefreshRunnable)
        mainHandler.postDelayed(rdsRefreshRunnable, RDS_WIDGET_DEBOUNCE_MS)
    }

    @JvmStatic
    fun cancelPendingRdsRefresh() {
        mainHandler.removeCallbacks(rdsRefreshRunnable)
    }

    @JvmStatic
    fun updateAllWidgets(context: Context) {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx) ?: return
        val snapshot = readSnapshot(appCtx)

        updateProvider(appCtx, mgr, FmHeroWidgetProvider::class.java, WidgetType.HERO, snapshot)
        updateProvider(appCtx, mgr, FmCompactWidgetProvider::class.java, WidgetType.COMPACT, snapshot)
        updateProvider(appCtx, mgr, FmTileWidgetProvider::class.java, WidgetType.TILE, snapshot)
    }

    fun updateProviderIds(
        context: Context,
        mgr: AppWidgetManager,
        providerClass: Class<*>,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val type = when (providerClass) {
            FmHeroWidgetProvider::class.java -> WidgetType.HERO
            FmCompactWidgetProvider::class.java -> WidgetType.COMPACT
            FmTileWidgetProvider::class.java -> WidgetType.TILE
            else -> return
        }
        val snapshot = readSnapshot(appCtx)
        if (type == WidgetType.TILE) {
            for (id in appWidgetIds) {
                val views = buildTileRemoteViews(appCtx, id, snapshot)
                mgr.updateAppWidget(id, views)
            }
        } else {
            val views = buildSharedRemoteViews(appCtx, providerClass, type, snapshot)
            for (id in appWidgetIds) {
                mgr.updateAppWidget(id, views)
            }
        }
    }

    private fun updateProvider(
        context: Context,
        mgr: AppWidgetManager,
        providerClass: Class<*>,
        type: WidgetType,
        snapshot: WidgetStateSnapshot,
    ) {
        val ids = mgr.getAppWidgetIds(ComponentName(context, providerClass))
        if (ids == null || ids.isEmpty()) return
        if (type == WidgetType.TILE) {
            for (id in ids) {
                mgr.updateAppWidget(id, buildTileRemoteViews(context, id, snapshot))
            }
        } else {
            val views = buildSharedRemoteViews(context, providerClass, type, snapshot)
            mgr.updateAppWidget(ids, views)
        }
    }

    private fun readSnapshot(context: Context): WidgetStateSnapshot {
        val live = FMRadioService.getWidgetSnapshot()
        if (live != null) {
            return live
        }
        val savedFreq = FmSharedPreferences.getTunedFrequency().takeIf { it > 0 } ?: 98100
        return WidgetStateSnapshot(
            isFmOn = false,
            isPlaying = false,
            freqKhz = savedFreq,
            rdsPs = "",
            rdsRt = "",
        )
    }

    private fun resolveStationTitle(
        repo: StationRepository,
        station: RadioStation?,
        snapshot: WidgetStateSnapshot,
    ): String = when {
        station != null && station.customName.isNotBlank() -> station.customName.trim()
        snapshot.isFmOn && repo.isRdsEnabled() -> snapshot.rdsPs.trim()
        else -> ""
    }

    private fun buildSharedRemoteViews(
        context: Context,
        providerClass: Class<*>,
        type: WidgetType,
        snapshot: WidgetStateSnapshot,
    ): RemoteViews {
        val layoutRes = when (type) {
            WidgetType.HERO -> R.layout.widget_fm_hero
            WidgetType.COMPACT -> R.layout.widget_fm_compact
            WidgetType.TILE -> R.layout.widget_fm_tile
        }
        val views = RemoteViews(context.packageName, layoutRes)

        val repo = StationRepository.getInstance(context)
        val logoManager = StationLogoManager.getInstance(context)
        val station = repo.getStation(snapshot.freqKhz)
        val isFavorite = station?.isFavorite == true
        val freqText = RadioStation.formatFrequency(snapshot.freqKhz)
        val stationTitle = resolveStationTitle(repo, station, snapshot)

        val cleanRt = snapshot.rdsRt.trim()
        val rdsLine = when {
            snapshot.isPlaying && cleanRt.isNotEmpty() -> cleanRt
            snapshot.isPlaying -> "$freqText MHz \u2022 ${context.getString(R.string.app_name)}"
            snapshot.isFmOn -> context.getString(R.string.widget_paused)
            else -> context.getString(R.string.fm_off)
        }

        views.setTextViewText(R.id.widget_freq, freqText)
        if (stationTitle.isNotEmpty()) {
            views.setViewVisibility(R.id.widget_station_name, View.VISIBLE)
            views.setTextViewText(R.id.widget_station_name, stationTitle)
        } else {
            views.setTextViewText(R.id.widget_station_name, "")
            views.setViewVisibility(
                R.id.widget_station_name,
                if (type == WidgetType.COMPACT) View.GONE else View.INVISIBLE,
            )
        }

        bindLogo(
            views = views,
            logo = logoManager.getWidgetLogoBitmap(snapshot.freqKhz)?.takeIf { !it.isRecycled },
            imgViewId = R.id.widget_logo_img,
            fallbackViewId = R.id.widget_logo_fallback,
        )

        views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent(context, type.ordinal))

        views.setInt(
            R.id.widget_play_btn,
            "setBackgroundResource",
            if (snapshot.isPlaying) R.drawable.widget_play_btn_playing else R.drawable.widget_play_btn_paused,
        )
        views.setOnClickPendingIntent(
            R.id.widget_play_btn,
            actionPendingIntent(context, providerClass, ACTION_PLAY_PAUSE, 10 + type.ordinal),
        )

        when (type) {
            WidgetType.HERO -> {
                views.setTextViewText(R.id.widget_rds_text, rdsLine)
                views.setImageViewResource(
                    R.id.widget_play_icon,
                    if (snapshot.isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play,
                )
                val playLabelRes = when {
                    snapshot.isPlaying -> R.string.widget_playing
                    snapshot.isFmOn -> R.string.widget_paused
                    else -> R.string.widget_play_label
                }
                views.setTextViewText(R.id.widget_play_label, context.getString(playLabelRes))

                val pillTextRes = when {
                    snapshot.isPlaying -> R.string.widget_status_live
                    snapshot.isFmOn -> R.string.widget_status_paused
                    else -> R.string.widget_status_off
                }
                views.setTextViewText(R.id.widget_live_pill, context.getString(pillTextRes))
                views.setInt(
                    R.id.widget_live_pill,
                    "setBackgroundResource",
                    if (snapshot.isPlaying) R.drawable.widget_chip_active_bg else R.drawable.widget_chip_inactive_bg,
                )
                views.setTextColor(
                    R.id.widget_live_pill,
                    context.getColor(
                        if (snapshot.isPlaying) R.color.widget_on_primary_container
                        else R.color.widget_on_secondary_container
                    ),
                )

                views.setOnClickPendingIntent(
                    R.id.widget_prev_btn,
                    actionPendingIntent(context, providerClass, ACTION_PREV, 20 + type.ordinal),
                )
                views.setOnClickPendingIntent(
                    R.id.widget_next_btn,
                    actionPendingIntent(context, providerClass, ACTION_NEXT, 30 + type.ordinal),
                )
                views.setImageViewResource(
                    R.id.widget_fav_btn,
                    if (isFavorite) R.drawable.ic_notif_favorite_filled else R.drawable.ic_notif_favorite_border,
                )
                views.setOnClickPendingIntent(
                    R.id.widget_fav_btn,
                    actionPendingIntent(context, providerClass, ACTION_TOGGLE_FAVORITE, 40 + type.ordinal),
                )
            }

            WidgetType.COMPACT -> {
                views.setTextViewText(R.id.widget_rds_text, rdsLine)
                views.setImageViewResource(
                    R.id.widget_play_btn,
                    if (snapshot.isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play,
                )
                views.setOnClickPendingIntent(
                    R.id.widget_prev_btn,
                    actionPendingIntent(context, providerClass, ACTION_PREV, 20 + type.ordinal),
                )
                views.setOnClickPendingIntent(
                    R.id.widget_next_btn,
                    actionPendingIntent(context, providerClass, ACTION_NEXT, 30 + type.ordinal),
                )
            }

            WidgetType.TILE -> Unit
        }

        return views
    }

    private fun buildTileRemoteViews(
        context: Context,
        appWidgetId: Int,
        snapshot: WidgetStateSnapshot,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_fm_tile)
        val providerClass = FmTileWidgetProvider::class.java

        val config = FmTileWidgetPrefs.getConfig(context, appWidgetId)
        val shape = config.shape
        val colors = FmTileShapeRenderer.resolveColors(context, config.colorPreset)

        // Render Card background drawable or Material Expressive 3 shape bitmap
        if (shape == ExpressiveTileShape.CARD) {
            views.setViewVisibility(R.id.widget_shape_bg, View.GONE)
            views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_tile_bg)
            views.setColorStateList(
                R.id.widget_root,
                "setBackgroundTintList",
                ColorStateList.valueOf(colors.bgColor),
            )
        } else {
            views.setInt(R.id.widget_root, "setBackgroundResource", 0)
            views.setColorStateList(R.id.widget_root, "setBackgroundTintList", null)
            val bgBitmap = FmTileShapeRenderer.getOrRenderBackground(shape, colors.bgColor)
            views.setViewVisibility(R.id.widget_shape_bg, View.VISIBLE)
            views.setImageViewBitmap(R.id.widget_shape_bg, bgBitmap)
        }
        views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent(context, 100 + appWidgetId))

        val repo = StationRepository.getInstance(context)
        val logoManager = StationLogoManager.getInstance(context)
        val station = repo.getStation(snapshot.freqKhz)
        val isFavorite = station?.isFavorite == true
        val freqText = RadioStation.formatFrequency(snapshot.freqKhz)
        val stationTitle = resolveStationTitle(repo, station, snapshot)
        val widgetLogo = logoManager.getWidgetLogoBitmap(snapshot.freqKhz)?.takeIf { !it.isRecycled }

        val padL = dpToPx(context, shape.padLeftDp)
        val padT = dpToPx(context, shape.padTopDp)
        val padR = dpToPx(context, shape.padRightDp)
        val padB = dpToPx(context, shape.padBottomDp)

        val playIconRes = if (snapshot.isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
        val playBgRes = if (snapshot.isPlaying) R.drawable.widget_play_btn_playing else R.drawable.widget_play_btn_paused
        val favIconRes = if (isFavorite) R.drawable.ic_notif_favorite_filled else R.drawable.ic_notif_favorite_border

        if (shape.useCenteredLayout) {
            views.setViewVisibility(R.id.widget_tile_standard_container, View.GONE)
            views.setViewVisibility(R.id.widget_tile_shaped_container, View.VISIBLE)
            views.setViewPadding(R.id.widget_tile_shaped_container, padL, padT, padR, padB)

            views.setTextViewText(R.id.widget_shaped_freq, freqText)
            views.setTextColor(R.id.widget_shaped_freq, colors.fgColor)
            views.setTextColor(R.id.widget_shaped_mhz, colors.mutedFgColor)

            if (stationTitle.isNotEmpty()) {
                views.setViewVisibility(R.id.widget_shaped_station_name, View.VISIBLE)
                views.setTextViewText(R.id.widget_shaped_station_name, stationTitle)
                views.setTextColor(R.id.widget_shaped_station_name, colors.mutedFgColor)
            } else {
                views.setTextViewText(R.id.widget_shaped_station_name, "")
                views.setViewVisibility(R.id.widget_shaped_station_name, View.GONE)
            }

            bindLogo(
                views = views,
                logo = widgetLogo,
                imgViewId = R.id.widget_shaped_logo_img,
                fallbackViewId = R.id.widget_shaped_logo_fallback,
            )
            views.setColorStateList(
                R.id.widget_shaped_logo_container,
                "setBackgroundTintList",
                ColorStateList.valueOf(colors.secondaryBtnBg),
            )
            views.setInt(R.id.widget_shaped_logo_fallback, "setColorFilter", colors.accentBtnBg)

            views.setInt(R.id.widget_shaped_play_btn, "setBackgroundResource", playBgRes)
            views.setColorStateList(
                R.id.widget_shaped_play_btn,
                "setBackgroundTintList",
                ColorStateList.valueOf(colors.accentBtnBg),
            )
            views.setImageViewResource(R.id.widget_shaped_play_btn, playIconRes)
            views.setInt(R.id.widget_shaped_play_btn, "setColorFilter", colors.accentBtnFg)
            views.setOnClickPendingIntent(
                R.id.widget_shaped_play_btn,
                actionPendingIntent(context, providerClass, ACTION_PLAY_PAUSE, 200 + appWidgetId),
            )

            views.setImageViewResource(R.id.widget_shaped_fav_btn, favIconRes)
            views.setColorStateList(
                R.id.widget_shaped_fav_btn,
                "setBackgroundTintList",
                ColorStateList.valueOf(colors.secondaryBtnBg),
            )
            views.setInt(R.id.widget_shaped_fav_btn, "setColorFilter", colors.accentBtnBg)
            views.setOnClickPendingIntent(
                R.id.widget_shaped_fav_btn,
                actionPendingIntent(context, providerClass, ACTION_TOGGLE_FAVORITE, 300 + appWidgetId),
            )
        } else {
            views.setViewVisibility(R.id.widget_tile_shaped_container, View.GONE)
            views.setViewVisibility(R.id.widget_tile_standard_container, View.VISIBLE)
            views.setViewPadding(R.id.widget_tile_standard_container, padL, padT, padR, padB)

            views.setTextViewText(R.id.widget_freq, freqText)
            views.setTextColor(R.id.widget_freq, colors.fgColor)
            views.setTextColor(R.id.widget_mhz, colors.mutedFgColor)

            if (stationTitle.isNotEmpty()) {
                views.setViewVisibility(R.id.widget_station_name, View.VISIBLE)
                views.setTextViewText(R.id.widget_station_name, stationTitle)
                views.setTextColor(R.id.widget_station_name, colors.mutedFgColor)
            } else {
                views.setTextViewText(R.id.widget_station_name, "")
                views.setViewVisibility(R.id.widget_station_name, View.INVISIBLE)
            }

            bindLogo(
                views = views,
                logo = widgetLogo,
                imgViewId = R.id.widget_logo_img,
                fallbackViewId = R.id.widget_logo_fallback,
            )
            views.setColorStateList(
                R.id.widget_logo_container,
                "setBackgroundTintList",
                ColorStateList.valueOf(colors.secondaryBtnBg),
            )
            views.setInt(R.id.widget_logo_fallback, "setColorFilter", colors.accentBtnBg)

            views.setInt(R.id.widget_play_btn, "setBackgroundResource", playBgRes)
            views.setColorStateList(
                R.id.widget_play_btn,
                "setBackgroundTintList",
                ColorStateList.valueOf(colors.accentBtnBg),
            )
            views.setImageViewResource(R.id.widget_play_btn, playIconRes)
            views.setInt(R.id.widget_play_btn, "setColorFilter", colors.accentBtnFg)
            views.setOnClickPendingIntent(
                R.id.widget_play_btn,
                actionPendingIntent(context, providerClass, ACTION_PLAY_PAUSE, 200 + appWidgetId),
            )

            views.setImageViewResource(R.id.widget_fav_btn, favIconRes)
            views.setColorStateList(
                R.id.widget_fav_btn,
                "setBackgroundTintList",
                ColorStateList.valueOf(colors.secondaryBtnBg),
            )
            views.setInt(R.id.widget_fav_btn, "setColorFilter", colors.accentBtnBg)
            views.setOnClickPendingIntent(
                R.id.widget_fav_btn,
                actionPendingIntent(context, providerClass, ACTION_TOGGLE_FAVORITE, 300 + appWidgetId),
            )

            bindPresetChips(context, providerClass, views, repo, snapshot.freqKhz, colors)
        }

        return views
    }

    private fun bindLogo(
        views: RemoteViews,
        logo: Bitmap?,
        imgViewId: Int,
        fallbackViewId: Int,
    ) {
        if (logo != null) {
            views.setViewVisibility(fallbackViewId, View.GONE)
            views.setViewVisibility(imgViewId, View.VISIBLE)
            views.setImageViewBitmap(imgViewId, logo)
        } else {
            views.setViewVisibility(imgViewId, View.GONE)
            views.setViewVisibility(fallbackViewId, View.VISIBLE)
        }
    }

    private fun bindPresetChips(
        context: Context,
        providerClass: Class<*>,
        views: RemoteViews,
        repo: StationRepository,
        tunedFreqKhz: Int,
        colors: ResolvedTileColors,
    ) {
        val presets = repo.getFavorites()
            .ifEmpty { repo.getAllStations() }
            .take(2)
        val chipIds = intArrayOf(R.id.widget_preset_1, R.id.widget_preset_2)
        for (i in chipIds.indices) {
            val viewId = chipIds[i]
            val preset = presets.getOrNull(i)
            if (preset == null) {
                views.setViewVisibility(viewId, View.GONE)
                continue
            }
            views.setViewVisibility(viewId, View.VISIBLE)
            views.setTextViewText(viewId, RadioStation.formatFrequency(preset.frequencyKhz))
            val isCurrent = preset.frequencyKhz == tunedFreqKhz
            views.setColorStateList(
                viewId,
                "setBackgroundTintList",
                ColorStateList.valueOf(if (isCurrent) colors.activeChipBg else colors.secondaryBtnBg),
            )
            views.setTextColor(viewId, if (isCurrent) colors.activeChipFg else colors.secondaryBtnFg)
            val tuneIntent = Intent(context, providerClass).apply {
                action = ACTION_TUNE_FREQ
                putExtra(EXTRA_FREQ_KHZ, preset.frequencyKhz)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                60 + i,
                tuneIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(viewId, pi)
        }
    }

    private fun openAppPendingIntent(context: Context, requestCode: Int): PendingIntent {
        return PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, PixelFmActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionPendingIntent(
        context: Context,
        providerClass: Class<*>,
        actionName: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, providerClass).apply {
            action = actionName
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun dpToPx(context: Context, dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            context.resources.displayMetrics,
        ).toInt()
    }
}
