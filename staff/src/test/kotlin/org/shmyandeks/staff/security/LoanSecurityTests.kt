package org.shmyandeks.staff.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.shmyandeks.staff.api.model.CreateLoanRequest
import org.shmyandeks.staff.api.model.UpdateItemRequest
import org.shmyandeks.staff.domain.UserRole
import org.shmyandeks.staff.service.ItemService
import org.shmyandeks.staff.service.LoanService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.net.http.HttpResponse
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

class LoanSecurityTests : SecurityTestBase() {
    @Autowired
    private lateinit var itemService: ItemService

    @Autowired
    private lateinit var loanService: LoanService

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    // SR-05 / T-05 / D-02
    @Test
    fun concurrentIssueCreatesOnlyOneLoan() {
        val item = insertItem("TEST-001")
        val first = loginAs("employee")
        val second = loginAs("employee")

        val results = listOf(
            first.postAsync("/loans", loanBody(item, studentA)),
            second.postAsync("/loans", loanBody(item, studentB)),
        ).map { it.get(30, TimeUnit.SECONDS) }
        assertEquals(listOf(201, 409), results.map { it.statusCode() }.sorted())
        val failure = results.single { it.statusCode() == 409 }
        assertFalse(failure.body().contains("uq_active_loan_per_item"))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM loan WHERE item_id = ? AND returned_at IS NULL", Int::class.java, item))
    }

    // SR-05, SR-07 / T-07 / D-02
    @Test
    fun issueAndAdmissionChangesRespectItemLocks() {
        val staff = loginAs("employee")
        val principal = SessionUser(employee, "employee", UserRole.STAFF)
        val transaction = TransactionTemplate(transactionManager)
        val firstItem = insertItem("TEST-001")
        val secondItem = insertItem("TEST-002")
        val disable = UpdateItemRequest(name = "Ноутбук", conditionDescription = "Исправен", issueAllowed = false)

        val issue = checkNotNull(transaction.execute {
            itemService.update(principal, firstItem, disable)
            val request = staff.postAsync("/loans", loanBody(firstItem, studentA))
            waitForBlockedRequest()
            request
        })
        assertStatus(issue.get(30, TimeUnit.SECONDS), 409)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM loan WHERE item_id = ?", Int::class.java, firstItem))

        val update = checkNotNull(transaction.execute {
            loanService.create(principal, CreateLoanRequest(
                itemId = secondItem,
                borrowerId = studentB,
                dueAt = OffsetDateTime.ofInstant(clock.instant().plusSeconds(3600), ZoneOffset.UTC),
                issuedCondition = "Без повреждений",
            ))
            val request = staff.putAsync("/items/$secondItem", updateBody(allowed = false))
            waitForBlockedRequest()
            request
        })
        assertStatus(update.get(30, TimeUnit.SECONDS), 200)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM loan WHERE item_id = ? AND returned_at IS NULL", Int::class.java, secondItem))
        val card = expect(staff.get("/items/$secondItem"), 200)
        assertFalse(card.path("issueAllowed").asBoolean())
        assertTrue(card.path("occupied").asBoolean())
    }

    // SR-05, SR-08 / T-05, T-07, T-08 / D-02, D-03, D-04
    @Test
    fun failedSaveRollsBackIssueAndReturn() {
        val staff = loginAs("employee")
        val item = insertItem("TEST-001")
        val free = insertItem("TEST-002")
        val loan = createLoan(staff, item, studentA)
        val before = businessData()
        val secrets = passwordData()
        jdbc.execute("""
            CREATE FUNCTION test_fail_loan_write() RETURNS trigger LANGUAGE plpgsql AS '
            BEGIN
                RAISE EXCEPTION ''test-only-save-failure'';
            END;'
        """.trimIndent())
        try {
            jdbc.execute("""
                CREATE CONSTRAINT TRIGGER test_fail_loan_write AFTER INSERT OR UPDATE ON loan
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_fail_loan_write()
            """.trimIndent())

            val failedIssue = staff.post("/loans", loanBody(free, studentB))
            checkSaveError(failedIssue, secrets)
            assertEquals(before, businessData())

            val failedReturn = staff.post("/loans/$loan/return", returnBody(allowed = false))
            checkSaveError(failedReturn, secrets)
            assertEquals(before, businessData())
            assertEquals("ACTIVE", expect(staff.get("/loans/$loan"), 200).path("status").asString())
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS test_fail_loan_write ON loan")
            jdbc.execute("DROP FUNCTION test_fail_loan_write()")
        }
        assertStatus(staff.post("/loans/$loan/return", returnBody(allowed = false)), 200)
        val card = expect(staff.get("/items/$item"), 200)
        assertEquals("После возврата", card.path("conditionDescription").asString())
        assertFalse(card.path("issueAllowed").asBoolean())
    }

