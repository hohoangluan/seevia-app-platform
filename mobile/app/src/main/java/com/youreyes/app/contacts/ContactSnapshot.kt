package com.youreyes.app.contacts

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal data class PhoneContact(val name: String, val numberTails: List<String>)

internal class ContactSnapshot private constructor(val contacts: List<PhoneContact>) {
    fun toJson(): JSONArray = JSONArray().apply {
        for (contact in contacts) put(JSONObject()
            .put("name", contact.name)
            .put("number_tails", JSONArray(contact.numberTails)))
    }

    val hash: String by lazy {
        MessageDigest.getInstance("SHA-256").digest(toJson().toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun needsUpload(lastAcknowledged: String?, serverHash: String? = null): Boolean =
        hash != (serverHash ?: lastAcknowledged)

    companion object {
        fun from(rows: Iterable<Pair<String, String>>): ContactSnapshot {
            val numbersByName = sortedMapOf<String, MutableSet<String>>()
            for ((displayName, number) in rows) {
                val name = displayName.trim()
                if (name.isEmpty() || name.codePointCount(0, name.length) > 160 ||
                    name.codePoints().filter(Character::isDigit).count() >= 5
                ) continue
                val digits = number.filter { it in '0'..'9' }
                if (digits.isEmpty()) continue
                numbersByName.getOrPut(name) { mutableSetOf() }.add(digits)
            }
            return ContactSnapshot(numbersByName.entries.take(10_000).map { (name, numbers) ->
                val tails = numbers.filter { it.length >= 3 }.map { "***" + it.takeLast(3) }.sorted()
                PhoneContact(name, tails.take(100))
            })
        }
    }
}
