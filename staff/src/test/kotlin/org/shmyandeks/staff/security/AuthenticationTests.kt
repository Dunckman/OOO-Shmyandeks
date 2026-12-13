package org.shmyandeks.staff.security

import jakarta.servlet.Filter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.shmyandeks.staff.service.LoginRateLimiter
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class AuthenticationTests : SecurityTestBase() {
    @Autowired
    private lateinit var limiter: LoginRateLimiter

    @Autowired
    private lateinit var webContext: WebApplicationContext

    // SR-01, SR-10 / T-01, T-10 / D-01, D-05
    @Test
    fun passwordHashesAndLoginErrorsAreSafe() {
        val hashes = jdbc.queryForList("SELECT password_hash FROM app_user ORDER BY login", String::class.java).filterNotNull()
        assertEquals(3, hashes.size)
        val salts = mutableSetOf<String>()
        for (hash in hashes) {
            assertNotEquals(testPassword, hash)
            assertTrue(passwordEncoder.matches(testPassword, hash))
            val parts = hash.split('$')
            assertEquals("argon2id", parts[1])
            assertEquals("m=19456,t=2,p=1", parts[3])
            salts.add(parts[4])
        }
        assertEquals(3, salts.size)
        val unknown = expect(client().login("missing-user", testPassword), 401)
        listOf("student-a", "student-b", "employee").forEach { login ->
            assertEquals(unknown, expect(client().login(login, "wrong-$testPassword"), 401))
            loginAs(login)
        }
    }

    // SR-11 / T-11 / D-05
    @Test
    fun loginLimitExpiresAfterOneMinute() {
        val attempts = client()
        repeat(5) { index ->
            clock.current = TEST_START.plusSeconds(index * 10L)
            assertStatus(attempts.login("student-a", "wrong-$testPassword"), 401)
        }
        clock.current = TEST_START.plusSeconds(50)
        val blockedSession = client()
        val blocked = blockedSession.login("student-a", testPassword)
        assertStatus(blocked, 429)
        assertStatus(blockedSession.get("/auth/me"), 401)
        assertEquals("10", blocked.headers().firstValue("Retry-After").orElse(""))
        loginAs("student-b")
        clock.current = TEST_START.plusSeconds(55)
        val again = attempts.login("student-a", testPassword)
        assertStatus(again, 429)
        assertEquals("5", again.headers().firstValue("Retry-After").orElse(""))
        clock.current = TEST_START.plusSeconds(60)
        loginAs("student-a")
    }

    // SR-11 / T-11 / D-05
    @Test
    fun successfulAndUnknownLoginsCountTowardLimit() {
        val student = client()
        assertStatus(student.login("student-a", testPassword), 200)
        assertStatus(student.get("/items"), 200)
        assertStatus(student.get("/loans"), 200)
        repeat(4) { assertStatus(student.login("student-a", testPassword), 200) }
        assertStatus(client().login("student-a", testPassword), 429)
        assertStatus(student.get("/items"), 200)
        assertStatus(student.get("/loans"), 200)
        val unknown = client()
        repeat(5) { assertStatus(unknown.login("missing-user", testPassword), 401) }
        assertStatus(unknown.login("missing-user", testPassword), 429)
    }

    // SR-11 / T-11 / D-05
    @Test
    fun concurrentLoginAttemptsRespectLimit() {
        val sessions = List(6) { client() }
        val results = sessions.map { session ->
            session.postAsync("/auth/login", mapOf("login" to "student-a", "password" to "wrong-$testPassword"))
        }.map { it.get(30, TimeUnit.SECONDS) }
        assertEquals(listOf(401, 401, 401, 401, 401, 429), results.map { it.statusCode() }.sorted())
    }

    // SR-11 / T-11 / D-05
    @Test
    fun cleanupPreservesNewLoginAttempts() {
        val session = client()
        assertStatus(session.login("missing-user", testPassword), 401)
        assertStatus(session.login("student-a", "wrong-$testPassword"), 401)
        clock.current = TEST_START.plusSeconds(60)
        assertStatus(session.login("student-b", "wrong-$testPassword"), 401)

        val cleanup = CompletableFuture.runAsync { limiter.cleanup() }
        assertStatus(session.login("student-a", "wrong-$testPassword"), 401)
        cleanup.get(30, TimeUnit.SECONDS)

        val logins = jdbc.queryForList("SELECT login FROM login_rate_limit", String::class.java)
        assertEquals(setOf("student-a", "student-b"), logins.toSet())
        for (login in listOf("student-a", "student-b")) {
            repeat(4) { assertStatus(session.login(login, "wrong-$testPassword"), 401) }
            assertStatus(session.login(login, testPassword), 429)
        }
    }

    // SR-11 / T-11 / D-05
    @Test
    fun loginLimitIsSharedAcrossIpAddresses() {
        val mvc = MockMvcBuilders.webAppContextSetup(webContext)
            .addFilters<DefaultMockMvcBuilder>(webContext.getBean("springSecurityFilterChain", Filter::class.java))
            .build()

        fun loginFrom(ip: String, password: String): Int {
            val csrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn()
            assertEquals(200, csrf.response.status)
            val session = csrf.request.getSession(false) as MockHttpSession
            val token = checkNotNull(mapper.readTree(csrf.response.contentAsString)).path("token").asString()
            assertTrue(token.isNotBlank())

            val result = mvc.perform(
                post("/api/v1/auth/login")
                    .session(session)
                    .with { request -> request.apply { remoteAddr = ip } }
                    .header("X-CSRF-TOKEN", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(mapOf("login" to "student-a", "password" to password))),
            ).andReturn()
            return result.response.status
        }

        repeat(5) { assertEquals(401, loginFrom("192.0.2.1", "wrong-$testPassword")) }
        assertEquals(429, loginFrom("192.0.2.2", testPassword))
    }
}
