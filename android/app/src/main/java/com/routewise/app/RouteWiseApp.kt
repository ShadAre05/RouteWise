package com.routewise.app

import android.app.Application
import android.os.StrictMode
import java.io.File
import org.osmdroid.config.Configuration

class RouteWiseApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            // Debug builds only: report disk and network access on the main thread to Logcat (tag StrictMode).
            // It only logs; it never stops the app. Filter Logcat by "StrictMode" to see what blocks a frame.
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
            )
        }
        // The map (osmdroid): the tile servers of OpenStreetMap ask for an identifying User-Agent; the tile cache is in
        // the cache folder of the app, so no storage permission is needed.
        Configuration.getInstance().apply {
            userAgentValue = "RouteWise-diploma/1.0 ($packageName)"
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }
        container = AppContainer.create(this)
    }
}
