package br.com.trustit.monitor

import kotlinx.serialization.Serializable

@Serializable
data class Server(
    val id: String,
    val name: String,
    val ip: String,
    val role: String,
    val os: String,
    val status: String, // online | offline | degraded | maintenance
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
    val status: String, // ok | warning | critical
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
    val severity: String, // Critical | High | Medium | Low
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

/** Envelope `{ "count": n, "data": [...] }` usado pelas rotas de listagem. */
@Serializable
data class ListResponse<T>(
    val count: Int,
    val data: List<T>,
) {
    constructor(data: List<T>) : this(data.size, data)
}

@Serializable
data class ErrorResponse(
    val error: String,
    val timestamp: String,
)
