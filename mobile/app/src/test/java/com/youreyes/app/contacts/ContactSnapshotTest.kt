package com.youreyes.app.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactSnapshotTest {
    @Test
    fun hashIgnoresRowOrderAndFormattingAndPayloadUsesOnlyMaskedTails() {
        val rows = listOf("Nam" to "090 123 4567", "Mẹ" to "+84 999 123", "Nam" to "0912345678")
        val book = ContactSnapshot.from(rows)
        assertEquals(book.hash, ContactSnapshot.from(rows.reversed() + ("Nam" to "0901234567")).hash)
        assertNotEquals(book.hash, ContactSnapshot.from(rows.dropLast(1)).hash)
        assertEquals(listOf("***567", "***678"), book.contacts.single { it.name == "Nam" }.numberTails)
        assertFalse(book.toJson().toString().contains("0912345678"))
    }

    @Test
    fun importedNumberOnlyNamesAreExcludedAndDifferentNumbersWithSameTailAreKept() {
        val book = ContactSnapshot.from(listOf("0901234567" to "0901234567",
            "Nam" to "0901234567", "Nam" to "0911234567"))
        assertEquals(listOf(PhoneContact("Nam", listOf("***567", "***567"))), book.contacts)
    }

    @Test
    fun sameAcknowledgedHashSkipsUploadAndMissingServerSnapshotCanBeRepaired() {
        val book = ContactSnapshot.from(listOf("Mẹ" to "0901234567"))
        assertTrue(book.needsUpload(null))
        assertFalse(book.needsUpload(book.hash))
        assertTrue(book.needsUpload(book.hash, ""))
        assertFalse(book.needsUpload(null, book.hash))
    }
}
