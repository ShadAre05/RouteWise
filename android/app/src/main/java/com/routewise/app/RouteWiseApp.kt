package com.routewise.app

import android.app.Application
import android.os.StrictMode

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
        container = AppContainer.create(this)
    }
}
