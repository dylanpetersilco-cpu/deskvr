package com.deskvr

import android.app.Application
import com.deskvr.diag.CrashHandler

/** Installs the local crash handler before anything else runs. */
class DeskVrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
    }
}
