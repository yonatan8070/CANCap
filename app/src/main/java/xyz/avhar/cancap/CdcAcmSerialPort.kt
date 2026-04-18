package xyz.avhar.cancap

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock
import java.io.Closeable
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class CdcAcmSerialPort(
    private val usbManager: UsbManager,
    private val device: UsbDevice,
) : Closeable {
    private var connection: UsbDeviceConnection? = null
    private var controlInterface: UsbInterface? = null
    private var dataInterface: UsbInterface? = null
    private var readEndpoint: UsbEndpoint? = null
    private var writeEndpoint: UsbEndpoint? = null
    private val readLoopRunning = AtomicBoolean(false)
    private var readThread: Thread? = null

    fun open(baudRate: Int) {
        val openedConnection = usbManager.openDevice(device)
            ?: throw IOException("Unable to open USB device")

        val discoveredControl = findControlInterface(device)
            ?: throw IOException("CDC ACM control interface not found")
        val discoveredData = findDataInterface(device)
            ?: throw IOException("CDC ACM data interface not found")
        val discoveredRead = findEndpoint(discoveredData, UsbConstants.USB_DIR_IN)
            ?: throw IOException("CDC ACM read endpoint not found")
        val discoveredWrite = findEndpoint(discoveredData, UsbConstants.USB_DIR_OUT)
            ?: throw IOException("CDC ACM write endpoint not found")

        if (!openedConnection.claimInterface(discoveredControl, true)) {
            openedConnection.close()
            throw IOException("Failed to claim CDC ACM control interface")
        }
        if (!openedConnection.claimInterface(discoveredData, true)) {
            openedConnection.releaseInterface(discoveredControl)
            openedConnection.close()
            throw IOException("Failed to claim CDC ACM data interface")
        }

        connection = openedConnection
        controlInterface = discoveredControl
        dataInterface = discoveredData
        readEndpoint = discoveredRead
        writeEndpoint = discoveredWrite

        setLineCoding(baudRate)
        setControlLineState(dtr = true, rts = true)
    }

    fun writeCommand(command: String) {
        val activeConnection = connection ?: throw IOException("USB device not open")
        val endpoint = writeEndpoint ?: throw IOException("USB write endpoint unavailable")
        val payload = "$command\r".toByteArray(StandardCharsets.US_ASCII)
        val written = activeConnection.bulkTransfer(endpoint, payload, payload.size, WRITE_TIMEOUT_MS)
        if (written != payload.size) {
            throw IOException("USB write failed")
        }
    }

    fun startReadLoop(
        onLine: (String, Long) -> Unit,
        onBytesRead: (Int) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        if (!readLoopRunning.compareAndSet(false, true)) return
        val activeConnection = connection ?: throw IOException("USB device not open")
        val endpoint = readEndpoint ?: throw IOException("USB read endpoint unavailable")

        readThread = thread(name = "cdc-acm-read", start = true) {
            val buffer = ByteArray(READ_BUFFER_SIZE)
            val builder = StringBuilder()

            try {
                while (readLoopRunning.get()) {
                    val bytesRead = activeConnection.bulkTransfer(
                        endpoint,
                        buffer,
                        buffer.size,
                        READ_TIMEOUT_MS
                    )
                    if (bytesRead <= 0) {
                        continue
                    }
                    onBytesRead(bytesRead)

                    repeat(bytesRead) { index ->
                        when (val value = (buffer[index].toInt() and 0xFF).toChar()) {
                            '\r', '\n' -> {
                                if (builder.isNotEmpty()) {
                                    onLine(builder.toString(), currentEpochMicros())
                                    builder.clear()
                                }
                            }

                            else -> builder.append(value)
                        }
                    }
                }
            } catch (t: Throwable) {
                if (readLoopRunning.get()) {
                    onError(t)
                }
            }
        }
    }

    override fun close() {
        readLoopRunning.set(false)
        readThread?.join(READ_TIMEOUT_MS.toLong())
        readThread = null

        connection?.let { activeConnection ->
            dataInterface?.let(activeConnection::releaseInterface)
            controlInterface?.let(activeConnection::releaseInterface)
            activeConnection.close()
        }

        connection = null
        controlInterface = null
        dataInterface = null
        readEndpoint = null
        writeEndpoint = null
    }

    private fun setLineCoding(baudRate: Int) {
        val activeConnection = connection ?: throw IOException("USB device not open")
        val payload = byteArrayOf(
            (baudRate and 0xFF).toByte(),
            ((baudRate shr 8) and 0xFF).toByte(),
            ((baudRate shr 16) and 0xFF).toByte(),
            ((baudRate shr 24) and 0xFF).toByte(),
            STOP_BITS_1.toByte(),
            PARITY_NONE.toByte(),
            DATA_BITS_8.toByte(),
        )
        val result = activeConnection.controlTransfer(
            REQUEST_TYPE_HOST_TO_DEVICE_CLASS_INTERFACE,
            CDC_SET_LINE_CODING,
            0,
            controlInterface?.id ?: 0,
            payload,
            payload.size,
            CONTROL_TIMEOUT_MS
        )
        if (result < 0) {
            throw IOException("Unable to configure serial line coding")
        }
    }

    private fun setControlLineState(dtr: Boolean, rts: Boolean) {
        val activeConnection = connection ?: throw IOException("USB device not open")
        val value = (if (dtr) 0x0001 else 0) or (if (rts) 0x0002 else 0)
        val result = activeConnection.controlTransfer(
            REQUEST_TYPE_HOST_TO_DEVICE_CLASS_INTERFACE,
            CDC_SET_CONTROL_LINE_STATE,
            value,
            controlInterface?.id ?: 0,
            null,
            0,
            CONTROL_TIMEOUT_MS
        )
        if (result < 0) {
            throw IOException("Unable to assert serial control lines")
        }
    }

    companion object {
        private const val CDC_COMMUNICATION_CLASS = 0x02
        private const val CDC_DATA_CLASS = 0x0A
        private const val CDC_SET_LINE_CODING = 0x20
        private const val CDC_SET_CONTROL_LINE_STATE = 0x22
        private const val REQUEST_TYPE_HOST_TO_DEVICE_CLASS_INTERFACE = 0x21
        private const val STOP_BITS_1 = 0
        private const val PARITY_NONE = 0
        private const val DATA_BITS_8 = 8
        private const val CONTROL_TIMEOUT_MS = 1_000
        private const val READ_TIMEOUT_MS = 250
        private const val WRITE_TIMEOUT_MS = 1_000
        private const val READ_BUFFER_SIZE = 512
        private val epochOffsetMicros =
            (System.currentTimeMillis() * 1_000L) - (SystemClock.elapsedRealtimeNanos() / 1_000L)

        fun isCdcAcmDevice(device: UsbDevice): Boolean {
            if (device.deviceClass == CDC_COMMUNICATION_CLASS) {
                return true
            }

            val hasControl = findControlInterface(device) != null
            val hasData = findDataInterface(device) != null
            return hasControl && hasData
        }

        private fun findControlInterface(device: UsbDevice): UsbInterface? {
            for (index in 0 until device.interfaceCount) {
                val usbInterface = device.getInterface(index)
                if (usbInterface.interfaceClass == CDC_COMMUNICATION_CLASS) {
                    return usbInterface
                }
            }
            return null
        }

        private fun findDataInterface(device: UsbDevice): UsbInterface? {
            for (index in 0 until device.interfaceCount) {
                val usbInterface = device.getInterface(index)
                if (usbInterface.interfaceClass == CDC_DATA_CLASS) {
                    return usbInterface
                }
            }
            return null
        }

        private fun findEndpoint(
            usbInterface: UsbInterface,
            direction: Int,
        ): UsbEndpoint? {
            for (index in 0 until usbInterface.endpointCount) {
                val endpoint = usbInterface.getEndpoint(index)
                if (
                    endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                    endpoint.direction == direction
                ) {
                    return endpoint
                }
            }
            return null
        }

        private fun currentEpochMicros(): Long {
            return epochOffsetMicros + (SystemClock.elapsedRealtimeNanos() / 1_000L)
        }
    }
}
