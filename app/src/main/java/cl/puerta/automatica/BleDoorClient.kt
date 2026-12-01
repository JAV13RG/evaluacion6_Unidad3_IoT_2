package cl.puerta.automatica

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

/** BLE client for the classroom ESP32 firmware in docs/PuertaESP32_BLE.ino. */
class BleDoorClient(
    context: Context,
    private val onConnectionChanged: (Boolean, String) -> Unit,
    private val onStatusReceived: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter = bluetoothManager.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private val secureKeyStore = SecureKeyStore(appContext)

    private val aesKey: ByteArray by lazy {
        secureKeyStore.getSharedKey()
    }

    private fun aesEncryptHex(plain: String): String = DoorProtocol.aesEncryptHex(plain, aesKey)

    private var scanner: BluetoothLeScanner? = null
    private var gatt: BluetoothGatt? = null
    private var commandCharacteristic: BluetoothGattCharacteristic? = null
    private var statusCharacteristic: BluetoothGattCharacteristic? = null
    private var scanCallback: ScanCallback? = null
    private var autoReconnect = false
    private var connecting = false
    private var hasConnectedOnce = false

    private val timeoutRunnable = Runnable {
        stopScanInternal()
        // commandCharacteristic solo existe cuando el GATT ya está listo. Si sigue en null,
        // el escaneo o la conexión se quedaron colgados y hay que reiniciar el ciclo.
        if (commandCharacteristic == null) {
            closeGatt()
            onConnectionChanged(false, "No se pudo conectar con PuertaESP32. Reintentando...")
            scheduleReconnect()
        }
    }

    private val reconnectRunnable = Runnable {
        if (!autoReconnect) return@Runnable
        if (connecting) {
            scheduleReconnect()
            return@Runnable
        }
        if (gatt == null) {
            startScanInternal()
        } else {
            val started = runCatching { gatt?.connect() }.getOrNull() == true
            if (started) {
                scheduleReconnect()
            } else {
                closeGatt()
                startScanInternal()
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect() {
        if (adapter == null) {
            onConnectionChanged(false, "Este teléfono no tiene Bluetooth.")
            return
        }
        if (!adapter.isEnabled) {
            onConnectionChanged(false, "Activa Bluetooth en el teléfono y vuelve a intentarlo.")
            return
        }
        autoReconnect = true
        closeGatt()
        startScanInternal()
    }

    @SuppressLint("MissingPermission")
    private fun startScanInternal() {
        if (!autoReconnect) return
        mainHandler.removeCallbacks(reconnectRunnable)
        stopScanInternal()

        val currentScanner = adapter?.bluetoothLeScanner
        if (currentScanner == null) {
            onConnectionChanged(false, "No se pudo iniciar el escáner BLE.")
            scheduleReconnect()
            return
        }
        scanner = currentScanner
        onConnectionChanged(
            false,
            if (hasConnectedOnce) "Reconectando con PuertaESP32..." else "Buscando PuertaESP32..."
        )

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val advertisedName = result.scanRecord?.deviceName
                val deviceName = advertisedName ?: runCatching { result.device.name }.getOrNull()
                if (deviceName == DEVICE_NAME) {
                    stopScanInternal()
                    onConnectionChanged(false, "Dispositivo encontrado. Conectando...")
                    closeGatt()
                    connecting = true
                    val newGatt = result.device.connectGatt(
                        appContext,
                        true,
                        gattCallback,
                        BluetoothDevice.TRANSPORT_LE
                    )
                    gatt = newGatt
                    if (newGatt == null) {
                        connecting = false
                        scheduleReconnect()
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                stopScanInternal()
                onConnectionChanged(false, "Falló el escaneo BLE (código $errorCode). Reintentando...")
                scheduleReconnect()
            }
        }
        scanCallback = callback
        currentScanner.startScan(
            null,
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            callback
        )
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.postDelayed(timeoutRunnable, 12_000)
    }

    @SuppressLint("MissingPermission")
    fun disconnect(closeOnly: Boolean = false) {
        autoReconnect = false
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.removeCallbacks(reconnectRunnable)
        stopScanInternal()
        closeGatt()
        if (!closeOnly) onConnectionChanged(false, "Desconectado.")
    }

    @SuppressLint("MissingPermission")
    private fun stopScanInternal() {
        val callback = scanCallback
        if (callback != null) runCatching { scanner?.stopScan(callback) }
        scanCallback = null
        scanner = null
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        val current = gatt
        gatt = null
        connecting = false
        commandCharacteristic = null
        statusCharacteristic = null
        if (current != null) {
            runCatching { current.disconnect() }
            runCatching { current.close() }
        }
    }

    private fun scheduleReconnect() {
        if (!autoReconnect) return
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.postDelayed(reconnectRunnable, RECONNECT_DELAY_MS)
    }

    @SuppressLint("MissingPermission")
    fun send(command: String): Boolean {
        val currentGatt = gatt ?: return false
        val characteristic = commandCharacteristic ?: return false
        val cipherHex = try {
            aesEncryptHex(command)
        } catch (e: Exception) {
            return false
        }
        val bytes = BleDoorClient.buildFrame(cipherHex).toByteArray(Charsets.UTF_8)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            currentGatt.writeCharacteristic(
                characteristic,
                bytes,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            characteristic.value = bytes
            @Suppress("DEPRECATION")
            currentGatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                mainHandler.removeCallbacks(reconnectRunnable)
                mainHandler.removeCallbacks(timeoutRunnable)
                // Vigila que el descubrimiento de servicios termine; si no, se reintenta.
                mainHandler.postDelayed(timeoutRunnable, 8_000)
                connecting = false
                hasConnectedOnce = true
                mainHandler.post { onConnectionChanged(false, "BLE conectado; leyendo servicios...") }
                // La trama cifrada (32 hex + '|' + CRC) supera el payload ATT por defecto (20 bytes).
                // Se solicita MTU 64 antes de descubrir servicios para poder escribirla completa.
                runCatching { gatt.requestMtu(64) }
                gatt.discoverServices()
                return
            }

            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connecting = false
                if (this@BleDoorClient.gatt === gatt) {
                    this@BleDoorClient.gatt = null
                    commandCharacteristic = null
                    statusCharacteristic = null
                }
                runCatching { gatt.close() }
                if (autoReconnect) {
                    mainHandler.post { onConnectionChanged(false, "Conexión BLE perdida. Reintentando...") }
                    scheduleReconnect()
                }
                return
            }

            if (status != BluetoothGatt.GATT_SUCCESS) {
                connecting = false
                if (this@BleDoorClient.gatt === gatt) this@BleDoorClient.gatt = null
                commandCharacteristic = null
                statusCharacteristic = null
                runCatching { gatt.close() }
                if (autoReconnect) {
                    mainHandler.post { onConnectionChanged(false, "Conexión BLE fallida (código $status). Reintentando...") }
                    scheduleReconnect()
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (this@BleDoorClient.gatt !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                mainHandler.post { onConnectionChanged(false, "No se pudieron leer los servicios BLE. Reintentando...") }
                closeGatt()
                scheduleReconnect()
                return
            }
            val service = gatt.getService(SERVICE_UUID)
            val command = service?.getCharacteristic(COMMAND_UUID)
            val state = service?.getCharacteristic(STATUS_UUID)
            if (command == null || state == null) {
                mainHandler.post { onConnectionChanged(false, "El ESP32 no ofrece el servicio esperado. Reintentando...") }
                closeGatt()
                scheduleReconnect()
                return
            }
            this@BleDoorClient.gatt = gatt
            commandCharacteristic = command
            statusCharacteristic = state
            mainHandler.removeCallbacks(timeoutRunnable)

            @SuppressLint("MissingPermission")
            val notificationsEnabled = gatt.setCharacteristicNotification(state, true)
            val descriptor = state.getDescriptor(CCCD_UUID)
            if (notificationsEnabled && descriptor != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(descriptor)
                }
            } else {
                mainHandler.post { onConnectionChanged(true, "Conectado a PuertaESP32. El control está disponible.") }
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == CCCD_UUID) {
                val ok = status == BluetoothGatt.GATT_SUCCESS
                mainHandler.post {
                    onConnectionChanged(ok, if (ok) "Conectado a PuertaESP32. Recibiendo sensor." else "Conectado, pero no se activó la telemetría BLE.")
                }
            }
        }

        @Deprecated("Android 13 uses the overload with value")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val bytes = characteristic.value ?: byteArrayOf()
            deliverStatus(characteristic, bytes)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            deliverStatus(characteristic, value)
        }
    }

    private fun deliverStatus(characteristic: BluetoothGattCharacteristic, bytes: ByteArray) {
        if (characteristic.uuid == STATUS_UUID) {
            val message = String(bytes, Charsets.UTF_8)
            mainHandler.post { onStatusReceived(message) }
        }
    }

    companion object {
        const val DEVICE_NAME = "PuertaESP32"

        // Clave AES-256 compartida para la demo (32 bytes en hexadecimal).
        // En la app se protege en reposo con Android Keystore (ver SecureKeyStore.kt).
        // En produccion debe provisionarse por dispositivo y no incluirse en el APK.
        const val DEMO_AES_KEY_HEX = "603DEB1015CA71BE2B73AEF0857D77811F352C073B6108D72D9810A30914DFF4"
        private const val RECONNECT_DELAY_MS = 4_000L
        val SERVICE_UUID: UUID = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        val COMMAND_UUID: UUID = UUID.fromString("12345678-1234-1234-1234-1234567890ac")
        val STATUS_UUID: UUID = UUID.fromString("12345678-1234-1234-1234-1234567890ad")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        fun hexToBytes(hex: String): ByteArray = DoorProtocol.hexToBytes(hex)

        fun crc16(data: String): Int = DoorProtocol.crc16(data)

        fun buildFrame(payload: String): String = DoorProtocol.buildFrame(payload)
    }
}
