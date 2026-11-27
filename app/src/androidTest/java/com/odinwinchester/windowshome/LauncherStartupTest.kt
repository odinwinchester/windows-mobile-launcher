package com.odinwinchester.windowshome

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowInsetsController

/** Cold-start regression test driven by the platform, without AndroidX test dependencies. */
class LauncherStartupTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val test = Bundle().apply {
            putString("id", "LauncherStartupTest")
            putString("class", LauncherStartupTest::class.java.name)
            putString("test", "launchesWithAttachedInsetsController")
            putInt("numtests", 1)
            putInt("current", 1)
        }
        sendStatus(1, test)
        val status = try {
            val intent = Intent(Intent.ACTION_MAIN)
                .setClass(targetContext, LauncherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = startActivitySync(intent)
            try {
                waitForIdleSync()
                var assertion: Throwable? = null
                runOnMainSync {
                    assertion = runCatching { assertWindowReady(activity) }.exceptionOrNull()
                }
                assertion?.let { throw it }
            } finally {
                runOnMainSync { activity.finish() }
            }
            sendStatus(0, test)
            result.putString("stream", "\nLauncherActivity: startup and attached insets controller OK\n")
            Activity.RESULT_OK
        } catch (error: Exception) {
            test.putString("stack", error.stackTraceToString())
            sendStatus(-2, test)
            result.putString("stream", "\nLauncherActivity startup failed:\n${error.stackTraceToString()}")
            Activity.RESULT_CANCELED
        }
        finish(status, result)
    }

    private fun assertWindowReady(activity: Activity) {
        check(activity is LauncherActivity && !activity.isFinishing && !activity.isDestroyed)
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val root = checkNotNull(content.getChildAt(0)) { "Launcher content is missing" }
        check(root.isAttachedToWindow) { "Launcher content is not attached to the window" }
        check(!activity.window.isNavigationBarContrastEnforced)
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = checkNotNull(root.windowInsetsController)
            val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            check(controller.systemBarsAppearance and lightBars == 0)
        }
    }
}
