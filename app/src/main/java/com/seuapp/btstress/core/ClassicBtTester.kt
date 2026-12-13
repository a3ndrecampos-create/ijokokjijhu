package com.seuapp.btstress.core

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.seuapp.btstress.model.Outcome
import com.seuapp.btstress.model.Protocol
import com.seuapp.btstress.model.TestResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Testa resiliência de reconexão no perfil Bluetooth Clássico (A2DP / áudio).
 *
 * IMPORTANTE: connect()/disconnect() do BluetoothA2dp não são métodos públicos
 * da API oficial — são acessados por reflection, caminho padrão usado em apps
 * de diagnóstico/QA de hardware Bluetooth. Funciona em praticamente todo
 * fabricante, mas pode variar levemente em ROMs customizadas.
 *
 * Use somente contra hardware de sua própria empresa, já pareado manualmente
 * uma vez nas Configurações do Android antes de iniciar o teste.
 */
class ClassicBtTester(
    private val context: Context,
    private val onResult: (TestResult) -> Unit
) {
    private var a2dpProfile: BluetoothA2dp? = null
    private var targetDevice: BluetoothDevice? = null
    @Volatile private var running = false

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.A2DP) {
                a2dpProfile = proxy as BluetoothA2dp
            }
        }
        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.A2DP) a2dpProfile = null
        }
    }

    /** Chame uma vez antes de start(). device deve já estar pareado. */
    fun bindProfile(adapter: BluetoothAdapter) {
        adapter.getProfileProxy(context, serviceListener, BluetoothProfile.A2DP)
    }

    fun setTargetDevice(device: BluetoothDevice) {
        targetDevice = device
    }

    fun stop() {
        running = false
    }

    /**
     * Roda ciclos de connect/disconnect. Suspende até terminar (ou ser parado).
     * @return número do ciclo em que a primeira falha ocorreu, ou null se não falhou.
     */
    suspend fun run(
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
            val outcome = attemptConnectDisconnect(connectTimeoutMillis)
            val latency = System.currentTimeMillis() - start

            onResult(
                TestResult(
                    cycleNumber = cycle,
                    protocol = Protocol.CLASSIC,
                    timestampMillis = start,
                    latencyMillis = latency,
                    outcome = outcome,
                    detail = if (outcome != Outcome.SUCCESS) "A2DP connect/disconnect falhou" else ""
                )
            )

            if (outcome != Outcome.SUCCESS && firstFailureCycle == null) {
                firstFailureCycle = cycle
            }

            if (intervalMillis > 0) delay(intervalMillis)
        }
        running = false
        return firstFailureCycle
    }

    private suspend fun attemptConnectDisconnect(timeoutMillis: Long): Outcome {
        val proxy = a2dpProfile ?: return Outcome.ERROR
        val device = targetDevice ?: return Outcome.ERROR

        return try {
            val connectMethod = proxy.javaClass.getMethod("connect", BluetoothDevice::class.java)
            val disconnectMethod = proxy.javaClass.getMethod("disconnect", BluetoothDevice::class.java)

            connectMethod.invoke(proxy, device)
            val connected = waitForState(proxy, device, BluetoothProfile.STATE_CONNECTED, timeoutMillis)

            if (!connected) return Outcome.TIMEOUT

            disconnectMethod.invoke(proxy, device)
            waitForState(proxy, device, BluetoothProfile.STATE_DISCONNECTED, timeoutMillis)

            Outcome.SUCCESS
        } catch (e: Exception) {
            Outcome.ERROR
        }
    }

    private suspend fun waitForState(
        proxy: BluetoothA2dp,
        device: BluetoothDevice,
        targetState: Int,
        timeoutMillis: Long
    ): Boolean = suspendCancellableCoroutine { cont ->
        val pollIntervalMs = 100L
        var elapsed = 0L
        val thread = Thread {
            while (elapsed < timeoutMillis) {
                if (proxy.getConnectionState(device) == targetState) {
                    if (cont.isActive) cont.resume(true)
                    return@Thread
                }
                Thread.sleep(pollIntervalMs)
                elapsed += pollIntervalMs
            }
            if (cont.isActive) cont.resume(false)
        }
        thread.start()
        cont.invokeOnCancellation { thread.interrupt() }
    }
}
