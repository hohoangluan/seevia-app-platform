package com.youreyes.app.contacts

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal data class PhoneContact(val name: String, val numberTails: List<String>, val emergency: Boolean = false)

internal class ContactSnapshot private constructor(val contacts: List<PhoneContact>) {
    fun toJson(): JSONArray = JSONArray().apply {
        for (contact in contacts) put(JSONObject()
            .put("name", contact.name)
            .put("number_tails", JSONArray(contact.numberTails))
            .apply { if (contact.emergency) put("emergency", true) })
    }

    val hash: String by lazy {
        MessageDigest.getInstance("SHA-256").digest(toJson().toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun needsUpload(lastAcknowledged: String?, serverHash: String? = null): Boolean =
        hash != (serverHash ?: lastAcknowledged)

    companion object {
        /** "+84 905 550 768" and "0905 550 768" are the same line. */
        private fun national(number: String): String {
            val digits = number.filter { it in '0'..'9' }
            return when {
                number.trim().startsWith("+84") -> "0" + digits.drop(2).removePrefix("0")
                digits.startsWith("0084") -> "0" + digits.drop(4).removePrefix("0")
                else -> digits
            }
        }

        /**
         * [emergencyNumber] is the number the emergency call dials. Its owner is marked so the glasses can
         * say the name before calling; the number itself never leaves the phone.
         */
        fun from(rows: Iterable<Pair<String, String>>, emergencyNumber: String = ""): ContactSnapshot {
            val emergency = national(emergencyNumber)
            val numbersByName = sortedMapOf<String, MutableSet<String>>()
            val emergencyNames = mutableSetOf<String>()
            for ((displayName, number) in rows) {
                val name = displayName.trim()
                if (name.isEmpty() || name.codePointCount(0, name.length) > 160 ||
                    name.codePoints().filter(Character::isDigit).count() >= 5
                ) continue
                val digits = number.filter { it in '0'..'9' }
                if (digits.isEmpty()) continue
                numbersByName.getOrPut(name) { mutableSetOf() }.add(digits)
                if (emergency.isNotEmpty() && national(number) == emergency) emergencyNames += name
            }
            // One person can be saved under several names: mark only the first, so one name is spoken.
            val owner = emergencyNames.minOrNull()
            return ContactSnapshot(numbersByName.entries.take(10_000).map { (name, numbers) ->
                val tails = numbers.filter { it.length >= 3 }.map { "***" + it.takeLast(3) }.sorted()
                PhoneContact(name, tails.take(100), emergency = name == owner)
            })
        }
    }
}
