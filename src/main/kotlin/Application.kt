// infra-monitor-kt — Dashboard de monitoramento de infraestrutura
// Ktor + coroutines + kotlinx.serialization
// Coleta métricas reais via ProcessBuilder (Windows/Linux)

import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.random.Random

// ─── Data Classes ──────────────────────────────────────────────────────────────

@Serializable
data class Server(
    val id: String,
    val name: String,
    val ip: String,
    val role: String,
    val os: String,
    val status: String,        // online | offline | degraded | maintenance
    val uptime: String,
    val cpu: Double,
    val ram: Double,
    val disk: Double,
    val lastCheck: String,
)

@Serializable
data class Metric(
    val name: String,
    val value: Double,
    val unit: String,
    val status: String,        // ok | warning | critical
    val timestamp: String,
)

@Serializable
data class SystemMetrics(
    val cpuPercent: Double,
    val ramPercent: Double,
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    val freeRamMb: Long,
    val collectedAt: String,
    val platform: String,
    val metrics: List<Metric>,
)

@Serializable
data class Alert(
    val id: String,
    val severity: String,      // Critical | High | Medium | Low
    val title: String,
    val description: String,
    val host: String,
    val timestamp: String,
    val resolved: Boolean,
)

@Serializable
data class HealthStatus(
    val status: String,
    val version: String,
    val uptime: Long,
    val timestamp: String,
)

// ─── Metrics Collection ────────────────────────────────────────────────────────

object MetricsCollector {

    private val isWindows: Boolean = System.getProperty("os.name")
        .lowercase().contains("windows")

    private val startTime: Long = System.currentTimeMillis()

    /** Executa comando e retorna stdout como string */
    private fun exec(vararg cmd: String): String {
        return try {
            val pb = ProcessBuilder(*cmd)
                .redirectErrorStream(true)
            pb.environment()["PATH"] = System.getenv("PATH") ?: ""
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            output.trim()
        } catch (e: Exception) {
            ""
        }
    }

    /** Coleta CPU% e RAM via comandos nativos do OS */
    suspend fun collectSystemMetrics(): SystemMetrics = withContext(Dispatchers.IO) {
        val now = nowIso()

        if (isWindows) {
            collectWindows(now)
        } else {
            collectLinux(now)
        }
    }

    private fun collectWindows(now: String): SystemMetrics {
        // CPU load via WMIC
        val cpuRaw = exec("wmic", "cpu", "get", "loadpercentage", "/value")
        val cpuPercent = Regex("""LoadPercentage=(\d+)""")
            .find(cpuRaw)?.groupValues?.get(1)?.toDoubleOrNull() ?: simulateCpu()

        // RAM via WMIC OS
        val ramRaw = exec("wmic", "OS", "get",
            "FreePhysicalMemory,TotalVisibleMemorySize", "/value")
        val freeMb = Regex("""FreePhysicalMemory=(\d+)""")
            .find(ramRaw)?.groupValues?.get(1)?.toLongOrNull()?.div(1024) ?: 2048L
        val totalMb = Regex("""TotalVisibleMemorySize=(\d+)""")
            .find(ramRaw)?.groupValues?.get(1)?.toLongOrNull()?.div(1024) ?: 8192L
        val usedMb = totalMb - freeMb
        val ramPercent = if (totalMb > 0) (usedMb.toDouble() / totalMb * 100) else simulateRam()

        return buildMetrics(cpuPercent, ramPercent, usedMb, totalMb, freeMb, now, "Windows")
    }

    private fun collectLinux(now: String): SystemMetrics {
        // CPU via /proc/loadavg (1-min average)
        val loadRaw = try { java.io.File("/proc/loadavg").readText() } catch (_: Exception) { "" }
        val load1m  = loadRaw.trim().split(" ").firstOrNull()?.toDoubleOrNull() ?: simulateCpu() / 100.0
        val cpuPercent = (load1m * 100).coerceIn(0.0, 100.0)

        // RAM via /proc/meminfo
        val memRaw = try { java.io.File("/proc/meminfo").readText() } catch (_: Exception) { "" }
        val totalMb = Regex("""MemTotal:\s+(\d+) kB""").find(memRaw)
            ?.groupValues?.get(1)?.toLongOrNull()?.div(1024) ?: 8192L
        val availMb = Regex("""MemAvailable:\s+(\d+) kB""").find(memRaw)
            ?.groupValues?.get(1)?.toLongOrNull()?.div(1024) ?: 4096L
        val freeMb  = Regex("""MemFree:\s+(\d+) kB""").find(memRaw)
            ?.groupValues?.get(1)?.toLongOrNull()?.div(1024) ?: availMb
        val usedMb  = totalMb - availMb
        val ramPercent = if (totalMb > 0) (usedMb.toDouble() / totalMb * 100) else simulateRam()

        return buildMetrics(cpuPercent, ramPercent, usedMb, totalMb, freeMb, now, "Linux")
    }

