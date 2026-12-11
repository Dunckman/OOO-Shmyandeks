package org.shmyandeks.staff.service

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Service
class LoginRateLimiter(
    private val jdbc: JdbcTemplate,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
    }

    /** Commits the admitted attempt before password verification or a later authentication failure. */
    fun acquire(login: String) {
        val retryAfter = transaction.execute { acquireInTransaction(login) }
        if (retryAfter != null) {
            throw BusinessException(
                429,
                "LOGIN_RATE_LIMIT_EXCEEDED",
                "Слишком много попыток входа",
                retryAfterSeconds = retryAfter,
            )
        }
    }

    /** Candidate discovery is only an optimization; deletion is rechecked while holding the row lock. */
    fun cleanup() {
        val candidates = jdbc.queryForList(
            """
                SELECT login
                FROM login_rate_limit
                WHERE NOT EXISTS (
                    SELECT 1 FROM unnest(attempted_at) AS stored(attempt_at)
                    WHERE stored.attempt_at > ?
                )
            """.trimIndent(),
            String::class.java,
            Timestamp.from(clock.instant().minusSeconds(WINDOW_SECONDS)),
        )
        for (login in candidates.filterNotNull()) {
            transaction.executeWithoutResult {
                if (lock(login)) {
                    jdbc.update(
                        """
                            DELETE FROM login_rate_limit
                            WHERE login = ? AND NOT EXISTS (
                                SELECT 1 FROM unnest(attempted_at) AS stored(attempt_at)
                                WHERE stored.attempt_at > ?
                            )
                        """.trimIndent(),
                        login,
                        Timestamp.from(clock.instant().minusSeconds(WINDOW_SECONDS)),
                    )
                }
            }
        }
    }

    private fun acquireInTransaction(login: String): Long? {
        // Cleanup may delete the row after ON CONFLICT but before SELECT FOR UPDATE.
        // READ COMMITTED and the retry make that deletion safe for the next request.
        while (true) {
            jdbc.update(
                "INSERT INTO login_rate_limit (login) VALUES (?) ON CONFLICT (login) DO NOTHING",
                login,
            )
            if (lock(login)) break
        }

        // Read time after waiting for the lock, so the window is evaluated at admission.
        val now = clock.instant()
        val cutoff = now.minusSeconds(WINDOW_SECONDS)
        val activeAttempts = jdbc.query(
            """
                SELECT stored.attempt_at
                FROM login_rate_limit AS limits
                CROSS JOIN LATERAL unnest(limits.attempted_at) AS stored(attempt_at)
                WHERE limits.login = ? AND stored.attempt_at > ?
                ORDER BY stored.attempt_at
            """.trimIndent(),
            { result, _ -> result.getTimestamp("attempt_at").toInstant() },
            login,
            Timestamp.from(cutoff),
        )
        if (activeAttempts.size >= MAX_ATTEMPTS) {
            return retryAfter(now, activeAttempts.first())
        }

        jdbc.update(
            """
                UPDATE login_rate_limit
                SET attempted_at = ARRAY(
                    SELECT stored.attempt_at FROM unnest(attempted_at) AS stored(attempt_at)
                    WHERE stored.attempt_at > ? ORDER BY stored.attempt_at
                ) || ARRAY[?::timestamptz]
                WHERE login = ?
            """.trimIndent(),
            Timestamp.from(cutoff),
            Timestamp.from(now),
            login,
        )
        return null
    }

    private fun lock(login: String): Boolean = jdbc.query(
        "SELECT login FROM login_rate_limit WHERE login = ? FOR UPDATE",
        { result, _ -> result.getString("login") },
        login,
    ).isNotEmpty()

    private fun retryAfter(now: Instant, oldest: Instant): Long {
        val remaining = Duration.between(now, oldest.plusSeconds(WINDOW_SECONDS))
        return (remaining.seconds + if (remaining.nano > 0) 1 else 0).coerceAtLeast(1)
    }

    private companion object {
        const val WINDOW_SECONDS = 60L
        const val MAX_ATTEMPTS = 5
    }
}
