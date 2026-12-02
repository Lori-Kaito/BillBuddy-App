package com.billbuddy.app

import android.app.Application

class BillBuddyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeHelper.applySavedTheme(this)
    }
}