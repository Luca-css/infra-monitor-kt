package br.com.trustit.monitor.metrics

import br.com.trustit.monitor.Metric
import br.com.trustit.monitor.SystemMetrics
import br.com.trustit.monitor.Thresholds
import br.com.trustit.monitor.freeRamStatus
import br.com.trustit.monitor.nowIso
import br.com.trustit.monitor.round1
import br.com.trustit.monitor.statusFor
import java.io.File
import java.lang.management.ManagementFactory

/** Leitura bruta de CPU/RAM de uma fonte específica do sistema operacional. */
data class RawMetrics(
    val cpuPercent: Double,
    val totalMb: Long,
    val freeMb: Long,
    val usedMb: Long,
)

/** Fonte de métricas do host local. */
interface MetricsCollector {
    /** Nome exibido no dashboard (ex.: "Windows", "Linux"). */
    val platform: String

    /** Lê CPU/RAM; retorna `null` se a fonte não estiver disponível. */
    fun read(): RawMetrics?
}

/** Executa um comando e devolve o stdout (ou string vazia em caso de erro). */
fun interface CommandRunner {
    fun run(vararg cmd: String): String
}

val processRunner = CommandRunner { cmd ->
    try {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().readText()
        proc.waitFor()
        output.trim()
    } catch (_: Exception) {
        ""
    }
}

/** Parsers puros das saídas de WMIC e de /proc. */
object MetricsParsers {
    private val WMIC_CPU = Regex("""LoadPercentage=(\d+)""")
    private val WMIC_FREE = Regex("""FreePhysicalMemory=(\d+)""")
    private val WMIC_TOTAL = Regex("""TotalVisibleMemorySize=(\d+)""")
    private val MEM_TOTAL = Regex("""MemTotal:\s+(\d+) kB""")
    private val MEM_AVAILABLE = Regex("""MemAvailable:\s+(\d+) kB""")
    private val MEM_FREE = Regex("""MemFree:\s+(\d+) kB""")

    private fun Regex.long(text: String): Long? = find(text)?.groupValues?.get(1)?.toLongOrNull()

    /** `wmic cpu get loadpercentage /value` → % de CPU. */
    fun wmicCpu(output: String): Double? = WMIC_CPU.long(output)?.toDouble()

    /** `wmic OS get FreePhysicalMemory,TotalVisibleMemorySize /value` → (livre MB, total MB). */
    fun wmicMemory(output: String): Pair<Long, Long>? {
        val freeKb = WMIC_FREE.long(output) ?: return null
        val totalKb = WMIC_TOTAL.long(output) ?: return null
        return freeKb / 1024 to totalKb / 1024
    }

    /** `/proc/loadavg` → load average de 1 minuto. */
    fun loadAvg1m(content: String): Double? =
        content.trim().split(Regex("""\s+""")).firstOrNull()?.toDoubleOrNull()

    /** Converte load average em "percentual" (load × 100, limitado a 0–100). */
    fun loadToPercent(load: Double): Double = (load * 100).coerceIn(0.0, 100.0)

    /** `/proc/meminfo` → (total, disponível, livre) em MB. */
    fun meminfo(content: String): Triple<Long, Long, Long>? {
        val totalKb = MEM_TOTAL.long(content) ?: return null
        val availKb = MEM_AVAILABLE.long(content) ?: return null
        val freeKb = MEM_FREE.long(content) ?: availKb
        return Triple(totalKb / 1024, availKb / 1024, freeKb / 1024)
    }
}

/** Windows: coleta via WMIC (descontinuado pela Microsoft, mas ainda presente em muitas versões). */
class WmicMetricsCollector(private val runner: CommandRunner = processRunner) : MetricsCollector {
    override val platform = "Windows"

    override fun read(): RawMetrics? {
        val cpu = MetricsParsers.wmicCpu(runner.run("wmic", "cpu", "get", "loadpercentage", "/value"))
            ?: return null
        val (freeMb, totalMb) = MetricsParsers.wmicMemory(
            runner.run("wmic", "OS", "get", "FreePhysicalMemory,TotalVisibleMemorySize", "/value"),
        ) ?: return null
        return RawMetrics(cpu, totalMb, freeMb, totalMb - freeMb)
    }
}

