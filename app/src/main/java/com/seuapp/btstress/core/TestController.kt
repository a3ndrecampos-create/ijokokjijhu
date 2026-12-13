package com.seuapp.btstress.core

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.seuapp.btstress.model.*
import kotlinx.coroutines.*

/**
 * Orquestra os módulos Clássico e BLE conforme o TestConfig escolhido no painel,
 * e mantém a lista de resultados para exibir no log e exportar em CSV.
 */
class TestController(private val context: Context) {

    private val results = mutableListOf<TestResult>()
    private var job: Job? = null

    private val classicTester = ClassicBtTester(context) { r ->
        synchronized(results) { results.add(r) }
    }

    private val bleTester = BleTester(context) { r ->
        synchronized(results) { results.add(r) }
    }

    fun currentResults(): List<TestResult> = synchronized(results) { results.toList() }

    fun clearResults() = synchronized(results) { results.clear() }

    fun stopAll() {
        job?.cancel()
        classicTester.stop()
        bleTester.stop()
    }

    /**
     * Inicia o teste completo em background. pairedDevice é necessário para o módulo
     * Clássico (precisa estar pareado manualmente uma vez antes). targetNameOrMac é
     * usado pelo módulo BLE para escanear a placa.
     */
    fun start(
        scope: CoroutineScope,
        adapter: BluetoothAdapter,
        config: TestConfig,
        pairedClassicDevice: BluetoothDevice?,
        onFinished: (TestSummary) -> Unit
    ) {
        clearResults()
        job = scope.launch(Dispatchers.IO) {
            if (config.mode == TestMode.CLASSIC_ONLY || config.mode == TestMode.BOTH) {
                pairedClassicDevice?.let { device ->
                    classicTester.bindProfile(adapter)
                    delay(500) // aguarda proxy conectar
                    classicTester.setTargetDevice(device)
                    classicTester.run(
                        intervalMillis = config.intervalMillis,
                        maxCycles = config.maxCycles,
                        connectTimeoutMillis = config.connectTimeoutMillis
                    )
                }
            }

            if (config.mode == TestMode.BLE_ONLY || config.mode == TestMode.BOTH) {
                val device = bleTester.scanForDevice(adapter, config.targetName)
                if (device != null) {
                    bleTester.testMaxSimultaneousConnections(
                        device = device,
                        maxConnections = config.maxSimultaneousBleConnections,
                        connectTimeoutMillis = config.connectTimeoutMillis
                    )
                    bleTester.testReconnectCycles(
                        device = device,
                        intervalMillis = config.intervalMillis,
                        maxCycles = config.maxCycles,
                        connectTimeoutMillis = config.connectTimeoutMillis
                    )
                }
            }

            onFinished(buildSummary())
        }
    }

    private fun buildSummary(): TestSummary {
        val all = currentResults()
        val successes = all.count { it.outcome == Outcome.SUCCESS }
        val failures = all.size - successes
        val avgLatency = if (all.isNotEmpty()) all.map { it.latencyMillis }.average() else 0.0
        val firstFailure = all.firstOrNull { it.outcome != Outcome.SUCCESS }?.cycleNumber
        return TestSummary(
            totalAttempts = all.size,
            successCount = successes,
            failureCount = failures,
            averageLatencyMillis = avgLatency,
            firstFailureAtCycle = firstFailure,
            maxSimultaneousBleConnectionsReached = bleTester.maxSimultaneousReached()
        )
    }
}
