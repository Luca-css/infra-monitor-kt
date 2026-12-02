# infra-monitor-kt

Dashboard e API de monitoramento de infraestrutura em Kotlin + Ktor, com coleta de CPU e memória do host local e geração automática de alertas.

![CI](https://github.com/Luca-css/infra-monitor-kt/actions/workflows/ci.yml/badge.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-1.9-7F52FF?logo=kotlin&logoColor=white)
![License](https://img.shields.io/badge/license-MIT-00d4ff)

## Visão geral

O `infra-monitor-kt` é um servidor Ktor (engine Netty) que:

1. coleta CPU e RAM **reais** da máquina onde roda (WMIC no Windows, `/proc` no Linux, com fallback para a JVM);
2. combina essas métricas com um inventário **simulado** de 12 servidores (Active Directory, Exchange, SQL, Nginx, NAS, firewall, proxy, SIEM etc.);
3. avalia limiares e gera alertas ordenados por severidade;
4. expõe tudo em uma API JSON e em um dashboard HTML renderizado no servidor, com recarga automática a cada 10 segundos.

## Funcionalidades

- Coleta de métricas locais isolada atrás da interface `MetricsCollector`
  - Windows: `wmic cpu get loadpercentage` e `wmic OS get FreePhysicalMemory,TotalVisibleMemorySize`
  - Linux: `/proc/loadavg` (load de 1 min × 100, limitado a 100%) e `/proc/meminfo` (`MemAvailable`)
  - Fallback: `OperatingSystemMXBean` da JVM (macOS ou Windows sem WMIC)
- Status por métrica (`ok`, `warning`, `critical`) com limiares centralizados em `Thresholds`
- Alertas automáticos para CPU/RAM locais, servidores degradados, CPU/RAM/disco altos e três alertas fixos de segurança (demonstração)
- API REST em JSON (kotlinx.serialization) e dashboard HTML em tema escuro
- Saída HTML com escape de conteúdo
- Fat JAR executável

## Arquitetura

```
src/main/kotlin/br/com/trustit/monitor/
├── Application.kt          # main() + Application.module(): plugins e rotas
├── Models.kt               # data classes @Serializable (Server, SystemMetrics, Alert...)
├── Thresholds.kt           # limiares, statusFor(), formatação e timestamp
├── Alerts.kt               # AlertEngine: regras de alerta e filtro por resolved
├── MockData.kt             # inventário simulado com variação determinística por semente
├── Dashboard.kt            # renderização do HTML + escapeHtml()
└── metrics/
    └── MetricsCollector.kt # interface, parsers WMIC/procfs, coletores e fallback
```

`Application.module()` recebe o coletor, o provedor de servidores e o relógio por parâmetro, o que permite testar as rotas com dados fixos. A coleta roda em `Dispatchers.IO`, já que o WMIC executa um processo externo.

> O WMIC foi descontinuado pela Microsoft e não vem mais instalado em versões recentes do Windows 11. Nesse caso o `FallbackMetricsCollector` usa automaticamente a JVM e o campo `platform` passa a indicar `JVM (<sistema>)`. A primeira leitura de CPU pela JVM pode retornar 0%.

## Requisitos

- JDK 17 (o build usa `jvmToolchain(17)`)
- Gradle 8.10 — já incluído via wrapper (`./gradlew`)

## Uso

```bash
# Executar em modo desenvolvimento
./gradlew run            # Linux/macOS
gradlew.bat run          # Windows

# Gerar o fat JAR e executar
./gradlew jar
java -jar build/libs/infra-monitor-kt-1.0.0.jar
```

Dashboard: **http://localhost:8080**

### Endpoints

| Método | Rota                         | Descrição                                               |
|--------|------------------------------|---------------------------------------------------------|
| GET    | `/`                          | Dashboard HTML (recarrega a cada 10 s)                  |
| GET    | `/api/metrics`               | CPU/RAM do host local                                   |
| GET    | `/api/servers`               | Inventário simulado (`count` + `data`)                  |
| GET    | `/api/alerts`                | Alertas gerados (`count` + `data`), ordenados por severidade |
| GET    | `/api/alerts?resolved=false` | Filtra por `resolved` (`true`/`false`)                  |
| GET    | `/api/health`                | Status, versão, uptime (ms) e timestamp                 |

Qualquer outra rota responde `404` com `{"error": "Not Found", "timestamp": "..."}`.

### Regras de alerta

| Origem          | Condição          | Severidade |
|-----------------|-------------------|------------|
| Host local      | CPU ≥ 90%         | Critical   |
| Host local      | CPU ≥ 75%         | High       |
| Host local      | RAM ≥ 95%         | Critical   |
| Host local      | RAM ≥ 80%         | High       |
| Inventário      | status `degraded` | High       |
| Inventário      | CPU > 85%         | High       |
| Inventário      | RAM > 90%         | Critical   |
| Inventário      | Disco > 85%       | Medium     |

## Exemplo de saída

```bash
$ curl -s http://localhost:8080/api/metrics
{
    "cpuPercent": 23.0,
    "ramPercent": 80.8,
    "ramUsedMb": 12689,
    "ramTotalMb": 15708,
    "freeRamMb": 3019,
    "collectedAt": "2026-12-02T19:32:33Z",
    "platform": "Linux",
    "metrics": [
        { "name": "CPU Usage", "value": 23.0, "unit": "%", "status": "ok", "timestamp": "2026-12-02T19:32:33Z" },
        { "name": "RAM Usage", "value": 80.78, "unit": "%", "status": "warning", "timestamp": "2026-12-02T19:32:33Z" },
        ...
    ]
}
```

```bash
$ curl -s "http://localhost:8080/api/alerts?resolved=false"
{
    "count": 8,
    "data": [
        { "id": "ram-3", "severity": "Critical", "title": "RAM crítica em PROXY-SQUID-01 (91%)", ... },
        ...
    ]
}
```

## Testes

```bash
./gradlew test
```

Testes com `kotlin.test` (JUnit 5) e `ktor-server-test-host`:

- `MetricsCollectorTest` — parsers de WMIC e `/proc`, coletores com runner/arquivos falsos, fallback e montagem de `SystemMetrics`
- `AlertEngineTest` — limiares, regras de alerta, ordenação e inventário simulado
- `ApplicationTest` — rotas `/api/*`, dashboard, 404 e escape de HTML com coletor falso

O CI (GitHub Actions) roda `./gradlew test build` com Temurin 17 a cada push e pull request.

## Estrutura

```
infra-monitor-kt/
├── .github/workflows/ci.yml
├── gradle/wrapper/
├── src/
│   ├── main/kotlin/br/com/trustit/monitor/
│   └── test/kotlin/br/com/trustit/monitor/
├── build.gradle.kts
├── settings.gradle.kts
├── gradlew / gradlew.bat
├── LICENSE
└── README.md
```

## Aviso legal

O inventário de servidores, os endereços IP (faixa privada 10.0.0.0/8) e os alertas de segurança fixos são fictícios e servem apenas para demonstração. Somente as métricas do host local são reais.

## Licença

Distribuído sob a licença MIT. Consulte o arquivo [LICENSE](LICENSE).
