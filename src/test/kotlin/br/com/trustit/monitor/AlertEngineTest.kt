package br.com.trustit.monitor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlertEngineTest {

    private val now = "2026-01-01T00:00:00Z"

    private fun metrics(cpu: Double, ram: Double) = SystemMetrics(
        cpuPercent = cpu,
        ramPercent = ram,
        ramUsedMb = 0,
        ramTotalMb = 0,
        freeRamMb = 0,
        collectedAt = now,
        platform = "test",
        metrics = emptyList(),
    )

    private fun server(
        name: String,
        status: String = "online",
        cpu: Double = 10.0,
        ram: Double = 10.0,
        disk: Double = 10.0,
    ) = Server("id-$name", name, "192.0.2.1", "Role", "OS", status, "1d", cpu, ram, disk, now)

    private val fixedSecurityAlerts = setOf("sec-001", "sec-002", "sec-003")

    @Test
    fun `statusFor applies warning and critical thresholds`() {
        assertEquals("ok", statusFor(74.9, 75.0, 90.0))
        assertEquals("warning", statusFor(75.0, 75.0, 90.0))
        assertEquals("critical", statusFor(90.0, 75.0, 90.0))
        assertEquals("ok", freeRamStatus(1024))
        assertEquals("warning", freeRamStatus(1023))
        assertEquals("critical", freeRamStatus(511))
    }

    @Test
    fun `healthy environment only has the fixed security alerts`() {
        val alerts = AlertEngine.generateAlerts(metrics(10.0, 20.0), listOf(server("A")), now)
        assertEquals(fixedSecurityAlerts, alerts.map { it.id }.toSet())
    }

    @Test
    fun `local CPU and RAM thresholds`() {
        val high = AlertEngine.generateAlerts(metrics(75.0, 80.0), emptyList(), now)
        assertTrue(high.any { it.title == "CPU Elevado — 75.0%" && it.severity == "High" })
        assertTrue(high.any { it.title == "RAM Elevada — 80.0%" && it.severity == "High" })

        val critical = AlertEngine.generateAlerts(metrics(90.0, 95.0), emptyList(), now)
        assertTrue(critical.any { it.title == "CPU Crítico — 90.0%" && it.severity == "Critical" })
        assertTrue(critical.any { it.title == "RAM Crítica — 95.0%" && it.severity == "Critical" })
        assertFalse(critical.any { it.title.startsWith("CPU Elevado") })
    }

    @Test
    fun `server based alerts`() {
        val servers = listOf(
            server("DEG", status = "degraded"),
            server("CPU", cpu = 85.1),
            server("RAM", ram = 90.5),
            server("DISK", disk = 87.0),
            server("EDGE", cpu = 85.0, ram = 90.0, disk = 85.0), // limites são exclusivos
        )
        val alerts = AlertEngine.generateAlerts(metrics(0.0, 0.0), servers, now)
            .filterNot { it.id in fixedSecurityAlerts }

        assertEquals(
            listOf(
                "RAM crítica em RAM (91%)",
                "DEG em estado DEGRADED",
                "CPU alta em CPU (85%)",
                "Disco quase cheio em DISK (87%)",
            ),
            alerts.map { it.title },
        )
        assertTrue(alerts.none { it.host == "EDGE" })
        assertTrue(alerts.all { it.timestamp == now && !it.resolved })
    }

    @Test
    fun `alerts are sorted by severity`() {
        val alerts = AlertEngine.generateAlerts(
            metrics(95.0, 50.0),
            listOf(server("X", disk = 99.0)),
            now,
        )
        val ranks = alerts.map { severityRank(it.severity) }
        assertEquals(ranks.sorted(), ranks)
        assertEquals("Critical", alerts.first().severity)
        assertEquals("Medium", alerts.last().severity)
    }

    @Test
    fun `filterResolved keeps everything when the filter is null`() {
        val alerts = AlertEngine.generateAlerts(metrics(0.0, 0.0), emptyList(), now)
        assertEquals(alerts, AlertEngine.filterResolved(alerts, null))
        assertEquals(alerts, AlertEngine.filterResolved(alerts, false))
        assertEquals(emptyList(), AlertEngine.filterResolved(alerts, true))
    }

    @Test
    fun `mock servers vary deterministically by seed`() {
        val a = MockData.getServers(seed = 42, now = now)
        val b = MockData.getServers(seed = 42, now = now)
        assertEquals(a, b)
        assertEquals(12, a.size)
        val maintenance = a.single { it.status == "maintenance" }
        assertEquals(0.0, maintenance.cpu)
        assertTrue(a.filter { it.status == "online" }.all { it.cpu in 1.0..99.0 && it.ram in 10.0..99.0 })
    }
}
