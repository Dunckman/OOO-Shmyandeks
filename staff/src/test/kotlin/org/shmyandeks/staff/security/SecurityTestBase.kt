package org.shmyandeks.staff.security

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.http.HttpResponse
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(SecurityTestTimeConfiguration::class)
abstract class SecurityTestBase {
    @Autowired
    protected lateinit var jdbc: JdbcTemplate

    @Autowired
    protected lateinit var mapper: ObjectMapper

    @Autowired
    protected lateinit var passwordEncoder: PasswordEncoder

    @Autowired
    protected lateinit var clock: TestClock

    @LocalServerPort
    private var port: Int = 0

    protected val testPassword = UUID.randomUUID().toString()
    private val clients = mutableListOf<ApiClient>()
    protected lateinit var studentA: UUID
    protected lateinit var studentB: UUID
    protected lateinit var employee: UUID

    @BeforeEach
    fun prepareData() {
        jdbc.execute("TRUNCATE TABLE login_rate_limit, loan, item, app_user")
        clock.current = TEST_START
        studentA = insertUser("student-a", "USER")
        studentB = insertUser("student-b", "USER")
        employee = insertUser("employee", "STAFF")
    }

    @AfterEach
    fun closeClients() {
        clients.forEach { it.close() }
    }

    private fun insertUser(login: String, role: String): UUID =
        insertTestUser(jdbc, passwordEncoder, login, testPassword, role)

    protected fun insertItem(number: String, allowed: Boolean = true): UUID = jdbc.queryForObject(
        "INSERT INTO item (inventory_number, name, condition_description, issue_allowed) VALUES (?, ?, ?, ?) RETURNING id",
        UUID::class.java, number, "Ноутбук", "Исправен", allowed,
    )!!

    protected fun businessData() = listOf(
        jdbc.queryForList("SELECT * FROM app_user ORDER BY id"),
        jdbc.queryForList("SELECT * FROM item ORDER BY id"),
        jdbc.queryForList("SELECT * FROM loan ORDER BY id"),
    )

    protected fun itemBody(number: String) = updateBody() + ("inventoryNumber" to number)

    protected fun updateBody(condition: String = "Исправен", allowed: Boolean = true): Map<String, Any> = mapOf(
        "name" to "Ноутбук",
        "conditionDescription" to condition,
        "issueAllowed" to allowed,
    )

    protected fun loanBody(item: UUID, borrower: UUID): Map<String, Any> = mapOf(
        "itemId" to item,
        "borrowerId" to borrower,
        "dueAt" to clock.instant().plusSeconds(3600).toString(),
        "issuedCondition" to "Без повреждений",
    )

    protected fun returnBody(condition: String = "После возврата", allowed: Boolean = true): Map<String, Any> = mapOf(
        "returnedCondition" to condition,
        "issueAllowed" to allowed,
    )

    protected fun createLoan(staff: ApiClient, item: UUID, borrower: UUID): UUID =
        id(expect(staff.post("/loans", loanBody(item, borrower)), 201))

    protected fun id(node: JsonNode): UUID = UUID.fromString(node.path("id").asString())

    protected fun time(node: JsonNode, field: String): Instant = OffsetDateTime.parse(node.path(field).asString()).toInstant()

    protected fun assertStatus(response: HttpResponse<String>, status: Int) {
        assertEquals(status, response.statusCode(), "${response.request().method()} ${response.uri()}: ${response.body()}")
    }

    protected fun expect(response: HttpResponse<String>, status: Int): JsonNode {
        assertStatus(response, status)
        return checkNotNull(mapper.readTree(response.body()))
    }

    protected fun passwordData(): List<String> =
        jdbc.queryForList("SELECT password_hash FROM app_user", String::class.java).filterNotNull() +
            listOf(testPassword, checkNotNull(postgres.password))

    protected fun assertNoSecrets(response: HttpResponse<String>, secrets: List<String>) {
        val body = response.body()
        assertFalse(body.contains("password", ignoreCase = true))
        for (secret in secrets) {
            assertFalse(body.contains(secret))
        }
    }

    protected fun client(): ApiClient = ApiClient(port, mapper).also {
        clients.add(it)
        it.refreshCsrf()
    }

    protected fun loginAs(login: String): ApiClient = client().apply {
        assertEquals(login, expect(this.login(login, testPassword), 200).path("login").asString())
    }

    companion object {
        private val postgres = PostgreSQLContainer("postgres:latest")
            .withPassword(UUID.randomUUID().toString())
            .apply { start() }

        @DynamicPropertySource
        @JvmStatic
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }
    }
}
