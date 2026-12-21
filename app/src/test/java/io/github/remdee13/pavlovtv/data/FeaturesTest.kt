package io.github.remdee13.pavlovtv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RemindersTest {
    private val zone = ZoneId.of("Asia/Bangkok")
    private val now = ZonedDateTime.of(2026, 12, 22, 14, 50, 0, 0, zone)

    private fun event(title: String, hour: Int, minute: Int, allDay: Boolean = false, holiday: Boolean = false): CalendarItem {
        val start = ZonedDateTime.of(2026, 12, 22, hour, minute, 0, 0, zone)
        return CalendarItem(title, allDay, start, start.plusHours(1), holiday = holiday)
    }

    @Test
    fun remindsOnceWithinTheWindow() {
        val reminders = Reminders()
        val items = listOf(event("Dentist", 15, 0), event("Later", 15, 30))
        val due = reminders.due(items, now, 10)
        assertEquals(listOf("Dentist"), due.map { it.title })
        // Not drawn yet (no card): it is still due half a minute later.
        assertEquals(listOf("Dentist"), reminders.due(items, now.plusSeconds(30), 10).map { it.title })
        reminders.markShown(due)
        // Shown once: not again.
        assertTrue(reminders.due(items, now.plusSeconds(60), 10).isEmpty())
        assertEquals(listOf("Later"), reminders.due(items, now.plusMinutes(30), 10).map { it.title })
    }

    @Test
    fun skipsAllDayHolidaysAndStartedEvents() {
        val reminders = Reminders()
        val items = listOf(
            event("Holiday", 0, 0, allDay = true, holiday = true),
            event("All day", 0, 0, allDay = true),
            event("Started", 14, 45),
            event("Exactly at the edge", 15, 0),
        )
        assertEquals(listOf("Exactly at the edge"), reminders.due(items, now, 10).map { it.title })
    }
}

class PhoneLinksTest {
    @Test
    fun keepsWebLinks() {
        assertEquals("https://example.com/a?b=1", PhoneLinks.parse("  https://example.com/a?b=1 "))
        assertEquals("http://example.com", PhoneLinks.parse("http://example.com"))
    }

    @Test
    fun findsLinkInSharedText() {
        assertEquals("https://example.com/page", PhoneLinks.parse("Look at this: https://example.com/page."))
    }

    @Test
    fun addsSchemeToBareDomain() {
        assertEquals("https://example.com/watch", PhoneLinks.parse("example.com/watch"))
        assertEquals("https://sub.example.co.uk", PhoneLinks.parse("sub.example.co.uk"))
    }

    @Test
    fun turnsYoutubeLinksIntoWatchLinks() {
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", PhoneLinks.parse("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42", PhoneLinks.parse("https://youtu.be/dQw4w9WgXcQ?t=42"))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", PhoneLinks.parse("https://www.youtube.com/shorts/abcdefghijk"))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", PhoneLinks.parse("https://m.youtube.com/watch?v=abcdefghijk"))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", PhoneLinks.parse("https://www.youtube.com/watch?v=abcdefghijk"))
    }

    @Test
    fun refusesOtherSchemesAndPlainWords() {
        assertNull(PhoneLinks.parse("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(PhoneLinks.parse("file:///sdcard/secret.txt"))
        assertNull(PhoneLinks.parse("javascript:alert(1)"))
        assertNull(PhoneLinks.parse("cat videos"))
        assertNull(PhoneLinks.parse(""))
    }

    @Test
    fun hostForThePhone() {
        assertEquals("youtube.com", PhoneLinks.host("https://www.youtube.com/watch?v=abc"))
    }
}

class ParentalLockTest {
    @Test
    fun checksThePin() {
        val stored = ParentalLock.hash("1234")
        assertTrue(ParentalLock.check("1234", stored))
        assertFalse(ParentalLock.check("1235", stored))
        assertFalse(ParentalLock.check("1234", "broken"))
        // Salted: the same PIN twice is stored differently.
        assertTrue(stored != ParentalLock.hash("1234"))
        assertTrue(ParentalLock.valid("0007"))
        assertFalse(ParentalLock.valid("12a4"))
        assertFalse(ParentalLock.valid("123"))
    }

    @Test
    fun slowsDownGuessesAndUnlocksForAWhile() {
        var now = 1_000_000L
        val gate = PinGate { now }
        val stored = ParentalLock.hash("2580")
        repeat(4) { assertEquals(PinGate.Result.Wrong, gate.attempt("0000", stored)) }
        assertEquals(PinGate.Result.Wait(30), gate.attempt("0000", stored))
        // Even the right PIN waits.
        assertEquals(PinGate.Result.Wait(30), gate.attempt("2580", stored))
        now += 30_000
        assertFalse(gate.unlocked)
        assertEquals(PinGate.Result.Ok, gate.attempt("2580", stored))
        // A right PIN for an app opens nothing else.
        assertFalse(gate.unlocked)
        // The settings' dialog unlocks them for a while.
        gate.unlock()
        assertTrue(gate.unlocked)
        now += 10 * 60_000L
        assertFalse(gate.unlocked)
        gate.unlock()
        gate.lock()
        assertFalse(gate.unlocked)
    }
}
