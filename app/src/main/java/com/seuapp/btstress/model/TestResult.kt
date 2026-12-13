package com.seuapp.btstress.model

enum class Protocol { CLASSIC, BLE }

enum class Outcome { SUCCESS, TIMEOUT, REJECTED, ERROR }

/**
 * Registro de uma única tentativa de conexão/desconexão.
 */
data class TestResult(
    val cycleNumber: Int,
    val protocol: Protocol,
    val timestampMillis: Long,
    val latencyMillis: Long,
    val outcome: Outcome,
    val detail: String = ""
)

/**
 * Resumo agregado ao final (ou durante) do teste.
 */
data class TestSummary(
    val totalAttempts: Int,
    val successCount: Int,
    val failureCount: Int,
    val averageLatencyMillis: Double,
    val firstFailureAtCycle: Int?,
    val maxSimultaneousBleConnectionsReached: Int
)
