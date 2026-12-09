package com.youreyes.app.care

/** "***" + the last three digits; "" when there is no number. Never keep the full number. */
fun maskPhone(phone: String?): String {
    val digits = phone.orEmpty().filter { it.isDigit() }
    return if (digits.isEmpty()) "" else "***" + digits.takeLast(3)
}

/** One relationship between a glasses owner and a relative. `role` is the caller's role in it. */
data class CareLink(
    val id: String,
    val role: String,
    val status: String,
    val displayName: String,
    val aliases: List<String>,
    val emergency: Boolean,
    val priority: Int,
    val ownerUserId: String,
    val relativeUserId: String,
    val peerDisplayName: String,
    val peerPhoneMasked: String,
)
