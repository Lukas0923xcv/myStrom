package com.serverlukas.mystrom

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.serverlukas.mystrom.data.LiveUpdates
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class MyStromApp : Application() {
    @Inject lateinit var liveUpdates: LiveUpdates

    override fun onCreate() {
        super.onCreate()
        // The live stream only runs while some activity is visible: a phone in
        // a pocket should not keep a connection to the server open.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = liveUpdates.start()
                override fun onStop(owner: LifecycleOwner) = liveUpdates.stop()
            },
        )
    }
}
