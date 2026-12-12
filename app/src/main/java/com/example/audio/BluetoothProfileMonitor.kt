package com.example.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.model.BluetoothDeviceSummary
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class BluetoothProfileState(
    val isAdapterEnabled: Boolean = false,
    val hasConnectPermission: Boolean = false,
    val hfpConnected: Boolean = false,
    val a2dpConnected: Boolean = false,
    val leAudioConnected: Boolean = false,
    val activeDevice: BluetoothDeviceSummary? = null
)

class BluetoothProfileMonitor(private val context: Context) {

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private var headsetProxy: BluetoothProfile? = null
    private var a2dpProxy: BluetoothProfile? = null
    private var leAudioProxy: BluetoothProfile? = null
    private var receiverRegistered = false
    private var lastConnectedName: String? = null

    private val _profileState = MutableStateFlow(BluetoothProfileState())
    val profileState: StateFlow<BluetoothProfileState> = _profileState.asStateFlow()

    private val _unexpectedDisconnectEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val unexpectedDisconnectEvents: SharedFlow<String> = _unexpectedDisconnectEvents.asSharedFlow()

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            when (profile) {
                BluetoothProfile.HEADSET -> headsetProxy = proxy
                BluetoothProfile.A2DP -> a2dpProxy = proxy
                BluetoothProfile.LE_AUDIO -> leAudioProxy = proxy
            }
            refresh()
        }

        override fun onServiceDisconnected(profile: Int) {
            when (profile) {
                BluetoothProfile.HEADSET -> headsetProxy = null
                BluetoothProfile.A2DP -> a2dpProxy = null
                BluetoothProfile.LE_AUDIO -> leAudioProxy = null
            }
            refresh()
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val wasConnected = _profileState.value.hfpConnected || _profileState.value.leAudioConnected
            val previousName = lastConnectedName ?: _profileState.value.activeDevice?.name

            refresh()

            when (action) {
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val nowConnected = _profileState.value.hfpConnected || _profileState.value.leAudioConnected
                    if (wasConnected && !nowConnected) {
                        _unexpectedDisconnectEvents.tryEmit(previousName ?: "Bluetooth headset")
                    }
                }
            }
        }
    }

    fun start() {
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            ContextCompat.registerReceiver(
                context,
                bluetoothReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        }
        bindProxiesIfPermitted()
        refresh()
    }

    fun stop() {
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(bluetoothReceiver) }
            receiverRegistered = false
        }
        headsetProxy?.let {
            runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HEADSET, it) }
            headsetProxy = null
        }
        a2dpProxy?.let {
            runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.A2DP, it) }
            a2dpProxy = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            leAudioProxy?.let {
                runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.LE_AUDIO, it) }
                leAudioProxy = null
            }
        }
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun bindProxiesIfPermitted() {
        val adapter = bluetoothAdapter ?: return
        if (!hasBluetoothConnectPermission()) return
        if (headsetProxy == null) {
            runCatching { adapter.getProfileProxy(context, serviceListener, BluetoothProfile.HEADSET) }
        }
        if (a2dpProxy == null) {
            runCatching { adapter.getProfileProxy(context, serviceListener, BluetoothProfile.A2DP) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && leAudioProxy == null) {
            runCatching { adapter.getProfileProxy(context, serviceListener, BluetoothProfile.LE_AUDIO) }
        }
    }

    @SuppressLint("MissingPermission")
    fun refresh() {
        val adapter = bluetoothAdapter
        val permitted = hasBluetoothConnectPermission()
        if (adapter == null) {
            _profileState.value = BluetoothProfileState(
                isAdapterEnabled = false,
                hasConnectPermission = permitted
            )
            return
        }

        val enabled = runCatching { adapter.isEnabled }.getOrDefault(false)
        if (!permitted || !enabled) {
            _profileState.value = BluetoothProfileState(
                isAdapterEnabled = enabled,
                hasConnectPermission = permitted
            )
            return
        }

        bindProxiesIfPermitted()

        val hfpDevices = runCatching { headsetProxy?.connectedDevices.orEmpty() }.getOrDefault(emptyList())
        val a2dpDevices = runCatching { a2dpProxy?.connectedDevices.orEmpty() }.getOrDefault(emptyList())
        val leDevices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { leAudioProxy?.connectedDevices.orEmpty() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val hfpConnState = runCatching {
            adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED
        }.getOrDefault(false)
        val a2dpConnState = runCatching {
            adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
        }.getOrDefault(false)
        val leConnState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                adapter.getProfileConnectionState(BluetoothProfile.LE_AUDIO) == BluetoothProfile.STATE_CONNECTED
            }.getOrDefault(false)
        } else {
            false
        }

        val hfpConnected = hfpDevices.isNotEmpty() || hfpConnState
        val a2dpConnected = a2dpDevices.isNotEmpty() || a2dpConnState
        val leConnected = leDevices.isNotEmpty() || leConnState

        val primaryDevice = hfpDevices.firstOrNull()
            ?: leDevices.firstOrNull()
            ?: a2dpDevices.firstOrNull()

        val summary = if (primaryDevice != null) {
            val address = runCatching { primaryDevice.address }.getOrDefault("")
            val masked = if (address.length >= 5) "••:••:••:${address.takeLast(5)}" else "Connected"
            val name = runCatching { primaryDevice.name }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "Bluetooth Audio Device"
            lastConnectedName = name
            BluetoothDeviceSummary(
                name = name,
                addressMasked = masked,
                hasHfpCalls = hfpDevices.any { it.address == address } || hfpConnected,
                hasA2dpMedia = a2dpDevices.any { it.address == address } || a2dpConnected,
                hasLeAudio = leDevices.any { it.address == address } || leConnected,
                isConnected = true
            )
        } else if (hfpConnected || a2dpConnected || leConnected) {
            BluetoothDeviceSummary(
                name = lastConnectedName ?: "Connected Bluetooth Headset",
                addressMasked = "Active Profile",
                hasHfpCalls = hfpConnected,
                hasA2dpMedia = a2dpConnected,
                hasLeAudio = leConnected,
                isConnected = true
            )
        } else {
            null
        }

        _profileState.value = BluetoothProfileState(
            isAdapterEnabled = true,
            hasConnectPermission = true,
            hfpConnected = hfpConnected,
            a2dpConnected = a2dpConnected,
            leAudioConnected = leConnected,
            activeDevice = summary
        )
    }
}
