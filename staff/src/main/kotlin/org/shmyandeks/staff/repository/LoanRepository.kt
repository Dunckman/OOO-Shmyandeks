package org.shmyandeks.staff.repository

import jakarta.persistence.LockModeType
import org.shmyandeks.staff.domain.Loan
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.Repository
import org.springframework.data.repository.query.Param
import java.util.UUID

interface LoanRepository : Repository<Loan, UUID> {
    fun findById(id: UUID): Loan?
    fun findByIdAndBorrowerId(id: UUID, borrowerId: UUID): Loan?
    fun save(loan: Loan): Loan
    fun existsByItemIdAndReturnedAtIsNull(itemId: UUID): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Loan l where l.id = :id")
    fun findByIdForUpdate(@Param("id") id: UUID): Loan?

    @Query(
        value = """
            SELECT l.* FROM loan l
            WHERE (CAST(:returned AS boolean) IS NULL
                OR (l.returned_at IS NOT NULL) = CAST(:returned AS boolean))
            ORDER BY l.issued_at DESC, l.id DESC
            LIMIT :limit OFFSET :offset
        """,
        nativeQuery = true,
    )
    fun findAllByStatus(
        @Param("returned") returned: Boolean?,
        @Param("limit") limit: Int,
        @Param("offset") offset: Long,
    ): List<Loan>

    @Query(
        value = """
            SELECT count(*) FROM loan l
            WHERE (CAST(:returned AS boolean) IS NULL
                OR (l.returned_at IS NOT NULL) = CAST(:returned AS boolean))
        """,
        nativeQuery = true,
    )
    fun countByStatus(@Param("returned") returned: Boolean?): Long

    @Query(
        value = """
            SELECT l.* FROM loan l
            WHERE l.borrower_id = :borrowerId
                AND (CAST(:returned AS boolean) IS NULL
                    OR (l.returned_at IS NOT NULL) = CAST(:returned AS boolean))
            ORDER BY l.issued_at DESC, l.id DESC
            LIMIT :limit OFFSET :offset
        """,
        nativeQuery = true,
    )
    fun findAllByBorrowerAndStatus(
        @Param("borrowerId") borrowerId: UUID,
        @Param("returned") returned: Boolean?,
        @Param("limit") limit: Int,
        @Param("offset") offset: Long,
    ): List<Loan>

    @Query(
        value = """
            SELECT count(*) FROM loan l
            WHERE l.borrower_id = :borrowerId
                AND (CAST(:returned AS boolean) IS NULL
                    OR (l.returned_at IS NOT NULL) = CAST(:returned AS boolean))
        """,
        nativeQuery = true,
    )
    fun countByBorrowerAndStatus(
        @Param("borrowerId") borrowerId: UUID,
        @Param("returned") returned: Boolean?,
    ): Long
}
