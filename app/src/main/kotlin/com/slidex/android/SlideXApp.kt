package com.slidex.android

import android.app.Application
import com.slidex.android.di.AppContainer

class SlideXApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
