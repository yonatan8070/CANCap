package xyz.avhar.cancap

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class CaptureUiState(
    val connectionStatus: String,
    val statusDetail: String,
    val connectedDeviceLabel: String?,
    val serialBaudRate: Int,
    val canBitrateLabel: String,
    val adapterVersion: String?,
    val isConnecting: Boolean,
    val isConnected: Boolean,
    val isCapturing: Boolean,
    val frameCount: Int,
    val rxBytesPerSecond: Int,
    val errorMessage: String?,
)

class CANCapViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val preferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val permissionIntent by lazy {
        PendingIntent.getBroadcast(
            appContext,
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or pendingIntentMutableFlag()
        )
    }

    private var activeDevice: UsbDevice? = null
    private var serialPort: CdcAcmSerialPort? = null
    private val allCaptureLines = mutableListOf<String>()
    private var rxWindowStartMillis = System.currentTimeMillis()
    private var rxBytesInWindow = 0L

    var uiState by mutableStateOf(
        CaptureUiState(
            connectionStatus = appContext.getString(R.string.status_no_adapter),
            statusDetail = "Plug in a CDC ACM SLCAN adapter.",
            connectedDeviceLabel = null,
            serialBaudRate = preferences.getInt(KEY_SERIAL_BAUD_RATE, DEFAULT_SERIAL_BAUD_RATE),
            canBitrateLabel = preferences.getString(
                KEY_CAN_BITRATE_LABEL,
                SlcanProtocol.canBitrateOptions.first { it.slcanCode == DEFAULT_CAN_BITRATE_CODE }.label
            ) ?: SlcanProtocol.canBitrateOptions.first().label,
            adapterVersion = null,
            isConnecting = false,
            isConnected = false,
            isCapturing = false,
            frameCount = 0,
            rxBytesPerSecond = 0,
            errorMessage = null,
        )
    )
        private set

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = intent.usbDevice() ?: return
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted) {
                        connectToDevice(device)
                    } else {
                        updateDisconnectedState(
                            status = appContext.getString(R.string.status_permission_required),
                            detail = "USB permission was denied for ${device.deviceName}.",
                        )
                    }
                }

                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    refreshAdapterState()
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val detachedDevice = intent.usbDevice()
                    if (detachedDevice != null && detachedDevice.deviceId == activeDevice?.deviceId) {
                        disconnect("Adapter disconnected.")
                    } else {
                        refreshAdapterState()
                    }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(usbReceiver, filter)
        }
        refreshAdapterState()
    }

    override fun onCleared() {
        disconnect(null)
        appContext.unregisterReceiver(usbReceiver)
        super.onCleared()
    }

    fun refreshAdapterState() {
        val adapter = findSlcanAdapter()
        activeDevice = adapter

        when {
            adapter == null -> {
                disconnect(null)
                updateDisconnectedState(
                    status = appContext.getString(R.string.status_no_adapter),
                    detail = "Plug in a CDC ACM SLCAN adapter.",
                )
            }

            usbManager.hasPermission(adapter) && serialPort != null -> {
                uiState = uiState.copy(
                    connectionStatus = if (uiState.isCapturing) {
                        appContext.getString(R.string.status_capturing)
                    } else {
                        appContext.getString(R.string.status_connected)
                    },
                    statusDetail = deviceSummary(adapter),
                    connectedDeviceLabel = deviceSummary(adapter),
                    isConnected = true,
                    errorMessage = null,
                )
            }

            usbManager.hasPermission(adapter) -> {
                uiState = uiState.copy(
                    connectionStatus = appContext.getString(R.string.status_disconnected),
                    statusDetail = "${deviceSummary(adapter)} detected and ready to connect.",
                    connectedDeviceLabel = deviceSummary(adapter),
                    isConnected = false,
                    errorMessage = null,
                )
            }

            else -> {
                updateDisconnectedState(
                    status = appContext.getString(R.string.status_permission_required),
                    detail = "${deviceSummary(adapter)} detected. Grant USB permission to connect.",
                    connectedDeviceLabel = deviceSummary(adapter),
                )
            }
        }
    }

    fun requestUsbPermissionOrConnect() {
        val adapter = findSlcanAdapter()
        activeDevice = adapter
        if (adapter == null) {
            updateDisconnectedState(
                status = appContext.getString(R.string.status_no_adapter),
                detail = "Plug in a CDC ACM SLCAN adapter.",
            )
            return
        }

        if (usbManager.hasPermission(adapter)) {
            connectToDevice(adapter)
            return
        }

        uiState = uiState.copy(
            isConnecting = true,
            errorMessage = null,
            connectionStatus = appContext.getString(R.string.status_permission_required),
            statusDetail = "Waiting for USB permission on ${deviceSummary(adapter)}.",
            connectedDeviceLabel = deviceSummary(adapter),
        )
        usbManager.requestPermission(adapter, permissionIntent)
    }

    fun disconnectManually() {
        disconnect("Disconnected.")
    }

    fun updateSerialBaudRate(value: Int) {
        preferences.edit().putInt(KEY_SERIAL_BAUD_RATE, value).apply()
        uiState = uiState.copy(serialBaudRate = value)
    }

    fun updateCanBitrate(label: String) {
        preferences.edit().putString(KEY_CAN_BITRATE_LABEL, label).apply()
        uiState = uiState.copy(canBitrateLabel = label)
    }

    fun startCapture() {
        val port = serialPort
        if (port == null) {
            uiState = uiState.copy(errorMessage = "Connect to the adapter before starting capture.")
            return
        }

        val bitrate = selectedCanBitrate()
        try {
            port.writeCommand("C")
            port.writeCommand("S${bitrate.slcanCode}")
            port.writeCommand("O")
            uiState = uiState.copy(
                isCapturing = true,
                connectionStatus = appContext.getString(R.string.status_capturing),
                statusDetail = "Capturing on ${uiState.connectedDeviceLabel ?: "adapter"} at ${bitrate.label}.",
                rxBytesPerSecond = 0,
                errorMessage = null,
            )
        } catch (t: Throwable) {
            uiState = uiState.copy(errorMessage = t.message ?: "Failed to start capture.")
        }
    }

    fun stopCapture() {
        try {
            serialPort?.writeCommand("C")
        } catch (_: Throwable) {
            // Best effort during shutdown or unplug.
        }

        uiState = uiState.copy(
            isCapturing = false,
            rxBytesPerSecond = 0,
            connectionStatus = if (serialPort == null) {
                appContext.getString(R.string.status_disconnected)
            } else {
                appContext.getString(R.string.status_connected)
            },
            statusDetail = if (serialPort == null) {
                uiState.statusDetail
            } else {
                "${uiState.connectedDeviceLabel ?: "Adapter"} connected and idle."
            },
        )
    }

    fun clearCapture() {
        allCaptureLines.clear()
        uiState = uiState.copy(frameCount = 0, errorMessage = null)
    }

    fun defaultExportFileName(): String {
        val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "candump-$timestamp"
    }

    fun exportCaptureShareIntent(baseName: String?): Intent? {
        if (allCaptureLines.isEmpty()) {
            uiState = uiState.copy(errorMessage = "Capture is empty.")
            return null
        }

        return try {
            val exportDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
            val sanitizedName = sanitizeExportBaseName(baseName)
            val exportFile = File(exportDir, "$sanitizedName.candump")
            exportFile.writeText(allCaptureLines.joinToString(separator = "\n", postfix = "\n"))
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                exportFile
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "CAN capture $sanitizedName")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (ioe: IOException) {
            uiState = uiState.copy(errorMessage = ioe.message ?: "Failed to export capture.")
            null
        }
    }

    private fun connectToDevice(device: UsbDevice) {
        disconnect(null)
        activeDevice = device
        uiState = uiState.copy(
            isConnecting = true,
            connectionStatus = "Connecting",
            statusDetail = "Opening ${deviceSummary(device)} at ${uiState.serialBaudRate} baud.",
            connectedDeviceLabel = deviceSummary(device),
            errorMessage = null,
        )

        try {
            val port = CdcAcmSerialPort(usbManager = usbManager, device = device)
            port.open(uiState.serialBaudRate)
            port.startReadLoop(
                onLine = ::handleIncomingLine,
                onBytesRead = ::handleBytesRead,
                onError = { error ->
                    mainHandler.post {
                        disconnect(error.message ?: "USB read error.")
                    }
                }
            )
            serialPort = port

            try {
                port.writeCommand("V")
            } catch (_: Throwable) {
                // Version query is best effort; many adapters support it but capture does not depend on it.
            }

            uiState = uiState.copy(
                isConnecting = false,
                isConnected = true,
                isCapturing = false,
                connectionStatus = appContext.getString(R.string.status_connected),
                statusDetail = "${deviceSummary(device)} connected and idle.",
                connectedDeviceLabel = deviceSummary(device),
                errorMessage = null,
            )
        } catch (t: Throwable) {
            disconnect(t.message ?: "Failed to connect to adapter.")
        }
    }

    private fun disconnect(message: String?) {
        stopCapture()
        serialPort?.close()
        serialPort = null
        rxBytesInWindow = 0
        rxWindowStartMillis = System.currentTimeMillis()
        uiState = uiState.copy(
            isConnecting = false,
            isConnected = false,
            adapterVersion = null,
            connectionStatus = if (activeDevice == null) {
                appContext.getString(R.string.status_no_adapter)
            } else {
                appContext.getString(R.string.status_disconnected)
            },
            statusDetail = message ?: uiState.statusDetail,
            errorMessage = if (message != null && message != "Disconnected.") message else null,
        )
    }

    private fun updateDisconnectedState(
        status: String,
        detail: String,
        connectedDeviceLabel: String? = null,
    ) {
        uiState = uiState.copy(
            isConnecting = false,
            isConnected = false,
            isCapturing = false,
            rxBytesPerSecond = 0,
            connectionStatus = status,
            statusDetail = detail,
            connectedDeviceLabel = connectedDeviceLabel,
            adapterVersion = null,
            errorMessage = null,
        )
    }

    private fun handleIncomingLine(line: String, timestampMicros: Long) {
        val candump = SlcanProtocol.parseFrame(line, timestampMicros)?.let(SlcanProtocol::formatCandump)
        val version = SlcanProtocol.parseVersionReply(line)

        mainHandler.post {
            when {
                candump != null -> {
                    allCaptureLines += candump
                    uiState = uiState.copy(
                        frameCount = allCaptureLines.size,
                        errorMessage = null,
                    )
                }

                version != null -> {
                    uiState = uiState.copy(adapterVersion = version)
                }
            }
        }
    }

    private fun handleBytesRead(byteCount: Int) {
        mainHandler.post {
            if (!uiState.isCapturing) return@post

            val now = System.currentTimeMillis()
            rxBytesInWindow += byteCount.toLong()
            val elapsedMillis = now - rxWindowStartMillis
            if (elapsedMillis >= 250) {
                val rate = ((rxBytesInWindow * 1000.0) / elapsedMillis.toDouble()).roundToInt()
                uiState = uiState.copy(rxBytesPerSecond = rate)
                rxWindowStartMillis = now
                rxBytesInWindow = 0
            }
        }
    }

    private fun findSlcanAdapter(): UsbDevice? {
        return usbManager.deviceList.values.firstOrNull(CdcAcmSerialPort::isCdcAcmDevice)
    }

    private fun selectedCanBitrate(): SlcanProtocol.CanBitrateOption {
        return SlcanProtocol.canBitrateOptions.firstOrNull { it.label == uiState.canBitrateLabel }
            ?: SlcanProtocol.canBitrateOptions.first()
    }

    private fun deviceSummary(device: UsbDevice): String {
        val vendor = device.vendorId.toString(16).uppercase(Locale.US).padStart(4, '0')
        val product = device.productId.toString(16).uppercase(Locale.US).padStart(4, '0')
        return "USB $vendor:$product"
    }

    private fun pendingIntentMutableFlag(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
    }

    private fun sanitizeExportBaseName(baseName: String?): String {
        val trimmed = baseName?.trim().orEmpty()
        val fallback = defaultExportFileName()
        if (trimmed.isEmpty()) return fallback

        val sanitized = trimmed.map { char ->
            when {
                char.isLetterOrDigit() || char == '-' || char == '_' -> char
                else -> '_'
            }
        }.joinToString("")

        return sanitized.trim('_').ifEmpty { fallback }
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "xyz.avhar.cancap.USB_PERMISSION"
        private const val PREFS_NAME = "cancap_prefs"
        private const val KEY_SERIAL_BAUD_RATE = "serial_baud_rate"
        private const val KEY_CAN_BITRATE_LABEL = "can_bitrate_label"
        private const val DEFAULT_SERIAL_BAUD_RATE = 115200
        private const val DEFAULT_CAN_BITRATE_CODE = '6'
    }
}

private fun Intent.usbDevice(): UsbDevice? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }
}
