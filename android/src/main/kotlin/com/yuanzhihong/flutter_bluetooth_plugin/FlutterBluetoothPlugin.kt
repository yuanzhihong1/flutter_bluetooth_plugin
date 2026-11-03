package com.yuanzhihong.flutter_bluetooth_plugin

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import io.flutter.plugin.common.PluginRegistry
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Android implementation of the plugin's Bluetooth Classic, BLE central, advertising, and
 * GATT-server APIs.
 *
 * Flutter channel results and events must be completed on the main thread. Android may invoke
 * GATT callbacks on Binder threads, so callback bodies are marshalled through [mainHandler]
 * before they touch operation state.
 */
class FlutterBluetoothPlugin :
    FlutterPlugin,
    MethodCallHandler,
    EventChannel.StreamHandler,
    ActivityAware,
    PluginRegistry.RequestPermissionsResultListener,
    PluginRegistry.ActivityResultListener {
    private lateinit var context: Context
    private lateinit var methodChannel: MethodChannel
    private lateinit var eventChannel: EventChannel
    private val mainHandler by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }
    @Volatile private var engineAttached = false

    private var activity: Activity? = null
    private var eventSink: EventChannel.EventSink? = null
    private var pendingPermissionResult: Result? = null
    private var pendingEnableResult: Result? = null

    private var scanCallback: ScanCallback? = null
    private var classicDiscoveryActive = false
    private var activeScanMode: String = "ble"
    private var allowDuplicateScanResults = false
    private val seenScanDevices = mutableSetOf<String>()
    private val stopScanRunnable = Runnable { stopScanInternal("timeout") }

    private val gatts = mutableMapOf<String, BluetoothGatt>()
    private val connectionStates = mutableMapOf<String, String>()
    private val pendingConnectResults = mutableMapOf<String, Result>()
    private val pendingConnectTimeouts = mutableMapOf<String, Runnable>()
    private val pendingServiceDiscoveries = mutableMapOf<String, Result>()
    private val pendingCharacteristicReads = mutableMapOf<String, Result>()
    private val pendingCharacteristicWrites = mutableMapOf<String, Result>()
    private val pendingDescriptorReads = mutableMapOf<String, Result>()
    private val pendingDescriptorWrites = mutableMapOf<String, Result>()
    private val pendingNotificationWrites = mutableMapOf<String, Result>()
    private val pendingRssiReads = mutableMapOf<String, Result>()
    private val pendingMtuRequests = mutableMapOf<String, Result>()
    private val pendingPhyReads = mutableMapOf<String, Result>()
    private val pendingGattOperationTimeouts = mutableMapOf<String, Runnable>()
    private val knownMtus = mutableMapOf<String, Int>()

    private var gattServer: BluetoothGattServer? = null
    private var pendingGattServerServices = ArrayDeque<BluetoothGattService>()
    private var pendingGattServerService: BluetoothGattService? = null
    private var pendingGattServerServicesResult: Result? = null
    private var pendingGattServerServiceTimeout: Runnable? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var pendingAdvertiseResult: Result? = null
    private var pendingAdvertiseTimeout: Runnable? = null
    private val localCharacteristicValues = mutableMapOf<String, ByteArray>()
    private val localDescriptorValues = mutableMapOf<String, ByteArray>()
    private val preparedGattServerWrites = mutableMapOf<String, PreparedGattServerWrite>()
    private val subscribedGattServerDevices = mutableMapOf<String, MutableSet<String>>()

    private val classicSockets = ConcurrentHashMap<String, BluetoothSocket>()
    private val pendingClassicConnections = ConcurrentHashMap<String, PendingClassicConnection>()
    private var classicServerSocket: BluetoothServerSocket? = null
    @Volatile private var classicServerRunning = false

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                runCatching {
                    when (intent.action) {
                        BluetoothAdapter.ACTION_STATE_CHANGED -> {
                            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                            if (state == BluetoothAdapter.STATE_OFF) {
                                handleAdapterOff()
                            }
                            sendEvent(mapOf("type" to "adapterState", "state" to adapterStateString(state)))
                        }
                        BluetoothDevice.ACTION_FOUND -> handleClassicDeviceFound(intent)
                        BluetoothDevice.ACTION_BOND_STATE_CHANGED -> handleBondStateChanged(intent)
                        BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> handleClassicDiscoveryFinished()
                    }
                }
            }
        }
    private var receiverRegistered = false

    private val bluetoothManager: BluetoothManager?
        get() = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val adapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val scanner: BluetoothLeScanner?
        get() = adapter?.bluetoothLeScanner

    override fun onAttachedToEngine(flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
        engineAttached = true
        context = flutterPluginBinding.applicationContext
        methodChannel = MethodChannel(flutterPluginBinding.binaryMessenger, "flutter_bluetooth_plugin")
        eventChannel = EventChannel(flutterPluginBinding.binaryMessenger, "flutter_bluetooth_plugin/events")
        methodChannel.setMethodCallHandler(this)
        eventChannel.setStreamHandler(this)
        registerReceiver()
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        engineAttached = false
        stopScanInternal()
        stopAdvertisingInternal("plugin_detached", "Plugin detached while advertising was starting.")
        failAllPendingGattOperations("plugin_detached", "Plugin detached before the Bluetooth operation completed.")
        cancelGattServerServiceRegistration("plugin_detached", "Plugin detached while services were being registered.")
        pendingPermissionResult?.error("plugin_detached", "Plugin detached while requesting permissions.", null)
        pendingPermissionResult = null
        pendingEnableResult?.error("plugin_detached", "Plugin detached while requesting Bluetooth enable.", null)
        pendingEnableResult = null
        closeGattServer()
        stopClassicServerInternal()
        cancelAllPendingClassicConnections("plugin_detached", "Plugin detached while connecting.")
        closeAllClassicSockets()
        closeAllGatts()
        unregisterReceiver()
        eventSink = null
        methodChannel.setMethodCallHandler(null)
        eventChannel.setStreamHandler(null)
        mainHandler.removeCallbacksAndMessages(null)
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activity = binding.activity
        binding.addRequestPermissionsResultListener(this)
        binding.addActivityResultListener(this)
    }

    override fun onDetachedFromActivityForConfigChanges() {
        activity = null
    }

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
        activity = binding.activity
        binding.addRequestPermissionsResultListener(this)
        binding.addActivityResultListener(this)
    }

    override fun onDetachedFromActivity() {
        activity = null
        pendingPermissionResult?.error("activity_detached", "Activity detached while requesting permissions.", null)
        pendingPermissionResult = null
        pendingEnableResult?.error("activity_detached", "Activity detached while requesting Bluetooth enable.", null)
        pendingEnableResult = null
    }

    override fun onListen(
        arguments: Any?,
        events: EventChannel.EventSink?,
    ) {
        eventSink = events
        val state = runCatching { currentAdapterStateString() }.getOrElse {
            if (adapter == null) "unsupported" else "unauthorized"
        }
        sendEvent(mapOf("type" to "adapterState", "state" to state))
    }

    override fun onCancel(arguments: Any?) {
        eventSink = null
    }

    override fun onMethodCall(
        call: MethodCall,
        result: Result,
    ) {
        try {
            if (call.method in CONNECT_PERMISSION_METHODS && !hasConnectPermission()) {
                result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
                return
            }
            when (call.method) {
                "getPlatformVersion" -> result.success("Android ${Build.VERSION.RELEASE}")
                "isSupported" -> result.success(isSupported())
                "getAdapterState" -> result.success(currentAdapterStateString())
                "getAdapterInfo" -> result.success(adapterInfoMap())
                "isScanning" -> result.success(isScanning())
                "setAdapterName" -> setAdapterName(call, result)
                "checkPermissions" -> result.success(permissionMap())
                "requestPermissions" -> requestPermissions(result)
                "requestEnable" -> requestEnable(result)
                "openBluetoothSettings" -> openBluetoothSettings(result)
                "startScan" -> startScan(call, result)
                "stopScan" -> {
                    stopScanInternal("cancelled")
                    result.success(null)
                }
                "getBondedDevices" -> getBondedDevices(result)
                "getConnectedDevices" -> getConnectedDevices(call, result)
                "getDevice" -> getDevice(call, result)
                "getDevices" -> getDevices(call, result)
                "connect" -> connect(call, result)
                "disconnect" -> disconnect(call, result)
                "getConnectionState" -> getConnectionState(call, result)
                "discoverServices" -> discoverServices(call, result)
                "readCharacteristic" -> readCharacteristic(call, result)
                "writeCharacteristic" -> writeCharacteristic(call, result)
                "setCharacteristicNotification" -> setCharacteristicNotification(call, result)
                "readDescriptor" -> readDescriptor(call, result)
                "writeDescriptor" -> writeDescriptor(call, result)
                "readRssi" -> readRssi(call, result)
                "requestMtu" -> requestMtu(call, result)
                "getMaximumWriteLength" -> getMaximumWriteLength(call, result)
                "setPreferredPhy" -> setPreferredPhy(call, result)
                "readPhy" -> readPhy(call, result)
                "requestConnectionPriority" -> requestConnectionPriority(call, result)
                "createBond" -> createBond(call, result)
                "removeBond" -> removeBond(call, result)
                "isPeripheralSupported" -> result.success(isPeripheralSupported())
                "startAdvertising" -> startAdvertising(call, result)
                "stopAdvertising" -> {
                    stopAdvertisingInternal()
                    result.success(null)
                }
                "setGattServerServices" -> setGattServerServices(call, result)
                "clearGattServerServices" -> {
                    clearGattServerServices(result)
                }
                "updateLocalCharacteristicValue" -> updateLocalCharacteristicValue(call, result)
                "notifyGattServerCharacteristic" -> notifyGattServerCharacteristic(call, result)
                "connectClassic" -> connectClassic(call, result)
                "startClassicServer" -> startClassicServer(call, result)
                "stopClassicServer" -> {
                    stopClassicServerInternal()
                    result.success(null)
                }
                "disconnectClassic" -> disconnectClassic(call, result)
                "writeClassic" -> writeClassic(call, result)
                else -> result.notImplemented()
            }
        } catch (error: SecurityException) {
            result.error("permission_denied", error.message ?: "Bluetooth permission denied.", null)
        } catch (error: IllegalArgumentException) {
            result.error("invalid_arguments", error.message, null)
        } catch (error: ClassCastException) {
            result.error("invalid_arguments", error.message ?: "An argument has an invalid type.", null)
        } catch (error: Exception) {
            result.error("bluetooth_error", error.message ?: error.javaClass.simpleName, null)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ): Boolean {
        if (requestCode != REQUEST_PERMISSIONS_CODE) {
            return false
        }
        val result = pendingPermissionResult ?: return true
        pendingPermissionResult = null
        markPermissionsRequested(permissions)
        result.success(permissionMap())
        return true
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ): Boolean {
        if (requestCode != REQUEST_ENABLE_CODE) {
            return false
        }
        val result = pendingEnableResult ?: return true
        pendingEnableResult = null
        result.success(resultCode == Activity.RESULT_OK || adapter?.isEnabled == true)
        return true
    }

    private fun isSupported(): Boolean {
        return adapter != null
    }

    private fun currentAdapterStateString(): String {
        val adapter = adapter ?: return "unsupported"
        if (!hasConnectPermission()) return "unauthorized"
        return adapterStateString(adapter.state)
    }

    private fun adapterStateString(state: Int): String {
        return when (state) {
            BluetoothAdapter.STATE_OFF -> "poweredOff"
            BluetoothAdapter.STATE_TURNING_ON -> "turningOn"
            BluetoothAdapter.STATE_ON -> "poweredOn"
            BluetoothAdapter.STATE_TURNING_OFF -> "turningOff"
            else -> if (adapter == null) "unsupported" else "unknown"
        }
    }

    @SuppressLint("MissingPermission")
    private fun adapterInfoMap(): Map<String, Any?> {
        val adapter = adapter
        return mapOf(
            "isSupported" to (adapter != null),
            "state" to currentAdapterStateString(),
            // getAddress() additionally requires the signature-level
            // LOCAL_MAC_ADDRESS permission on recent Android releases. Treat it
            // as optional so adapter capability discovery remains usable.
            "name" to if (hasConnectPermission()) runCatching { adapter?.name }.getOrNull() else null,
            "address" to if (hasConnectPermission()) runCatching { adapter?.address }.getOrNull() else null,
            "isBleSupported" to context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
            "isMultipleAdvertisementSupported" to (adapter?.isMultipleAdvertisementSupported == true),
            "isOffloadedFilteringSupported" to (adapter?.isOffloadedFilteringSupported == true),
            "isOffloadedScanBatchingSupported" to (adapter?.isOffloadedScanBatchingSupported == true),
            "isLe2MPhySupported" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) adapter?.isLe2MPhySupported == true else false,
            "isLeCodedPhySupported" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) adapter?.isLeCodedPhySupported == true else false,
            "isLeExtendedAdvertisingSupported" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) adapter?.isLeExtendedAdvertisingSupported == true else false,
            "isLePeriodicAdvertisingSupported" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) adapter?.isLePeriodicAdvertisingSupported == true else false,
            "isDiscovering" to isScanning(),
        ).withoutNullValues()
    }

    private fun isScanning(): Boolean {
        return scanCallback != null || classicDiscoveryActive
    }

    @SuppressLint("MissingPermission")
    private fun setAdapterName(
        call: MethodCall,
        result: Result,
    ) {
        val name = requiredStringArgument(call, "name")
        require(name.toByteArray(Charsets.UTF_8).size <= MAX_ADAPTER_NAME_BYTES) {
            "name must not exceed $MAX_ADAPTER_NAME_BYTES UTF-8 bytes."
        }
        val adapter = adapter ?: return result.success(false)
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        @Suppress("DEPRECATION")
        result.success(adapter.setName(name))
    }

    private fun permissionMap(): Map<String, String> {
        return mapOf(
            "bluetooth" to if (adapter == null) "notApplicable" else "granted",
            "bluetoothScan" to permissionStatus(Manifest.permission.BLUETOOTH_SCAN, Build.VERSION_CODES.S),
            "bluetoothConnect" to permissionStatus(Manifest.permission.BLUETOOTH_CONNECT, Build.VERSION_CODES.S),
            "bluetoothAdvertise" to permissionStatus(Manifest.permission.BLUETOOTH_ADVERTISE, Build.VERSION_CODES.S),
            "locationWhenInUse" to locationPermissionStatus(),
        )
    }

    private fun permissionStatus(
        permission: String,
        minSdk: Int,
    ): String {
        if (Build.VERSION.SDK_INT < minSdk) {
            return "notApplicable"
        }
        if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            return "granted"
        }
        return resolveRuntimePermissionStatus(
            granted = false,
            requested = wasPermissionRequested(permission),
            canShowRationale = activity?.shouldShowRequestPermissionRationale(permission),
        )
    }

    private fun locationPermissionStatus(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return "notApplicable"
        }
        return permissionStatus(Manifest.permission.ACCESS_FINE_LOCATION, Build.VERSION_CODES.M)
    }

    private fun permissionPreferences() =
        context.getSharedPreferences(PERMISSION_PREFERENCES, Context.MODE_PRIVATE)

    private fun wasPermissionRequested(permission: String): Boolean {
        return permissionPreferences().getBoolean(permissionRequestedKey(permission), false)
    }

    private fun markPermissionsRequested(permissions: Array<out String>) {
        markPermissionsRequested(permissions.toList())
    }

    private fun markPermissionsRequested(permissions: List<String>) {
        val editor = permissionPreferences().edit()
        permissions.forEach { permission ->
            editor.putBoolean(permissionRequestedKey(permission), true)
        }
        editor.apply()
    }

    private fun permissionRequestedKey(permission: String): String {
        return "requested_$permission"
    }

    private fun requestPermissions(result: Result) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || adapter == null) {
            result.success(permissionMap())
            return
        }
        val activity = activity
        if (activity == null) {
            result.error("activity_required", "Requesting Bluetooth permissions requires a foreground Activity.", null)
            return
        }
        if (pendingPermissionResult != null) {
            result.error("operation_in_progress", "A permission request is already in progress.", null)
            return
        }

        val permissions = applicableRuntimePermissions()
        val missing = permissions.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            result.success(permissionMap())
            return
        }

        pendingPermissionResult = result
        try {
            activity.requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS_CODE)
            markPermissionsRequested(missing)
        } catch (error: Exception) {
            pendingPermissionResult = null
            throw error
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestEnable(result: Result) {
        val adapter = adapter
        if (adapter == null) {
            result.success(false)
            return
        }
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required to request enabling Bluetooth.", null)
            return
        }
        if (adapter.isEnabled) {
            result.success(true)
            return
        }
        val activity = activity
        if (activity == null) {
            result.error("activity_required", "Requesting Bluetooth enable requires a foreground Activity.", null)
            return
        }
        if (pendingEnableResult != null) {
            result.error("operation_in_progress", "A Bluetooth enable request is already in progress.", null)
            return
        }
        pendingEnableResult = result
        try {
            activity.startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE_CODE)
        } catch (error: Exception) {
            pendingEnableResult = null
            throw error
        }
    }

    private fun openBluetoothSettings(result: Result) {
        val permissionsPermanentlyDenied = applicableRuntimePermissions().any { permission ->
            permissionStatus(permission, if (permission == Manifest.permission.ACCESS_FINE_LOCATION) {
                Build.VERSION_CODES.M
            } else {
                Build.VERSION_CODES.S
            }) == "permanentlyDenied"
        }
        val intent = if (permissionsPermanentlyDenied) {
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
            }
        } else {
            Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        result.success(null)
    }

    private fun applicableRuntimePermissions(): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return emptyList()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            )
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleAdapterOff() {
        stopScanInternal("adapterOff")
        failAllPendingGattOperations(
            "adapter_off",
            "Bluetooth was turned off before the GATT operation completed.",
        )
        val disconnectedDeviceIds = connectionStates.keys.toList()
        closeAllGatts()
        disconnectedDeviceIds.forEach { deviceId ->
            sendConnectionState(deviceId, "disconnected", null)
        }
        stopAdvertisingInternal("bluetooth_unavailable", "Bluetooth was turned off while advertising.")
        cancelGattServerServiceRegistration(
            "bluetooth_unavailable",
            "Bluetooth was turned off while registering GATT services.",
        )
        closeGattServer()
        stopClassicServerInternal()
        cancelAllPendingClassicConnections(
            "bluetooth_unavailable",
            "Bluetooth was turned off while connecting.",
        )
        closeAllClassicSockets()
    }

    @SuppressLint("MissingPermission")
    private fun startScan(
        call: MethodCall,
        result: Result,
    ) {
        val adapter = adapter
        if (adapter == null) {
            result.error("unsupported", "Bluetooth is not supported on this device.", null)
            return
        }
        if (hasConnectPermission() && !adapter.isEnabled) {
            result.error("bluetooth_unavailable", "Bluetooth is not powered on.", currentAdapterStateString())
            return
        }
        if (!hasScanPermission()) {
            result.error("permission_denied", "Bluetooth scan permission is required.", null)
            return
        }

        val mode = optionalStringArgument(call, "scanMode") ?: "ble"
        require(mode in SCAN_MODES) { "scanMode must be one of: ble, classic, dual." }
        val serviceUuids = stringListArgument(call, "serviceUuids")
        val normalizedServiceUuids = serviceUuids.map(::normalizeUuid)
        val timeoutMs = optionalLongArgument(call, "timeoutMs")
        require(timeoutMs == null || timeoutMs >= 0) { "timeoutMs must be greater than or equal to 0." }
        val allowDuplicates = optionalBooleanArgument(call, "allowDuplicates") ?: false

        stopScanInternal("cancelled")
        seenScanDevices.clear()
        allowDuplicateScanResults = allowDuplicates
        activeScanMode = mode

        try {
            if (mode == "ble" || mode == "dual") {
                val leScanner = scanner
                if (leScanner == null) {
                    result.error("scanner_unavailable", "BLE scanner is unavailable.", null)
                    return
                }
                val filters = normalizedServiceUuids.map { ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build() }
                val filtersOrNull = if (filters.isEmpty()) null else filters
                val settings =
                    ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                        .build()
                scanCallback = createScanCallback()
                leScanner.startScan(filtersOrNull, settings, scanCallback)
            }

            if (mode == "classic" || mode == "dual") {
                if (adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
                if (!adapter.startDiscovery()) {
                    stopScanInternal("error")
                    result.error("scan_failed", "Bluetooth Classic discovery could not be started.", null)
                    return
                }
                classicDiscoveryActive = true
            }
        } catch (error: Exception) {
            stopScanInternal("error")
            throw error
        }

        timeoutMs?.takeIf { it > 0 }?.let {
            mainHandler.postDelayed(stopScanRunnable, it)
        }
        sendScanState("started")
        result.success(null)
    }

    @SuppressLint("MissingPermission")
    private fun stopScanInternal(reason: String = "cancelled") {
        val wasScanning = isScanning()
        mainHandler.removeCallbacks(stopScanRunnable)
        scanCallback?.let { callback ->
            runCatching { scanner?.stopScan(callback) }
        }
        scanCallback = null
        runCatching { adapter?.takeIf { it.isDiscovering }?.cancelDiscovery() }
        classicDiscoveryActive = false
        if (wasScanning) {
            sendScanState("stopped", reason)
        }
    }

    private fun handleClassicDiscoveryFinished() {
        if (!classicDiscoveryActive) return
        classicDiscoveryActive = false
        if (scanCallback == null) {
            mainHandler.removeCallbacks(stopScanRunnable)
            sendScanState("stopped", "completed")
        }
    }

    private fun createScanCallback(): ScanCallback {
        return object : ScanCallback() {
            override fun onScanResult(
                callbackType: Int,
                result: ScanResult,
            ) {
                runOnMainThread { handleBleScanResult(result) }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                runOnMainThread { results.forEach { handleBleScanResult(it) } }
            }

            override fun onScanFailed(errorCode: Int) {
                runOnMainThread {
                    if (scanCallback !== this) return@runOnMainThread
                    stopScanInternal("error")
                    sendEvent(
                        mapOf(
                            "type" to "scanError",
                            "code" to errorCode,
                            "message" to scanErrorMessage(errorCode),
                        ),
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleBleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val id = device.address ?: return
        if (!allowDuplicateScanResults && !seenScanDevices.add(id)) {
            return
        }
        val record = result.scanRecord
        val manufacturerData = mutableMapOf<String, ByteArray>()
        record?.manufacturerSpecificData?.let { data ->
            for (index in 0 until data.size()) {
                manufacturerData[data.keyAt(index).toString()] = data.valueAt(index).copyOf()
            }
        }
        val serviceData = mutableMapOf<String, ByteArray>()
        record?.serviceData?.forEach { (uuid, bytes) -> serviceData[uuid.uuid.toString()] = bytes.copyOf() }
        sendEvent(
            mapOf(
                "type" to "scanResult",
                "device" to deviceMap(device),
                "rssi" to result.rssi,
                "localName" to (record?.deviceName ?: device.safeName()),
                "serviceUuids" to (record?.serviceUuids?.map { it.uuid.toString() } ?: emptyList<String>()),
                "manufacturerData" to manufacturerData,
                "serviceData" to serviceData,
                "txPowerLevel" to record?.txPowerLevel,
                "isConnectable" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) result.isConnectable else null,
            ).withoutNullValues(),
        )
    }

    @SuppressLint("MissingPermission")
    private fun handleClassicDeviceFound(intent: Intent) {
        if (!classicDiscoveryActive || (activeScanMode != "classic" && activeScanMode != "dual")) {
            return
        }
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        } ?: return
        val id = device.address ?: return
        if (!allowDuplicateScanResults && !seenScanDevices.add(id)) {
            return
        }
        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
        sendEvent(
            mapOf(
                "type" to "scanResult",
                "device" to deviceMap(device),
                "rssi" to if (rssi == Short.MIN_VALUE.toInt()) 0 else rssi,
                "localName" to device.safeName(),
                "serviceUuids" to emptyList<String>(),
                "manufacturerData" to emptyMap<String, ByteArray>(),
                "serviceData" to emptyMap<String, ByteArray>(),
            ),
        )
    }

    @SuppressLint("MissingPermission")
    private fun handleBondStateChanged(intent: Intent) {
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        } ?: return
        sendEvent(
            mapOf(
                "type" to "bondState",
                "deviceId" to device.address,
                "state" to bondStateString(device.bondState),
            ),
        )
    }

    @SuppressLint("MissingPermission")
    private fun getBondedDevices(result: Result) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        result.success(adapter?.bondedDevices?.map { deviceMap(it) } ?: emptyList<Map<String, Any?>>())
    }

    @SuppressLint("MissingPermission")
    private fun getConnectedDevices(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        // BluetoothManager has no service-filtered connected-device query. Filtering
        // BluetoothGatt.services here would omit devices whose services have not
        // been discovered yet, so return the platform's authoritative GATT list.
        stringListArgument(call, "serviceUuids").forEach(::normalizeUuid)
        val devices = bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT)
            ?.map { deviceMap(it, isConnected = true) }
            ?: emptyList()
        result.success(devices)
    }

    @SuppressLint("MissingPermission")
    private fun getDevice(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        val device = remoteDevice(call)
        result.success(device?.let { deviceMap(it) })
    }

    @SuppressLint("MissingPermission")
    private fun getDevices(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        val ids = requiredStringListArgument(call, "deviceIds")
        val adapter = adapter
        if (adapter == null) {
            result.success(emptyList<Map<String, Any?>>())
            return
        }
        result.success(
            ids.mapNotNull { id ->
                runCatching { adapter.getRemoteDevice(id) }.getOrNull()?.let { deviceMap(it) }
            },
        )
    }

    @SuppressLint("MissingPermission")
    private fun connect(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        val adapter = adapter ?: return result.error("unsupported", "Bluetooth is not supported on this device.", null)
        if (!adapter.isEnabled) {
            result.error("bluetooth_unavailable", "Bluetooth is not powered on.", currentAdapterStateString())
            return
        }
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        if (pendingConnectResults.containsKey(deviceId)) {
            result.error("operation_in_progress", "Connection is already in progress for this device.", null)
            return
        }
        if (connectionStates[deviceId] == "connected" && gatts[deviceId] != null) {
            result.success(null)
            return
        }
        if (connectionStates[deviceId] == "connecting" && gatts[deviceId] != null) {
            result.error("operation_in_progress", "Connection is already in progress for this device.", null)
            return
        }

        val device = adapter.getRemoteDevice(deviceId)
        val autoConnect = optionalBooleanArgument(call, "autoConnect") ?: false
        val timeoutMs = optionalLongArgument(call, "timeoutMs")
        require(timeoutMs == null || timeoutMs >= 0) { "timeoutMs must be greater than or equal to 0." }
        closeGatt(deviceId)
        connectionStates[deviceId] = "connecting"
        sendConnectionState(deviceId, "connecting", null)
        val callback = createGattCallback(deviceId)
        val gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            @Suppress("DEPRECATION")
            device.connectGatt(context, autoConnect, callback)
        }
        if (gatt == null) {
            connectionStates[deviceId] = "disconnected"
            result.error("connect_failed", "Unable to create BluetoothGatt.", null)
            return
        }
        gatts[deviceId] = gatt

        if (autoConnect) {
            result.success(null)
        } else {
            pendingConnectResults[deviceId] = result
        }
        if (!autoConnect) timeoutMs?.takeIf { it > 0 }?.let { delayMs ->
            val timeoutRunnable = Runnable {
                val currentGatt = gatts[deviceId]
                if (currentGatt !== gatt) return@Runnable
                pendingConnectResults.remove(deviceId)?.error("connect_timeout", "Connection timed out.", null)
                connectionStates[deviceId] = "disconnected"
                sendConnectionState(deviceId, "disconnected", null)
                runCatching { gatt.disconnect() }
                closeGatt(deviceId, gatt)
            }
            pendingConnectTimeouts[deviceId] = timeoutRunnable
            mainHandler.postDelayed(timeoutRunnable, delayMs)
        }
    }

    @SuppressLint("MissingPermission")
    private fun disconnect(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        clearConnectTimeout(deviceId)
        pendingConnectResults.remove(deviceId)?.error("connect_cancelled", "Connection was cancelled by disconnect().", null)
        val gatt = gatts[deviceId]
        if (gatt == null) {
            connectionStates[deviceId] = "disconnected"
            result.success(null)
            return
        }
        connectionStates[deviceId] = "disconnecting"
        sendConnectionState(deviceId, "disconnecting", null)
        gatt.disconnect()
        result.success(null)
    }

    private fun getConnectionState(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        result.success(connectionStates[deviceId] ?: "disconnected")
    }

    private fun connectedGatt(
        deviceId: String,
        result: Result,
    ): BluetoothGatt? {
        val gatt = gatts[deviceId]
        if (gatt == null || connectionStates[deviceId] != "connected") {
            result.error("not_connected", "Device is not connected.", null)
            return null
        }
        return gatt
    }

    @SuppressLint("MissingPermission")
    private fun discoverServices(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        val gatt = connectedGatt(deviceId, result) ?: return
        if (!beginGattOperation(deviceId, "discoverServices", deviceId, pendingServiceDiscoveries, result)) return
        if (!gatt.discoverServices()) {
            takeGattOperation("discoverServices", deviceId, pendingServiceDiscoveries)
            result.error("service_discovery_failed", "discoverServices returned false.", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun readCharacteristic(
        call: MethodCall,
        result: Result,
    ) {
        val request = characteristicRequest(call) ?: return result.error("invalid_arguments", "Missing characteristic arguments.", null)
        val gatt = connectedGatt(request.deviceId, result) ?: return
        val characteristic = findCharacteristic(gatt, request.serviceUuid, request.characteristicUuid)
            ?: return result.error("characteristic_not_found", "Characteristic was not found. Discover services first.", null)
        if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) {
            result.error("read_not_permitted", "Characteristic does not support reads.", null)
            return
        }
        val key = characteristicKey(request.deviceId, request.serviceUuid, request.characteristicUuid)
        if (!beginGattOperation(request.deviceId, "readCharacteristic", key, pendingCharacteristicReads, result)) return
        if (!gatt.readCharacteristic(characteristic)) {
            takeGattOperation("readCharacteristic", key, pendingCharacteristicReads)
            result.error("read_failed", "readCharacteristic returned false.", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristic(
        call: MethodCall,
        result: Result,
    ) {
        val request = characteristicRequest(call) ?: return result.error("invalid_arguments", "Missing characteristic arguments.", null)
        val gatt = connectedGatt(request.deviceId, result) ?: return
        val characteristic = findCharacteristic(gatt, request.serviceUuid, request.characteristicUuid)
            ?: return result.error("characteristic_not_found", "Characteristic was not found. Discover services first.", null)
        val value = requiredByteArrayArgument(call, "value")
        val writeTypeName = optionalStringArgument(call, "writeType") ?: "withResponse"
        val writeType = when (writeTypeName) {
            "withoutResponse" -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            "withResponse" -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else -> throw IllegalArgumentException("writeType must be withResponse or withoutResponse.")
        }
        val requiredProperty = if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.PROPERTY_WRITE
        }
        if (characteristic.properties and requiredProperty == 0) {
            result.error("write_not_permitted", "Characteristic does not support the requested write type.", null)
            return
        }
        val key = characteristicKey(request.deviceId, request.serviceUuid, request.characteristicUuid)

        if (!beginGattOperation(request.deviceId, "writeCharacteristic", key, pendingCharacteristicWrites, result)) return
        if (!writeCharacteristicCompat(gatt, characteristic, value, writeType)) {
            takeGattOperation("writeCharacteristic", key, pendingCharacteristicWrites)
            result.error("write_failed", "writeCharacteristic returned false.", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun setCharacteristicNotification(
        call: MethodCall,
        result: Result,
    ) {
        val request = characteristicRequest(call) ?: return result.error("invalid_arguments", "Missing characteristic arguments.", null)
        val gatt = connectedGatt(request.deviceId, result) ?: return
        val characteristic = findCharacteristic(gatt, request.serviceUuid, request.characteristicUuid)
            ?: return result.error("characteristic_not_found", "Characteristic was not found. Discover services first.", null)
        val enable = requiredBooleanArgument(call, "enable")
        if (enable && characteristic.properties and
            (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) == 0
        ) {
            result.error("notification_not_supported", "Characteristic does not support notifications or indications.", null)
            return
        }
        val cccd = characteristic.getDescriptor(CCCD_UUID)
        if (cccd == null) {
            if (enable) {
                result.error("descriptor_not_found", "The characteristic does not expose a CCC descriptor.", null)
            } else if (gatt.setCharacteristicNotification(characteristic, false)) {
                result.success(null)
            } else {
                result.error("notification_failed", "setCharacteristicNotification returned false.", null)
            }
            return
        }
        val value = when {
            !enable -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        val key = characteristicKey(request.deviceId, request.serviceUuid, request.characteristicUuid)
        if (!beginGattOperation(request.deviceId, "setCharacteristicNotification", key, pendingNotificationWrites, result)) return
        if (!gatt.setCharacteristicNotification(characteristic, enable)) {
            takeGattOperation("setCharacteristicNotification", key, pendingNotificationWrites)
            result.error("notification_failed", "setCharacteristicNotification returned false.", null)
            return
        }
        if (!writeDescriptorCompat(gatt, cccd, value)) {
            takeGattOperation("setCharacteristicNotification", key, pendingNotificationWrites)
            runCatching { gatt.setCharacteristicNotification(characteristic, !enable) }
            result.error("notification_failed", "Writing CCC descriptor returned false.", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun readDescriptor(
        call: MethodCall,
        result: Result,
    ) {
        val request = descriptorRequest(call) ?: return result.error("invalid_arguments", "Missing descriptor arguments.", null)
        val gatt = connectedGatt(request.deviceId, result) ?: return
        val descriptor = findDescriptor(gatt, request)
            ?: return result.error("descriptor_not_found", "Descriptor was not found. Discover services first.", null)
        val key = descriptorKey(request.deviceId, request.serviceUuid, request.characteristicUuid, request.descriptorUuid)
        if (!beginGattOperation(request.deviceId, "readDescriptor", key, pendingDescriptorReads, result)) return
        if (!gatt.readDescriptor(descriptor)) {
            takeGattOperation("readDescriptor", key, pendingDescriptorReads)
            result.error("descriptor_read_failed", "readDescriptor returned false.", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeDescriptor(
        call: MethodCall,
        result: Result,
    ) {
        val request = descriptorRequest(call) ?: return result.error("invalid_arguments", "Missing descriptor arguments.", null)
        val gatt = connectedGatt(request.deviceId, result) ?: return
        val descriptor = findDescriptor(gatt, request)
            ?: return result.error("descriptor_not_found", "Descriptor was not found. Discover services first.", null)
        val key = descriptorKey(request.deviceId, request.serviceUuid, request.characteristicUuid, request.descriptorUuid)
        val value = requiredByteArrayArgument(call, "value")
        if (!beginGattOperation(request.deviceId, "writeDescriptor", key, pendingDescriptorWrites, result)) return
        if (!writeDescriptorCompat(gatt, descriptor, value)) {
            takeGattOperation("writeDescriptor", key, pendingDescriptorWrites)
            result.error("descriptor_write_failed", "writeDescriptor returned false.", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun readRssi(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        val gatt = connectedGatt(deviceId, result) ?: return
        if (!beginGattOperation(deviceId, "readRssi", deviceId, pendingRssiReads, result)) return
        if (!gatt.readRemoteRssi()) {
            takeGattOperation("readRssi", deviceId, pendingRssiReads)
            result.error("rssi_failed", "readRemoteRssi returned false.", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestMtu(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        val mtu = requiredIntArgument(call, "mtu", MIN_MTU, MAX_MTU)
        val gatt = connectedGatt(deviceId, result) ?: return
        if (!beginGattOperation(deviceId, "requestMtu", deviceId, pendingMtuRequests, result)) return
        if (!gatt.requestMtu(mtu)) {
            takeGattOperation("requestMtu", deviceId, pendingMtuRequests)
            result.error("mtu_failed", "requestMtu returned false.", null)
        }
    }

    private fun getMaximumWriteLength(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        connectedGatt(deviceId, result) ?: return
        optionalBooleanArgument(call, "withoutResponse")
        result.success(lastKnownMtu(deviceId) - 3)
    }

    @SuppressLint("MissingPermission")
    private fun setPreferredPhy(
        call: MethodCall,
        result: Result,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            result.error("unsupported", "LE PHY APIs require Android 8.0 or newer.", null)
            return
        }
        val deviceId = requiredStringArgument(call, "deviceId")
        val gatt = connectedGatt(deviceId, result) ?: return
        val txPhy = androidPhy(requiredStringArgument(call, "txPhy"))
        val rxPhy = androidPhy(requiredStringArgument(call, "rxPhy"))
        val phyOptions = optionalIntArgument(call, "phyOptions") ?: 0
        gatt.setPreferredPhy(txPhy, rxPhy, phyOptions)
        result.success(null)
    }

    @SuppressLint("MissingPermission")
    private fun readPhy(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            result.success(mapOf("deviceId" to deviceId, "txPhy" to "unknown", "rxPhy" to "unknown"))
            return
        }
        val gatt = connectedGatt(deviceId, result) ?: return
        if (!beginGattOperation(deviceId, "readPhy", deviceId, pendingPhyReads, result)) return
        gatt.readPhy()
    }

    @SuppressLint("MissingPermission")
    private fun requestConnectionPriority(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        val priorityName = optionalStringArgument(call, "priority") ?: "balanced"
        val priority = when (priorityName) {
            "high" -> BluetoothGatt.CONNECTION_PRIORITY_HIGH
            "lowPower" -> BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER
            "balanced" -> BluetoothGatt.CONNECTION_PRIORITY_BALANCED
            else -> throw IllegalArgumentException("priority must be balanced, high, or lowPower.")
        }
        val gatt = connectedGatt(deviceId, result) ?: return
        result.success(gatt.requestConnectionPriority(priority))
    }

    @SuppressLint("MissingPermission")
    private fun createBond(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        val device = remoteDevice(call) ?: return result.error("unsupported", "Bluetooth is not supported.", null)
        result.success(device.createBond())
    }

    @SuppressLint("MissingPermission")
    private fun removeBond(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        val device = remoteDevice(call) ?: return result.error("unsupported", "Bluetooth is not supported.", null)
        val method = device.javaClass.getMethod("removeBond")
        result.success(method.invoke(device) as? Boolean ?: false)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun createGattCallback(deviceId: String): BluetoothGattCallback {
        return object : BluetoothGattCallback() {
            override fun onConnectionStateChange(
                gatt: BluetoothGatt,
                status: Int,
                newState: Int,
            ) {
                runOnMainThread { handleGattConnectionStateChange(deviceId, gatt, status, newState) }
            }

            override fun onPhyUpdate(
                gatt: BluetoothGatt,
                txPhy: Int,
                rxPhy: Int,
                status: Int,
            ) {
                runOnMainThread {
                    if (gatts[deviceId] === gatt) sendPhyEvent(deviceId, txPhy, rxPhy, status)
                }
            }

            override fun onPhyRead(
                gatt: BluetoothGatt,
                txPhy: Int,
                rxPhy: Int,
                status: Int,
            ) {
                runOnMainThread {
                    if (gatts[deviceId] !== gatt) return@runOnMainThread
                    val event = phyEventMap(deviceId, txPhy, rxPhy, status)
                    takeGattOperation("readPhy", deviceId, pendingPhyReads)?.let { result ->
                        if (status == BluetoothGatt.GATT_SUCCESS) {
                            result.success(event)
                        } else {
                            result.error("phy_read_failed", "PHY read failed with status $status.", status)
                        }
                    }
                    sendEvent(event)
                }
            }

            override fun onServicesDiscovered(
                gatt: BluetoothGatt,
                status: Int,
            ) {
                runOnMainThread {
                    if (gatts[deviceId] !== gatt) return@runOnMainThread
                    val result = takeGattOperation("discoverServices", deviceId, pendingServiceDiscoveries)
                        ?: return@runOnMainThread
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        result.success(gatt.services.map { serviceMap(it) })
                    } else {
                        result.error("service_discovery_failed", "Service discovery failed with status $status.", status)
                    }
                }
            }

            @Deprecated("Deprecated in Android 13")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                val value = characteristic.value?.copyOf() ?: ByteArray(0)
                runOnMainThread {
                    if (gatts[deviceId] === gatt) handleCharacteristicRead(deviceId, characteristic, value, status)
                }
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                val copiedValue = value.copyOf()
                runOnMainThread {
                    if (gatts[deviceId] === gatt) handleCharacteristicRead(deviceId, characteristic, copiedValue, status)
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                runOnMainThread {
                    if (gatts[deviceId] !== gatt) return@runOnMainThread
                    val key = characteristicKey(deviceId, characteristic.service.uuid.toString(), characteristic.uuid.toString())
                    val result = takeGattOperation("writeCharacteristic", key, pendingCharacteristicWrites)
                        ?: return@runOnMainThread
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        result.success(null)
                    } else {
                        result.error("write_failed", "Characteristic write failed with status $status.", status)
                    }
                }
            }

            @Deprecated("Deprecated in Android 13")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                val value = characteristic.value?.copyOf() ?: ByteArray(0)
                runOnMainThread {
                    if (gatts[deviceId] === gatt) handleCharacteristicChanged(deviceId, characteristic, value)
                }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                val copiedValue = value.copyOf()
                runOnMainThread {
                    if (gatts[deviceId] === gatt) handleCharacteristicChanged(deviceId, characteristic, copiedValue)
                }
            }

            @Deprecated("Deprecated in Android 13")
            override fun onDescriptorRead(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) {
                val value = descriptor.value?.copyOf() ?: ByteArray(0)
                runOnMainThread {
                    if (gatts[deviceId] === gatt) handleDescriptorRead(deviceId, descriptor, value, status)
                }
            }

            override fun onDescriptorRead(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
                value: ByteArray,
            ) {
                val copiedValue = value.copyOf()
                runOnMainThread {
                    if (gatts[deviceId] === gatt) handleDescriptorRead(deviceId, descriptor, copiedValue, status)
                }
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) {
                runOnMainThread {
                    if (gatts[deviceId] === gatt) handleDescriptorWrite(deviceId, descriptor, status)
                }
            }

            override fun onReadRemoteRssi(
                gatt: BluetoothGatt,
                rssi: Int,
                status: Int,
            ) {
                runOnMainThread {
                    if (gatts[deviceId] !== gatt) return@runOnMainThread
                    takeGattOperation("readRssi", deviceId, pendingRssiReads)?.let { result ->
                        if (status == BluetoothGatt.GATT_SUCCESS) {
                            result.success(rssi)
                        } else {
                            result.error("rssi_failed", "RSSI read failed with status $status.", status)
                        }
                    }
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        sendEvent(mapOf("type" to "rssi", "deviceId" to deviceId, "rssi" to rssi))
                    }
                }
            }

            override fun onMtuChanged(
                gatt: BluetoothGatt,
                mtu: Int,
                status: Int,
            ) {
                runOnMainThread {
                    if (gatts[deviceId] !== gatt) return@runOnMainThread
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        knownMtus[deviceId] = mtu
                    }
                    takeGattOperation("requestMtu", deviceId, pendingMtuRequests)?.let { result ->
                        if (status == BluetoothGatt.GATT_SUCCESS) {
                            result.success(mtu)
                        } else {
                            result.error("mtu_failed", "MTU request failed with status $status.", status)
                        }
                    }
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        sendEvent(mapOf("type" to "mtu", "deviceId" to deviceId, "mtu" to mtu))
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleGattConnectionStateChange(
        deviceId: String,
        gatt: BluetoothGatt,
        status: Int,
        newState: Int,
    ) {
        // A late callback from an old connection must never close a newer GATT for the same ID.
        if (gatts[deviceId] !== gatt) {
            runCatching { gatt.close() }
            return
        }

        val state = when {
            status != BluetoothGatt.GATT_SUCCESS -> "disconnected"
            newState == BluetoothProfile.STATE_CONNECTED -> "connected"
            newState == BluetoothProfile.STATE_CONNECTING -> "connecting"
            newState == BluetoothProfile.STATE_DISCONNECTING -> "disconnecting"
            else -> "disconnected"
        }
        connectionStates[deviceId] = state

        when (state) {
            "connected" -> {
                clearConnectTimeout(deviceId)
                pendingConnectResults.remove(deviceId)?.success(null)
            }
            "disconnected" -> {
                clearConnectTimeout(deviceId)
                pendingConnectResults.remove(deviceId)?.let { pending ->
                    val message = if (status == BluetoothGatt.GATT_SUCCESS) {
                        "Device disconnected before the connection completed."
                    } else {
                        "GATT connection failed with status $status."
                    }
                    pending.error("connect_failed", message, status)
                }
                failPendingGattOperations(
                    deviceId,
                    "connection_lost",
                    "Device disconnected before the GATT operation completed.",
                    status,
                )
                closeGatt(deviceId, gatt)
            }
        }
        sendConnectionState(deviceId, state, status)
    }

    private fun beginGattOperation(
        deviceId: String,
        operation: String,
        key: String,
        pendingResults: MutableMap<String, Result>,
        result: Result,
    ): Boolean {
        if (hasPendingGattOperation(deviceId)) {
            result.error(
                "operation_in_progress",
                "Another GATT operation is already in progress for this device.",
                null,
            )
            return false
        }
        pendingResults[key] = result
        val operationId = gattOperationId(operation, key)
        val timeout = Runnable {
            pendingGattOperationTimeouts.remove(operationId)
            pendingResults.remove(key)?.let { pending ->
                pending.error(
                    "operation_timeout",
                    "$operation timed out after ${GATT_OPERATION_TIMEOUT_MS}ms; the GATT connection was closed.",
                    null,
                )
                val gatt = gatts[deviceId]
                runCatching { gatt?.disconnect() }
                closeGatt(deviceId, gatt)
                connectionStates[deviceId] = "disconnected"
                sendConnectionState(deviceId, "disconnected", null)
            }
        }
        pendingGattOperationTimeouts[operationId] = timeout
        mainHandler.postDelayed(timeout, GATT_OPERATION_TIMEOUT_MS)
        return true
    }

    private fun takeGattOperation(
        operation: String,
        key: String,
        pendingResults: MutableMap<String, Result>,
    ): Result? {
        pendingGattOperationTimeouts.remove(gattOperationId(operation, key))?.let(mainHandler::removeCallbacks)
        return pendingResults.remove(key)
    }

    private fun hasPendingGattOperation(deviceId: String): Boolean {
        val prefix = "$deviceId|"
        return pendingServiceDiscoveries.containsKey(deviceId) ||
            pendingCharacteristicReads.keys.any { it.startsWith(prefix) } ||
            pendingCharacteristicWrites.keys.any { it.startsWith(prefix) } ||
            pendingDescriptorReads.keys.any { it.startsWith(prefix) } ||
            pendingDescriptorWrites.keys.any { it.startsWith(prefix) } ||
            pendingNotificationWrites.keys.any { it.startsWith(prefix) } ||
            pendingRssiReads.containsKey(deviceId) ||
            pendingMtuRequests.containsKey(deviceId) ||
            pendingPhyReads.containsKey(deviceId)
    }

    private fun failPendingGattOperations(
        deviceId: String,
        code: String,
        message: String,
        details: Any? = null,
    ) {
        val prefix = "$deviceId|"
        failGattResults("discoverServices", pendingServiceDiscoveries, { it == deviceId }, code, message, details)
        failGattResults("readCharacteristic", pendingCharacteristicReads, { it.startsWith(prefix) }, code, message, details)
        failGattResults("writeCharacteristic", pendingCharacteristicWrites, { it.startsWith(prefix) }, code, message, details)
        failGattResults("readDescriptor", pendingDescriptorReads, { it.startsWith(prefix) }, code, message, details)
        failGattResults("writeDescriptor", pendingDescriptorWrites, { it.startsWith(prefix) }, code, message, details)
        failGattResults("setCharacteristicNotification", pendingNotificationWrites, { it.startsWith(prefix) }, code, message, details)
        failGattResults("readRssi", pendingRssiReads, { it == deviceId }, code, message, details)
        failGattResults("requestMtu", pendingMtuRequests, { it == deviceId }, code, message, details)
        failGattResults("readPhy", pendingPhyReads, { it == deviceId }, code, message, details)
    }

    private fun failAllPendingGattOperations(
        code: String,
        message: String,
    ) {
        pendingConnectResults.values.toList().forEach { it.error(code, message, null) }
        pendingConnectResults.clear()
        pendingConnectTimeouts.values.forEach(mainHandler::removeCallbacks)
        pendingConnectTimeouts.clear()
        failGattResults("discoverServices", pendingServiceDiscoveries, { true }, code, message, null)
        failGattResults("readCharacteristic", pendingCharacteristicReads, { true }, code, message, null)
        failGattResults("writeCharacteristic", pendingCharacteristicWrites, { true }, code, message, null)
        failGattResults("readDescriptor", pendingDescriptorReads, { true }, code, message, null)
        failGattResults("writeDescriptor", pendingDescriptorWrites, { true }, code, message, null)
        failGattResults("setCharacteristicNotification", pendingNotificationWrites, { true }, code, message, null)
        failGattResults("readRssi", pendingRssiReads, { true }, code, message, null)
        failGattResults("requestMtu", pendingMtuRequests, { true }, code, message, null)
        failGattResults("readPhy", pendingPhyReads, { true }, code, message, null)
    }

    private fun failGattResults(
        operation: String,
        pendingResults: MutableMap<String, Result>,
        matches: (String) -> Boolean,
        code: String,
        message: String,
        details: Any?,
    ) {
        pendingResults.keys.filter(matches).toList().forEach { key ->
            takeGattOperation(operation, key, pendingResults)?.error(code, message, details)
        }
    }

    private fun gattOperationId(
        operation: String,
        key: String,
    ): String = "$operation|$key"

    private fun handleCharacteristicRead(
        deviceId: String,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ) {
        val key = characteristicKey(deviceId, characteristic.service.uuid.toString(), characteristic.uuid.toString())
        val result = takeGattOperation("readCharacteristic", key, pendingCharacteristicReads) ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) {
            result.success(value)
            sendCharacteristicValue(deviceId, characteristic, value)
        } else {
            result.error("read_failed", "Characteristic read failed with status $status.", status)
        }
    }

    private fun handleCharacteristicChanged(
        deviceId: String,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        sendCharacteristicValue(deviceId, characteristic, value)
    }

    private fun handleDescriptorRead(
        deviceId: String,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
        status: Int,
    ) {
        val characteristic = descriptor.characteristic
        val key = descriptorKey(deviceId, characteristic.service.uuid.toString(), characteristic.uuid.toString(), descriptor.uuid.toString())
        val result = takeGattOperation("readDescriptor", key, pendingDescriptorReads) ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) {
            result.success(value)
            sendDescriptorValue(deviceId, descriptor, value)
        } else {
            result.error("descriptor_read_failed", "Descriptor read failed with status $status.", status)
        }
    }

    private fun handleDescriptorWrite(
        deviceId: String,
        descriptor: BluetoothGattDescriptor,
        status: Int,
    ) {
        val characteristic = descriptor.characteristic
        val descriptorKey = descriptorKey(deviceId, characteristic.service.uuid.toString(), characteristic.uuid.toString(), descriptor.uuid.toString())
        val characteristicKey = characteristicKey(deviceId, characteristic.service.uuid.toString(), characteristic.uuid.toString())
        val descriptorResult = takeGattOperation("writeDescriptor", descriptorKey, pendingDescriptorWrites)
        val notificationResult = if (descriptorResult == null) {
            takeGattOperation("setCharacteristicNotification", characteristicKey, pendingNotificationWrites)
        } else {
            null
        }
        val result = descriptorResult ?: notificationResult ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) {
            result.success(null)
        } else {
            val code = if (notificationResult != null) "notification_failed" else "descriptor_write_failed"
            result.error(code, "Descriptor write failed with status $status.", status)
        }
    }

    private fun sendCharacteristicValue(
        deviceId: String,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        sendEvent(
            mapOf(
                "type" to "characteristicValue",
                "deviceId" to deviceId,
                "serviceUuid" to characteristic.service.uuid.toString(),
                "characteristicUuid" to characteristic.uuid.toString(),
                "value" to value,
            ),
        )
    }

    private fun sendDescriptorValue(
        deviceId: String,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ) {
        val characteristic = descriptor.characteristic
        sendEvent(
            mapOf(
                "type" to "descriptorValue",
                "deviceId" to deviceId,
                "serviceUuid" to characteristic.service.uuid.toString(),
                "characteristicUuid" to characteristic.uuid.toString(),
                "descriptorUuid" to descriptor.uuid.toString(),
                "value" to value,
            ),
        )
    }

    private fun sendConnectionState(
        deviceId: String,
        state: String,
        status: Int?,
    ) {
        sendEvent(
            mapOf(
                "type" to "connectionState",
                "deviceId" to deviceId,
                "state" to state,
                "status" to status,
            ).withoutNullValues(),
        )
    }

    private fun sendScanState(
        state: String,
        reason: String? = null,
    ) {
        sendEvent(
            mapOf(
                "type" to "scanState",
                "state" to state,
                "reason" to reason,
            ).withoutNullValues(),
        )
    }

    private fun sendPhyEvent(
        deviceId: String,
        txPhy: Int,
        rxPhy: Int,
        status: Int,
    ) {
        sendEvent(phyEventMap(deviceId, txPhy, rxPhy, status))
    }

    private fun phyEventMap(
        deviceId: String,
        txPhy: Int,
        rxPhy: Int,
        status: Int,
    ): Map<String, Any?> {
        return mapOf(
            "type" to "phy",
            "deviceId" to deviceId,
            "txPhy" to phyString(txPhy),
            "rxPhy" to phyString(rxPhy),
            "status" to status,
        )
    }

    private fun androidPhy(value: String?): Int {
        return when (value) {
            "le1m" -> BluetoothDevice.PHY_LE_1M
            "le2m" -> BluetoothDevice.PHY_LE_2M
            "leCoded" -> BluetoothDevice.PHY_LE_CODED
            else -> throw IllegalArgumentException("PHY must be le1m, le2m, or leCoded.")
        }
    }

    private fun phyString(value: Int): String {
        return when (value) {
            BluetoothDevice.PHY_LE_1M -> "le1m"
            BluetoothDevice.PHY_LE_2M -> "le2m"
            BluetoothDevice.PHY_LE_CODED -> "leCoded"
            else -> "unknown"
        }
    }

    private fun lastKnownMtu(deviceId: String): Int {
        return knownMtus[deviceId] ?: 23
    }

    private fun clearConnectTimeout(deviceId: String) {
        pendingConnectTimeouts.remove(deviceId)?.let { mainHandler.removeCallbacks(it) }
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt(
        deviceId: String,
        expectedGatt: BluetoothGatt? = null,
    ) {
        val currentGatt = gatts[deviceId]
        if (expectedGatt != null && currentGatt !== expectedGatt) return
        clearConnectTimeout(deviceId)
        runCatching { gatts.remove(deviceId)?.close() }
        knownMtus.remove(deviceId)
    }

    @SuppressLint("MissingPermission")
    private fun closeAllGatts() {
        gatts.keys.toList().forEach { closeGatt(it) }
        connectionStates.clear()
    }

    private fun isPeripheralSupported(): Boolean {
        val adapter = adapter ?: return false
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
            adapter.isMultipleAdvertisementSupported
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasAdvertisePermission()) {
            result.error("permission_denied", "BLUETOOTH_ADVERTISE permission is required.", null)
            return
        }
        val adapter = adapter
        if (adapter == null) {
            result.error("unsupported", "Bluetooth is not supported on this device.", null)
            return
        }
        if (hasConnectPermission() && !adapter.isEnabled) {
            result.error("bluetooth_unavailable", "Bluetooth is not powered on.", currentAdapterStateString())
            return
        }
        val advertiser = adapter.bluetoothLeAdvertiser
        if (advertiser == null) {
            result.error("unsupported", "BLE advertising is not supported on this device.", null)
            return
        }
        if (pendingAdvertiseResult != null) {
            result.error("operation_in_progress", "An advertising request is already in progress.", null)
            return
        }
        stopAdvertisingInternal()
        val rawArguments = call.arguments
        require(rawArguments == null || rawArguments is Map<*, *>) { "arguments must be a Map." }
        val args = rawArguments ?: emptyMap<String, Any?>()
        val settings = advertisingSettings(optionalMapValue(args, "settings"))
        val advertiseData = advertiseData(optionalMapValue(args, "advertisementData"))
        val scanResponse = optionalMapValue(args, "scanResponse")?.let(::advertiseData)
        pendingAdvertiseResult = result
        advertiseCallback =
            object : AdvertiseCallback() {
                override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                    runOnMainThread {
                        if (advertiseCallback !== this) return@runOnMainThread
                        pendingAdvertiseTimeout?.let(mainHandler::removeCallbacks)
                        pendingAdvertiseTimeout = null
                        pendingAdvertiseResult?.success(null)
                        pendingAdvertiseResult = null
                        sendEvent(mapOf("type" to "advertisingState", "isAdvertising" to true))
                    }
                }

                override fun onStartFailure(errorCode: Int) {
                    runOnMainThread {
                        if (advertiseCallback !== this) return@runOnMainThread
                        pendingAdvertiseTimeout?.let(mainHandler::removeCallbacks)
                        pendingAdvertiseTimeout = null
                        pendingAdvertiseResult?.error("advertising_failed", "Advertising failed with code $errorCode.", errorCode)
                        pendingAdvertiseResult = null
                        advertiseCallback = null
                        sendEvent(
                            mapOf(
                                "type" to "advertisingState",
                                "isAdvertising" to false,
                                "errorCode" to errorCode,
                                "message" to "Advertising failed with Android error code $errorCode.",
                            ),
                        )
                    }
                }
            }
        try {
            advertiser.startAdvertising(settings, advertiseData, scanResponse, advertiseCallback)
        } catch (error: Exception) {
            advertiseCallback = null
            pendingAdvertiseResult = null
            throw error
        }
        val timeout = Runnable {
            if (pendingAdvertiseResult != null) {
                stopAdvertisingInternal("advertising_timeout", "Timed out while starting BLE advertising.")
            }
        }
        pendingAdvertiseTimeout = timeout
        mainHandler.postDelayed(timeout, ADVERTISE_START_TIMEOUT_MS)
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertisingInternal(
        cancellationCode: String = "advertising_cancelled",
        cancellationMessage: String = "Advertising start was cancelled.",
    ) {
        advertiseCallback?.let { callback ->
            runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(callback) }
        }
        advertiseCallback = null
        pendingAdvertiseTimeout?.let(mainHandler::removeCallbacks)
        pendingAdvertiseTimeout = null
        pendingAdvertiseResult?.error(cancellationCode, cancellationMessage, null)
        pendingAdvertiseResult = null
        sendEvent(mapOf("type" to "advertisingState", "isAdvertising" to false))
    }

    private fun advertisingSettings(raw: Map<*, *>?): AdvertiseSettings {
        val modeName = optionalMapString(raw, "mode")
        val mode =
            when (modeName) {
                "lowPower" -> AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
                "lowLatency" -> AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                "balanced", null -> AdvertiseSettings.ADVERTISE_MODE_BALANCED
                else -> throw IllegalArgumentException("settings.mode must be lowPower, balanced, or lowLatency.")
            }
        val txPowerName = optionalMapString(raw, "txPowerLevel")
        val txPower =
            when (txPowerName) {
                "ultraLow" -> AdvertiseSettings.ADVERTISE_TX_POWER_ULTRA_LOW
                "low" -> AdvertiseSettings.ADVERTISE_TX_POWER_LOW
                "high" -> AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
                "medium", null -> AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
                else -> throw IllegalArgumentException("settings.txPowerLevel must be ultraLow, low, medium, or high.")
            }
        val timeoutMs = optionalMapInt(raw, "timeoutMs") ?: 0
        require(timeoutMs in 0..MAX_ADVERTISE_TIMEOUT_MS) {
            "settings.timeoutMs must be between 0 and $MAX_ADVERTISE_TIMEOUT_MS."
        }
        return AdvertiseSettings.Builder()
            .setAdvertiseMode(mode)
            .setTxPowerLevel(txPower)
            .setConnectable(optionalMapBoolean(raw, "connectable") ?: true)
            .setTimeout(timeoutMs)
            .build()
    }

    private fun advertiseData(raw: Map<*, *>?): AdvertiseData {
        val builder = AdvertiseData.Builder()
            .setIncludeDeviceName(optionalMapBoolean(raw, "includeDeviceName") ?: false)
            .setIncludeTxPowerLevel(optionalMapBoolean(raw, "includeTxPowerLevel") ?: false)
        optionalMapList(raw, "serviceUuids").forEachIndexed { index, uuid ->
            require(uuid is String && uuid.isNotBlank()) { "serviceUuids[$index] must be a non-blank String." }
            builder.addServiceUuid(ParcelUuid(normalizeUuid(uuid)))
        }
        optionalMapValue(raw, "manufacturerData")?.forEach { (key, value) ->
            val id = key.toString().toIntOrNull()
            require(id != null && id in 0..0xFFFF) { "manufacturerData contains an invalid company identifier." }
            builder.addManufacturerData(id, decodeBluetoothBytes(value, "manufacturerData[$id]"))
        }
        optionalMapValue(raw, "serviceData")?.forEach { (key, value) ->
            require(key is String && key.isNotBlank()) { "serviceData keys must be non-blank UUID Strings." }
            builder.addServiceData(
                ParcelUuid(normalizeUuid(key)),
                decodeBluetoothBytes(value, "serviceData[$key]"),
            )
        }
        return builder.build()
    }

    @SuppressLint("MissingPermission")
    private fun setGattServerServices(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        if (pendingGattServerServicesResult != null) {
            result.error("operation_in_progress", "GATT services are already being registered.", null)
            return
        }
        val rawServices = call.argument<Any?>("services")
            ?: throw IllegalArgumentException("services is required.")
        require(rawServices is List<*>) { "services must be a List." }
        val characteristicValues = mutableMapOf<String, ByteArray>()
        val descriptorValues = mutableMapOf<String, ByteArray>()
        val services = rawServices.mapIndexed { index, item ->
            val serviceMap = item as? Map<*, *>
                ?: throw IllegalArgumentException("services[$index] must be a Map.")
            localGattService(serviceMap, characteristicValues, descriptorValues)
        }
        require(services.map { it.uuid }.toSet().size == services.size) {
            "services must not contain duplicate UUIDs."
        }
        wireIncludedServices(rawServices, services)
        // Included services must be registered before the services that refer
        // to them so Android can resolve their assigned instance IDs.
        val orderedServices = orderServicesByIncludedDependency(services)

        val server = ensureGattServer() ?: return result.error("unsupported", "Unable to open a GATT server.", null)
        server.clearServices()
        localCharacteristicValues.clear()
        localCharacteristicValues.putAll(characteristicValues)
        localDescriptorValues.clear()
        localDescriptorValues.putAll(descriptorValues)
        preparedGattServerWrites.clear()
        subscribedGattServerDevices.clear()

        if (services.isEmpty()) {
            result.success(null)
            return
        }
        pendingGattServerServices = ArrayDeque(orderedServices)
        pendingGattServerServicesResult = result
        addNextGattServerService()
    }

    private fun wireIncludedServices(
        rawServices: List<*>,
        services: List<BluetoothGattService>,
    ) {
        val servicesByUuid = services.associateBy { it.uuid }
        rawServices.forEachIndexed { index, item ->
            val serviceMap = item as? Map<*, *>
                ?: throw IllegalArgumentException("services[$index] must be a Map.")
            val service = services[index]
            optionalMapList(serviceMap, "includedServices").forEachIndexed { includedIndex, includedValue ->
                require(includedValue is String && includedValue.isNotBlank()) {
                    "services[$index].includedServices[$includedIndex] must be a non-blank String."
                }
                val includedUuid = normalizeUuid(includedValue)
                require(includedUuid != service.uuid) {
                    "services[$index].includedServices[$includedIndex] must not reference its parent service."
                }
                val includedService = servicesByUuid[includedUuid]
                    ?: throw IllegalArgumentException(
                        "services[$index].includedServices[$includedIndex] references an unknown service UUID.",
                    )
                // BluetoothGattService.addService() is the public API for
                // adding included services to a local service.
                require(service.addService(includedService)) {
                    "services[$index] contains a duplicate or invalid included service ${includedUuid}."
                }
            }
        }
    }

    private fun orderServicesByIncludedDependency(
        services: List<BluetoothGattService>,
    ): List<BluetoothGattService> {
        val visiting = mutableSetOf<UUID>()
        val visited = mutableSetOf<UUID>()
        val ordered = mutableListOf<BluetoothGattService>()

        fun visit(service: BluetoothGattService) {
            if (visited.contains(service.uuid)) return
            require(visiting.add(service.uuid)) {
                "includedServices must not contain a dependency cycle at ${service.uuid}."
            }
            service.includedServices.forEach(::visit)
            visiting.remove(service.uuid)
            visited.add(service.uuid)
            ordered.add(service)
        }

        services.forEach(::visit)
        return ordered
    }

    @SuppressLint("MissingPermission")
    private fun addNextGattServerService() {
        val result = pendingGattServerServicesResult ?: return
        val service = pendingGattServerServices.pollFirst()
        if (service == null) {
            pendingGattServerService = null
            pendingGattServerServicesResult = null
            result.success(null)
            return
        }
        val server = gattServer
        val started = server != null && runCatching { server.addService(service) }.getOrDefault(false)
        if (!started) {
            failGattServerServiceRegistration(
                "gatt_service_registration_failed",
                "Android rejected GATT service ${service.uuid}.",
            )
            return
        }
        pendingGattServerService = service
        val timeout = Runnable {
            if (pendingGattServerService === service) {
                failGattServerServiceRegistration(
                    "gatt_service_registration_timeout",
                    "Timed out while registering GATT service ${service.uuid}.",
                )
            }
        }
        pendingGattServerServiceTimeout = timeout
        mainHandler.postDelayed(timeout, GATT_OPERATION_TIMEOUT_MS)
    }

    private fun cancelGattServerServiceRegistration(
        code: String,
        message: String,
    ) {
        pendingGattServerServiceTimeout?.let { mainHandler.removeCallbacks(it) }
        pendingGattServerServiceTimeout = null
        pendingGattServerServices.clear()
        pendingGattServerService = null
        pendingGattServerServicesResult?.error(code, message, null)
        pendingGattServerServicesResult = null
    }

    @SuppressLint("MissingPermission")
    private fun failGattServerServiceRegistration(
        code: String,
        message: String,
    ) {
        runCatching { gattServer?.clearServices() }
        localCharacteristicValues.clear()
        localDescriptorValues.clear()
        preparedGattServerWrites.clear()
        subscribedGattServerDevices.clear()
        cancelGattServerServiceRegistration(code, message)
    }

    @SuppressLint("MissingPermission")
    private fun clearGattServerServices(result: Result) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        cancelGattServerServiceRegistration("services_cleared", "GATT services were cleared before registration completed.")
        gattServer?.clearServices()
        localCharacteristicValues.clear()
        localDescriptorValues.clear()
        preparedGattServerWrites.clear()
        subscribedGattServerDevices.clear()
        result.success(null)
    }

    @SuppressLint("MissingPermission")
    private fun ensureGattServer(): BluetoothGattServer? {
        if (gattServer == null) {
            gattServer = bluetoothManager?.openGattServer(context, createGattServerCallback())
        }
        return gattServer
    }

    @SuppressLint("MissingPermission")
    private fun closeGattServer() {
        runCatching { gattServer?.close() }
        gattServer = null
        localCharacteristicValues.clear()
        localDescriptorValues.clear()
        preparedGattServerWrites.clear()
        subscribedGattServerDevices.clear()
    }

    private fun localGattService(
        map: Map<*, *>,
        characteristicValues: MutableMap<String, ByteArray>,
        descriptorValues: MutableMap<String, ByteArray>,
    ): BluetoothGattService {
        val serviceUuid = normalizeUuid(requiredMapString(map, "uuid", "service"))
        val type = if (optionalMapBoolean(map, "isPrimary") == false) {
            BluetoothGattService.SERVICE_TYPE_SECONDARY
        } else {
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        }
        val service = BluetoothGattService(serviceUuid, type)
        val characteristics = optionalMapList(map, "characteristics")
        characteristics.forEachIndexed { index, item ->
            val characteristicMap = item as? Map<*, *>
                ?: throw IllegalArgumentException("service.characteristics[$index] must be a Map.")
            val characteristic = localGattCharacteristic(
                serviceUuid.toString(),
                characteristicMap,
                characteristicValues,
                descriptorValues,
            )
            require(service.addCharacteristic(characteristic)) {
                "service ${service.uuid} contains duplicate characteristic ${characteristic.uuid}."
            }
        }
        return service
    }

    @Suppress("DEPRECATION")
    private fun localGattCharacteristic(
        serviceUuid: String,
        map: Map<*, *>,
        characteristicValues: MutableMap<String, ByteArray>,
        descriptorValues: MutableMap<String, ByteArray>,
    ): BluetoothGattCharacteristic {
        val uuid = normalizeUuid(requiredMapString(map, "uuid", "characteristic"))
        val properties = androidCharacteristicProperties(optionalMapList(map, "properties"))
        val permissions = androidAttributePermissions(optionalMapList(map, "permissions"))
        val characteristic = BluetoothGattCharacteristic(uuid, properties, permissions)
        val value = optionalInitialByteArray(map["value"], "characteristic.value")
        characteristicValues[characteristicKey("local", serviceUuid, uuid.toString())] = value
        @Suppress("DEPRECATION")
        characteristic.value = value.copyOf()
        val descriptors = optionalMapList(map, "descriptors")
        val descriptorUuids = mutableSetOf<UUID>()
        descriptors.forEachIndexed { index, item ->
            val descriptorMap = item as? Map<*, *>
                ?: throw IllegalArgumentException("characteristic.descriptors[$index] must be a Map.")
            val descriptorUuid = normalizeUuid(requiredMapString(descriptorMap, "uuid", "descriptor"))
            require(descriptorUuids.add(descriptorUuid)) {
                "characteristic $uuid contains duplicate descriptor $descriptorUuid."
            }
            val descriptor = BluetoothGattDescriptor(
                descriptorUuid,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            )
            @Suppress("DEPRECATION")
            descriptor.value = optionalInitialByteArray(descriptorMap["value"], "descriptor.value")
            descriptorValues[descriptorKey("local", serviceUuid, uuid.toString(), descriptorUuid.toString())] =
                descriptor.value?.copyOf() ?: ByteArray(0)
            require(characteristic.addDescriptor(descriptor)) {
                "characteristic $uuid contains duplicate descriptor $descriptorUuid."
            }
        }

        // Android does not synthesize the Client Characteristic Configuration
        // Descriptor for local GATT servers. Without 0x2902, centrals cannot
        // subscribe even when PROPERTY_NOTIFY/PROPERTY_INDICATE is advertised.
        val supportsSubscriptions = properties and (
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                BluetoothGattCharacteristic.PROPERTY_INDICATE
            ) != 0
        if (supportsSubscriptions && CCCD_UUID !in descriptorUuids) {
            val cccd = BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            )
            // Both notification and indication bits start disabled.
            @Suppress("DEPRECATION")
            cccd.value = ByteArray(2)
            descriptorValues[descriptorKey("local", serviceUuid, uuid.toString(), CCCD_UUID.toString())] =
                ByteArray(2)
            require(characteristic.addDescriptor(cccd)) {
                "characteristic $uuid could not add its CCC descriptor."
            }
        }
        return characteristic
    }

    private fun androidCharacteristicProperties(raw: List<*>?): Int {
        var value = 0
        val names = raw?.map { it.toString() } ?: emptyList()
        require(names.all { it in CHARACTERISTIC_PROPERTIES }) {
            "properties contains an unsupported characteristic property."
        }
        if ("broadcast" in names) value = value or BluetoothGattCharacteristic.PROPERTY_BROADCAST
        if ("read" in names) value = value or BluetoothGattCharacteristic.PROPERTY_READ
        if ("writeWithoutResponse" in names) value = value or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        if ("write" in names) value = value or BluetoothGattCharacteristic.PROPERTY_WRITE
        if ("notify" in names) value = value or BluetoothGattCharacteristic.PROPERTY_NOTIFY
        if ("indicate" in names) value = value or BluetoothGattCharacteristic.PROPERTY_INDICATE
        if ("authenticatedSignedWrites" in names) value = value or BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE
        if ("extendedProperties" in names) value = value or BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS
        return value
    }

    private fun androidAttributePermissions(raw: List<*>?): Int {
        var value = 0
        val names = raw?.map { it.toString() } ?: emptyList()
        require(names.all { it in ATTRIBUTE_PERMISSIONS }) {
            "permissions contains an unsupported attribute permission."
        }
        if ("read" in names || names.isEmpty()) value = value or BluetoothGattCharacteristic.PERMISSION_READ
        if ("readEncrypted" in names) value = value or BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED
        if ("readEncryptedMitm" in names) value = value or BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED_MITM
        if ("write" in names || names.isEmpty()) value = value or BluetoothGattCharacteristic.PERMISSION_WRITE
        if ("writeEncrypted" in names) value = value or BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED
        if ("writeEncryptedMitm" in names) value = value or BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED_MITM
        if ("writeSigned" in names) value = value or BluetoothGattCharacteristic.PERMISSION_WRITE_SIGNED
        if ("writeSignedMitm" in names) value = value or BluetoothGattCharacteristic.PERMISSION_WRITE_SIGNED_MITM
        return value
    }

    private fun updateLocalCharacteristicValue(
        call: MethodCall,
        result: Result,
    ) {
        val serviceUuid = requiredStringArgument(call, "serviceUuid")
        val characteristicUuid = requiredStringArgument(call, "characteristicUuid")
        val value = requiredByteArrayArgument(call, "value")
        require(value.size <= 512) { "value must not exceed the 512-byte GATT attribute limit." }
        val characteristic = findLocalCharacteristic(serviceUuid, characteristicUuid)
            ?: return result.error("characteristic_not_found", "Local characteristic was not found.", null)
        localCharacteristicValues[characteristicKey("local", serviceUuid, characteristicUuid)] = value
        @Suppress("DEPRECATION")
        characteristic.value = value.copyOf()
        result.success(null)
    }

    @SuppressLint("MissingPermission")
    private fun notifyGattServerCharacteristic(
        call: MethodCall,
        result: Result,
    ) {
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        val serviceUuid = requiredStringArgument(call, "serviceUuid")
        val characteristicUuid = requiredStringArgument(call, "characteristicUuid")
        val characteristic = findLocalCharacteristic(serviceUuid, characteristicUuid)
            ?: return result.error("characteristic_not_found", "Local characteristic was not found.", null)
        val value = requiredByteArrayArgument(call, "value")
        require(value.size <= 512) { "value must not exceed the 512-byte GATT attribute limit." }
        val confirm = optionalBooleanArgument(call, "confirm") ?: false
        val requiredProperty = if (confirm) {
            BluetoothGattCharacteristic.PROPERTY_INDICATE
        } else {
            BluetoothGattCharacteristic.PROPERTY_NOTIFY
        }
        if (characteristic.properties and requiredProperty == 0) {
            result.error(
                "notification_not_supported",
                if (confirm) "Characteristic does not support indications." else "Characteristic does not support notifications.",
                null,
            )
            return
        }
        @Suppress("DEPRECATION")
        characteristic.value = value.copyOf()
        localCharacteristicValues[characteristicKey("local", serviceUuid, characteristicUuid)] = value
        val server = gattServer ?: return result.error("gatt_server_unavailable", "GATT server is not open.", null)
        val deviceId = optionalStringArgument(call, "deviceId")
        val subscriptionKey = characteristicKey("local", serviceUuid, characteristicUuid)
        val subscribedDeviceIds = subscribedGattServerDevices[subscriptionKey].orEmpty()
        val connectedDevices = bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT_SERVER).orEmpty()
        val devices = if (deviceId == null) {
            connectedDevices.filter { it.address in subscribedDeviceIds }
        } else {
            connectedDevices.filter { it.address == deviceId && it.address in subscribedDeviceIds }
        }
        val sent = devices.map { device ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(device, characteristic, confirm, value) == ANDROID_STATUS_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                server.notifyCharacteristicChanged(device, characteristic, confirm)
            }
        }
        result.success(sent.any { it })
    }

    private fun findLocalCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
    ): BluetoothGattCharacteristic? {
        return gattServer
            ?.getService(normalizeUuid(serviceUuid))
            ?.getCharacteristic(normalizeUuid(characteristicUuid))
    }

    @SuppressLint("MissingPermission")
    private fun createGattServerCallback(): BluetoothGattServerCallback {
        return object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(
                device: BluetoothDevice,
                status: Int,
                newState: Int,
            ) {
                runOnMainThread {
                    if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        subscribedGattServerDevices.values.forEach { it.remove(device.address) }
                        preparedGattServerWrites.keys
                            .filter { it.startsWith("${device.address}|") }
                            .toList()
                            .forEach(preparedGattServerWrites::remove)
                    }
                    sendEvent(
                        mapOf(
                            "type" to "gattServerRequest",
                            "event" to "connectionState",
                            "deviceId" to device.address,
                            "state" to connectionStateString(newState),
                            "status" to status,
                        ),
                    )
                }
            }

            override fun onServiceAdded(
                status: Int,
                service: BluetoothGattService,
            ) {
                runOnMainThread { handleGattServerServiceAdded(status, service) }
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic,
            ) {
                runOnMainThread {
                    val key = characteristicKey("local", characteristic.service.uuid.toString(), characteristic.uuid.toString())
                    handleGattServerRead(device, requestId, offset, characteristic, null, localCharacteristicValues[key] ?: ByteArray(0))
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray,
            ) {
                val copiedValue = value.copyOf()
                runOnMainThread {
                    handleGattServerWrite(
                        device,
                        requestId,
                        characteristic,
                        null,
                        preparedWrite,
                        responseNeeded,
                        offset,
                        copiedValue,
                    )
                }
            }

            override fun onDescriptorReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                descriptor: BluetoothGattDescriptor,
            ) {
                runOnMainThread {
                    val characteristic = descriptor.characteristic
                    val key = descriptorKey("local", characteristic.service.uuid.toString(), characteristic.uuid.toString(), descriptor.uuid.toString())
                    handleGattServerRead(device, requestId, offset, characteristic, descriptor, localDescriptorValues[key] ?: ByteArray(0))
                }
            }

            override fun onDescriptorWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                descriptor: BluetoothGattDescriptor,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray,
            ) {
                val copiedValue = value.copyOf()
                runOnMainThread {
                    handleGattServerWrite(
                        device,
                        requestId,
                        descriptor.characteristic,
                        descriptor,
                        preparedWrite,
                        responseNeeded,
                        offset,
                        copiedValue,
                    )
                }
            }

            override fun onExecuteWrite(
                device: BluetoothDevice,
                requestId: Int,
                execute: Boolean,
            ) {
                runOnMainThread { handleGattServerExecuteWrite(device, requestId, execute) }
            }

            override fun onNotificationSent(
                device: BluetoothDevice,
                status: Int,
            ) {
                runOnMainThread {
                    sendEvent(
                        mapOf(
                            "type" to "gattServerRequest",
                            "event" to "notificationSent",
                            "deviceId" to device.address,
                            "status" to status,
                        ),
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleGattServerServiceAdded(
        status: Int,
        service: BluetoothGattService,
    ) {
        sendEvent(
            mapOf(
                "type" to "gattServerRequest",
                "event" to "serviceAdded",
                "serviceUuid" to service.uuid.toString(),
                "status" to status,
            ),
        )
        val expectedService = pendingGattServerService ?: return
        if (expectedService.uuid != service.uuid) return
        pendingGattServerServiceTimeout?.let { mainHandler.removeCallbacks(it) }
        pendingGattServerServiceTimeout = null
        pendingGattServerService = null
        if (status == BluetoothGatt.GATT_SUCCESS) {
            addNextGattServerService()
        } else {
            failGattServerServiceRegistration(
                "gatt_service_registration_failed",
                "GATT service ${service.uuid} failed with status $status.",
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleGattServerRead(
        device: BluetoothDevice,
        requestId: Int,
        offset: Int,
        characteristic: BluetoothGattCharacteristic,
        descriptor: BluetoothGattDescriptor?,
        value: ByteArray,
    ) {
        val validOffset = offset in 0..value.size
        val status = if (validOffset) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_INVALID_OFFSET
        val response = if (validOffset) value.copyOfRange(offset, value.size) else ByteArray(0)
        gattServer?.sendResponse(device, requestId, status, offset.coerceAtLeast(0), response)
        sendGattServerRequest(
            if (descriptor == null) "characteristicRead" else "descriptorRead",
            device,
            requestId,
            offset,
            characteristic,
            descriptor,
            response,
            false,
            true,
        )
    }

    @SuppressLint("MissingPermission")
    private fun handleGattServerWrite(
        device: BluetoothDevice,
        requestId: Int,
        characteristic: BluetoothGattCharacteristic,
        descriptor: BluetoothGattDescriptor?,
        preparedWrite: Boolean,
        responseNeeded: Boolean,
        offset: Int,
        value: ByteArray,
    ) {
        val localKey = if (descriptor == null) {
            characteristicKey("local", characteristic.service.uuid.toString(), characteristic.uuid.toString())
        } else {
            descriptorKey(
                "local",
                characteristic.service.uuid.toString(),
                characteristic.uuid.toString(),
                descriptor.uuid.toString(),
            )
        }
        val pendingKey = "${device.address}|${if (descriptor == null) "characteristic" else "descriptor"}|$localKey"
        val liveValue = if (descriptor == null) {
            localCharacteristicValues[localKey] ?: ByteArray(0)
        } else {
            localDescriptorValues[localKey] ?: ByteArray(0)
        }
        val previousValue = preparedGattServerWrites[pendingKey]?.value
            ?: if (offset == 0) ByteArray(0) else liveValue

        var status = BluetoothGatt.GATT_SUCCESS
        val mergedValue = try {
            mergeBluetoothBytes(previousValue, offset, value)
        } catch (_: IllegalArgumentException) {
            status = BluetoothGatt.GATT_INVALID_OFFSET
            ByteArray(0)
        }
        if (status == BluetoothGatt.GATT_SUCCESS && descriptor?.uuid == CCCD_UUID && !isValidCccdValue(mergedValue)) {
            status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
        }

        if (status == BluetoothGatt.GATT_SUCCESS) {
            val write = PreparedGattServerWrite(characteristic, descriptor, localKey, mergedValue)
            if (preparedWrite) {
                preparedGattServerWrites[pendingKey] = write
            } else {
                commitGattServerWrite(device, write)
            }
        }
        if (responseNeeded) {
            gattServer?.sendResponse(
                device,
                requestId,
                status,
                offset.coerceAtLeast(0),
                if (status == BluetoothGatt.GATT_SUCCESS) value else ByteArray(0),
            )
        }
        sendGattServerRequest(
            if (descriptor == null) "characteristicWrite" else "descriptorWrite",
            device,
            requestId,
            offset,
            characteristic,
            descriptor,
            value,
            preparedWrite,
            responseNeeded,
        )
    }

    @SuppressLint("MissingPermission")
    private fun handleGattServerExecuteWrite(
        device: BluetoothDevice,
        requestId: Int,
        execute: Boolean,
    ) {
        val prefix = "${device.address}|"
        val writes = preparedGattServerWrites.entries.filter { it.key.startsWith(prefix) }
        if (execute) {
            writes.forEach { commitGattServerWrite(device, it.value) }
        }
        writes.map { it.key }.forEach(preparedGattServerWrites::remove)
        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, ByteArray(0))
        sendEvent(
            mapOf(
                "type" to "gattServerRequest",
                "event" to "executeWrite",
                "deviceId" to device.address,
                "requestId" to requestId,
                "preparedWrite" to true,
                "execute" to execute,
                "value" to ByteArray(0),
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun commitGattServerWrite(
        device: BluetoothDevice,
        write: PreparedGattServerWrite,
    ) {
        if (write.descriptor == null) {
            localCharacteristicValues[write.localKey] = write.value.copyOf()
            write.characteristic.value = write.value.copyOf()
        } else {
            localDescriptorValues[write.localKey] = write.value.copyOf()
            write.descriptor.value = write.value.copyOf()
            if (write.descriptor.uuid == CCCD_UUID) {
                updateGattServerSubscription(device, write.characteristic, write.value)
            }
        }
    }

    private fun updateGattServerSubscription(
        device: BluetoothDevice,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        val key = characteristicKey("local", characteristic.service.uuid.toString(), characteristic.uuid.toString())
        val subscribed = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
            value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
        val devices = subscribedGattServerDevices.getOrPut(key) { mutableSetOf() }
        if (subscribed) devices += device.address else devices -= device.address
        if (devices.isEmpty()) subscribedGattServerDevices.remove(key)
        sendEvent(
            mapOf(
                "type" to "gattServerRequest",
                "event" to if (subscribed) "subscribed" else "unsubscribed",
                "deviceId" to device.address,
                "serviceUuid" to characteristic.service.uuid.toString(),
                "characteristicUuid" to characteristic.uuid.toString(),
                "value" to value.copyOf(),
            ),
        )
    }

    private fun isValidCccdValue(value: ByteArray): Boolean {
        return value.contentEquals(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE) ||
            value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
            value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
    }

    private fun sendGattServerRequest(
        event: String,
        device: BluetoothDevice,
        requestId: Int,
        offset: Int,
        characteristic: BluetoothGattCharacteristic,
        descriptor: BluetoothGattDescriptor?,
        value: ByteArray,
        preparedWrite: Boolean,
        responseNeeded: Boolean,
    ) {
        sendEvent(
            mapOf(
                "type" to "gattServerRequest",
                "event" to event,
                "deviceId" to device.address,
                "serviceUuid" to characteristic.service.uuid.toString(),
                "characteristicUuid" to characteristic.uuid.toString(),
                "descriptorUuid" to descriptor?.uuid?.toString(),
                "requestId" to requestId,
                "offset" to offset,
                "value" to value,
                "preparedWrite" to preparedWrite,
                "responseNeeded" to responseNeeded,
            ).withoutNullValues(),
        )
    }

    @SuppressLint("MissingPermission")
    private fun connectClassic(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        val serviceUuid = normalizeUuid(requiredStringArgument(call, "serviceUuid"))
        val secure = optionalBooleanArgument(call, "secure") ?: true
        val timeoutMs = optionalLongArgument(call, "timeoutMs")
        require(timeoutMs == null || timeoutMs >= 0) { "timeoutMs must be greater than or equal to 0." }
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        val adapter = adapter ?: return result.error("unsupported", "Bluetooth is not supported.", null)
        if (!adapter.isEnabled) {
            result.error("bluetooth_unavailable", "Bluetooth is not powered on.", currentAdapterStateString())
            return
        }
        if (classicSockets.containsKey(deviceId)) {
            result.success(null)
            return
        }
        if (pendingClassicConnections.containsKey(deviceId)) {
            result.error("operation_in_progress", "A Classic connection is already in progress for this device.", null)
            return
        }
        val device = adapter.getRemoteDevice(deviceId)
        val socket = if (secure) {
            device.createRfcommSocketToServiceRecord(serviceUuid)
        } else {
            device.createInsecureRfcommSocketToServiceRecord(serviceUuid)
        }
        val operation = PendingClassicConnection(socket, result)
        pendingClassicConnections[deviceId] = operation
        timeoutMs?.takeIf { it > 0 }?.let { delayMs ->
            val timeout = Runnable {
                if (pendingClassicConnections.remove(deviceId, operation)) {
                    runCatching { socket.close() }
                    operation.result.error("classic_connect_timeout", "Classic connection timed out.", null)
                    sendClassicConnection(deviceId, "disconnected", "Connection timed out.")
                }
            }
            operation.timeoutRunnable = timeout
            mainHandler.postDelayed(timeout, delayMs)
        }
        sendClassicConnection(deviceId, "connecting", null)
        thread(name = "flutter-bt-classic-connect-$deviceId") {
            try {
                if (hasScanPermission()) adapter.cancelDiscovery()
                socket.connect()
                mainHandler.post {
                    if (!pendingClassicConnections.remove(deviceId, operation)) {
                        runCatching { socket.close() }
                        return@post
                    }
                    operation.timeoutRunnable?.let(mainHandler::removeCallbacks)
                    classicSockets.put(deviceId, socket)?.let { previous -> runCatching { previous.close() } }
                    operation.result.success(null)
                    sendClassicConnection(deviceId, "connected", null)
                    startClassicReadLoop(deviceId, socket)
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (pendingClassicConnections.remove(deviceId, operation)) {
                        operation.timeoutRunnable?.let(mainHandler::removeCallbacks)
                        runCatching { socket.close() }
                        operation.result.error("classic_connect_failed", error.message ?: "Classic connection failed.", null)
                        sendClassicConnection(deviceId, "disconnected", error.message)
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startClassicServer(
        call: MethodCall,
        result: Result,
    ) {
        val serviceUuid = normalizeUuid(requiredStringArgument(call, "serviceUuid"))
        val serviceName = optionalStringArgument(call, "serviceName") ?: "FlutterBluetoothPlugin"
        val secure = optionalBooleanArgument(call, "secure") ?: true
        if (!hasConnectPermission()) {
            result.error("permission_denied", "BLUETOOTH_CONNECT permission is required.", null)
            return
        }
        val adapter = adapter ?: return result.error("unsupported", "Bluetooth is not supported.", null)
        if (!adapter.isEnabled) {
            result.error("bluetooth_unavailable", "Bluetooth is not powered on.", currentAdapterStateString())
            return
        }
        stopClassicServerInternal()
        val serverSocket = if (secure) {
            adapter.listenUsingRfcommWithServiceRecord(serviceName, serviceUuid)
        } else {
            adapter.listenUsingInsecureRfcommWithServiceRecord(serviceName, serviceUuid)
        }
        classicServerSocket = serverSocket
        classicServerRunning = true
        thread(name = "flutter-bt-classic-server") {
            while (classicServerRunning && classicServerSocket === serverSocket) {
                try {
                    val socket = serverSocket.accept()
                    val deviceId = socket.remoteDevice.address
                    classicSockets.put(deviceId, socket)?.let { previous -> runCatching { previous.close() } }
                    sendClassicConnection(deviceId, "connected", null)
                    startClassicReadLoop(deviceId, socket)
                } catch (error: Exception) {
                    // The failed operation is server-socket acceptance, not a
                    // connection to a known remote device. Classic connection
                    // events require a non-empty deviceId, so there is no valid
                    // event to emit here.
                    break
                }
            }
        }
        result.success(null)
    }

    private fun stopClassicServerInternal() {
        classicServerRunning = false
        runCatching { classicServerSocket?.close() }
        classicServerSocket = null
    }

    private fun disconnectClassic(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        pendingClassicConnections.remove(deviceId)?.let { operation ->
            operation.timeoutRunnable?.let(mainHandler::removeCallbacks)
            runCatching { operation.socket.close() }
            operation.result.error("classic_connect_cancelled", "Classic connection was cancelled by disconnectClassic().", null)
            sendClassicConnection(deviceId, "disconnected", null)
        }
        closeClassicSocket(deviceId)
        result.success(null)
    }

    private fun writeClassic(
        call: MethodCall,
        result: Result,
    ) {
        val deviceId = requiredStringArgument(call, "deviceId")
        val value = requiredByteArrayArgument(call, "value")
        val socket = classicSockets[deviceId] ?: return result.error("not_connected", "Classic socket is not connected.", null)
        thread(name = "flutter-bt-classic-write-$deviceId") {
            try {
                synchronized(socket) {
                    socket.outputStream.write(value)
                    socket.outputStream.flush()
                }
                mainHandler.post { if (engineAttached) result.success(null) }
            } catch (error: Exception) {
                mainHandler.post {
                    if (engineAttached) result.error("classic_write_failed", error.message, null)
                }
                closeClassicSocket(deviceId, error.message)
            }
        }
    }

    private fun startClassicReadLoop(
        deviceId: String,
        socket: BluetoothSocket,
    ) {
        thread(name = "flutter-bt-classic-read-$deviceId") {
            val buffer = ByteArray(1024)
            var failure: String? = null
            try {
                while (classicSockets[deviceId] == socket) {
                    val count = socket.inputStream.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    sendEvent(mapOf("type" to "classicData", "deviceId" to deviceId, "value" to buffer.copyOf(count)))
                }
            } catch (error: Exception) {
                failure = error.message
            } finally {
                closeClassicSocket(deviceId, failure)
            }
        }
    }

    private fun sendClassicConnection(
        deviceId: String,
        state: String,
        error: String?,
    ) {
        sendEvent(
            mapOf(
                "type" to "classicConnection",
                "deviceId" to deviceId,
                "state" to state,
                "error" to error,
            ).withoutNullValues(),
        )
    }

    private fun closeClassicSocket(
        deviceId: String,
        error: String? = null,
    ) {
        val socket = classicSockets.remove(deviceId) ?: return
        runCatching { socket.close() }
        sendClassicConnection(deviceId, "disconnected", error)
    }

    private fun closeAllClassicSockets() {
        classicSockets.keys.toList().forEach { closeClassicSocket(it) }
    }

    private fun cancelAllPendingClassicConnections(
        code: String,
        message: String,
    ) {
        pendingClassicConnections.entries.toList().forEach { (deviceId, operation) ->
            if (pendingClassicConnections.remove(deviceId, operation)) {
                operation.timeoutRunnable?.let(mainHandler::removeCallbacks)
                runCatching { operation.socket.close() }
                operation.result.error(code, message, null)
            }
        }
    }

    private fun characteristicRequest(call: MethodCall): CharacteristicRequest? {
        val deviceId = requiredStringArgument(call, "deviceId")
        val serviceUuid = requiredStringArgument(call, "serviceUuid")
        val characteristicUuid = requiredStringArgument(call, "characteristicUuid")
        return CharacteristicRequest(deviceId, serviceUuid, characteristicUuid)
    }

    private fun descriptorRequest(call: MethodCall): DescriptorRequest? {
        val deviceId = requiredStringArgument(call, "deviceId")
        val serviceUuid = requiredStringArgument(call, "serviceUuid")
        val characteristicUuid = requiredStringArgument(call, "characteristicUuid")
        val descriptorUuid = requiredStringArgument(call, "descriptorUuid")
        return DescriptorRequest(deviceId, serviceUuid, characteristicUuid, descriptorUuid)
    }

    private fun findCharacteristic(
        gatt: BluetoothGatt,
        serviceUuid: String,
        characteristicUuid: String,
    ): BluetoothGattCharacteristic? {
        return gatt.getService(normalizeUuid(serviceUuid))?.getCharacteristic(normalizeUuid(characteristicUuid))
    }

    private fun findDescriptor(
        gatt: BluetoothGatt,
        request: DescriptorRequest,
    ): BluetoothGattDescriptor? {
        return findCharacteristic(gatt, request.serviceUuid, request.characteristicUuid)?.getDescriptor(normalizeUuid(request.descriptorUuid))
    }

    @SuppressLint("MissingPermission")
    private fun remoteDevice(call: MethodCall): BluetoothDevice? {
        val deviceId = requiredStringArgument(call, "deviceId")
        return adapter?.getRemoteDevice(deviceId)
    }

    @SuppressLint("MissingPermission")
    private fun deviceMap(
        device: BluetoothDevice,
        isConnected: Boolean = connectionStates[device.address] == "connected",
    ): Map<String, Any?> {
        return mapOf(
            "id" to device.address,
            "address" to device.address,
            "name" to device.safeName(),
            "type" to deviceTypeString(device.safeType()),
            "isConnected" to isConnected,
            "isBonded" to device.safeIsBonded(),
        ).withoutNullValues()
    }

    private fun deviceTypeString(type: Int): String {
        return when (type) {
            BluetoothDevice.DEVICE_TYPE_CLASSIC -> "classic"
            BluetoothDevice.DEVICE_TYPE_LE -> "ble"
            BluetoothDevice.DEVICE_TYPE_DUAL -> "dual"
            else -> "unknown"
        }
    }

    private fun bondStateString(state: Int): String {
        return when (state) {
            BluetoothDevice.BOND_NONE -> "none"
            BluetoothDevice.BOND_BONDING -> "bonding"
            BluetoothDevice.BOND_BONDED -> "bonded"
            else -> "unknown"
        }
    }

    private fun serviceMap(service: BluetoothGattService): Map<String, Any?> {
        return mapOf(
            "uuid" to service.uuid.toString(),
            "isPrimary" to (service.type == BluetoothGattService.SERVICE_TYPE_PRIMARY),
            "includedServices" to service.includedServices.map { it.uuid.toString() },
            "characteristics" to service.characteristics.map { characteristicMap(service, it) },
        )
    }

    @Suppress("DEPRECATION")
    private fun characteristicMap(
        service: BluetoothGattService,
        characteristic: BluetoothGattCharacteristic,
    ): Map<String, Any?> {
        return mapOf(
            "uuid" to characteristic.uuid.toString(),
            "serviceUuid" to service.uuid.toString(),
            "properties" to characteristicProperties(characteristic.properties),
            "permissions" to characteristicPermissions(characteristic.permissions),
            "value" to (characteristic.value?.copyOf() ?: ByteArray(0)),
            "descriptors" to characteristic.descriptors.map { descriptorMap(characteristic, it) },
        )
    }

    @Suppress("DEPRECATION")
    private fun descriptorMap(
        characteristic: BluetoothGattCharacteristic,
        descriptor: BluetoothGattDescriptor,
    ): Map<String, Any?> {
        return mapOf(
            "uuid" to descriptor.uuid.toString(),
            "characteristicUuid" to characteristic.uuid.toString(),
            "value" to (descriptor.value?.copyOf() ?: ByteArray(0)),
        )
    }

    private fun characteristicProperties(properties: Int): List<String> {
        val values = mutableListOf<String>()
        if (properties and BluetoothGattCharacteristic.PROPERTY_BROADCAST != 0) values += "broadcast"
        if (properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) values += "read"
        if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) values += "writeWithoutResponse"
        if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) values += "write"
        if (properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) values += "notify"
        if (properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) values += "indicate"
        if (properties and BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE != 0) values += "authenticatedSignedWrites"
        if (properties and BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS != 0) values += "extendedProperties"
        return values
    }

    private fun characteristicPermissions(permissions: Int): List<String> {
        val values = mutableListOf<String>()
        if (permissions and BluetoothGattCharacteristic.PERMISSION_READ != 0) values += "read"
        if (permissions and BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED != 0) values += "readEncrypted"
        if (permissions and BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED_MITM != 0) values += "readEncryptedMitm"
        if (permissions and BluetoothGattCharacteristic.PERMISSION_WRITE != 0) values += "write"
        if (permissions and BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED != 0) values += "writeEncrypted"
        if (permissions and BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED_MITM != 0) values += "writeEncryptedMitm"
        if (permissions and BluetoothGattCharacteristic.PERMISSION_WRITE_SIGNED != 0) values += "writeSigned"
        if (permissions and BluetoothGattCharacteristic.PERMISSION_WRITE_SIGNED_MITM != 0) values += "writeSignedMitm"
        return values
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        writeType: Int,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, value, writeType) == ANDROID_STATUS_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = value
            characteristic.writeType = writeType
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == ANDROID_STATUS_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    private fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun hasConnectPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasAdvertisePermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        receiverRegistered = true
    }

    private fun unregisterReceiver() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(receiver) }
        receiverRegistered = false
    }

    private fun sendEvent(event: Map<String, Any?>) {
        if (!engineAttached) return
        val payload = event.withoutNullValues()
        mainHandler.post { if (engineAttached) eventSink?.success(payload) }
    }

    private fun runOnMainThread(action: () -> Unit) {
        if (!engineAttached) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post { if (engineAttached) action() }
        }
    }

    private fun scanErrorMessage(errorCode: Int): String {
        return when (errorCode) {
            ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "BLE scan has already been started."
            ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "BLE scanner registration failed."
            ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "Android reported an internal BLE scan error."
            ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "The requested BLE scan is not supported."
            5 -> "BLE scan stopped because hardware resources are exhausted."
            6 -> "BLE scans are being started too frequently."
            else -> "BLE scan failed with Android error code $errorCode."
        }
    }

    private fun normalizeUuid(uuid: String): UUID {
        return normalizeBluetoothUuid(uuid)
    }

    private fun characteristicKey(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
    ): String {
        return listOf(deviceId, normalizeUuid(serviceUuid), normalizeUuid(characteristicUuid)).joinToString("|")
    }

    private fun descriptorKey(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
    ): String {
        return listOf(deviceId, normalizeUuid(serviceUuid), normalizeUuid(characteristicUuid), normalizeUuid(descriptorUuid)).joinToString("|")
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.safeName(): String? {
        return runCatching { name }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.safeType(): Int {
        return runCatching { type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.safeIsBonded(): Boolean {
        return runCatching { bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
    }

    private fun optionalInitialByteArray(
        value: Any?,
        name: String,
    ): ByteArray {
        val bytes = if (value == null) ByteArray(0) else decodeBluetoothBytes(value, name)
        require(bytes.size <= 512) { "$name must not exceed the 512-byte GATT attribute limit." }
        return bytes
    }

    private fun requiredByteArrayArgument(
        call: MethodCall,
        name: String,
    ): ByteArray {
        val value = call.argument<Any?>(name)
            ?: throw IllegalArgumentException("$name is required.")
        return decodeBluetoothBytes(value, name)
    }

    private fun requiredStringArgument(
        call: MethodCall,
        name: String,
    ): String {
        return optionalStringArgument(call, name)
            ?: throw IllegalArgumentException("$name is required.")
    }

    private fun optionalStringArgument(
        call: MethodCall,
        name: String,
    ): String? {
        val value = call.argument<Any?>(name) ?: return null
        require(value is String) { "$name must be a String." }
        require(value.isNotBlank()) { "$name must not be blank." }
        return value
    }

    private fun requiredBooleanArgument(
        call: MethodCall,
        name: String,
    ): Boolean {
        return optionalBooleanArgument(call, name)
            ?: throw IllegalArgumentException("$name is required.")
    }

    private fun optionalBooleanArgument(
        call: MethodCall,
        name: String,
    ): Boolean? {
        val value = call.argument<Any?>(name) ?: return null
        require(value is Boolean) { "$name must be a Boolean." }
        return value
    }

    private fun optionalLongArgument(
        call: MethodCall,
        name: String,
    ): Long? {
        val value = call.argument<Any?>(name) ?: return null
        require(value is Number) { "$name must be an integer." }
        val asLong = value.toLong()
        require(value.toDouble().isFinite() && value.toDouble() == asLong.toDouble()) {
            "$name must be an integer."
        }
        return asLong
    }

    private fun optionalIntArgument(
        call: MethodCall,
        name: String,
    ): Int? {
        val value = optionalLongArgument(call, name) ?: return null
        require(value in Int.MIN_VALUE..Int.MAX_VALUE) { "$name is outside the supported integer range." }
        return value.toInt()
    }

    private fun requiredIntArgument(
        call: MethodCall,
        name: String,
        minimum: Int,
        maximum: Int,
    ): Int {
        val value = optionalIntArgument(call, name)
            ?: throw IllegalArgumentException("$name is required.")
        require(value in minimum..maximum) { "$name must be between $minimum and $maximum." }
        return value
    }

    private fun stringListArgument(
        call: MethodCall,
        name: String,
    ): List<String> {
        val value = call.argument<Any?>(name) ?: return emptyList()
        require(value is List<*>) { "$name must be a List<String>." }
        return value.mapIndexed { index, item ->
            require(item is String && item.isNotBlank()) { "$name[$index] must be a non-blank String." }
            item
        }
    }

    private fun requiredStringListArgument(
        call: MethodCall,
        name: String,
    ): List<String> {
        require(call.argument<Any?>(name) != null) { "$name is required." }
        return stringListArgument(call, name)
    }

    private fun requiredMapString(
        map: Map<*, *>,
        name: String,
        owner: String,
    ): String {
        val value = map[name]
        require(value is String && value.isNotBlank()) { "$owner.$name must be a non-blank String." }
        return value
    }

    private fun optionalMapValue(
        map: Map<*, *>?,
        name: String,
    ): Map<*, *>? {
        val value = map?.get(name) ?: return null
        require(value is Map<*, *>) { "$name must be a Map." }
        return value
    }

    private fun optionalMapList(
        map: Map<*, *>?,
        name: String,
    ): List<*> {
        val value = map?.get(name) ?: return emptyList<Any?>()
        require(value is List<*>) { "$name must be a List." }
        return value
    }

    private fun optionalMapString(
        map: Map<*, *>?,
        name: String,
    ): String? {
        val value = map?.get(name) ?: return null
        require(value is String && value.isNotBlank()) { "$name must be a non-blank String." }
        return value
    }

    private fun optionalMapBoolean(
        map: Map<*, *>?,
        name: String,
    ): Boolean? {
        val value = map?.get(name) ?: return null
        require(value is Boolean) { "$name must be a Boolean." }
        return value
    }

    private fun optionalMapInt(
        map: Map<*, *>?,
        name: String,
    ): Int? {
        val value = map?.get(name) ?: return null
        require(value is Number) { "$name must be an integer." }
        val asLong = value.toLong()
        require(value.toDouble().isFinite() && value.toDouble() == asLong.toDouble()) {
            "$name must be an integer."
        }
        require(asLong in Int.MIN_VALUE..Int.MAX_VALUE) { "$name is outside the supported integer range." }
        return asLong.toInt()
    }

    private fun connectionStateString(state: Int): String {
        return when (state) {
            BluetoothProfile.STATE_CONNECTED -> "connected"
            BluetoothProfile.STATE_CONNECTING -> "connecting"
            BluetoothProfile.STATE_DISCONNECTING -> "disconnecting"
            BluetoothProfile.STATE_DISCONNECTED -> "disconnected"
            else -> "unknown"
        }
    }

    private fun <T> Map<String, T?>.withoutNullValues(): Map<String, T> {
        return entries.mapNotNull { entry -> entry.value?.let { entry.key to it } }.toMap()
    }

    private data class CharacteristicRequest(
        val deviceId: String,
        val serviceUuid: String,
        val characteristicUuid: String,
    )

    private data class DescriptorRequest(
        val deviceId: String,
        val serviceUuid: String,
        val characteristicUuid: String,
        val descriptorUuid: String,
    )

    private data class PreparedGattServerWrite(
        val characteristic: BluetoothGattCharacteristic,
        val descriptor: BluetoothGattDescriptor?,
        val localKey: String,
        val value: ByteArray,
    )

    private class PendingClassicConnection(
        val socket: BluetoothSocket,
        val result: Result,
    ) {
        var timeoutRunnable: Runnable? = null
    }

    companion object {
        private const val REQUEST_PERMISSIONS_CODE = 8711
        private const val REQUEST_ENABLE_CODE = 8712
        private const val PERMISSION_PREFERENCES = "flutter_bluetooth_plugin_permissions"
        private const val ANDROID_STATUS_SUCCESS = 0
        private const val MIN_MTU = 23
        private const val MAX_MTU = 517
        private const val MAX_ADAPTER_NAME_BYTES = 248
        private const val MAX_ADVERTISE_TIMEOUT_MS = 180_000
        private const val ADVERTISE_START_TIMEOUT_MS = 10_000L
        private const val GATT_OPERATION_TIMEOUT_MS = 30_000L
        private val SCAN_MODES = setOf("ble", "classic", "dual")
        private val CONNECT_PERMISSION_METHODS = setOf(
            "setAdapterName",
            "getBondedDevices",
            "getConnectedDevices",
            "getDevice",
            "getDevices",
            "connect",
            "disconnect",
            "discoverServices",
            "readCharacteristic",
            "writeCharacteristic",
            "setCharacteristicNotification",
            "readDescriptor",
            "writeDescriptor",
            "readRssi",
            "requestMtu",
            "setPreferredPhy",
            "readPhy",
            "requestConnectionPriority",
            "createBond",
            "removeBond",
            "setGattServerServices",
            "clearGattServerServices",
            "notifyGattServerCharacteristic",
            "connectClassic",
            "startClassicServer",
            "writeClassic",
        )
        private val CHARACTERISTIC_PROPERTIES = setOf(
            "broadcast",
            "read",
            "writeWithoutResponse",
            "write",
            "notify",
            "indicate",
            "authenticatedSignedWrites",
            "extendedProperties",
        )
        private val ATTRIBUTE_PERMISSIONS = setOf(
            "read",
            "readEncrypted",
            "readEncryptedMitm",
            "write",
            "writeEncrypted",
            "writeEncryptedMitm",
            "writeSigned",
            "writeSignedMitm",
        )
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

/** Decodes Flutter's Uint8List wire representation without accepting lossy list conversions. */
internal fun decodeBluetoothBytes(
    value: Any?,
    argumentName: String,
): ByteArray {
    require(value is ByteArray) { "$argumentName must be a Uint8List (Android ByteArray)." }
    return value.copyOf()
}

/** Normalizes Bluetooth SIG 16/32-bit UUID aliases and validates canonical 128-bit UUIDs. */
internal fun normalizeBluetoothUuid(value: String): UUID {
    val normalized = value.trim().lowercase(Locale.US)
    require(normalized.isNotEmpty()) { "UUID must not be blank." }
    val compact = normalized.replace("-", "")
    val expanded = when {
        normalized.matches(Regex("[0-9a-f]{4}")) -> "0000$normalized-0000-1000-8000-00805f9b34fb"
        normalized.matches(Regex("[0-9a-f]{8}")) -> "$normalized-0000-1000-8000-00805f9b34fb"
        normalized.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) -> normalized
        compact.length == 32 && compact.matches(Regex("[0-9a-f]{32}")) ->
            "${compact.substring(0, 8)}-${compact.substring(8, 12)}-${compact.substring(12, 16)}-" +
                "${compact.substring(16, 20)}-${compact.substring(20)}"
        else -> throw IllegalArgumentException("Invalid Bluetooth UUID: $value")
    }
    return UUID.fromString(expanded)
}

/** Maps Android permission state without conflating first use with a permanent denial. */
internal fun resolveRuntimePermissionStatus(
    granted: Boolean,
    requested: Boolean,
    canShowRationale: Boolean?,
): String {
    if (granted) return "granted"
    if (!requested) return "notDetermined"
    return if (canShowRationale == false) "permanentlyDenied" else "denied"
}

/** Applies a GATT server write chunk at [offset] without dropping untouched bytes. */
internal fun mergeBluetoothBytes(
    currentValue: ByteArray,
    offset: Int,
    chunk: ByteArray,
): ByteArray {
    require(offset in 0..currentValue.size) { "offset is outside the current value." }
    val size = maxOf(currentValue.size, offset + chunk.size)
    require(size <= 512) { "A GATT attribute value cannot exceed 512 bytes." }
    return currentValue.copyOf(size).also { merged ->
        chunk.copyInto(merged, destinationOffset = offset)
    }
}
