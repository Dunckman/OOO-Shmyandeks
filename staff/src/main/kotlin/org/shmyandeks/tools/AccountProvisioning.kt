package org.shmyandeks.tools

import org.shmyandeks.staff.domain.AppUser
import org.shmyandeks.staff.domain.UserRole
import org.shmyandeks.staff.repository.AppUserRepository
import org.shmyandeks.staff.security.PasswordConfig
import org.springframework.boot.Banner
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.nio.CharBuffer
import kotlin.system.exitProcess

/**
 * Interactive local account creation. Run from the application JAR with PropertiesLauncher.
 * This configuration deliberately does not scan the HTTP application or scheduled jobs.
 */
object AccountProvisioning {
    @JvmStatic
    fun main(args: Array<String>) {
        exitProcess(createAccount(args))
    }

    private fun createAccount(args: Array<String>): Int {
        if (args.isNotEmpty()) {
            System.err.println("This command accepts no arguments. Enter account data at its prompts.")
            return 2
        }
        val console = System.console()
        if (console == null) {
            System.err.println(
                "An interactive terminal is required for hidden password input. " +
                    "Run this command directly in a terminal; redirected input and IDE consoles are unsupported.",
            )
            return 2
        }

        val login = console.readLine("Login: ") ?: return 2
        if (login.isBlank() || login.length > 100 || login != login.trim() || login.any(Char::isISOControl)) {
            System.err.println("Login must contain 1 to 100 characters, without surrounding whitespace or control characters.")
            return 2
        }
        // Highest-priority local settings prevent SQL/bind logging of the stored password hash.
        val environment = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "accountProvisioning",
                    mapOf<String, Any>(
                        "spring.main.web-application-type" to "none",
                        "spring.main.log-startup-info" to false,
                        "spring.main.banner-mode" to "off",
                        "spring.jpa.show-sql" to false,
                        "spring.jpa.properties.hibernate.show_sql" to false,
                        "spring.jpa.hibernate.ddl-auto" to "validate",
                        "spring.sql.init.mode" to "never",
                        "logging.level.root" to "OFF",
                        "logging.level.org.hibernate" to "OFF",
                        "logging.level.org.hibernate.SQL" to "OFF",
                        "logging.level.org.hibernate.orm.jdbc.bind" to "OFF",
                        "logging.level.org.hibernate.orm.jdbc.extract" to "OFF",
                        "logging.level.org.springframework.jdbc" to "OFF",
                        "logging.level.org.springframework.jdbc.core.JdbcTemplate" to "OFF",
                        "logging.level.org.springframework.jdbc.core.StatementCreatorUtils" to "OFF",
                        "logging.level.liquibase" to "OFF",
                    ),
                ),
            )
        }

        try {
            SpringApplicationBuilder(AccountProvisioningConfiguration::class.java)
                .environment(environment)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .run()
                .use { context ->
                    val users = context.getBean(AppUserRepository::class.java)
                    if (users.findByLogin(login) != null) {
                        System.err.println("Account already exists. No account was changed.")
                        return 2
                    }

                    val role = when (console.readLine("Role (USER or STAFF): ")) {
                        "USER" -> UserRole.USER
                        "STAFF" -> UserRole.STAFF
                        else -> {
                            System.err.println("Role must be USER or STAFF.")
                            return 2
                        }
                    }

                    val password = console.readPassword("Password: ") ?: return 2
                    try {
                        if (password.isEmpty() || password.size > 1024) {
                            System.err.println("Password must contain 1 to 1024 characters.")
                            return 2
                        }
                        val confirmation = console.readPassword("Confirm password: ") ?: return 2
                        try {
                            if (!password.contentEquals(confirmation)) {
                                System.err.println("Passwords do not match. No account was created.")
                                return 2
                            }
                            val passwordHash = checkNotNull(
                                context.getBean(PasswordEncoder::class.java).encode(CharBuffer.wrap(password)),
                            )
                            val transaction = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))
                            transaction.executeWithoutResult {
                                // Recheck inside the insertion transaction; the unique constraint also handles races.
                                if (users.findByLogin(login) != null) {
                                    throw AccountAlreadyExistsException()
                                }
                                users.save(AppUser(login, passwordHash, role))
                            }
                            console.printf("Created %s account.%n", role.name)
                        } finally {
                            confirmation.fill('\u0000')
                        }
                    } finally {
                        password.fill('\u0000')
                    }
                }
        } catch (_: AccountAlreadyExistsException) {
            System.err.println("Account already exists. No account was changed.")
            return 2
        } catch (_: DataIntegrityViolationException) {
            System.err.println("Account was not created. Login may already exist or account data is invalid.")
            return 2
        } catch (_: Exception) {
            System.err.println("Account was not created. Check the local database configuration and availability.")
            return 1
        }
        return 0
    }

    private class AccountAlreadyExistsException : RuntimeException()
}

@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
@EntityScan(basePackageClasses = [AppUser::class])
@EnableJpaRepositories(basePackageClasses = [AppUserRepository::class])
@Import(PasswordConfig::class)
class AccountProvisioningConfiguration
