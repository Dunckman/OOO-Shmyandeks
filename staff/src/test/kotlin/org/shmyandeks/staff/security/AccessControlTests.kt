package org.shmyandeks.staff.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import java.util.UUID

class AccessControlTests : SecurityTestBase() {
    // SR-01 / T-01 / D-01
    @Test
    fun protectedOperationsRequireAuthentication() {
        val item = insertItem("TEST-001")
        val free = insertItem("TEST-002")
        val staff = loginAs("employee")
        val loan = createLoan(staff, item, studentA)
        val before = businessData()
        val anonymous = client()

        listOf("/items", "/items/$item", "/loans", "/loans/$loan").forEach { path ->
            assertEquals("UNAUTHORIZED", expect(anonymous.get(path), 401).path("code").asString())
        }
        assertStatus(anonymous.post("/loans", loanBody(free, studentB)), 401)
        assertStatus(anonymous.post("/loans/$loan/return", returnBody()), 401)
        assertEquals(before, businessData())

        val student = loginAs("student-a")
        assertStatus(student.get("/items"), 200)
        assertStatus(student.get("/loans"), 200)
        assertStatus(student.get("/loans/$loan"), 200)
        assertStatus(student.post("/auth/logout"), 204)
        assertStatus(student.get("/loans/$loan"), 401)
    }

    // SR-02 / T-02 / D-01
    @Test
    fun studentCannotPerformStaffOperations() {
        val item = insertItem("TEST-001")
        val free = insertItem("TEST-002")
        val staff = loginAs("employee")
        val loan = createLoan(staff, item, studentA)
        val student = loginAs("student-a")
        val before = businessData()

        assertEquals("FORBIDDEN", expect(student.get("/students"), 403).path("code").asString())
        assertStatus(student.post("/items", itemBody("TEST-003")), 403)
        assertStatus(student.put("/items/$item", updateBody(allowed = false)), 403)
        assertStatus(student.post("/loans", loanBody(free, studentA)), 403)
        assertStatus(student.post("/loans", loanBody(free, studentA) + ("role" to "STAFF")), 403)
        assertStatus(student.post("/loans/$loan/return", returnBody()), 403)
        assertStatus(staff.post("/items", itemBody("TEST-003") + ("role" to "STAFF")), 400)
        assertEquals("USER", expect(student.get("/auth/me"), 200).path("role").asString())
        assertEquals(before, businessData())

        assertStatus(staff.get("/students"), 200)
        assertStatus(staff.post("/loans/$loan/return", returnBody()), 200)
        assertEquals("RETURNED", expect(staff.get("/loans/$loan"), 200).path("status").asString())
    }

    // SR-03 / T-03 / D-01, D-04
    @Test
    fun studentSeesOnlyOwnLoans() {
        val staff = loginAs("employee")
        val aActive = createLoan(staff, insertItem("A-001"), studentA)
        val aReturned = createLoan(staff, insertItem("A-002"), studentA)
        val bActive = createLoan(staff, insertItem("B-001"), studentB)
        val bReturned = createLoan(staff, insertItem("B-002"), studentB)
        assertStatus(staff.post("/loans/$aReturned/return", returnBody()), 200)
        assertStatus(staff.post("/loans/$bReturned/return", returnBody()), 200)
        val a = loginAs("student-a")
        val b = loginAs("student-b")
        val missing = expect(b.get("/loans/${UUID.randomUUID()}"), 404)

        listOf(aActive, aReturned).forEach { loan ->
            assertEquals(missing, expect(b.get("/loans/$loan"), 404))
            assertEquals(loan, id(expect(a.get("/loans/$loan"), 200)))
        }
        listOf(bActive, bReturned).forEach { loan ->
            assertEquals(loan, id(expect(b.get("/loans/$loan"), 200)))
        }
        val firstPage = expect(b.get("/loans?page=0&size=1&borrowerId=$studentA"), 200)
        val secondPage = expect(b.get("/loans?page=1&size=1&borrowerId=$studentA"), 200)
        val emptyPage = expect(b.get("/loans?page=2&size=1&borrowerId=$studentA"), 200)
        for (page in listOf(firstPage, secondPage, emptyPage)) {
            assertEquals(2, page.path("totalElements").asInt())
        }
        val firstIds = loanIds(firstPage)
        val secondIds = loanIds(secondPage)
        assertEquals(1, firstIds.size)
        assertEquals(1, secondIds.size)
        assertEquals(setOf(bActive, bReturned), (firstIds + secondIds).toSet())
        assertTrue(loanIds(emptyPage).isEmpty())

        val active = expect(b.get("/loans?status=ACTIVE"), 200)
        val returned = expect(b.get("/loans?status=RETURNED"), 200)
        assertEquals(1, active.path("totalElements").asInt())
        assertEquals(1, returned.path("totalElements").asInt())
        assertEquals(listOf(bActive), loanIds(active))
        assertEquals(listOf(bReturned), loanIds(returned))

        val all = expect(staff.get("/loans"), 200)
        assertEquals(4, all.path("totalElements").asInt())
        assertEquals(setOf(aActive, aReturned, bActive, bReturned), loanIds(all).toSet())
        val catalog = expect(b.get("/items"), 200)
        val content = catalog.path("content")
        for (index in 0 until content.size()) {
            val row = content.path(index)
            assertFalse(row.has("borrowerId"))
            assertFalse(row.has("borrower"))
        }
        assertFalse(catalog.toString().contains(studentA.toString()))
    }

    // SR-08 / T-08 / D-04
    @Test
    fun responsesDoNotExposePasswords() {
        val staff = loginAs("employee")
        val item = insertItem("TEST-001")
        val loan = createLoan(staff, item, studentA)
        val student = loginAs("student-a")
        val secrets = passwordData()
        val paths = listOf("/items", "/items/$item", "/loans", "/loans/$loan", "/auth/me")
        for (actor in listOf(staff, student)) {
            for (path in paths) {
                val response = actor.get(path)
                assertStatus(response, 200)
                assertNoSecrets(response, secrets)
            }
        }
        val students = staff.get("/students")
        assertStatus(students, 200)
        assertNoSecrets(students, secrets)
    }

    private fun loanIds(page: JsonNode): List<UUID> {
        val content = page.path("content")
        return (0 until content.size()).map { id(content.path(it)) }
    }
}
