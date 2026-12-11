package org.shmyandeks.staff.api.error

import org.hibernate.exception.ConstraintViolationException
import org.shmyandeks.staff.api.model.ApiError
import org.shmyandeks.staff.api.model.UpdateItemRequest
import org.shmyandeks.staff.service.BusinessException
import org.shmyandeks.staff.service.FeatureNotImplementedException
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import tools.jackson.core.JacksonException
import tools.jackson.databind.exc.UnrecognizedPropertyException

@RestControllerAdvice
class ApiExceptionHandler {
    @ExceptionHandler(Exception::class)
    fun handle(ex: Exception): ResponseEntity<ApiError> {
        val jsonError = (ex as? HttpMessageNotReadableException)?.cause as? JacksonException
        val immutableNumber = jsonError is UnrecognizedPropertyException &&
            jsonError.referringClass == UpdateItemRequest::class.java && jsonError.propertyName == "inventoryNumber"
        val businessError = ex as? BusinessException ?: knownUniqueConflict(ex)

        val status = when {
            businessError != null -> businessError.status
            immutableNumber -> 409
            ex is FeatureNotImplementedException -> 501
            ex is AuthenticationException -> 401
            ex is AccessDeniedException -> 403
            ex is HttpMessageNotReadableException || ex is MethodArgumentTypeMismatchException -> 400
            ex is ErrorResponse -> ex.statusCode.value()
            else -> 500
        }
        val fields = when (ex) {
            is HttpMessageNotReadableException -> jsonError?.path?.mapNotNull { it.propertyName }
                .orEmpty().ifEmpty { listOf("body") }
            is MethodArgumentNotValidException -> ex.bindingResult.fieldErrors.map { it.field }
            is HandlerMethodValidationException -> ex.parameterValidationResults.mapNotNull {
                it.methodParameter.parameterName
            }
            is MethodArgumentTypeMismatchException -> listOf(ex.name)
            else -> emptyList()
        }
        val body = when {
            businessError != null -> ApiError(
                businessError.code,
                businessError.message,
                businessError.fields.distinct().sorted().ifEmpty { null },
            )
            immutableNumber -> ApiError(
                "IMMUTABLE_INVENTORY_NUMBER", "Инвентарный номер нельзя изменять", listOf("inventoryNumber"),
            )
            else -> ApiErrors.body(status, fields)
        }
        val headers = HttpHeaders()
        if (ex is ErrorResponse) headers.addAll(ex.headers)
        businessError?.retryAfterSeconds?.let { headers.set(HttpHeaders.RETRY_AFTER, it.toString()) }
        return ResponseEntity.status(status).headers(headers).contentType(MediaType.APPLICATION_JSON).body(body)
    }

    private fun knownUniqueConflict(ex: Throwable): BusinessException? {
        val violation = generateSequence(ex) { it.cause }
            .filterIsInstance<ConstraintViolationException>()
            .firstOrNull { it.sqlState == "23505" }
        return when (violation?.constraintName) {
            "uq_item_inventory_number" -> BusinessException(
                409, "DUPLICATE_INVENTORY_NUMBER", "Инвентарный номер уже используется", listOf("inventoryNumber"),
            )
            "uq_active_loan_per_item" -> BusinessException(
                409, "ITEM_ALREADY_ON_LOAN", "Предмет уже выдан", listOf("itemId"),
            )
            else -> null
        }
    }
}
