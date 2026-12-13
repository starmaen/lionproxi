package com.starsyria.lionproxi

import android.app.Application

class LionApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Notif.createChannels(this)
    }
}