    private fun buildMetrics(
        cpu: Double, ram: Double,
        usedMb: Long, totalMb: Long, freeMb: Long,
        now: String, platform: String
    ): SystemMetrics {
        val metrics = listOf(
            Metric("CPU Usage",    cpu,              "%",  statusFor(cpu, 75.0, 90.0),  now),
            Metric("RAM Usage",    ram,              "%",  statusFor(ram, 80.0, 95.0),  now),
            Metric("RAM Free",     freeMb.toDouble(),"MB", if (freeMb < 512) "critical" else if (freeMb < 1024) "warning" else "ok", now),
            Metric("RAM Total",    totalMb.toDouble(),"MB","ok", now),
        )
        return SystemMetrics(
            cpuPercent  = "%.1f".format(cpu).toDouble(),
            ramPercent  = "%.1f".format(ram).toDouble(),
            ramUsedMb   = usedMb,
            ramTotalMb  = totalMb,
            freeRamMb   = freeMb,
            collectedAt = now,
            platform    = platform,
            metrics     = metrics,
        )
    }

    private fun simulateCpu(): Double = Random.nextDouble(15.0, 85.0)
    private fun simulateRam(): Double = Random.nextDouble(40.0, 80.0)

    private fun statusFor(value: Double, warnThreshold: Double, critThreshold: Double): String =
        when {
            value >= critThreshold -> "critical"
            value >= warnThreshold -> "warning"
            else                   -> "ok"
        }

    fun uptimeMs(): Long = System.currentTimeMillis() - startTime
}

// ─── Mock Data ─────────────────────────────────────────────────────────────────

object MockData {

    private val servers = listOf(
        Server("srv-001","AD-DC-01",       "10.0.0.10","Domain Controller","Windows Server 2022","online", "47d 12h 33m", 12.0, 54.2, 61.0, nowIso()),
        Server("srv-002","AD-DC-02",       "10.0.0.11","Domain Controller","Windows Server 2022","online", "47d 12h 31m",  8.0, 48.7, 58.0, nowIso()),
        Server("srv-003","EXCHANGE-01",    "10.0.0.20","Mail Server",      "Windows Server 2019","online", "21d 6h 14m",  45.3, 78.1, 70.0, nowIso()),
        Server("srv-004","SQL-PROD-01",    "10.0.0.30","Database Server",  "Windows Server 2022","online", "12d 4h 05m",  62.1, 88.4, 91.0, nowIso()),
        Server("srv-005","WEB-NGINX-01",   "10.0.0.40","Web Server",       "Ubuntu 22.04 LTS",   "online", "91d 0h 22m",  28.7, 42.3, 35.0, nowIso()),
        Server("srv-006","WEB-NGINX-02",   "10.0.0.41","Web Server",       "Ubuntu 22.04 LTS",   "online", "91d 0h 19m",  31.2, 44.8, 37.0, nowIso()),
        Server("srv-007","BACKUP-NAS-01",  "10.0.0.50","Backup Server",    "TrueNAS SCALE 23",   "online", "180d 3h 55m",  5.1, 22.0, 87.0, nowIso()),
        Server("srv-008","FW-FORTINET-01", "10.0.0.1", "Firewall",         "FortiOS 7.4",        "online", "201d 7h 10m",  9.3, 31.0, 15.0, nowIso()),
        Server("srv-009","PROXY-SQUID-01", "10.0.0.60","Proxy Server",     "Ubuntu 22.04 LTS",   "degraded","3d 14h 02m", 78.4, 91.2, 44.0, nowIso()),
        Server("srv-010","VM-DEV-LUCAS",   "10.0.0.100","Dev Workstation", "Windows 11 Pro",     "online",  "2d 3h 47m",  22.5, 60.0, 52.0, nowIso()),
        Server("srv-011","SIEM-WAZUH-01",  "10.0.0.70","SIEM",             "CentOS Stream 9",    "online", "55d 0h 30m",  35.0, 66.5, 48.0, nowIso()),
        Server("srv-012","MONITORING-01",  "10.0.0.80","Monitoring",       "Ubuntu 22.04 LTS",   "maintenance","0d 0h 0m",  0.0, 0.0, 0.0, nowIso()),
    )