    // SR-06 / T-06 / D-03
    @Test
    fun concurrentAndRepeatedReturnsDoNotChangeHistory() {
        val item = insertItem("TEST-001")
        val first = loginAs("employee")
        val second = loginAs("employee")
        val loan = createLoan(first, item, studentA)
        clock.current = TEST_START.plusSeconds(7200)
        val results = listOf(
            first.postAsync("/loans/$loan/return", returnBody("Первый осмотр")),
            second.postAsync("/loans/$loan/return", returnBody("Второй осмотр")),
        ).map { it.get(30, TimeUnit.SECONDS) }
        assertEquals(listOf(200, 409), results.map { it.statusCode() }.sorted())
        val completed = expect(results.single { it.statusCode() == 200 }, 200)
        assertEquals("RETURNED", completed.path("status").asString())
        assertEquals(employee.toString(), completed.path("returnedById").asString())
        assertEquals(clock.instant(), time(completed, "returnedAt"))
        val card = expect(first.get("/items/$item"), 200)
        assertEquals(completed.path("returnedCondition"), card.path("conditionDescription"))
        assertTrue(card.path("issueAllowed").asBoolean())
        assertFalse(card.path("occupied").asBoolean())
        val beforeRepeat = businessData()
        clock.current = clock.instant().plusSeconds(60)
        assertStatus(first.post("/loans/$loan/return", returnBody("Повтор", false)), 409)
        assertEquals(beforeRepeat, businessData())

        val newLoan = createLoan(first, item, studentB)
        val beforeOldReturn = businessData()
        assertStatus(first.post("/loans/$loan/return", returnBody("Старый возврат", false)), 409)
        listOf(first, loginAs("student-a")).forEach { actor ->
            assertTrue(actor.put("/loans/$loan", returnBody()).statusCode() in listOf(403, 405))
            assertTrue(actor.delete("/loans/$loan").statusCode() in listOf(403, 405))
        }
        assertEquals(beforeOldReturn, businessData())
        assertEquals(completed, expect(first.get("/loans/$loan"), 200))
        assertEquals("ACTIVE", expect(first.get("/loans/$newLoan"), 200).path("status").asString())
        assertTrue(expect(first.get("/items/$item"), 200).path("occupied").asBoolean())
    }

    // SR-07, SR-03 / T-07, T-03 / D-02, D-04
    @Test
    fun onlyAvailableItemCanBeIssued() {
        val staff = loginAs("employee")
        val student = loginAs("student-a")
        val item = insertItem("TEST-001", allowed = false)
        fun checkCard(allowed: Boolean, occupied: Boolean) {
            val card = expect(student.get("/items/$item"), 200)
            assertEquals(allowed, card.path("issueAllowed").asBoolean())
            assertEquals(occupied, card.path("occupied").asBoolean())
            assertEquals(allowed && !occupied, card.path("available").asBoolean())
        }
        checkCard(false, false)
        val blocked = businessData()
        assertStatus(staff.post("/loans", loanBody(item, studentA)), 409)
        assertStatus(student.put("/items/$item", updateBody()), 403)
        assertEquals(blocked, businessData())
        assertStatus(staff.put("/items/$item", updateBody()), 200)
        checkCard(true, false)
        val loan = createLoan(staff, item, studentA)
        checkCard(true, true)
        assertStatus(staff.put("/items/$item", updateBody(allowed = false)), 200)
        checkCard(false, true)
        val completed = expect(staff.post("/loans/$loan/return", returnBody("Нужна проверка", false)), 200)
        assertEquals("RETURNED", completed.path("status").asString())
        assertEquals("Нужна проверка", completed.path("returnedCondition").asString())
        assertEquals("Нужна проверка", expect(staff.get("/items/$item"), 200).path("conditionDescription").asString())
        checkCard(false, false)
        val returned = businessData()
        assertStatus(staff.post("/loans", loanBody(item, studentB)), 409)
        assertEquals(returned, businessData())
        assertStatus(staff.put("/items/$item", updateBody()), 200)
        createLoan(staff, item, studentB)
    }

    private fun waitForBlockedRequest() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            jdbc.queryForList("SELECT pg_stat_clear_snapshot()")
            val blocked = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid)))",
                Boolean::class.java,
            )
            if (blocked == true) return
            Thread.sleep(20)
        }
        error("The second request did not wait for the item lock")
    }

    private fun checkSaveError(response: HttpResponse<String>, secrets: List<String>) {
        val error = expect(response, 500)
        assertEquals("INTERNAL_ERROR", error.path("code").asString())
        assertEquals("Внутренняя ошибка сервера", error.path("message").asString())
        assertFalse(response.body().contains("test-only-save-failure"))
        assertFalse(response.body().contains("SQLException"))
        assertFalse(error.has("trace"))
        assertNoSecrets(response, secrets)
    }
}
