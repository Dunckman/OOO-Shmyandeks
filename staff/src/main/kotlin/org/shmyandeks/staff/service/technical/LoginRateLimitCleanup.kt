package org.shmyandeks.staff.service.technical

import org.shmyandeks.staff.service.LoginRateLimiter
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("!account-provision")
class LoginRateLimitCleanup(private val limiter: LoginRateLimiter) {
    @EventListener(ApplicationReadyEvent::class)
    fun cleanupAfterStartup() {
        limiter.cleanup()
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    fun cleanupExpiredLogins() {
        limiter.cleanup()
    }
}
