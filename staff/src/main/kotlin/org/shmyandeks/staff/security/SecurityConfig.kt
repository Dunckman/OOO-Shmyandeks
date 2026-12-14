package org.shmyandeks.staff.security

import jakarta.servlet.DispatcherType
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler
import org.springframework.security.web.authentication.logout.LogoutHandler
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy
import org.springframework.security.web.context.DelegatingSecurityContextRepository
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy
import org.springframework.security.web.csrf.CsrfLogoutHandler
import org.springframework.security.web.csrf.CsrfTokenRepository
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository

@Configuration
class SecurityConfig {
    @Bean
    fun securityContextRepository(): SecurityContextRepository = DelegatingSecurityContextRepository(
        RequestAttributeSecurityContextRepository(),
        HttpSessionSecurityContextRepository(),
    )

    @Bean
    fun csrfTokenRepository(): CsrfTokenRepository = HttpSessionCsrfTokenRepository()

    @Bean
    fun sessionAuthenticationStrategy(csrfTokenRepository: CsrfTokenRepository): SessionAuthenticationStrategy =
        CompositeSessionAuthenticationStrategy(
            listOf(
                ChangeSessionIdAuthenticationStrategy(),
                CsrfAuthenticationStrategy(csrfTokenRepository),
            ),
        )

    @Bean
    fun logoutHandler(
        securityContextRepository: SecurityContextRepository,
        csrfTokenRepository: CsrfTokenRepository,
    ): LogoutHandler {
        val securityLogout = SecurityContextLogoutHandler()
        securityLogout.setSecurityContextRepository(securityContextRepository)
        return CompositeLogoutHandler(
            CsrfLogoutHandler(csrfTokenRepository),
            securityLogout,
            CookieClearingLogoutHandler("JSESSIONID"),
        )
    }

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        errors: ApiSecurityErrors,
        securityContextRepository: SecurityContextRepository,
        csrfTokenRepository: CsrfTokenRepository,
    ): SecurityFilterChain {
        http
            .authorizeHttpRequests { rules ->
                rules.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                    .requestMatchers(HttpMethod.GET, "/health", "/api/v1/auth/csrf", "/openapi/**", "/swagger-ui/**", "/webjars/swagger-ui/**").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/students").hasRole("STAFF")
                    .requestMatchers(HttpMethod.POST, "/api/v1/items", "/api/v1/loans", "/api/v1/loans/*/return").hasRole("STAFF")
                    .requestMatchers(HttpMethod.PUT, "/api/v1/items/*").hasRole("STAFF")
                    .requestMatchers(HttpMethod.GET, "/api/v1/auth/me", "/api/v1/items", "/api/v1/items/*", "/api/v1/loans", "/api/v1/loans/*").hasAnyRole("USER", "STAFF")
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout").hasAnyRole("USER", "STAFF")
                    .anyRequest().denyAll()
            }
            .headers { headers ->
                // Swagger UI 5.36.0 injects fixed CSS for its SVG logo; allow only that exact block.
                headers.contentSecurityPolicy { csp ->
                    csp.policyDirectives(
                        "default-src 'none'; script-src 'self'; style-src 'self' 'sha256-RL3ie0nH+Lzz2YNqQN83mnU0J1ot4QL7b99vMdIX99w='; " +
                            "img-src 'self' data:; connect-src 'self'; font-src 'self'; " +
                            "base-uri 'none'; form-action 'self'; frame-ancestors 'none'; object-src 'none'",
                    )
                }
            }
            .securityContext { it.securityContextRepository(securityContextRepository).requireExplicitSave(true) }
            .csrf { it.csrfTokenRepository(csrfTokenRepository) }
            .exceptionHandling { it.authenticationEntryPoint(errors).accessDeniedHandler(errors) }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED) }
            .requestCache { it.disable() }
            .formLogin { it.disable() }
            .httpBasic { it.disable() }
            .logout { it.disable() }
        return http.build()
    }
}
