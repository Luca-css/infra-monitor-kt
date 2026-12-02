package br.com.trustit.monitor

/** Escapa texto para inserção segura em HTML. */
fun escapeHtml(text: String): String = buildString(text.length) {
    for (c in text) {
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }
}

/** Cor do valor conforme limiares de aviso/crítico. */
fun metricColor(v: Double, warn: Double = Thresholds.COLOR_WARNING, crit: Double = Thresholds.COLOR_CRITICAL): String = when {
    v >= crit -> "#ff4444"
    v >= warn -> "#ffaa00"
    else -> "#00d4ff"
}

/** Renderiza o dashboard HTML (server-side, recarregado a cada 10 s). */
fun buildDashboardHtml(
    metrics: SystemMetrics,
    servers: List<Server>,
    alerts: List<Alert>,
    now: String = nowIso(),
): String {
    val critCount = alerts.count { it.severity == "Critical" && !it.resolved }
    val highCount = alerts.count { it.severity == "High"     && !it.resolved }
    val onlineCount = servers.count { it.status == "online" }
    val totalCount = servers.size

    fun statusBadge(s: String) = when (s) {
        "online"      -> "<span class=\"badge badge-ok\">online</span>"
        "degraded"    -> "<span class=\"badge badge-warn\">degraded</span>"
        "offline"     -> "<span class=\"badge badge-crit\">offline</span>"
        "maintenance" -> "<span class=\"badge badge-info\">maintenance</span>"
        else          -> "<span class=\"badge\">${escapeHtml(s)}</span>"
    }

    fun severityBadge(s: String) = when (s) {
        "Critical" -> "<span class=\"badge badge-crit\">CRITICAL</span>"
        "High"     -> "<span class=\"badge badge-warn\">HIGH</span>"
        "Medium"   -> "<span class=\"badge badge-info\">MEDIUM</span>"
        else       -> "<span class=\"badge badge-ok\">LOW</span>"
    }

    val serverRows = servers.joinToString("") { s ->
        val cpuColor  = metricColor(s.cpu)
        val ramColor  = metricColor(s.ram)
        val diskColor = metricColor(s.disk, Thresholds.DISK_COLOR_WARNING, Thresholds.COLOR_CRITICAL)
        """
        <tr>
          <td><strong>${escapeHtml(s.name)}</strong></td>
          <td style="color:#8892b0">${escapeHtml(s.ip)}</td>
          <td style="color:#8892b0">${escapeHtml(s.role)}</td>
          <td>${statusBadge(s.status)}</td>
          <td style="color:$cpuColor">${fmt1(s.cpu)}%</td>
          <td style="color:$ramColor">${fmt1(s.ram)}%</td>
          <td style="color:$diskColor">${fmt1(s.disk)}%</td>
          <td style="color:#8892b0;font-size:11px">${escapeHtml(s.uptime)}</td>
        </tr>""".trimIndent()
    }

    val alertRows = alerts.filter { !it.resolved }.take(10).joinToString("") { a ->
        """
        <tr>
          <td>${severityBadge(a.severity)}</td>
          <td><strong>${escapeHtml(a.title)}</strong></td>
          <td style="color:#8892b0">${escapeHtml(a.host)}</td>
          <td style="color:#8892b0;font-size:11px">${escapeHtml(a.description)}</td>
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
  <div class="platform-badge">${escapeHtml(metrics.platform)}</div>
</header>

<div class="container">

  <!-- KPI Cards -->
  <div class="grid-4">
    <div class="card">
      <div class="card-title">CPU</div>
      <div class="card-value" style="color:${metricColor(metrics.cpuPercent)}">${fmt1(metrics.cpuPercent)}%</div>
      <div class="progress-bar"><div class="progress-fill" style="width:${metrics.cpuPercent}%;background:${cpuColor}"></div></div>
    </div>
    <div class="card">
      <div class="card-title">RAM</div>
      <div class="card-value" style="color:${metricColor(metrics.ramPercent)}">${fmt1(metrics.ramPercent)}%</div>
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

  <div class="refresh-note">Auto-refresh a cada 10 segundos · Dados coletados em ${escapeHtml(metrics.collectedAt)}</div>
</div>

<footer>
  <span>TrustIT — Infra Monitor</span>
  <span id="last-refresh">Última atualização: $now</span>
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
