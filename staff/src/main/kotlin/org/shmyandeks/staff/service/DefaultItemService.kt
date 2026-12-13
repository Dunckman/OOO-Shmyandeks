package org.shmyandeks.staff.service

import org.shmyandeks.staff.api.model.CreateItemRequest
import org.shmyandeks.staff.api.model.ItemPage
import org.shmyandeks.staff.api.model.ItemResponse
import org.shmyandeks.staff.api.model.UpdateItemRequest
import org.shmyandeks.staff.domain.Item
import org.shmyandeks.staff.domain.UserRole
import org.shmyandeks.staff.repository.ItemRepository
import org.shmyandeks.staff.repository.LoanRepository
import org.shmyandeks.staff.security.SessionUser
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class DefaultItemService(
    private val repository: ItemRepository,
    private val loans: LoanRepository,
) : ItemService {
    @Transactional(readOnly = true)
    override fun list(user: SessionUser, page: Int, size: Int): ItemPage {
        validatePagination(page, size)
        val content = repository.findCatalog(size, page.toLong() * size).map { item ->
            ItemResponse(
                id = item.id,
                inventoryNumber = item.inventoryNumber,
                name = item.name,
                conditionDescription = item.conditionDescription,
                issueAllowed = item.issueAllowed,
                occupied = item.occupied,
                available = item.issueAllowed && !item.occupied,
            )
        }
        return ItemPage(content = content, page = page, propertySize = size, totalElements = repository.count())
    }

    @Transactional(readOnly = true)
    override fun get(user: SessionUser, itemId: UUID): ItemResponse {
        val item = repository.findById(itemId)
            ?: throw BusinessException(404, "NOT_FOUND", "Объект не найден")
        return response(item, loans.existsByItemIdAndReturnedAtIsNull(itemId))
    }

    @Transactional
    override fun create(user: SessionUser, request: CreateItemRequest): ItemResponse {
        requireStaff(user)
        validateItem(request.name, request.conditionDescription, request.inventoryNumber)
        val item = repository.save(
            Item(
                inventoryNumber = request.inventoryNumber,
                name = request.name,
                conditionDescription = request.conditionDescription,
                issueAllowed = request.issueAllowed,
            ),
        )
        return response(item, occupied = false)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun update(user: SessionUser, itemId: UUID, request: UpdateItemRequest): ItemResponse {
        requireStaff(user)
        validateItem(request.name, request.conditionDescription)
        val item = repository.findByIdForUpdate(itemId)
            ?: throw BusinessException(404, "NOT_FOUND", "Объект не найден")
        item.name = request.name
        item.conditionDescription = request.conditionDescription
        item.issueAllowed = request.issueAllowed
        return response(item, loans.existsByItemIdAndReturnedAtIsNull(itemId))
    }

    private fun response(item: Item, occupied: Boolean): ItemResponse = ItemResponse(
        id = requireNotNull(item.id),
        inventoryNumber = item.inventoryNumber,
        name = item.name,
        conditionDescription = item.conditionDescription,
        issueAllowed = item.issueAllowed,
        occupied = occupied,
        available = item.issueAllowed && !occupied,
    )

    private fun requireStaff(user: SessionUser) {
        if (user.role != UserRole.STAFF) {
            throw BusinessException(403, "FORBIDDEN", "Доступ запрещен")
        }
    }

    private fun validateItem(name: String, conditionDescription: String, inventoryNumber: String? = null) {
        val fields = buildList {
            if (inventoryNumber != null && (inventoryNumber.isBlank() || inventoryNumber.length > 100)) {
                add("inventoryNumber")
            }
            if (name.isBlank() || name.length > 200) add("name")
            if (conditionDescription.isBlank()) add("conditionDescription")
        }
        if (fields.isNotEmpty()) {
            throw BusinessException(400, "INVALID_REQUEST", "Некорректный запрос", fields)
        }
    }

    private fun validatePagination(page: Int, size: Int) {
        val fields = buildList {
            if (page < 0) add("page")
            if (size !in 1..100) add("size")
        }
        if (fields.isNotEmpty()) {
            throw BusinessException(400, "INVALID_REQUEST", "Некорректный запрос", fields)
        }
    }
}
