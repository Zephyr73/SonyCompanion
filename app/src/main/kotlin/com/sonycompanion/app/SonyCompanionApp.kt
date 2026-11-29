package com.sonycompanion.app

import android.app.Application
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.database.SonyCompanionDatabase

class SonyCompanionApp : Application() {
    lateinit var database: SonyCompanionDatabase
        private set
    lateinit var bleConnector: SonyBleConnector
        private set

    override fun onCreate() {
        super.onCreate()
        database = SonyCompanionDatabase.build(this)
        bleConnector = SonyBleConnector(this)
    }

    override fun onTerminate() {
        super.onTerminate()
        bleConnector.release()
    }
}
