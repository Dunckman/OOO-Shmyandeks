package org.shmyandeks.staff.service

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.shmyandeks.staff.api.model.LoginRequest
import org.shmyandeks.staff.api.model.Role
import org.shmyandeks.staff.api.model.UserResponse
import org.shmyandeks.staff.security.SessionUser
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.logout.LogoutHandler
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.stereotype.Service

@Service
class DefaultAuthService(
    private val authenticationManager: AuthenticationManager,
    private val sessionAuthenticationStrategy: SessionAuthenticationStrategy,
    private val securityContextRepository: SecurityContextRepository,
    private val logoutHandler: LogoutHandler,
    private val httpRequest: HttpServletRequest,
    private val httpResponse: HttpServletResponse,
) : AuthService {
    override fun login(request: LoginRequest): UserResponse {
        val authentication = authenticationManager.authenticate(
            UsernamePasswordAuthenticationToken.unauthenticated(request.login, request.password),
        )
        sessionAuthenticationStrategy.onAuthentication(authentication, httpRequest, httpResponse)
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication = authentication
        SecurityContextHolder.setContext(context)
        securityContextRepository.saveContext(context, httpRequest, httpResponse)
        return currentUser(authentication.principal as SessionUser)
    }

    override fun logout(user: SessionUser) {
        logoutHandler.logout(
            httpRequest,
            httpResponse,
            SecurityContextHolder.getContext().authentication,
        )
    }

    override fun currentUser(user: SessionUser): UserResponse =
        UserResponse(user.id, user.login, Role.forValue(user.role.name))
}
