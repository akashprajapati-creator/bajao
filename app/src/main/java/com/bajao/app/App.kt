package com.bajao.app

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Yt.init()
    }
}
