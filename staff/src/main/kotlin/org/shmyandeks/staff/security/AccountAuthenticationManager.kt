package org.shmyandeks.staff.security

import org.shmyandeks.staff.repository.AppUserRepository
import org.shmyandeks.staff.service.LoginRateLimiter
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Component
import java.util.UUID

@Component
class AccountAuthenticationManager(
    private val users: AppUserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val rateLimiter: LoginRateLimiter,
) : AuthenticationManager {
    private val dummyPasswordHash = checkNotNull(passwordEncoder.encode(UUID.randomUUID().toString()))

    override fun authenticate(authentication: Authentication): Authentication {
        val login = authentication.name
        val password = authentication.credentials as? String
            ?: throw BadCredentialsException("Неверный логин или пароль")

        rateLimiter.acquire(login)
        val user = users.findByLogin(login)
        val matches = passwordEncoder.matches(password, user?.passwordHash ?: dummyPasswordHash)
        if (user == null || !matches) {
            throw BadCredentialsException("Неверный логин или пароль")
        }

        val principal = SessionUser(requireNotNull(user.id), user.login, user.role)
        return UsernamePasswordAuthenticationToken.authenticated(
            principal,
            null,
            listOf(SimpleGrantedAuthority("ROLE_${user.role.name}")),
        )
    }
}
