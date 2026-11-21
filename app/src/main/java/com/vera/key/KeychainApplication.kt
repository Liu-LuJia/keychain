package com.vera.key

import android.app.Activity
import android.app.Application
import android.os.Bundle

class KeychainApplication : Application(), Application.ActivityLifecycleCallbacks {
    private val foreground = ForegroundState()
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }
    override fun onActivityStarted(activity: Activity) { foreground.started() }
    override fun onActivityStopped(activity: Activity) {
        if (foreground.stopped(activity.isChangingConfigurations)) VaultRepository.clear()
    }
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
