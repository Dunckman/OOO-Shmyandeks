package org.shmyandeks.staff.service

import org.shmyandeks.staff.api.model.CreateLoanRequest
import org.shmyandeks.staff.api.model.LoanPage
import org.shmyandeks.staff.api.model.LoanResponse
import org.shmyandeks.staff.api.model.LoanStatus
import org.shmyandeks.staff.api.model.ReturnLoanRequest
import org.shmyandeks.staff.domain.Loan
import org.shmyandeks.staff.domain.UserRole
import org.shmyandeks.staff.repository.LoanRepository
import org.shmyandeks.staff.security.SessionUser
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

@Service
class DefaultLoanService(
    private val repository: LoanRepository,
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

    override fun create(user: SessionUser, request: CreateLoanRequest): LoanResponse =
        throw FeatureNotImplementedException()

    override fun returnLoan(user: SessionUser, loanId: UUID, request: ReturnLoanRequest): LoanResponse =
        throw FeatureNotImplementedException()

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
