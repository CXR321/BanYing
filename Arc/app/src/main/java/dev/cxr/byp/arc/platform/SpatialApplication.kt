package dev.cxr.byp.arc.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import dev.cxr.byp.arc.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}

