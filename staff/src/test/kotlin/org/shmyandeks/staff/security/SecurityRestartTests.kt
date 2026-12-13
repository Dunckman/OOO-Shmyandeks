package org.shmyandeks.staff.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.shmyandeks.staff.StaffApplication
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.http.HttpResponse
import java.util.UUID

@Testcontainers
class SecurityRestartTests {
    private val testPassword = UUID.randomUUID().toString()

    // SR-06 / T-06 / D-03
    @Test
    fun loanHistorySurvivesRestart() {
        val completed = startApplication().use { context ->
            clearData(context)
            val borrower = insertUser(context, "student-a", "USER")
            insertUser(context, "employee", "STAFF")
            val clock = context.getBean(TestClock::class.java)

            client(context).use { staff ->
                assertEquals(200, staff.login("employee", testPassword).statusCode())
                val item = expect(context, staff.post("/items", mapOf(
                    "inventoryNumber" to "TEST-001",
                    "name" to "Ноутбук",
                    "conditionDescription" to "Исправен",
                    "issueAllowed" to true,
                )), 201).path("id").asString()
                val loan = expect(context, staff.post("/loans", mapOf(
                    "itemId" to item,
                    "borrowerId" to borrower,
                    "dueAt" to clock.instant().plusSeconds(3600).toString(),
                    "issuedCondition" to "Без повреждений",
                )), 201).path("id").asString()
                expect(context, staff.post("/loans/$loan/return", mapOf(
                    "returnedCondition" to "Нужна проверка",
                    "issueAllowed" to false,
                )), 200)
                val history = expect(context, staff.get("/loans/$loan"), 200)
                assertEquals("RETURNED", history.path("status").asString())
                history
            }
        }

        startApplication().use { context ->
            client(context).use { staff ->
                assertEquals(200, staff.login("employee", testPassword).statusCode())
                val loan = completed.path("id").asString()
                assertEquals(completed, expect(context, staff.get("/loans/$loan"), 200))
            }
        }
    }

    // SR-11 / T-11 / D-05
    @Test
    fun loginLimitSurvivesRestart() {
        startApplication().use { context ->
            clearData(context)
            insertUser(context, "student-a", "USER")
            client(context).use { student ->
                repeat(5) { assertEquals(401, student.login("student-a", "wrong-$testPassword").statusCode()) }
            }
        }

        startApplication().use { context ->
            val clock = context.getBean(TestClock::class.java)
            clock.current = TEST_START.plusSeconds(30)
            client(context).use { student ->
                val blocked = student.login("student-a", testPassword)
                assertEquals(429, blocked.statusCode())
                assertEquals("30", blocked.headers().firstValue("Retry-After").orElse(""))
                assertEquals(401, student.get("/auth/me").statusCode())

                clock.current = TEST_START.plusSeconds(60)
                assertEquals(200, student.login("student-a", testPassword).statusCode())
            }
        }
    }

    private fun startApplication(): ConfigurableApplicationContext =
        SpringApplicationBuilder(StaffApplication::class.java, SecurityTestTimeConfiguration::class.java)
            .registerShutdownHook(false)
            .run(
                "--server.port=0",
                "--spring.datasource.url=${postgres.jdbcUrl}",
                "--spring.datasource.username=${postgres.username}",
                "--spring.datasource.password=${postgres.password}",
            )

    private fun clearData(context: ConfigurableApplicationContext) {
        context.getBean(JdbcTemplate::class.java).execute("TRUNCATE TABLE login_rate_limit, loan, item, app_user")
    }

    private fun insertUser(context: ConfigurableApplicationContext, login: String, role: String): UUID {
        val jdbc = context.getBean(JdbcTemplate::class.java)
        val encoder = context.getBean(PasswordEncoder::class.java)
        return insertTestUser(jdbc, encoder, login, testPassword, role)
    }

    private fun client(context: ConfigurableApplicationContext): ApiClient {
        val port = context.environment.getRequiredProperty("local.server.port", Int::class.javaObjectType)
        val mapper = context.getBean(ObjectMapper::class.java)
        return ApiClient(port, mapper).also { it.refreshCsrf() }
    }

    private fun expect(context: ConfigurableApplicationContext, response: HttpResponse<String>, status: Int): JsonNode {
        assertEquals(status, response.statusCode(), response.body())
        return checkNotNull(context.getBean(ObjectMapper::class.java).readTree(response.body()))
    }

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:latest").withPassword(UUID.randomUUID().toString())
    }
}
