package com.seuapp.btstress

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.seuapp.btstress.core.TestController
import com.seuapp.btstress.export.CsvExporter
import com.seuapp.btstress.model.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var controller: TestController
    private lateinit var adapter: BluetoothAdapter

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.any { !it }) {
            Toast.makeText(this, "Permissões de Bluetooth são necessárias", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        adapter = btManager.adapter
        controller = TestController(this)

        requestBtPermissionsIfNeeded()

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    StressTestScreen(
                        adapter = adapter,
                        controller = controller,
                        onExport = { results ->
                            val file = CsvExporter.export(this, results)
                            Toast.makeText(this, "Exportado: ${file.absolutePath}", Toast.LENGTH_LONG).show()
                        }
                    )
                }
            }
        }
    }

    private fun requestBtPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val needed = listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            ).filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
        } else {
            val needed = listOf(Manifest.permission.ACCESS_FINE_LOCATION).filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
        }
    }
}

@Composable
fun StressTestScreen(
    adapter: BluetoothAdapter,
    controller: TestController,
    onExport: (List<TestResult>) -> Unit
) {
    val scope = rememberCoroutineScope()
    var targetName by remember { mutableStateOf("") }
    var intervalMs by remember { mutableStateOf("500") }
    var maxCycles by remember { mutableStateOf("100") }
    var maxBleConnections by remember { mutableStateOf("8") }
    var mode by remember { mutableStateOf(TestMode.BOTH) }
    var running by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<TestSummary?>(null) }
    var log by remember { mutableStateOf(listOf<TestResult>()) }
    var selectedPairedDevice by remember { mutableStateOf<BluetoothDevice?>(null) }

    val pairedDevices = remember {
        try { adapter.bondedDevices.toList() } catch (e: SecurityException) { emptyList() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("BT Stress Tester", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))

        Text("Dispositivo pareado (para módulo Clássico/A2DP):")
        pairedDevices.forEach { device ->
            val name = try { device.name ?: device.address } catch (e: SecurityException) { device.address }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                RadioButton(
                    selected = selectedPairedDevice == device,
                    onClick = { selectedPairedDevice = device }
                )
                Text(name)
            }
        }
        if (pairedDevices.isEmpty()) {
            Text("Nenhum dispositivo pareado. Pareie a placa nas Configurações do Android antes de testar o módulo Clássico.")
        }

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = targetName,
            onValueChange = { targetName = it },
            label = { Text("Nome ou MAC da placa (busca BLE)") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TestMode.values().forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == m, onClick = { mode = m })
                    Text(
                        when (m) {
                            TestMode.CLASSIC_ONLY -> "Clássico"
                            TestMode.BLE_ONLY -> "BLE"
                            TestMode.BOTH -> "Ambos"
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = intervalMs,
            onValueChange = { intervalMs = it },
            label = { Text("Intervalo entre tentativas (ms)") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = maxCycles,
            onValueChange = { maxCycles = it },
            label = { Text("Nº máximo de ciclos (-1 = até falhar)") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = maxBleConnections,
            onValueChange = { maxBleConnections = it },
            label = { Text("Máx. conexões BLE simultâneas a tentar") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(16.dp))
        Row {
            Button(
                enabled = !running,
                onClick = {
                    running = true
                    summary = null
                    val config = TestConfig(
                        mode = mode,
                        targetName = targetName,
                        intervalMillis = intervalMs.toLongOrNull() ?: 500L,
                        maxCycles = maxCycles.toIntOrNull() ?: -1,
                        maxSimultaneousBleConnections = maxBleConnections.toIntOrNull() ?: 8
                    )
                    controller.start(
                        scope = scope,
                        adapter = adapter,
                        config = config,
                        pairedClassicDevice = selectedPairedDevice,
                        onFinished = { result ->
                            running = false
                            summary = result
                        }
                    )
                    // atualiza log periodicamente
                    scope.launch {
                        while (running) {
                            log = controller.currentResults()
                            kotlinx.coroutines.delay(500)
                        }
                        log = controller.currentResults()
                    }
                }
            ) { Text("Iniciar teste") }

            Spacer(Modifier.width(8.dp))

            Button(
                enabled = running,
                onClick = {
                    controller.stopAll()
                    running = false
                }
            ) { Text("Parar") }

            Spacer(Modifier.width(8.dp))

            Button(
                enabled = log.isNotEmpty(),
                onClick = { onExport(log) }
            ) { Text("Exportar CSV") }
        }

        Spacer(Modifier.height(16.dp))
        summary?.let { s ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Resumo do teste", style = MaterialTheme.typography.titleMedium)
                    Text("Tentativas: ${s.totalAttempts}  |  Sucessos: ${s.successCount}  |  Falhas: ${s.failureCount}")
                    Text("Latência média: ${"%.0f".format(s.averageLatencyMillis)} ms")
                    Text("Primeira falha no ciclo: ${s.firstFailureAtCycle ?: "nenhuma falha"}")
                    Text("Máx. conexões BLE simultâneas alcançadas: ${s.maxSimultaneousBleConnectionsReached}")
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Log ao vivo (últimos ${log.size}):", style = MaterialTheme.typography.titleMedium)
        LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
            items(log.reversed()) { r ->
                Text("[${r.protocol}] ciclo ${r.cycleNumber} — ${r.outcome} — ${r.latencyMillis}ms ${r.detail}")
            }
        }
    }
}
