package br.com.trustit.monitor

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Limiares usados nas métricas, nos alertas e nas cores do dashboard. */
object Thresholds {
    const val CPU_WARNING = 75.0
    const val CPU_CRITICAL = 90.0
    const val RAM_WARNING = 80.0
    const val RAM_CRITICAL = 95.0
    const val FREE_RAM_WARNING_MB = 1024L
    const val FREE_RAM_CRITICAL_MB = 512L

    const val SERVER_CPU_HIGH = 85.0
    const val SERVER_RAM_CRITICAL = 90.0
    const val SERVER_DISK_MEDIUM = 85.0

    const val COLOR_WARNING = 75.0
    const val COLOR_CRITICAL = 90.0
    const val DISK_COLOR_WARNING = 80.0
}

/** `critical` se value >= crit, `warning` se value >= warn, senão `ok`. */
fun statusFor(value: Double, warnThreshold: Double, critThreshold: Double): String =
    when {
        value >= critThreshold -> "critical"
        value >= warnThreshold -> "warning"
        else -> "ok"
    }

/** Status da memória livre em MB (quanto menos, pior). */
fun freeRamStatus(freeMb: Long): String =
    when {
        freeMb < Thresholds.FREE_RAM_CRITICAL_MB -> "critical"
        freeMb < Thresholds.FREE_RAM_WARNING_MB -> "warning"
        else -> "ok"
    }

/** Arredonda para 1 casa decimal sem depender do Locale. */
fun round1(value: Double): Double = (value * 10).roundToLong() / 10.0

/** Formata com 1 casa decimal usando ponto como separador. */
fun fmt1(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

/** Formata sem casas decimais. */
fun fmt0(value: Double): String = String.format(Locale.ROOT, "%.0f", value)

private val ISO_FMT: DateTimeFormatter = DateTimeFormatter
    .ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
    .withZone(ZoneId.of("UTC"))

fun nowIso(): String = ISO_FMT.format(Instant.now())
