package com.pixel.fmradio.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.pixel.fmradio.FMRadioService
import com.pixel.fmradio.FmSharedPreferences
import com.pixel.fmradio.data.StationRepository
import com.pixel.fmradio.service.FmMediaNotificationHelper

open class FmWidgetProviderBase : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        FmWidgetManager.updateProviderIds(context, appWidgetManager, this::class.java, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        FmWidgetManager.updateProviderIds(
            context,
            appWidgetManager,
            this::class.java,
            intArrayOf(appWidgetId),
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            FmTileWidgetPrefs.deleteConfig(context, id)
        }
        super.onDeleted(context, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            FmWidgetManager.ACTION_PLAY_PAUSE -> {
                dispatchServiceAction(context, FmMediaNotificationHelper.ACTION_PLAY_PAUSE)
            }
            FmWidgetManager.ACTION_PREV -> {
                if (FMRadioService.isInstanceRunning()) {
                    dispatchServiceAction(context, FmMediaNotificationHelper.ACTION_PREV)
                }
            }
            FmWidgetManager.ACTION_NEXT -> {
                if (FMRadioService.isInstanceRunning()) {
                    dispatchServiceAction(context, FmMediaNotificationHelper.ACTION_NEXT)
                }
            }
            FmWidgetManager.ACTION_TOGGLE_FAVORITE -> {
                val snapshot = FMRadioService.getWidgetSnapshot()
                val freq = snapshot?.freqKhz
                    ?: FmSharedPreferences.getTunedFrequency().takeIf { it > 0 }
                    ?: return
                StationRepository.getInstance(context).toggleFavorite(freq)
                FmWidgetManager.updateAllWidgets(context)
            }
            FmWidgetManager.ACTION_TUNE_FREQ -> {
                val freqKhz = intent.getIntExtra(FmWidgetManager.EXTRA_FREQ_KHZ, -1)
                if (freqKhz > 0) {
                    val svcIntent = Intent(context, FMRadioService::class.java).apply {
                        action = FMRadioService.ACTION_WIDGET_TUNE
                        putExtra(FmWidgetManager.EXTRA_FREQ_KHZ, freqKhz)
                    }
                    startRadioService(context, svcIntent)
                }
            }
        }
    }

    private fun dispatchServiceAction(context: Context, serviceAction: String) {
        val svcIntent = Intent(context, FMRadioService::class.java).apply {
            action = serviceAction
        }
        startRadioService(context, svcIntent)
    }

    private fun startRadioService(context: Context, svcIntent: Intent) {
        if (FMRadioService.isInstanceRunning()) {
            context.startService(svcIntent)
        } else {
            svcIntent.putExtra(FMRadioService.EXTRA_STARTED_IN_FOREGROUND, true)
            context.startForegroundService(svcIntent)
        }
    }
}

class FmHeroWidgetProvider : FmWidgetProviderBase()
class FmCompactWidgetProvider : FmWidgetProviderBase()
class FmTileWidgetProvider : FmWidgetProviderBase()
