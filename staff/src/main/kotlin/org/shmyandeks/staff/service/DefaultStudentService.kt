package org.shmyandeks.staff.service

import org.shmyandeks.staff.api.model.StudentPage
import org.shmyandeks.staff.api.model.StudentResponse
import org.shmyandeks.staff.domain.UserRole
import org.shmyandeks.staff.repository.AppUserRepository
import org.shmyandeks.staff.security.SessionUser
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DefaultStudentService(private val users: AppUserRepository) : StudentService {
    @Transactional(readOnly = true)
    override fun list(user: SessionUser, page: Int, size: Int): StudentPage {
        if (user.role != UserRole.STAFF) {
            throw BusinessException(403, "FORBIDDEN", "Доступ запрещен")
        }
        val fields = buildList {
            if (page < 0) add("page")
            if (size !in 1..100) add("size")
        }
        if (fields.isNotEmpty()) {
            throw BusinessException(400, "INVALID_REQUEST", "Некорректный запрос", fields)
        }
        val total = users.countByRole(UserRole.USER)
        val content = if (page.toLong() * size >= total) {
            emptyList()
        } else {
            users.findByRoleOrderByLoginAscIdAsc(UserRole.USER, PageRequest.of(page, size)).map {
                StudentResponse(id = requireNotNull(it.id), login = it.login)
            }
        }
        return StudentPage(
            content = content,
            page = page,
            propertySize = size,
            totalElements = total,
        )
    }
}
