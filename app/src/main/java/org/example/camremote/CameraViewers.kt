// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context

/**
 * The camera phone's one [ViewerStore], shared by the camera service and the screens, saved in the app's private
 * storage. The first time (camera updated from 0.9.x) today's shared key becomes "Phones from before 1.0" and the
 * camera's own viewer gets "This camera phone", so no phone has to scan again.
 */
object CameraViewers {
    @Volatile private var store: ViewerStore? = null

    fun get(c: Context): ViewerStore = store ?: synchronized(this) {
        store ?: run {
            val app = c.applicationContext
            ViewerStore({ Settings.viewerList(app) }, { Settings.setViewerList(app, it) }, System::currentTimeMillis).also {
                it.upgrade(Settings.oldSharedKey(app), Settings.cameraOwnKey(app))
                it.update { l -> withoutUnusedNewPhones(l, System.currentTimeMillis()) }   // codes left open when the app stopped
                it.tidy()   // guest invites nobody used in time
                store = it
            }
        }
    }
}
