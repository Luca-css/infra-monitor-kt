package br.com.trustit.monitor

import br.com.trustit.monitor.metrics.MetricsCollector
import br.com.trustit.monitor.metrics.RawMetrics
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApplicationTest {

    private val now = "2026-01-01T00:00:00Z"

    private val fakeCollector = object : MetricsCollector {
        override val platform = "Test"
        override fun read() = RawMetrics(cpuPercent = 92.0, totalMb = 8192, freeMb = 4096, usedMb = 4096)
    }

    private fun withApp(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            module(
                collector = fakeCollector,
                serversProvider = { MockData.getServers(seed = 1, now = now) },
                clock = { now },
            )
        }
        block()
    }

    private suspend fun ApplicationTestBuilder.getJson(path: String): JsonObject {
        val response = client.get(path)
        assertEquals(HttpStatusCode.OK, response.status, path)
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    @Test
    fun `health endpoint`() = withApp {
        val body = getJson("/api/health")
        assertEquals("ok", body["status"]!!.jsonPrimitive.content)
        assertEquals(APP_VERSION, body["version"]!!.jsonPrimitive.content)
        assertEquals(now, body["timestamp"]!!.jsonPrimitive.content)
    }

    @Test
    fun `metrics endpoint uses the injected collector`() = withApp {
        val body = getJson("/api/metrics")
        assertEquals(92.0, body["cpuPercent"]!!.jsonPrimitive.double)
        assertEquals(50.0, body["ramPercent"]!!.jsonPrimitive.double)
        assertEquals("Test", body["platform"]!!.jsonPrimitive.content)
        assertEquals(4, body["metrics"]!!.jsonArray.size)
    }

    @Test
    fun `servers endpoint returns count and data`() = withApp {
        val body = getJson("/api/servers")
        assertEquals(12, body["count"]!!.jsonPrimitive.int)
        assertEquals(12, body["data"]!!.jsonArray.size)
    }

    @Test
    fun `alerts endpoint supports the resolved filter`() = withApp {
        val all = getJson("/api/alerts")
        val count = all["count"]!!.jsonPrimitive.int
        assertTrue(count > 0)
        val first = all["data"]!!.jsonArray.first().jsonObject
        assertEquals("Critical", first["severity"]!!.jsonPrimitive.content)
        assertFalse(first["resolved"]!!.jsonPrimitive.boolean)

        assertEquals(count, getJson("/api/alerts?resolved=false")["count"]!!.jsonPrimitive.int)
        assertEquals(0, getJson("/api/alerts?resolved=true")["count"]!!.jsonPrimitive.int)
    }

    @Test
    fun `dashboard renders HTML`() = withApp {
        val response = client.get("/")
        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.contentType()!!.match(ContentType.Text.Html))
        val html = response.bodyAsText()
        assertContains(html, "<title>TrustIT — Infra Monitor</title>")
        assertContains(html, "92.0%")
        assertContains(html, "PROXY-SQUID-01")
    }

    @Test
    fun `unknown routes return 404 JSON`() = withApp {
        val response = client.get("/nao-existe")
        assertEquals(HttpStatusCode.NotFound, response.status)
        assertContains(response.bodyAsText(), "Not Found")
    }

    @Test
    fun `dashboard escapes HTML`() {
        val html = buildDashboardHtml(
            metrics = SystemMetrics(1.0, 1.0, 1, 1, 1, now, "<b>x</b>", emptyList()),
            servers = emptyList(),
            alerts = listOf(Alert("a", "High", "<script>alert(1)</script>", "d", "h", now, false)),
            now = now,
        )
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertContains(html, "&lt;script&gt;alert(1)&lt;/script&gt;")
        assertContains(html, "&lt;b&gt;x&lt;/b&gt;")
    }
}
