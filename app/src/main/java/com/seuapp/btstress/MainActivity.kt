package com.seuapp.btstress

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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

/** Dado simples pra exibir na lista de dispositivos encontrados. */
private data class FoundDevice(
    val device: BluetoothDevice,
    val name: String,
    val isBle: Boolean,
    val isPaired: Boolean
)

@Composable
fun StressTestScreen(
    adapter: BluetoothAdapter,
    controller: TestController,
    onExport: (List<TestResult>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var intervalMs by remember { mutableStateOf("500") }
    var maxCycles by remember { mutableStateOf("100") }
    var maxBleConnections by remember { mutableStateOf("8") }
    var mode by remember { mutableStateOf(TestMode.BOTH) }
    var running by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<TestSummary?>(null) }
    var log by remember { mutableStateOf(listOf<TestResult>()) }
    var selectedDevice by remember { mutableStateOf<BluetoothDevice?>(null) }
    var scanning by remember { mutableStateOf(false) }

    val foundDevices = remember { mutableStateMapOf<String, FoundDevice>() }

    fun hasConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasScanPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun deviceName(device: BluetoothDevice): String =
        try { device.name ?: device.address } catch (e: SecurityException) { device.address }

    // Pré-carrega os já pareados (sempre visíveis, sem precisar escanear)
    LaunchedEffect(Unit) {
        if (hasConnectPermission()) {
            try {
                adapter.bondedDevices.forEach { d ->
                    foundDevices[d.address] = FoundDevice(d, deviceName(d), isBle = false, isPaired = true)
                }
            } catch (e: SecurityException) { }
        }
    }

    // Receiver de descoberta Clássica (ACTION_FOUND)
    val classicReceiver = remember {
        object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == BluetoothDevice.ACTION_FOUND) {
                    val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    device?.let {
                        val isPaired = try { it.bondState == BluetoothDevice.BOND_BONDED } catch (e: SecurityException) { false }
                        foundDevices[it.address] = FoundDevice(it, deviceName(it), isBle = false, isPaired = isPaired)
                    }
                }
            }
        }
    }

    // Callback de scan BLE
    val bleCallback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val existing = foundDevices[device.address]
                if (existing == null || !existing.isBle) {
                    foundDevices[device.address] = FoundDevice(device, deviceName(device), isBle = true, isPaired = existing?.isPaired ?: false)
                }
            }
        }
    }

    fun startScanning() {
        if (!hasScanPermission() || !hasConnectPermission()) {
            Toast.makeText(context, "Conceda as permissões de Bluetooth primeiro", Toast.LENGTH_LONG).show()
            return
        }
        scanning = true
        try {
            context.registerReceiver(classicReceiver, IntentFilter(BluetoothDevice.ACTION_FOUND))
            adapter.startDiscovery()
            adapter.bluetoothLeScanner?.startScan(bleCallback)
        } catch (e: SecurityException) {
            Toast.makeText(context, "Permissão negada para escanear", Toast.LENGTH_LONG).show()
        }
    }

    fun stopScanning() {
        scanning = false
        try {
            context.unregisterReceiver(classicReceiver)
        } catch (e: Exception) { }
        try {
            adapter.cancelDiscovery()
            adapter.bluetoothLeScanner?.stopScan(bleCallback)
        } catch (e: SecurityException) { }
    }

    // Para a busca automaticamente depois de 12s, pra não gastar bateria à toa
    LaunchedEffect(scanning) {
        if (scanning) {
            kotlinx.coroutines.delay(12_000)
            if (scanning) stopScanning()
        }
    }

    DisposableEffect(Unit) {
        onDispose { if (scanning) stopScanning() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("BT Stress Tester", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (scanning) stopScanning() else {
                    foundDevices.clear()
                    startScanning()
                }
            }) {
                Text(if (scanning) "Parar busca" else "Buscar dispositivos próximos")
            }
            if (scanning) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        Spacer(Modifier.height(8.dp))
        Text("Toque no nome da sua caixa de som na lista abaixo:", style = MaterialTheme.typography.bodyMedium)

        val devicesList = foundDevices.values.sortedByDescending { it.isPaired }
        if (devicesList.isEmpty()) {
            Text("Nenhum dispositivo encontrado ainda. Toque em \"Buscar dispositivos próximos\".")
        }
        LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
            items(devicesList) { fd ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    RadioButton(
                        selected = selectedDevice?.address == fd.device.address,
                        onClick = { selectedDevice = fd.device }
                    )
                    Column {
                        Text(fd.name)
                        Text(
                            buildString {
                                append(if (fd.isBle) "BLE" else "Clássico")
                                if (fd.isPaired) append(" · pareado")
                            },
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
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
                enabled = !running && selectedDevice != null,
                onClick = {
                    if (scanning) stopScanning()
                    running = true
                    summary = null
                    val chosen = selectedDevice
                    val config = TestConfig(
                        mode = mode,
                        targetName = chosen?.let { deviceName(it) } ?: "",
                        intervalMillis = intervalMs.toLongOrNull() ?: 500L,
                        maxCycles = maxCycles.toIntOrNull() ?: -1,
                        maxSimultaneousBleConnections = maxBleConnections.toIntOrNull() ?: 8
                    )
                    controller.start(
                        scope = scope,
                        adapter = adapter,
                        config = config,
                        pairedClassicDevice = chosen,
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
        if (selectedDevice == null) {
            Text(
                "Selecione um dispositivo na lista acima antes de iniciar.",
                style = MaterialTheme.typography.labelSmall
            )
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