/** Linux: coleta via /proc/loadavg e /proc/meminfo. */
class ProcMetricsCollector(
    private val readFile: (String) -> String? = { path ->
        try {
            File(path).readText()
        } catch (_: Exception) {
            null
        }
    },
) : MetricsCollector {
    override val platform = "Linux"

    override fun read(): RawMetrics? {
        val load = readFile("/proc/loadavg")?.let(MetricsParsers::loadAvg1m) ?: return null
        val (totalMb, availMb, freeMb) = readFile("/proc/meminfo")?.let(MetricsParsers::meminfo) ?: return null
        return RawMetrics(MetricsParsers.loadToPercent(load), totalMb, freeMb, totalMb - availMb)
    }
}

/** Fallback multiplataforma usando o OperatingSystemMXBean da JVM. */
class JvmMetricsCollector(
    private val osName: String = System.getProperty("os.name") ?: "unknown",
) : MetricsCollector {
    override val platform = "JVM ($osName)"

    override fun read(): RawMetrics? {
        val bean = ManagementFactory.getOperatingSystemMXBean()
            as? com.sun.management.OperatingSystemMXBean ?: return null
        val totalMb = bean.totalMemorySize / (1024 * 1024)
        val freeMb = bean.freeMemorySize / (1024 * 1024)
        val cpu = (bean.cpuLoad * 100).coerceIn(0.0, 100.0)
        return RawMetrics(cpu, totalMb, freeMb, totalMb - freeMb)
    }
}

/** Tenta cada coletor em ordem e usa o primeiro que responder. */
class FallbackMetricsCollector(private val collectors: List<MetricsCollector>) : MetricsCollector {
    init {
        require(collectors.isNotEmpty()) { "at least one collector is required" }
    }

    @Volatile
    override var platform: String = collectors.first().platform
        private set

    override fun read(): RawMetrics? {
        for (c in collectors) {
            val raw = c.read() ?: continue
            platform = c.platform
            return raw
        }
        return null
    }
}

/** Coletor padrão para o SO atual: WMIC/procfs com fallback para a JVM. */
fun defaultCollector(osName: String = System.getProperty("os.name") ?: ""): MetricsCollector {
    val os = osName.lowercase()
    val primary: List<MetricsCollector> = when {
        "windows" in os -> listOf(WmicMetricsCollector())
        "linux" in os -> listOf(ProcMetricsCollector())
        else -> emptyList()
    }
    return FallbackMetricsCollector(primary + JvmMetricsCollector(osName))
}

/** Monta o [SystemMetrics] exposto pela API a partir da leitura bruta. */
fun buildSystemMetrics(raw: RawMetrics, platform: String, now: String = nowIso()): SystemMetrics {
    val ramPercent = if (raw.totalMb > 0) raw.usedMb.toDouble() / raw.totalMb * 100 else 0.0
    val metrics = listOf(
        Metric("CPU Usage", raw.cpuPercent, "%", statusFor(raw.cpuPercent, Thresholds.CPU_WARNING, Thresholds.CPU_CRITICAL), now),
        Metric("RAM Usage", ramPercent, "%", statusFor(ramPercent, Thresholds.RAM_WARNING, Thresholds.RAM_CRITICAL), now),
        Metric("RAM Free", raw.freeMb.toDouble(), "MB", freeRamStatus(raw.freeMb), now),
        Metric("RAM Total", raw.totalMb.toDouble(), "MB", "ok", now),
    )
    return SystemMetrics(
        cpuPercent = round1(raw.cpuPercent),
        ramPercent = round1(ramPercent),
        ramUsedMb = raw.usedMb,
        ramTotalMb = raw.totalMb,
        freeRamMb = raw.freeMb,
        collectedAt = now,
        platform = platform,
        metrics = metrics,
    )
}

/** Lê o coletor e monta o [SystemMetrics]; se nada estiver disponível, retorna zeros. */
fun collectSystemMetrics(collector: MetricsCollector, now: String = nowIso()): SystemMetrics {
    val raw = collector.read() ?: RawMetrics(0.0, 0, 0, 0)
    return buildSystemMetrics(raw, collector.platform, now)
}
