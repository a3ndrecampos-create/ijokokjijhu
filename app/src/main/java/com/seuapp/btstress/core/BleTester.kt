package com.seuapp.btstress.core

import android.bluetooth.*
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import com.seuapp.btstress.model.Outcome
import com.seuapp.btstress.model.Protocol
import com.seuapp.btstress.model.TestResult
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Testa quantas conexões GATT (BLE) simultâneas a placa aceita, e a resiliência
 * dela a ciclos repetidos de connect/disconnect.
 *
 * Nota: o limite real também depende do chipset Bluetooth do CELULAR usado no
 * teste (normalmente 4 a 7 conexões simultâneas). Para achar o limite só da
 * placa, rode o mesmo teste em 2-3 celulares diferentes e compare.
 */
class BleTester(
    private val context: Context,
    private val onResult: (TestResult) -> Unit
) {
    private var scanner: BluetoothLeScanner? = null
    private var foundDevice: BluetoothDevice? = null
    private val openGatts = ConcurrentHashMap<Int, BluetoothGatt>()
    @Volatile private var running = false
    private val maxSimultaneousReached = AtomicInteger(0)

    fun maxSimultaneousReached(): Int = maxSimultaneousReached.get()

    private var liveCallback: ScanCallback? = null

    /**
     * Busca contínua: vai reportando cada dispositivo BLE encontrado nas
     * proximidades via onDeviceFound, até stopLiveScan() ser chamado.
     * Use isso para listar os nomes automaticamente na tela, em vez de
     * digitar o nome da placa manualmente.
     */
    fun startLiveScan(adapter: BluetoothAdapter, onDeviceFound: (BluetoothDevice) -> Unit) {
        scanner = adapter.bluetoothLeScanner
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, scanResult: ScanResult) {
                onDeviceFound(scanResult.device)
            }
            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onDeviceFound(it.device) }
            }
        }
        liveCallback = callback
        try {
            scanner?.startScan(callback)
        } catch (e: SecurityException) {
            // permissão ainda não concedida; a tela deve pedir antes de chamar isso
        }
    }

    fun stopLiveScan() {
        liveCallback?.let {
            try { scanner?.stopScan(it) } catch (e: SecurityException) { }
        }
        liveCallback = null
    }

    /** Escaneia por nome (ou MAC) até achar o device alvo ou expirar o timeout. */
    suspend fun scanForDevice(
        adapter: BluetoothAdapter,
        targetNameOrMac: String,
        scanTimeoutMillis: Long = 10_000
    ): BluetoothDevice? {
        scanner = adapter.bluetoothLeScanner
        var result: BluetoothDevice? = null
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, scanResult: ScanResult) {
                val device = scanResult.device
                val name = device.name ?: ""
                if (targetNameOrMac.isBlank() ||
                    name.contains(targetNameOrMac, ignoreCase = true) ||
                    device.address.equals(targetNameOrMac, ignoreCase = true)
                ) {
                    result = device
                }
            }
        }
        scanner?.startScan(callback)
        var elapsed = 0L
        val step = 200L
        while (result == null && elapsed < scanTimeoutMillis) {
            delay(step)
            elapsed += step
        }
        scanner?.stopScan(callback)
        foundDevice = result
        return result
    }

    fun stop() {
        running = false
        openGatts.values.forEach { it.disconnect(); it.close() }
        openGatts.clear()
    }

    /**
     * Abre conexões GATT uma a uma, até maxConnections ou até a placa recusar.
     * Reporta cada tentativa via onResult.
     */
    suspend fun testMaxSimultaneousConnections(
        device: BluetoothDevice,
        maxConnections: Int,
        connectTimeoutMillis: Long
    ) {
        running = true
        var opened = 0
        for (i in 1..maxConnections) {
            if (!running) break
            val start = System.currentTimeMillis()
            val success = openOneGattConnection(device, i, connectTimeoutMillis)
            val latency = System.currentTimeMillis() - start

            if (success) {
                opened++
                maxSimultaneousReached.updateAndGet { maxOf(it, opened) }
            }

            onResult(
                TestResult(
                    cycleNumber = i,
                    protocol = Protocol.BLE,
                    timestampMillis = start,
                    latencyMillis = latency,
                    outcome = if (success) Outcome.SUCCESS else Outcome.REJECTED,
                    detail = "Conexão simultânea #$i (abertas: $opened)"
                )
            )

            if (!success) break // achou o limite
        }
    }

    /** Ciclo de connect/disconnect repetido numa única conexão, para teste de resiliência. */
    suspend fun testReconnectCycles(
        device: BluetoothDevice,
        intervalMillis: Long,
        maxCycles: Int,
        connectTimeoutMillis: Long
    ): Int? {
        running = true
        var cycle = 0
        var firstFailureCycle: Int? = null

        while (running && (maxCycles < 0 || cycle < maxCycles)) {
            cycle++
            val start = System.currentTimeMillis()
            val success = openOneGattConnection(device, 0, connectTimeoutMillis)
            closeConnection(0)
            val latency = System.currentTimeMillis() - start

            onResult(
                TestResult(
                    cycleNumber = cycle,
                    protocol = Protocol.BLE,
                    timestampMillis = start,
                    latencyMillis = latency,
                    outcome = if (success) Outcome.SUCCESS else Outcome.TIMEOUT,
                    detail = "Ciclo reconexão BLE"
                )
            )

            if (!success && firstFailureCycle == null) firstFailureCycle = cycle
            if (intervalMillis > 0) delay(intervalMillis)
        }
        running = false
        return firstFailureCycle
    }

    private suspend fun openOneGattConnection(
        device: BluetoothDevice,
        slot: Int,
        timeoutMillis: Long
    ): Boolean {
        var connected = false
        var done = false
        val gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connected = true
                }
                done = true
            }
        })
        openGatts[slot] = gatt

        var elapsed = 0L
        val step = 100L
        while (!done && elapsed < timeoutMillis) {
            delay(step)
            elapsed += step
        }
        return connected
    }

    private fun closeConnection(slot: Int) {
        openGatts[slot]?.let {
            it.disconnect()
            it.close()
        }
        openGatts.remove(slot)
    }
}
