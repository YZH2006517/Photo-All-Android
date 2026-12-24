package org.photoall.tether

import android.content.Context
import org.photoall.tether.camera.CameraHub
import org.photoall.tether.develop.Library
import org.photoall.tether.engine.LutCatalog

/**
 * Lazy one-time runtime initializer for Photo All Tether (联机模式).
 * Invoked only when the user opens Tether or plugs in a USB camera, so normal Photo All
 * launch incurs zero startup cost.
 */
object TetherRuntime {
    @Volatile private var initialized = false

    fun ensureInit(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            ErrorLog.init(app)
            ErrorLog.context = { CameraHub.logTail(25) }
            CameraHub.init(app)
            Library.load(app)
            Thread { LutCatalog.load(app) }.start()
            initialized = true
        }
    }
}
