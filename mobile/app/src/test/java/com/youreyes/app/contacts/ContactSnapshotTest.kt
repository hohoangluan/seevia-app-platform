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
    fun emergencyNumberMarksItsOwnerWithoutLeakingTheNumber() {
        val rows = listOf("Mẹ" to "+84 905 550 768", "Nam" to "0901234567", "Má" to "0905550768")
        val plain = ContactSnapshot.from(rows)
        assertTrue(plain.contacts.none { it.emergency })
        assertFalse(plain.toJson().toString().contains("emergency"))
        for (saved in listOf("0905550768", "+84905550768", "0084 905 550 768")) {
            val book = ContactSnapshot.from(rows, saved)
            assertEquals(listOf("Má"), book.contacts.filter { it.emergency }.map { it.name })
            assertNotEquals(plain.hash, book.hash)
            assertFalse(book.toJson().toString().contains("905550"))
        }
        assertTrue(ContactSnapshot.from(rows, "0999999768").contacts.none { it.emergency })
        assertNotEquals(ContactSnapshot.from(rows, "0905550768").hash, ContactSnapshot.from(rows, "0901234567").hash)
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
