package com.example.secretgarden.platform

import android.app.Application
import com.example.secretgarden.mainApp
import com.pico.spatial.ui.foundation.dsl.launch

class SpatialApplication : Application() {
    companion object {
        /** 给没有 Context 的地方读 assets 用（例如章节提示牌） */
        var instance: Application? = null; private set
    }
    override fun onCreate() {
        super.onCreate()
        instance = this
        launch(::mainApp)
    }
}
