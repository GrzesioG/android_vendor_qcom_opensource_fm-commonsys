package com.pixel.fmradio;

import android.app.Application;
import android.util.Log;

import com.pixel.fmradio.data.StationLogoManager;
import com.pixel.fmradio.data.StationRepository;

public class FMAdapterApp extends Application {
    private static final String TAG = "PixelFMApp";
    public static FMAdapterApp context = null;

    static {
        Log.d(TAG, "Loading FM-JNI Library");
        System.loadLibrary("qcomfm_jni");
    }

    public FMAdapterApp() {
        super();
        context = this;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        StationRepository.Companion.init(this);
        StationLogoManager.Companion.init(this);
    }
}

