package org.shmyandeks.staff.service

import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.shmyandeks.staff.api.model.CreateLoanRequest
import org.shmyandeks.staff.api.model.LoanPage
import org.shmyandeks.staff.api.model.LoanResponse
import org.shmyandeks.staff.api.model.LoanStatus
import org.shmyandeks.staff.api.model.ReturnLoanRequest
import org.shmyandeks.staff.domain.AppUser
import org.shmyandeks.staff.domain.Loan
import org.shmyandeks.staff.domain.UserRole
import org.shmyandeks.staff.repository.AppUserRepository
import org.shmyandeks.staff.repository.ItemRepository
import org.shmyandeks.staff.repository.LoanRepository
import org.shmyandeks.staff.security.SessionUser
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

@Service
class DefaultLoanService(
    private val repository: LoanRepository,
    private val items: ItemRepository,
    private val users: AppUserRepository,
    private val entityManager: EntityManager,
    private val clock: Clock,
) : LoanService {
    @Transactional(readOnly = true)
    override fun list(user: SessionUser, page: Int, size: Int, status: LoanStatus?): LoanPage {
        val invalidFields = buildList {
            if (page < 0) add("page")
            if (size !in 1..100) add("size")
        }
        if (invalidFields.isNotEmpty()) {
            throw BusinessException(400, "INVALID_REQUEST", "Некорректный запрос", invalidFields)
        }

        val returned = when (status) {
            LoanStatus.ACTIVE -> false
            LoanStatus.RETURNED -> true
            null -> null
        }
        val offset = page.toLong() * size
        val loans: List<Loan>
        val total: Long
        when (user.role) {
            UserRole.STAFF -> {
                loans = repository.findAllByStatus(returned, size, offset)
                total = repository.countByStatus(returned)
            }
            UserRole.USER -> {
                loans = repository.findAllByBorrowerAndStatus(user.id, returned, size, offset)
                total = repository.countByBorrowerAndStatus(user.id, returned)
            }
        }
        return LoanPage(
            content = loans.map(::toResponse),
            page = page,
            propertySize = size,
            totalElements = total,
        )
    }

    @Transactional(readOnly = true)
    override fun get(user: SessionUser, loanId: UUID): LoanResponse {
        val loan = when (user.role) {
            UserRole.STAFF -> repository.findById(loanId)
            UserRole.USER -> repository.findByIdAndBorrowerId(loanId, user.id)
        } ?: throw BusinessException(404, "NOT_FOUND", "Объект не найден")
        return toResponse(loan)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun create(user: SessionUser, request: CreateLoanRequest): LoanResponse {
        val employee = requireStaffAccount(user)
        requireCondition(request.issuedCondition, "issuedCondition")

        val item = items.findByIdForUpdate(request.itemId)
            ?: throw BusinessException(404, "NOT_FOUND", "Объект не найден", listOf("itemId"))
        if (!item.issueAllowed) {
            throw BusinessException(
                409, "ITEM_NOT_ALLOWED", "Предмет не допущен к выдаче", listOf("itemId"),
            )
        }
        // Keep this a plain read: taking a Loan lock while holding Item would invert the return lock order.
        if (repository.existsByItemIdAndReturnedAtIsNull(request.itemId)) {
            throw BusinessException(
                409, "ITEM_ALREADY_ON_LOAN", "Предмет уже выдан", listOf("itemId"),
            )
        }
        val borrower = users.findById(request.borrowerId)
            ?: throw BusinessException(404, "NOT_FOUND", "Объект не найден", listOf("borrowerId"))
        if (borrower.role != UserRole.USER) {
            throw BusinessException(
                400, "INVALID_REQUEST", "Получатель должен иметь роль USER", listOf("borrowerId"),
            )
        }

        // Match PostgreSQL timestamp precision and take the time only after waiting for locks.
        val issuedAt = clock.instant().truncatedTo(ChronoUnit.MICROS)
        val dueAt = request.dueAt.toInstant().truncatedTo(ChronoUnit.MICROS)
        if (!dueAt.isAfter(issuedAt)) {
            throw BusinessException(
                400, "INVALID_REQUEST", "Срок возврата должен быть позже времени выдачи", listOf("dueAt"),
            )
        }
        val loan = repository.save(
            Loan(item, borrower, employee, issuedAt, dueAt, request.issuedCondition),
        )
        entityManager.flush()
        return toResponse(loan)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun returnLoan(user: SessionUser, loanId: UUID, request: ReturnLoanRequest): LoanResponse {
        val employee = requireStaffAccount(user)
        requireCondition(request.returnedCondition, "returnedCondition")

        val loan = repository.findByIdForUpdate(loanId)
            ?: throw BusinessException(404, "NOT_FOUND", "Объект не найден")
        if (loan.returnedAt != null) {
            throw BusinessException(409, "LOAN_ALREADY_RETURNED", "Выдача уже возвращена")
        }

        val item = items.findByIdForUpdate(requireNotNull(loan.item.id))
            ?: throw BusinessException(404, "NOT_FOUND", "Объект не найден")
        // The association may have initialized Item before its lock was acquired.
        // Refresh under the lock before changing anything, preserving concurrent catalog edits.
        entityManager.refresh(item, LockModeType.PESSIMISTIC_WRITE)
        val returnedAt = clock.instant().truncatedTo(ChronoUnit.MICROS)

        loan.returnedAt = returnedAt
        loan.returnedBy = employee
        loan.returnedCondition = request.returnedCondition
        item.conditionDescription = request.returnedCondition
        item.issueAllowed = request.issueAllowed
        entityManager.flush()
        return toResponse(loan)
    }

    private fun requireStaffAccount(user: SessionUser): AppUser {
        if (user.role != UserRole.STAFF) {
            throw BusinessException(403, "FORBIDDEN", "Доступ запрещен")
        }
        val account = users.findById(user.id)
            ?: throw AuthenticationCredentialsNotFoundException("Требуется вход")
        if (account.role != UserRole.STAFF) {
            throw BusinessException(403, "FORBIDDEN", "Доступ запрещен")
        }
        return account
    }

    private fun requireCondition(condition: String, field: String) {
        if (condition.isBlank()) {
            throw BusinessException(400, "INVALID_REQUEST", "Некорректный запрос", listOf(field))
        }
    }

    private fun toResponse(loan: Loan): LoanResponse = LoanResponse(
        id = requireNotNull(loan.id),
        itemId = requireNotNull(loan.item.id),
        borrowerId = requireNotNull(loan.borrower.id),
        issuedById = requireNotNull(loan.issuedBy.id),
        issuedAt = OffsetDateTime.ofInstant(loan.issuedAt, clock.zone),
        dueAt = OffsetDateTime.ofInstant(loan.dueAt, clock.zone),
        issuedCondition = loan.issuedCondition,
        status = if (loan.returnedAt == null) LoanStatus.ACTIVE else LoanStatus.RETURNED,
        returnedAt = loan.returnedAt?.let { OffsetDateTime.ofInstant(it, clock.zone) },
        returnedById = loan.returnedBy?.id,
        returnedCondition = loan.returnedCondition,
    )
}
