// infra-monitor-kt — Dashboard de monitoramento de infraestrutura
// Ktor + coroutines + kotlinx.serialization

package br.com.trustit.monitor

import br.com.trustit.monitor.metrics.MetricsCollector
import br.com.trustit.monitor.metrics.collectSystemMetrics
import br.com.trustit.monitor.metrics.defaultCollector
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

const val APP_VERSION = "1.0.0"
const val DEFAULT_PORT = 8080

/**
 * Configura plugins e rotas.
 *
 * @param collector fonte das métricas locais (injetável para testes)
 * @param serversProvider inventário de servidores
 * @param clock timestamp ISO-8601 atual
 */
fun Application.module(
    collector: MetricsCollector = defaultCollector(),
    serversProvider: () -> List<Server> = { MockData.getServers() },
    clock: () -> String = ::nowIso,
) {
    val startTime = System.currentTimeMillis()

    // A coleta pode executar processos externos (WMIC) — fora do event loop.
    suspend fun currentMetrics(): SystemMetrics =
        withContext(Dispatchers.IO) { collectSystemMetrics(collector, clock()) }

    install(ContentNegotiation) {
        json(
            Json {
                prettyPrint = true
                isLenient = true
                encodeDefaults = true
            },
        )
    }

    routing {
        // Dashboard HTML
        get("/") {
            val metrics = currentMetrics()
            val servers = serversProvider()
            val alerts = AlertEngine.generateAlerts(metrics, servers, clock())
            call.respondText(buildDashboardHtml(metrics, servers, alerts, clock()), ContentType.Text.Html)
        }

        // GET /api/metrics
        get("/api/metrics") {
            call.respond(HttpStatusCode.OK, currentMetrics())
        }

        // GET /api/servers
        get("/api/servers") {
            call.respond(HttpStatusCode.OK, ListResponse(serversProvider()))
        }

        // GET /api/alerts?resolved=true|false
        get("/api/alerts") {
            val alerts = AlertEngine.generateAlerts(currentMetrics(), serversProvider(), clock())
            val resolved = call.request.queryParameters["resolved"]?.toBooleanStrictOrNull()
            call.respond(HttpStatusCode.OK, ListResponse(AlertEngine.filterResolved(alerts, resolved)))
        }

        // GET /api/health
        get("/api/health") {
            call.respond(
                HttpStatusCode.OK,
                HealthStatus(
                    status = "ok",
                    version = APP_VERSION,
                    uptime = System.currentTimeMillis() - startTime,
                    timestamp = clock(),
                ),
            )
        }

        // 404 catch-all
        get("{...}") {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("Not Found", clock()))
        }
    }
}

fun main() {
    println("\n  TrustIT — Infra Monitor v$APP_VERSION")
    println("  Dashboard: http://localhost:$DEFAULT_PORT")
    println("  API:       http://localhost:$DEFAULT_PORT/api/metrics\n")

    embeddedServer(Netty, port = DEFAULT_PORT) { module() }.start(wait = true)
}
