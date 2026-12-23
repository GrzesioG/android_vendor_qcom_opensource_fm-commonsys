package com.pixel.fmradio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.util.Log;

public class FMMediaButtonIntentReceiver extends BroadcastReceiver {
    private static final String TAG = "FMMediaButtonIntentReceiver";
    public static final String FM_MEDIA_BUTTON = "com.pixel.fmradio.action.MEDIA_BUTTON";
    public static final String AUDIO_BECOMING_NOISY = "com.pixel.fmradio.action.AUDIO_BECOMING_NOISY";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(action)) {
            Log.d(TAG, "ACTION_AUDIO_BECOMING_NOISY intent received");
            Intent i = new Intent(AUDIO_BECOMING_NOISY);
            i.setPackage(context.getPackageName());
            context.sendBroadcast(i);
        }
    }
}

