package com.billbuddy.app

import android.app.Application
import com.billbuddy.app.network.AutoSyncController

class BillBuddyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeHelper.applySavedTheme(this)
        AutoSyncController.init(this)
    }
}