package com.example.floodwatch.core

import com.example.floodwatch.data.SupabaseClient
import com.example.floodwatch.notification.PushNotificationManager

import android.app.Application

class FloodWatchApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        AppAppearance.restore(this)
        SupabaseClient.init(this)
        PushNotificationManager.createNotificationChannels(this)
    }
}
