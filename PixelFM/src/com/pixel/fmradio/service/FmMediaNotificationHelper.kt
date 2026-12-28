package com.pixel.fmradio.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import com.pixel.fmradio.FMRadioService
import com.pixel.fmradio.PresetStation
import com.pixel.fmradio.R
import com.pixel.fmradio.data.RadioStation
import com.pixel.fmradio.data.StationLogoManager
import com.pixel.fmradio.data.StationRepository
import com.pixel.fmradio.ui.PixelFmActivity
import java.io.File

class FmMediaNotificationHelper(private val service: Context) {

    companion object {
        const val CHANNEL_ID = "pixel_fm_playback_channel"
        const val ACTION_PREV = "com.pixel.fmradio.action.NOTIF_PREV"
        const val ACTION_PLAY_PAUSE = "com.pixel.fmradio.action.NOTIF_PLAY_PAUSE"
        const val ACTION_NEXT = "com.pixel.fmradio.action.NOTIF_NEXT"
        const val ACTION_STOP = "com.pixel.fmradio.action.NOTIF_STOP"
        const val CUSTOM_ACTION_FAVORITE = "com.pixel.fmradio.custom.FAVORITE"
        const val CUSTOM_ACTION_SPEAKER = "com.pixel.fmradio.custom.SPEAKER"
    }

    private val notificationManager =
        service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private data class NotificationKey(
        val freqKhz: Int,
        val isFmOn: Boolean,
        val isPlaying: Boolean,
        val isSpeakerOn: Boolean,
        val isFavorite: Boolean,
        val title: String,
        val subtitle: String,
        val logoKey: String,
    )

    private var lastNotificationKey: NotificationKey? = null
    private var lastNotification: Notification? = null

    fun resetCache() {
        lastNotificationKey = null
        lastNotification = null
    }

    fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            service.getString(R.string.fm_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = service.getString(R.string.fm_notification_channel_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    fun buildMediaNotification(
        session: MediaSession,
        freqKhz: Int,
        isFmOn: Boolean,
        isPlaying: Boolean,
        isSpeakerOn: Boolean,
        rdsPs: String?,
        rdsRt: String?,
        pty: Int,
    ): Notification {
        ensureChannel()

        val repo = StationRepository.getInstance(service)
        val logoManager = StationLogoManager.getInstance(service)
        val station = repo.getStation(freqKhz)
        val isFavorite = station?.isFavorite == true

        val freqLabel = if (freqKhz > 0) {
            "${RadioStation.formatFrequency(freqKhz)} MHz"
        } else {
            service.getString(R.string.app_name)
        }

        val cleanPs = rdsPs?.trim()?.takeIf { it.isNotEmpty() }
        val cleanRt = rdsRt?.trim()?.takeIf { it.isNotEmpty() }
        val ptyLabel = if (pty > 0) PresetStation.parsePTY(pty).trim() else ""

        val title = when {
            station != null && station.customName.isNotBlank() -> station.customName
            !cleanPs.isNullOrEmpty() -> cleanPs
            station != null && station.rdsPs.isNotBlank() -> station.rdsPs
            freqKhz > 0 -> "${RadioStation.formatFrequency(freqKhz)} FM"
            else -> service.getString(R.string.app_name)
        }

        val subtitle = when {
            !cleanRt.isNullOrEmpty() -> cleanRt
            ptyLabel.isNotEmpty() && freqKhz > 0 -> "$ptyLabel • $freqLabel"
            freqKhz > 0 -> "$freqLabel • ${service.getString(R.string.app_name)}"
            else -> service.getString(R.string.fm_off)
        }

        // Station image (logo) stretched to fill notification background, or clean default background
        val logoPath = station?.logoPath.orEmpty()
        val fileStamp = if (logoPath.isNotEmpty()) {
            val logoFile = File(logoPath)
            if (logoFile.exists()) "${logoFile.lastModified()}_${logoFile.length()}" else "missing"
        } else {
            ""
        }
        val logoKey = "$freqKhz:$logoPath:${station?.isCustomLogo == true}:${station?.lastUpdatedMs ?: 0L}:$fileStamp"
        val key = NotificationKey(
            freqKhz = freqKhz,
            isFmOn = isFmOn,
            isPlaying = isPlaying,
            isSpeakerOn = isSpeakerOn,
            isFavorite = isFavorite,
            title = title,
            subtitle = subtitle,
            logoKey = logoKey,
        )
        lastNotification?.let { cached ->
            if (lastNotificationKey == key) {
                return cached
            }
        }

        val stationLogo: Bitmap? = logoManager.getNotificationLogoBitmap(freqKhz)
            ?.takeIf { !it.isRecycled }

        // Framed widescreen notification artwork (preserves logo aspect ratio & palette), or clean default when absent
        val metadataBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, freqLabel)
        if (stationLogo != null) {
            metadataBuilder
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, stationLogo)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, stationLogo)
        }
        session.setMetadata(metadataBuilder.build())