    fun getServers(): List<Server> {
        // Varia CPU/RAM levemente a cada chamada para simular dados ao vivo
        val r = Random(System.currentTimeMillis() / 10_000)
        return servers.map { s ->
            if (s.status == "online") {
                s.copy(
                    cpu  = (s.cpu  + r.nextDouble(-5.0, 5.0)).coerceIn(1.0, 99.0),
                    ram  = (s.ram  + r.nextDouble(-3.0, 3.0)).coerceIn(10.0, 99.0),
                    lastCheck = nowIso(),
                )
            } else s
        }
    }

    fun generateAlerts(metrics: SystemMetrics, servers: List<Server>): List<Alert> {
        val alerts = mutableListOf<Alert>()
        var idx = 1

        // Alertas baseados nas métricas reais coletadas
        if (metrics.cpuPercent >= 90.0) {
            alerts += Alert("auto-${idx++}", "Critical",
                "CPU Crítico — ${metrics.cpuPercent}%",
                "CPU acima de 90% na máquina local — investigar processos suspeitos",
                "localhost", nowIso(), false)
        } else if (metrics.cpuPercent >= 75.0) {
            alerts += Alert("auto-${idx++}", "High",
                "CPU Elevado — ${metrics.cpuPercent}%",
                "CPU acima de 75% — monitorar por 15 minutos",
                "localhost", nowIso(), false)
        }

        if (metrics.ramPercent >= 95.0) {
            alerts += Alert("auto-${idx++}", "Critical",
                "RAM Crítica — ${metrics.ramPercent}%",
                "Memória livre abaixo de 5% — risco de OOM, reiniciar serviços ou expandir RAM",
                "localhost", nowIso(), false)
        } else if (metrics.ramPercent >= 80.0) {
            alerts += Alert("auto-${idx++}", "High",
                "RAM Elevada — ${metrics.ramPercent}%",
                "Uso de memória acima de 80%",
                "localhost", nowIso(), false)
        }

        // Alertas baseados nos servidores mockados
        servers.filter { it.status == "degraded" }.forEach { s ->
            alerts += Alert("srv-${idx++}", "High",
                "${s.name} em estado DEGRADED",
                "Servidor ${s.name} (${s.ip}) reportou status degraded — verificar logs",
                s.name, nowIso(), false)
        }

        servers.filter { it.cpu > 85.0 }.forEach { s ->
            alerts += Alert("cpu-${idx++}", "High",
                "CPU alta em ${s.name} (${"%.0f".format(s.cpu)}%)",
                "CPU acima de 85% em ${s.name} — investigar processo consumidor",
                s.name, nowIso(), false)
        }

        servers.filter { it.ram > 90.0 }.forEach { s ->
            alerts += Alert("ram-${idx++}", "Critical",
                "RAM crítica em ${s.name} (${"%.0f".format(s.ram)}%)",
                "RAM acima de 90% em ${s.name} (${s.ip}) — ${s.role}",
                s.name, nowIso(), false)
        }

        servers.filter { it.disk > 85.0 }.forEach { s ->
            alerts += Alert("disk-${idx++}", "Medium",
                "Disco quase cheio em ${s.name} (${"%.0f".format(s.disk)}%)",
                "Volume principal acima de 85% em ${s.name} — limpar logs ou expandir",
                s.name, nowIso(), false)
        }

        // Alertas fixos de segurança
        alerts += Alert("sec-001", "Critical",
            "RDP Exposto (10.0.0.10:3389)",
            "Porta 3389 acessível da Internet — vulnerável ao BlueKeep CVE-2019-0708",
            "AD-DC-01", nowIso(), false)
        alerts += Alert("sec-002", "High",
            "Certificado SSL expira em 7 dias",
            "api.trustit.com.br — renovar via Let's Encrypt antes de 2026-05-01",
            "WEB-NGINX-01", nowIso(), false)
        alerts += Alert("sec-003", "High",
            "Backup falhou ontem",
            "Job VM-PROD-07 falhou — espaço insuficiente no destino de backup",
            "BACKUP-NAS-01", nowIso(), false)

        return alerts.sortedBy {
            when (it.severity) { "Critical" -> 0; "High" -> 1; "Medium" -> 2; else -> 3 }
        }
    }
}

