package org.shmyandeks.staff.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import tools.jackson.databind.ObjectMapper
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

internal val TEST_START: Instant = Instant.parse("2026-10-04T09:00:00Z")

class ApiClient(private val port: Int, private val mapper: ObjectMapper) : AutoCloseable {
    private val http = HttpClient.newBuilder()
        .cookieHandler(CookieManager(null, CookiePolicy.ACCEPT_ALL))
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private var csrf = ""

    fun refreshCsrf() {
        val response = get("/auth/csrf")
        assertEquals(200, response.statusCode(), response.body())
        csrf = checkNotNull(mapper.readTree(response.body())).path("token").asString()
        assertTrue(csrf.isNotBlank())
    }

    override fun close() {
        http.close()
    }

    fun login(login: String, password: String): HttpResponse<String> {
        val response = post("/auth/login", mapOf("login" to login, "password" to password))
        if (response.statusCode() == 200) refreshCsrf()
        return response
    }

    fun get(path: String): HttpResponse<String> = send("GET", path)

    fun post(path: String, body: Map<String, Any> = emptyMap()): HttpResponse<String> =
        send("POST", path, mapper.writeValueAsString(body))

    fun postRaw(path: String, body: String): HttpResponse<String> = send("POST", path, body)

    fun put(path: String, body: Map<String, Any>): HttpResponse<String> =
        send("PUT", path, mapper.writeValueAsString(body))

    fun delete(path: String): HttpResponse<String> = send("DELETE", path)

    fun postAsync(path: String, body: Map<String, Any>) =
        http.sendAsync(request("POST", path, mapper.writeValueAsString(body)), HttpResponse.BodyHandlers.ofString())

    fun putAsync(path: String, body: Map<String, Any>) =
        http.sendAsync(request("PUT", path, mapper.writeValueAsString(body)), HttpResponse.BodyHandlers.ofString())

    private fun send(method: String, path: String, body: String? = null): HttpResponse<String> =
        http.send(request(method, path, body), HttpResponse.BodyHandlers.ofString())

    private fun request(method: String, path: String, body: String?): HttpRequest {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1$path"))
            .timeout(Duration.ofSeconds(20))
            .header("Accept", "application/json")
        if (method != "GET") builder.header("X-CSRF-TOKEN", csrf)
        if (body != null) builder.header("Content-Type", "application/json")
        val publisher = if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body)
        return builder.method(method, publisher).build()
    }
}

class TestClock : Clock() {
    @Volatile
    var current: Instant = TEST_START

    override fun instant(): Instant = current
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = Clock.fixed(current, zone)
}

@TestConfiguration(proxyBeanMethods = false)
class SecurityTestTimeConfiguration {
    @Bean
    @Primary
    fun testClock(): TestClock = TestClock()
}

internal fun insertTestUser(
    jdbc: JdbcTemplate,
    encoder: PasswordEncoder,
    login: String,
    password: String,
    role: String,
): UUID = jdbc.queryForObject(
    "INSERT INTO app_user (login, password_hash, role) VALUES (?, ?, ?) RETURNING id",
    UUID::class.java, login, checkNotNull(encoder.encode(password)), role,
)!!
