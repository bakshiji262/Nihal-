package com.example

import android.app.Application
import com.example.audio.AudioRoutingEngine
import com.example.audio.BluetoothProfileMonitor
import com.example.data.SettingsRepository
import com.example.telecom.CallSessionCoordinator

class SplitAudioApplication : Application() {

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var bluetoothMonitor: BluetoothProfileMonitor
        private set

    lateinit var audioRoutingEngine: AudioRoutingEngine
        private set

    lateinit var callCoordinator: CallSessionCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
        bluetoothMonitor = BluetoothProfileMonitor(applicationContext)
        audioRoutingEngine = AudioRoutingEngine(applicationContext, bluetoothMonitor)
        callCoordinator = CallSessionCoordinator(
            context = applicationContext,
            audioEngine = audioRoutingEngine,
            settingsRepository = settingsRepository
        )
        audioRoutingEngine.start()
        callCoordinator.start()
    }
}