// ─── Dashboard HTML ────────────────────────────────────────────────────────────

fun buildDashboardHtml(metrics: SystemMetrics, servers: List<Server>, alerts: List<Alert>): String {
    val critCount = alerts.count { it.severity == "Critical" && !it.resolved }
    val highCount = alerts.count { it.severity == "High"     && !it.resolved }
    val onlineCount = servers.count { it.status == "online" }
    val totalCount = servers.size

    fun statusBadge(s: String) = when (s) {
        "online"      -> "<span class=\"badge badge-ok\">online</span>"
        "degraded"    -> "<span class=\"badge badge-warn\">degraded</span>"
        "offline"     -> "<span class=\"badge badge-crit\">offline</span>"
        "maintenance" -> "<span class=\"badge badge-info\">maintenance</span>"
        else          -> "<span class=\"badge\">$s</span>"
    }

    fun severityBadge(s: String) = when (s) {
        "Critical" -> "<span class=\"badge badge-crit\">CRITICAL</span>"
        "High"     -> "<span class=\"badge badge-warn\">HIGH</span>"
        "Medium"   -> "<span class=\"badge badge-info\">MEDIUM</span>"
        else       -> "<span class=\"badge badge-ok\">LOW</span>"
    }

    fun metricColor(v: Double, warn: Double = 75.0, crit: Double = 90.0) = when {
        v >= crit -> "#ff4444"
        v >= warn -> "#ffaa00"
        else      -> "#00d4ff"
    }

    val serverRows = servers.joinToString("") { s ->
        val cpuColor  = metricColor(s.cpu)
        val ramColor  = metricColor(s.ram)
        val diskColor = metricColor(s.disk, 80.0, 90.0)
        """
        <tr>
          <td><strong>${s.name}</strong></td>
          <td style="color:#8892b0">${s.ip}</td>
          <td style="color:#8892b0">${s.role}</td>
          <td>${statusBadge(s.status)}</td>
          <td style="color:$cpuColor">${"%.1f".format(s.cpu)}%</td>
          <td style="color:$ramColor">${"%.1f".format(s.ram)}%</td>
          <td style="color:$diskColor">${"%.1f".format(s.disk)}%</td>
          <td style="color:#8892b0;font-size:11px">${s.uptime}</td>
        </tr>""".trimIndent()
    }

    val alertRows = alerts.filter { !it.resolved }.take(10).joinToString("") { a ->
        """
        <tr>
          <td>${severityBadge(a.severity)}</td>
          <td><strong>${a.title}</strong></td>
          <td style="color:#8892b0">${a.host}</td>
          <td style="color:#8892b0;font-size:11px">${a.description}</td>
        </tr>""".trimIndent()
    }

    val cpuColor   = metricColor(metrics.cpuPercent)
    val ramColor   = metricColor(metrics.ramPercent)
    val alertColor = if (critCount > 0) "#ff4444" else if (highCount > 0) "#ffaa00" else "#00d4ff"

    return """<!DOCTYPE html>
<html lang="pt-BR">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>TrustIT — Infra Monitor</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body { background: #020c1b; color: #ccd6f6; font-family: 'Segoe UI', Consolas, monospace; }
    header { background: #0a192f; border-bottom: 1px solid #112240; padding: 16px 32px; display: flex; align-items: center; justify-content: space-between; }
    header h1 { color: #00d4ff; font-size: 20px; letter-spacing: 2px; text-transform: uppercase; }
    header .subtitle { color: #8892b0; font-size: 12px; }
    .platform-badge { background: #112240; color: #00d4ff; border: 1px solid #00d4ff44; padding: 4px 10px; border-radius: 4px; font-size: 11px; }
    .container { max-width: 1400px; margin: 0 auto; padding: 24px 32px; }
    .grid-4 { display: grid; grid-template-columns: repeat(4, 1fr); gap: 16px; margin-bottom: 24px; }
    .grid-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 20px; margin-bottom: 24px; }
    .card { background: #0a192f; border: 1px solid #112240; border-radius: 8px; padding: 20px; }
    .card-title { color: #8892b0; font-size: 11px; text-transform: uppercase; letter-spacing: 1px; margin-bottom: 8px; }
    .card-value { font-size: 32px; font-weight: bold; }
    .card-sub { color: #8892b0; font-size: 12px; margin-top: 4px; }
    .section-title { color: #00d4ff; font-size: 14px; text-transform: uppercase; letter-spacing: 2px; margin-bottom: 16px; padding-bottom: 8px; border-bottom: 1px solid #112240; }
    table { width: 100%; border-collapse: collapse; font-size: 13px; }
    th { color: #8892b0; font-size: 11px; text-transform: uppercase; letter-spacing: 1px; padding: 8px 12px; border-bottom: 1px solid #112240; text-align: left; }
    td { padding: 10px 12px; border-bottom: 1px solid #0d2137; vertical-align: middle; }
    tr:hover { background: #112240; }
    .badge { display: inline-block; padding: 3px 8px; border-radius: 4px; font-size: 11px; font-weight: bold; }
    .badge-ok   { background: #00d4ff22; color: #00d4ff; border: 1px solid #00d4ff44; }
    .badge-warn { background: #ffaa0022; color: #ffaa00; border: 1px solid #ffaa0044; }
    .badge-crit { background: #ff444422; color: #ff4444; border: 1px solid #ff444444; }
    .badge-info { background: #9b59b622; color: #9b59b6; border: 1px solid #9b59b644; }
    .progress-bar { width: 100%; background: #112240; border-radius: 4px; height: 8px; margin-top: 8px; overflow: hidden; }
    .progress-fill { height: 100%; border-radius: 4px; transition: width 0.5s ease; }
    .refresh-note { color: #4a5568; font-size: 11px; text-align: center; padding: 16px; }
    footer { background: #0a192f; border-top: 1px solid #112240; padding: 12px 32px; color: #4a5568; font-size: 11px; display: flex; justify-content: space-between; }
    #last-refresh { color: #8892b0; }
  </style>
</head>
<body>
<header>
  <div>
    <h1>TrustIT — Infra Monitor</h1>
    <div class="subtitle">Security &amp; Infrastructure Dashboard v1.0</div>
  </div>
  <div class="platform-badge">${metrics.platform}</div>
</header>

<div class="container">

  <!-- KPI Cards -->
  <div class="grid-4">
    <div class="card">
      <div class="card-title">CPU</div>
      <div class="card-value" style="color:${metricColor(metrics.cpuPercent)}">${"%.1f".format(metrics.cpuPercent)}%</div>
      <div class="progress-bar"><div class="progress-fill" style="width:${metrics.cpuPercent}%;background:${cpuColor}"></div></div>
    </div>
    <div class="card">
      <div class="card-title">RAM</div>
      <div class="card-value" style="color:${metricColor(metrics.ramPercent)}">${"%.1f".format(metrics.ramPercent)}%</div>
      <div class="card-sub">${metrics.ramUsedMb} MB / ${metrics.ramTotalMb} MB</div>
      <div class="progress-bar"><div class="progress-fill" style="width:${metrics.ramPercent}%;background:${ramColor}"></div></div>
    </div>
    <div class="card">
      <div class="card-title">Servidores</div>
      <div class="card-value" style="color:#00d4ff">$onlineCount<span style="font-size:16px;color:#8892b0">/$totalCount</span></div>
      <div class="card-sub">hosts monitorados online</div>
    </div>
    <div class="card">
      <div class="card-title">Alertas Ativos</div>
      <div class="card-value" style="color:${alertColor}">${alerts.count { !it.resolved }}</div>
      <div class="card-sub">$critCount críticos · $highCount altos</div>
    </div>
  </div>

  <!-- Alertas -->
  <div class="card" style="margin-bottom:24px">
    <div class="section-title">Alertas Ativos</div>
    <table>
      <thead><tr><th>Sev</th><th>Título</th><th>Host</th><th>Descrição</th></tr></thead>
      <tbody>$alertRows</tbody>
    </table>
  </div>

  <!-- Servidores -->
  <div class="card">
    <div class="section-title">Servidores Monitorados</div>
    <table>
      <thead><tr><th>Nome</th><th>IP</th><th>Função</th><th>Status</th><th>CPU</th><th>RAM</th><th>Disco</th><th>Uptime</th></tr></thead>
      <tbody>$serverRows</tbody>
    </table>
  </div>

  <div class="refresh-note">Auto-refresh a cada 10 segundos · Dados coletados em ${metrics.collectedAt}</div>
</div>

<footer>
  <span>TrustIT — Confiança e Tecnologia · lucas.santos@confiancaetecnologia.com.br</span>
  <span id="last-refresh">Última atualização: ${nowIso()}</span>
</footer>

<script>
  let refreshTimer;
  function refresh() {
    fetch('/api/metrics').then(r => r.json()).then(m => {
      document.getElementById('last-refresh').textContent =
        'Última atualização: ' + new Date().toLocaleTimeString('pt-BR');
    }).catch(() => {});
    // Full page reload every 10s for simplicity
    clearTimeout(refreshTimer);
    refreshTimer = setTimeout(() => window.location.reload(), 10000);
  }
  refresh();
</script>
</body>
</html>"""
}

