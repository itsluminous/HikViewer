package com.itsluminous.hikviewer.ui.common

import android.app.Activity
import android.content.Intent
import com.itsluminous.hikviewer.di.AppGraph
import com.itsluminous.hikviewer.ui.login.LoginActivity

/**
 * The single-camera screens (fullscreen, playback, the phone's camera screen) read the camera list
 * that the grid loaded. Android can kill the process in the background and later recreate one of
 * these screens on its own. The list is empty then, and only the grid knows how to load it and
 * how to show that the cloud cannot be reached.
 */
object RestoredScreen {
    /**
     * Returns true and sends the user back through [LoginActivity] (the grid when a session is
     * stored, where the cameras load and the offline state works) when the camera list is not
     * loaded. Call it first thing in `onCreate`, before the view model, and return when it is true.
     */
    fun leaveWithoutCameras(activity: Activity): Boolean {
        val account = AppGraph.of(activity).account
        if (account.inventory.value != null) return false
        activity.startActivity(
            Intent(activity, LoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        activity.finish()
        return true
    }
}
