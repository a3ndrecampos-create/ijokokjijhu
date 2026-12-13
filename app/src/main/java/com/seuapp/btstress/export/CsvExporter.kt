package com.seuapp.btstress.export

import android.content.Context
import android.os.Environment
import com.seuapp.btstress.model.TestResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

object CsvExporter {

    fun export(context: Context, results: List<TestResult>): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val file = File(dir, "bt_stress_test_$timestamp.csv")

        file.bufferedWriter().use { writer ->
            writer.write("ciclo,protocolo,timestamp,latencia_ms,resultado,detalhe\n")
            results.forEach { r ->
                writer.write(
                    "${r.cycleNumber},${r.protocol},${r.timestampMillis},${r.latencyMillis},${r.outcome},\"${r.detail}\"\n"
                )
            }
        }
        return file
    }
}
