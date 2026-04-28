# infra-monitor-kt

Dashboard de monitoramento de infraestrutura em **Kotlin + Ktor** com coleta de métricas reais do sistema operacional.

## Requisitos

- JDK 17+ (OpenJDK ou Temurin)
- Gradle 8+ (ou use o wrapper `gradlew` incluído)

```bash
# Verificar versão do Java
java -version   # deve ser 17 ou superior
```

## Como rodar

```bash
cd infra-monitor-kt

# Baixar dependências e iniciar o servidor
./gradlew run          # Linux/macOS
gradlew.bat run        # Windows

# Ou compilar fat JAR e executar
./gradlew jar
java -jar build/libs/infra-monitor-kt-1.0.0.jar
```

Acesse o dashboard em: **http://localhost:8080**

## Endpoints

| Método | Rota             | Descrição                                          |
|--------|------------------|----------------------------------------------------|
| GET    | `/`              | Dashboard HTML com auto-refresh a cada 10s         |
| GET    | `/api/metrics`   | Métricas reais do sistema (CPU%, RAM via OS)        |
| GET    | `/api/servers`   | Lista de 12 servidores monitorados (mock realista)  |
| GET    | `/api/alerts`    | Alertas gerados automaticamente pelas métricas      |
| GET    | `/api/health`    | Health check da API                                 |

### Filtros disponíveis

```bash
# Apenas alertas não resolvidos
curl "http://localhost:8080/api/alerts?resolved=false"

# Apenas alertas resolvidos
curl "http://localhost:8080/api/alerts?resolved=true"
```

## Exemplos curl

```bash
# Métricas do sistema
curl http://localhost:8080/api/metrics | python -m json.tool

# Servidores
curl http://localhost:8080/api/servers

# Alertas críticos e altos
curl http://localhost:8080/api/alerts

# Health check
curl http://localhost:8080/api/health
```

## Coleta de métricas — Windows

O sistema executa comandos WMIC reais:

```
wmic cpu get loadpercentage /value
wmic OS get FreePhysicalMemory,TotalVisibleMemorySize /value
```

## Coleta de métricas — Linux

```
/proc/loadavg   — load average 1 minuto (convertido para %)
/proc/meminfo   — MemTotal, MemAvailable
```

## Dashboard (descrição)

- Tema dark: fundo `#020c1b`, accent `#00d4ff`
- 4 cards KPI: CPU%, RAM%, Servidores Online, Alertas Ativos
- Tabela de alertas com badges por severidade (Critical/High/Medium)
- Tabela de servidores com CPU/RAM/Disk coloridos por threshold
- Auto-refresh a cada 10 segundos via JavaScript fetch
- Totalmente responsivo

## Estrutura

```
infra-monitor-kt/
├── src/
│   └── main/
│       └── kotlin/
│           └── Application.kt  # app completo (~350 linhas)
├── build.gradle.kts
├── settings.gradle.kts
└── README.md
```

## Servidores mockados

| Nome            | IP          | Função             | OS                    |
|-----------------|-------------|--------------------|-----------------------|
| AD-DC-01        | 10.0.0.10   | Domain Controller  | Windows Server 2022   |
| AD-DC-02        | 10.0.0.11   | Domain Controller  | Windows Server 2022   |
| EXCHANGE-01     | 10.0.0.20   | Mail Server        | Windows Server 2019   |
| SQL-PROD-01     | 10.0.0.30   | Database Server    | Windows Server 2022   |
| WEB-NGINX-01/02 | 10.0.0.40/1 | Web Server         | Ubuntu 22.04 LTS      |
| BACKUP-NAS-01   | 10.0.0.50   | Backup             | TrueNAS SCALE 23      |
| FW-FORTINET-01  | 10.0.0.1    | Firewall           | FortiOS 7.4           |
| PROXY-SQUID-01  | 10.0.0.60   | Proxy (degraded)   | Ubuntu 22.04 LTS      |
| SIEM-WAZUH-01   | 10.0.0.70   | SIEM               | CentOS Stream 9       |
| MONITORING-01   | 10.0.0.80   | Monitoring (maint) | Ubuntu 22.04 LTS      |
