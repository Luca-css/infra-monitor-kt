package br.com.trustit.monitor

import br.com.trustit.monitor.metrics.CommandRunner
import br.com.trustit.monitor.metrics.FallbackMetricsCollector
import br.com.trustit.monitor.metrics.JvmMetricsCollector
import br.com.trustit.monitor.metrics.MetricsCollector
import br.com.trustit.monitor.metrics.MetricsParsers
import br.com.trustit.monitor.metrics.ProcMetricsCollector
import br.com.trustit.monitor.metrics.RawMetrics
import br.com.trustit.monitor.metrics.WmicMetricsCollector
import br.com.trustit.monitor.metrics.buildSystemMetrics
import br.com.trustit.monitor.metrics.collectSystemMetrics
import br.com.trustit.monitor.metrics.defaultCollector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MetricsCollectorTest {

    private val wmicCpuOutput = "\r\r\nLoadPercentage=37\r\r\n\r\r\n"
    private val wmicMemOutput = "\r\r\nFreePhysicalMemory=4194304\r\r\nTotalVisibleMemorySize=16777216\r\r\n"

    private val meminfo = """
        MemTotal:       16384000 kB
        MemFree:         2048000 kB
        MemAvailable:    8192000 kB
        Buffers:          123456 kB
    """.trimIndent()

    @Test
    fun `parses WMIC output`() {
        assertEquals(37.0, MetricsParsers.wmicCpu(wmicCpuOutput))
        assertEquals(4096L to 16384L, MetricsParsers.wmicMemory(wmicMemOutput))
        assertNull(MetricsParsers.wmicCpu("'wmic' is not recognized as an internal or external command"))
        assertNull(MetricsParsers.wmicMemory("FreePhysicalMemory=1"))
    }

    @Test
    fun `parses procfs files`() {
        assertEquals(0.52, MetricsParsers.loadAvg1m("0.52 0.58 0.59 1/389 12345\n"))
        assertNull(MetricsParsers.loadAvg1m(""))
        assertEquals(Triple(16000L, 8000L, 2000L), MetricsParsers.meminfo(meminfo))
        assertNull(MetricsParsers.meminfo("MemFree: 10 kB"))
    }

    @Test
    fun `load average is converted to a bounded percentage`() {
        assertEquals(52.0, MetricsParsers.loadToPercent(0.52), 1e-9)
        assertEquals(100.0, MetricsParsers.loadToPercent(3.5))
        assertEquals(0.0, MetricsParsers.loadToPercent(-1.0))
    }

    @Test
    fun `WMIC collector uses the command runner`() {
        val calls = mutableListOf<List<String>>()
        val runner = CommandRunner { cmd ->
            calls += cmd.toList()
            if ("cpu" in cmd) wmicCpuOutput else wmicMemOutput
        }
        val raw = WmicMetricsCollector(runner).read()
        assertEquals(RawMetrics(cpuPercent = 37.0, totalMb = 16384, freeMb = 4096, usedMb = 12288), raw)
        assertEquals("wmic", calls.first().first())
    }

    @Test
    fun `WMIC collector returns null when wmic is unavailable`() {
        assertNull(WmicMetricsCollector { "" }.read())
    }

    @Test
    fun `procfs collector uses MemAvailable for used memory`() {
        val files = mapOf("/proc/loadavg" to "0.25 0.10 0.05 1/100 1", "/proc/meminfo" to meminfo)
        val raw = ProcMetricsCollector { files[it] }.read()
        assertEquals(RawMetrics(cpuPercent = 25.0, totalMb = 16000, freeMb = 2000, usedMb = 8000), raw)
        assertNull(ProcMetricsCollector { null }.read())
    }

    @Test
    fun `fallback collector uses the first available source`() {
        val unavailable = fake("Windows", null)
        val jvm = fake("JVM (test)", RawMetrics(10.0, 1000, 500, 500))
        val collector = FallbackMetricsCollector(listOf(unavailable, jvm))
        assertEquals(10.0, collector.read()?.cpuPercent)
        assertEquals("JVM (test)", collector.platform)
    }

    @Test
    fun `JVM collector reads real values`() {
        val raw = assertNotNull(JvmMetricsCollector().read())
        assertTrue(raw.totalMb > 0)
        assertTrue(raw.cpuPercent in 0.0..100.0)
    }

    @Test
    fun `default collector always works on the current JVM`() {
        val metrics = collectSystemMetrics(defaultCollector(), "2026-01-01T00:00:00Z")
        assertTrue(metrics.ramTotalMb > 0)
        assertEquals(4, metrics.metrics.size)
    }

    @Test
    fun `builds system metrics with statuses and rounding`() {
        val m = buildSystemMetrics(RawMetrics(91.26, 8000, 400, 7600), "Linux", "2026-01-01T00:00:00Z")
        assertEquals(91.3, m.cpuPercent)
        assertEquals(95.0, m.ramPercent)
        assertEquals(7600, m.ramUsedMb)
        assertEquals("Linux", m.platform)
        assertEquals(
            listOf("critical", "critical", "critical", "ok"),
            m.metrics.map { it.status },
        )
        assertTrue(m.metrics.all { it.timestamp == "2026-01-01T00:00:00Z" })
    }

    @Test
    fun `zero total memory does not divide by zero`() {
        val m = collectSystemMetrics(fake("none", null), "t")
        assertEquals(0.0, m.ramPercent)
        assertEquals(0, m.ramTotalMb)
    }

    private fun fake(name: String, raw: RawMetrics?) = object : MetricsCollector {
        override val platform = name
        override fun read() = raw
    }
}
