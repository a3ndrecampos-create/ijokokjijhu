package com.seuapp.btstress.model

enum class TestMode {
    CLASSIC_ONLY,
    BLE_ONLY,
    BOTH
}

/**
 * Configuração de uma rodada de teste de estresse.
 *
 * @param targetName nome do dispositivo Bluetooth (ou MAC address) a buscar.
 *   Deixe vazio para listar todos os dispositivos pareados/próximos e escolher na hora.
 * @param intervalMillis intervalo entre uma tentativa e a próxima (0 = o mais rápido possível).
 * @param maxCycles número máximo de ciclos connect/disconnect. Use -1 para "rodar até falhar".
 * @param maxSimultaneousBleConnections quantas conexões GATT abrir em paralelo no módulo BLE,
 *   para achar o limite que a placa aceita.
 * @param connectTimeoutMillis tempo máximo de espera por uma conexão antes de considerar falha.
 */
data class TestConfig(
    val mode: TestMode = TestMode.BOTH,
    val targetName: String = "",
    val intervalMillis: Long = 500L,
    val maxCycles: Int = -1,
    val maxSimultaneousBleConnections: Int = 8,
    val connectTimeoutMillis: Long = 5000L
)
