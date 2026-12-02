package br.com.trustit.monitor

import kotlin.random.Random

/** Inventário de servidores simulado (dados fictícios para demonstração). */
object MockData {

    private fun baseServers(now: String) = listOf(
        Server("srv-001", "AD-DC-01", "10.0.0.10", "Domain Controller", "Windows Server 2022", "online", "47d 12h 33m", 12.0, 54.2, 61.0, now),
        Server("srv-002", "AD-DC-02", "10.0.0.11", "Domain Controller", "Windows Server 2022", "online", "47d 12h 31m", 8.0, 48.7, 58.0, now),
        Server("srv-003", "EXCHANGE-01", "10.0.0.20", "Mail Server", "Windows Server 2019", "online", "21d 6h 14m", 45.3, 78.1, 70.0, now),
        Server("srv-004", "SQL-PROD-01", "10.0.0.30", "Database Server", "Windows Server 2022", "online", "12d 4h 05m", 62.1, 88.4, 91.0, now),
        Server("srv-005", "WEB-NGINX-01", "10.0.0.40", "Web Server", "Ubuntu 22.04 LTS", "online", "91d 0h 22m", 28.7, 42.3, 35.0, now),
        Server("srv-006", "WEB-NGINX-02", "10.0.0.41", "Web Server", "Ubuntu 22.04 LTS", "online", "91d 0h 19m", 31.2, 44.8, 37.0, now),
        Server("srv-007", "BACKUP-NAS-01", "10.0.0.50", "Backup Server", "TrueNAS SCALE 23", "online", "180d 3h 55m", 5.1, 22.0, 87.0, now),
        Server("srv-008", "FW-FORTINET-01", "10.0.0.1", "Firewall", "FortiOS 7.4", "online", "201d 7h 10m", 9.3, 31.0, 15.0, now),
        Server("srv-009", "PROXY-SQUID-01", "10.0.0.60", "Proxy Server", "Ubuntu 22.04 LTS", "degraded", "3d 14h 02m", 78.4, 91.2, 44.0, now),
        Server("srv-010", "VM-DEV-01", "10.0.0.100", "Dev Workstation", "Windows 11 Pro", "online", "2d 3h 47m", 22.5, 60.0, 52.0, now),
        Server("srv-011", "SIEM-WAZUH-01", "10.0.0.70", "SIEM", "CentOS Stream 9", "online", "55d 0h 30m", 35.0, 66.5, 48.0, now),
        Server("srv-012", "MONITORING-01", "10.0.0.80", "Monitoring", "Ubuntu 22.04 LTS", "maintenance", "0d 0h 0m", 0.0, 0.0, 0.0, now),
    )

    /**
     * Retorna os servidores com variação leve de CPU/RAM nos hosts `online`
     * para simular dados ao vivo. A semente muda a cada 10 segundos.
     */
    fun getServers(
        seed: Long = System.currentTimeMillis() / 10_000,
        now: String = nowIso(),
    ): List<Server> {
        val r = Random(seed)
        return baseServers(now).map { s ->
            if (s.status == "online") {
                s.copy(
                    cpu = (s.cpu + r.nextDouble(-5.0, 5.0)).coerceIn(1.0, 99.0),
                    ram = (s.ram + r.nextDouble(-3.0, 3.0)).coerceIn(10.0, 99.0),
                )
            } else {
                s
            }
        }
    }
}
