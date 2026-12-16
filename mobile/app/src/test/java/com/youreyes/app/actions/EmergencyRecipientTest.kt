package com.youreyes.app.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmergencyRecipientTest {
    @Test
    fun only_the_number_presented_to_the_user_can_be_called_after_confirmation() {
        val shown = "0000 0000"
        assertEquals("00000000", EmergencyCall.confirmedTarget(shown, "00000000"))
        for (updated in listOf("", "00001111", "***000", "0000")) {
            assertNull(EmergencyCall.confirmedTarget(shown, updated))
        }
        assertNull(EmergencyCall.confirmedTarget("", ""))
        assertNull(EmergencyCall.confirmedTarget("123", "123"))
    }

    @Test
    fun emergency_contact_ready_requires_a_saved_dialable_number() {
        for (value in listOf("", "  ", "Mẹ 2", "123", "***999")) {
            assertEquals(false, EmergencyCall.contactReady(value))
        }
        assertEquals(true, EmergencyCall.contactReady("+84 (000) 000-000"))
    }

    @Test
    fun invalid_edits_do_not_replace_the_saved_number_and_blank_clears_it() {
        var saved = "00000000"
        for (entry in listOf("***123", "Mẹ 2", "+", "0000000", "++00000000", "0000000000000000")) {
            assertEquals(false, EmergencyCall.saveContact(entry) { saved = it })
            assertEquals("00000000", saved)
        }
        assertEquals(true, EmergencyCall.saveContact(" +84 (000) 000-000 ") { saved = it })
        assertEquals("+84 (000) 000-000", saved)
        assertEquals(true, EmergencyCall.saveContact("") { saved = it })
        assertEquals("", saved)
    }

    @Test
    fun a_number_does_not_require_read_contacts() {
        assertEquals("+84000", emergencyRecipient(" +84 (000) ") { error("Unexpected lookup") })
    }

    @Test
    fun a_name_must_resolve_to_one_dialable_number() {
        val first = ContactLookup.Match("A", "000-111")
        val second = ContactLookup.Match("A", "000-222")
        assertNull(emergencyRecipient("A") { listOf(first, second) })
        assertEquals("000111", emergencyRecipient("A") { listOf(first) })
        assertNull(emergencyRecipient("A") { emptyList() })
        assertNull(emergencyRecipient("A") { listOf(ContactLookup.Match("A", "***111")) })
    }
}
