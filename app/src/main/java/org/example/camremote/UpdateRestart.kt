// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Should the camera come back by itself after CamRemote is updated? Only on the camera phone
 * (CamRemote is its home screen) and only if a person left it on — the same rule as after a restart.
 */
fun restartAfterUpdate(isCameraPhone: Boolean, state: ResumeState): Boolean =
    isCameraPhone && state != ResumeState.OFF

/**
 * An update stops the app, camera included. Android then sends MY_PACKAGE_REPLACED; this opens
 * CamRemote as the home screen, which brings the camera (or recording) back exactly like after a
 * restart ([MainActivity] onHomeLaunch: starts it while visible, skips if a permission is missing).
 */
class UpdateRestart : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        try {
            val alias = ComponentName(c, "org.example.camremote.HomeAlias")
            val cameraPhone = c.packageManager.getComponentEnabledSetting(alias) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            if (!restartAfterUpdate(cameraPhone, Settings.resumeState(c))) return
            c.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(alias)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            // Newer Android may refuse to open a screen from here; then pressing Home starts it, as before.
        }
    }
}
