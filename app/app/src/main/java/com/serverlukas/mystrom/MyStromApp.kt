package com.serverlukas.mystrom

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.di.AppScope
import com.serverlukas.mystrom.widget.WidgetUpdater
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class MyStromApp : Application(), Configuration.Provider {
    @Inject lateinit var liveUpdates: LiveUpdates
    @Inject lateinit var widgetUpdater: WidgetUpdater
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject @AppScope lateinit var appScope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        widgetUpdater.startLiveSync()
        // The live stream only runs while some activity is visible: a phone in
        // a pocket should not keep a connection to the server open.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    liveUpdates.start()
                    appScope.launch { widgetUpdater.refreshAll() }
                }

                override fun onStop(owner: LifecycleOwner) = liveUpdates.stop()
            },
        )
    }
}
