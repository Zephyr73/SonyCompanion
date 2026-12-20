package com.sonycompanion.app

import android.app.Application
import android.os.StrictMode
import com.sonycompanion.app.di.AppContainer
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.database.SonyCompanionDatabase

class SonyCompanionApp : Application() {
    lateinit var container: AppContainer
        private set

    val database: SonyCompanionDatabase
        get() = container.database

    val bleConnector: SonyBleConnector
        get() = container.bleConnector

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .detectActivityLeaks()
                    .detectLeakedRegistrationObjects()
                    .detectFileUriExposure()
                    .penaltyLog()
                    .build(),
            )
        }
        container = AppContainer(this)
    }

    override fun onTerminate() {
        super.onTerminate()
        if (::container.isInitialized) {
            container.bleConnector.release()
        }
    }
}