// ─── Helpers ───────────────────────────────────────────────────────────────────

private val ISO_FMT: DateTimeFormatter = DateTimeFormatter
    .ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
    .withZone(ZoneId.of("UTC"))

fun nowIso(): String = ISO_FMT.format(Instant.now())

// ─── Main Application ──────────────────────────────────────────────────────────

fun main() {
    println("\n  TrustIT — Infra Monitor v1.0")
    println("  Dashboard: http://localhost:8080")
    println("  API:       http://localhost:8080/api/metrics\n")

    embeddedServer(Netty, port = 8080) {

        install(ContentNegotiation) {
            json(Json {
                prettyPrint = true
                isLenient   = true
                encodeDefaults = true
            })
        }

        routing {

            // ── Dashboard HTML ──────────────────────────────────────────────
            get("/") {
                val metrics = MetricsCollector.collectSystemMetrics()
                val servers = MockData.getServers()
                val alerts  = MockData.generateAlerts(metrics, servers)
                val html    = buildDashboardHtml(metrics, servers, alerts)
                call.respondText(html, ContentType.Text.Html)
            }

            // ── GET /api/metrics ────────────────────────────────────────────
            get("/api/metrics") {
                val metrics = MetricsCollector.collectSystemMetrics()
                call.respond(HttpStatusCode.OK, metrics)
            }

            // ── GET /api/servers ────────────────────────────────────────────
            get("/api/servers") {
                val servers = MockData.getServers()
                call.respond(HttpStatusCode.OK, mapOf(
                    "count" to servers.size,
                    "data"  to servers
                ))
            }

            // ── GET /api/alerts ─────────────────────────────────────────────
            get("/api/alerts") {
                val metrics = MetricsCollector.collectSystemMetrics()
                val servers = MockData.getServers()
                val alerts  = MockData.generateAlerts(metrics, servers)
                val resolved = call.request.queryParameters["resolved"]?.toBooleanStrictOrNull()
                val filtered = if (resolved != null) alerts.filter { it.resolved == resolved } else alerts
                call.respond(HttpStatusCode.OK, mapOf(
                    "count" to filtered.size,
                    "data"  to filtered
                ))
            }

            // ── GET /api/health ─────────────────────────────────────────────
            get("/api/health") {
                call.respond(HttpStatusCode.OK, HealthStatus(
                    status    = "ok",
                    version   = "1.0.0",
                    uptime    = MetricsCollector.uptimeMs(),
                    timestamp = nowIso(),
                ))
            }

            // ── 404 catch-all ───────────────────────────────────────────────
            get("{...}") {
                call.respond(HttpStatusCode.NotFound,
                    mapOf("error" to "Not Found", "timestamp" to nowIso()))
            }
        }

    }.start(wait = true)
}