        // Update PlaybackState + CustomActions (Favorite & Speaker) for PixelOS SystemUI
        val stateCode = if (isFmOn && isPlaying) {
            PlaybackState.STATE_PLAYING
        } else {
            PlaybackState.STATE_PAUSED
        }
        val actions = PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_STOP

        val favIcon = if (isFavorite) {
            R.drawable.ic_notif_favorite_filled
        } else {
            R.drawable.ic_notif_favorite_border
        }
        val favLabel = styleGoogleSansFlex(
            service.getString(
                if (isFavorite) R.string.action_unfavorite else R.string.action_favorite
            )
        )
        val favCustomAction = PlaybackState.CustomAction.Builder(
            CUSTOM_ACTION_FAVORITE,
            favLabel,
            favIcon,
        ).build()

        val speakerIcon = if (isSpeakerOn) {
            R.drawable.ic_notif_speaker
        } else {
            R.drawable.ic_notif_headphones
        }
        val speakerLabel = styleGoogleSansFlex(
            service.getString(
                if (isSpeakerOn) R.string.action_speaker else R.string.action_headset
            )
        )
        val speakerCustomAction = PlaybackState.CustomAction.Builder(
            CUSTOM_ACTION_SPEAKER,
            speakerLabel,
            speakerIcon,
        ).build()

        val playbackState = PlaybackState.Builder()
            .setState(stateCode, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (isPlaying) 1.0f else 0.0f)
            .setActions(actions)
            .addCustomAction(favCustomAction)
            .addCustomAction(speakerCustomAction)
            .setExtras(Bundle().apply {
                putInt("com.pixel.fmradio.FREQUENCY_KHZ", freqKhz)
                putBoolean("com.pixel.fmradio.IS_FAVORITE", isFavorite)
            })
            .build()
        session.setPlaybackState(playbackState)

        val contentIntent = PendingIntent.getActivity(
            service,
            0,
            Intent(service, PixelFmActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session.setSessionActivity(contentIntent)

        val prevAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(service, R.drawable.ic_notif_prev),
            styleGoogleSansFlex(service.getString(R.string.action_prev_station)),
            servicePendingIntent(ACTION_PREV, 1),
        ).build()

        val playPauseAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(
                service,
                if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play,
            ),
            styleGoogleSansFlex(service.getString(if (isPlaying) R.string.action_pause else R.string.action_play)),
            servicePendingIntent(ACTION_PLAY_PAUSE, 2),
        ).build()

        val nextAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(service, R.drawable.ic_notif_next),
            styleGoogleSansFlex(service.getString(R.string.action_next_station)),
            servicePendingIntent(ACTION_NEXT, 3),
        ).build()

        val mediaStyle = Notification.MediaStyle()
            .setMediaSession(session.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        val builder = Notification.Builder(service, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pixel_fm)
            .setContentTitle(styleGoogleSansFlex(title))
            .setContentText(styleGoogleSansFlex(subtitle))
            .setContentIntent(contentIntent)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setLocalOnly(true)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .setStyle(mediaStyle)
        if (stationLogo != null) {
            builder.setLargeIcon(stationLogo)
        }
        return builder.build()
            .also { built ->
                lastNotificationKey = key
                lastNotification = built
            }
    }

    private fun styleGoogleSansFlex(text: String): CharSequence {
        if (text.isEmpty()) return text
        return SpannableString(text).apply {
            setSpan(TypefaceSpan("google-sans-flex"), 0, length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        }
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(service, FMRadioService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            service,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

