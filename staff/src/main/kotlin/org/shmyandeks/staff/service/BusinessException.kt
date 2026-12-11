package org.shmyandeks.staff.service

class BusinessException(
    val status: Int,
    val code: String,
    override val message: String,
    val fields: List<String> = emptyList(),
    val retryAfterSeconds: Long? = null,
) : RuntimeException(message)
