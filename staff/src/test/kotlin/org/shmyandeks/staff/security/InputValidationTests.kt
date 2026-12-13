package org.shmyandeks.staff.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

class InputValidationTests : SecurityTestBase() {
    // SR-04 / T-04, T-09 / D-04
    @Test
    fun clientCannotSetServerFieldsOrChangeHistory() {
        val staff = loginAs("employee")
        val item = insertItem("TEST-001")
        val before = businessData()
        val issue = loanBody(item, studentA)

        assertStatus(staff.post("/loans", issue + ("issuedById" to studentB)), 400)
        assertStatus(staff.post("/loans", issue + ("issuedAt" to TEST_START.minusSeconds(60).toString())), 400)
        assertEquals(before, businessData())
        val issued = expect(staff.post("/loans", issue), 201)
        val loan = id(issued)
        assertEquals(employee.toString(), issued.path("issuedById").asString())
        assertEquals(clock.instant(), time(issued, "issuedAt"))
        val active = businessData()
        val returned = returnBody()
        listOf(
            "returnedById" to studentB,
            "returnedAt" to TEST_START.plusSeconds(60).toString(),
            "borrowerId" to studentB,
            "itemId" to UUID.randomUUID(),
            "dueAt" to TEST_START.plusSeconds(7200).toString(),
            "issuedCondition" to "Другое состояние",
        ).forEach { field ->
            assertStatus(staff.post("/loans/$loan/return", returned + field), 400)
        }
        assertStatus(staff.put("/items/$item", updateBody() + ("inventoryNumber" to "NEW-001")), 409)
        assertEquals(active, businessData())

        clock.current = TEST_START.plusSeconds(60)
        val completed = expect(staff.post("/loans/$loan/return", returned), 200)
        assertEquals(employee.toString(), completed.path("returnedById").asString())
        assertEquals(clock.instant(), time(completed, "returnedAt"))
        listOf("itemId", "borrowerId", "issuedById", "issuedAt", "dueAt", "issuedCondition").forEach { field ->
            assertEquals(issued.path(field), completed.path(field))
        }
        assertStatus(staff.put("/items/$item", updateBody(condition = "После осмотра")), 200)
        assertEquals(completed, expect(staff.get("/loans/$loan"), 200))
    }

    // SR-04, SR-05, SR-07 / T-04, T-05, T-07 / D-04
    @Test
    fun invalidInputDoesNotChangeData() {
        val staff = loginAs("employee")
        val item = insertItem("TEST-001")
        val before = businessData()
        val valid = itemBody("TEST-002")
        val invalidItems = listOf(
            valid - "name",
            valid + ("name" to " "),
            valid + ("inventoryNumber" to "X".repeat(101)),
            valid + ("name" to "X".repeat(201)),
        )
        for (body in invalidItems) {
            val error = expect(staff.post("/items", body), 400)
            assertTrue(error.path("fields").size() > 0)
        }
        assertStatus(staff.postRaw("/items", "{"), 400)
        assertEquals(before, businessData())
        val issue = loanBody(item, studentA)
        listOf(
            issue + ("itemId" to "not-a-uuid"),
            issue + ("dueAt" to "not-a-date"),
            issue + ("dueAt" to TEST_START.toString()),
            issue + ("borrowerId" to employee),
            issue + ("issuedCondition" to " "),
        ).forEach { body ->
            assertStatus(staff.post("/loans", body), 400)
        }
        assertStatus(staff.post("/loans", issue + ("itemId" to UUID.randomUUID())), 404)
        assertStatus(staff.post("/loans", issue + ("borrowerId" to UUID.randomUUID())), 404)
        assertStatus(staff.post("/items", itemBody("TEST-001")), 409)
        assertEquals(before, businessData())
        assertStatus(staff.post("/items", itemBody("X".repeat(100)) + ("name" to "X".repeat(200))), 201)
        val loan = createLoan(staff, item, studentA)
        val active = businessData()
        assertStatus(staff.post("/loans/$loan/return", returnBody(" ")), 400)
        assertStatus(staff.post("/loans", issue), 409)
        assertEquals(active, businessData())
    }

    // SR-04 / T-04 / D-04
    @Test
    fun concurrentItemCreationKeepsInventoryNumberUnique() {
        val first = loginAs("employee")
        val second = loginAs("employee")
        val results = listOf(
            first.postAsync("/items", itemBody("TEST-001")),
            second.postAsync("/items", itemBody("TEST-001")),
        ).map { it.get(30, TimeUnit.SECONDS) }
        assertEquals(listOf(201, 409), results.map { it.statusCode() }.sorted())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM item WHERE inventory_number = ?", Int::class.java, "TEST-001"))
    }
}
