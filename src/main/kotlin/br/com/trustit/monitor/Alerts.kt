package br.com.trustit.monitor

/** Ordem de exibição das severidades (menor = mais grave). */
fun severityRank(severity: String): Int = when (severity) {
    "Critical" -> 0
    "High" -> 1
    "Medium" -> 2
    else -> 3
}

/** Avaliação de alertas a partir das métricas locais e do inventário de servidores. */
object AlertEngine {

    fun generateAlerts(metrics: SystemMetrics, servers: List<Server>, now: String = nowIso()): List<Alert> {
        val alerts = mutableListOf<Alert>()
        var idx = 1

        // Alertas baseados nas métricas reais coletadas
        if (metrics.cpuPercent >= Thresholds.CPU_CRITICAL) {
            alerts += Alert(
                "auto-${idx++}", "Critical",
                "CPU Crítico — ${metrics.cpuPercent}%",
                "CPU acima de 90% na máquina local — investigar processos suspeitos",
                "localhost", now, false,
            )
        } else if (metrics.cpuPercent >= Thresholds.CPU_WARNING) {
            alerts += Alert(
                "auto-${idx++}", "High",
                "CPU Elevado — ${metrics.cpuPercent}%",
                "CPU acima de 75% — monitorar por 15 minutos",
                "localhost", now, false,
            )
        }

        if (metrics.ramPercent >= Thresholds.RAM_CRITICAL) {
            alerts += Alert(
                "auto-${idx++}", "Critical",
                "RAM Crítica — ${metrics.ramPercent}%",
                "Memória livre abaixo de 5% — risco de OOM, reiniciar serviços ou expandir RAM",
                "localhost", now, false,
            )
        } else if (metrics.ramPercent >= Thresholds.RAM_WARNING) {
            alerts += Alert(
                "auto-${idx++}", "High",
                "RAM Elevada — ${metrics.ramPercent}%",
                "Uso de memória acima de 80%",
                "localhost", now, false,
            )
        }

        // Alertas baseados no inventário de servidores
        servers.filter { it.status == "degraded" }.forEach { s ->
            alerts += Alert(
                "srv-${idx++}", "High",
                "${s.name} em estado DEGRADED",
                "Servidor ${s.name} (${s.ip}) reportou status degraded — verificar logs",
                s.name, now, false,
            )
        }

        servers.filter { it.cpu > Thresholds.SERVER_CPU_HIGH }.forEach { s ->
            alerts += Alert(
                "cpu-${idx++}", "High",
                "CPU alta em ${s.name} (${fmt0(s.cpu)}%)",
                "CPU acima de 85% em ${s.name} — investigar processo consumidor",
                s.name, now, false,
            )
        }

        servers.filter { it.ram > Thresholds.SERVER_RAM_CRITICAL }.forEach { s ->
            alerts += Alert(
                "ram-${idx++}", "Critical",
                "RAM crítica em ${s.name} (${fmt0(s.ram)}%)",
                "RAM acima de 90% em ${s.name} (${s.ip}) — ${s.role}",
                s.name, now, false,
            )
        }

        servers.filter { it.disk > Thresholds.SERVER_DISK_MEDIUM }.forEach { s ->
            alerts += Alert(
                "disk-${idx++}", "Medium",
                "Disco quase cheio em ${s.name} (${fmt0(s.disk)}%)",
                "Volume principal acima de 85% em ${s.name} — limpar logs ou expandir",
                s.name, now, false,
            )
        }

        // Alertas fixos de segurança (demonstração)
        alerts += Alert(
            "sec-001", "Critical",
            "RDP Exposto (AD-DC-01:3389)",
            "Porta 3389 acessível da Internet — vulnerável ao BlueKeep CVE-2019-0708",
            "AD-DC-01", now, false,
        )
        alerts += Alert(
            "sec-002", "High",
            "Certificado SSL expira em 7 dias",
            "api.example.com — renovar via Let's Encrypt",
            "WEB-NGINX-01", now, false,
        )
        alerts += Alert(
            "sec-003", "High",
            "Backup falhou ontem",
            "Job VM-PROD-07 falhou — espaço insuficiente no destino de backup",
            "BACKUP-NAS-01", now, false,
        )

        return alerts.sortedBy { severityRank(it.severity) }
    }

    /** Filtra por `resolved` quando informado. */
    fun filterResolved(alerts: List<Alert>, resolved: Boolean?): List<Alert> =
        if (resolved == null) alerts else alerts.filter { it.resolved == resolved }
}
