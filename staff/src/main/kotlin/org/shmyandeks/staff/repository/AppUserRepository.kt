package org.shmyandeks.staff.repository

import org.shmyandeks.staff.domain.AppUser
import org.shmyandeks.staff.domain.UserRole
import org.springframework.data.domain.Pageable
import org.springframework.data.repository.Repository
import java.util.UUID

interface AppUserRepository : Repository<AppUser, UUID> {
    fun findByLogin(login: String): AppUser?
    fun findById(id: UUID): AppUser?
    fun save(user: AppUser): AppUser
    fun findByRoleOrderByLoginAscIdAsc(role: UserRole, pageable: Pageable): List<AppUser>
    fun countByRole(role: UserRole): Long
}
