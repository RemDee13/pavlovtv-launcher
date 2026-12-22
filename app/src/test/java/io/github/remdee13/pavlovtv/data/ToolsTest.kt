package io.github.remdee13.pavlovtv.data

import io.github.remdee13.pavlovtv.buttons.KitchenTimer
import io.github.remdee13.pavlovtv.search.VoiceCommand
import io.github.remdee13.pavlovtv.search.VoiceCommands
import io.github.remdee13.pavlovtv.search.VoiceInputs
import io.github.remdee13.pavlovtv.search.VoiceScreen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class NotesTest {
    @Test
    fun pastedListBecomesOneNotePerLine() {
        val notes = Notes.add(emptyList(), "- milk\n• bread\n\n2. eggs  and   ham\n", now = 100)
        assertEquals(listOf("milk", "bread", "eggs and ham"), notes.map { it.text })
        assertEquals(listOf(100L, 101L, 102L), notes.map { it.id })
    }

    @Test
    fun idsStayUniqueAndListStaysSmall() {
        val first = Notes.add(emptyList(), "a", now = 5)
        val second = Notes.add(first, "b", now = 1)
        assertEquals(6L, second.last().id)
        val full = Notes.add(emptyList(), (1..80).joinToString("\n") { "item $it" }, now = 1)
        assertEquals(Notes.MAX, full.size)
        assertEquals(full, Notes.add(full, "one more", now = 1))
        assertEquals(Notes.MAX_LENGTH, Notes.add(emptyList(), "x".repeat(500)).single().text.length)
    }

    @Test
    fun toggleRemoveAndClear() {
        val notes = Notes.add(emptyList(), "a\nb\nc", now = 1)
        val toggled = Notes.toggle(notes, 2)
        assertTrue(toggled[1].done)
        assertEquals(listOf("a", "c"), Notes.clearDone(toggled).map { it.text })
        assertEquals(listOf("b", "c"), Notes.remove(notes, 1).map { it.text })
    }
}

class GuestWifiTest {
    @Test
    fun payloadEscapesSpecialCharacters() {
        val wifi = GuestWifi("Home;Net", "p\\a:ss,\"word\"", WifiSecurity.WPA)
        assertEquals("""WIFI:T:WPA;S:Home\;Net;P:p\\a\:ss\,\"word\";;""", WifiQr.payload(wifi))
    }

    @Test
    fun openNetworkHasNoPassword() {
        assertEquals("WIFI:T:nopass;S:Cafe;;", WifiQr.payload(GuestWifi("Cafe", "ignored", WifiSecurity.OPEN)))
    }

    @Test
    fun problems() {
        assertEquals(WifiProblem.NAME, GuestWifi(" ", "12345678", WifiSecurity.WPA).problem)
        assertEquals(WifiProblem.NAME, GuestWifi("я".repeat(17), "12345678", WifiSecurity.WPA).problem)
        assertEquals(WifiProblem.PASSWORD, GuestWifi("Home", "short", WifiSecurity.WPA).problem)
        assertEquals(WifiProblem.PASSWORD, GuestWifi("Home", "123456", WifiSecurity.WEP).problem)
        assertNull(GuestWifi("Home", "12345", WifiSecurity.WEP).problem)
        assertNull(GuestWifi("Home", "", WifiSecurity.OPEN).problem)
        assertNull(GuestWifi("Home", "12345678", WifiSecurity.WPA).problem)
    }
}

class ProfilesTest {
    private val base = LauncherSettings(favorites = listOf("a", "b"), hidden = listOf("x"), uiStyle = UiStyle.GLASS)

    @Test
    fun firstAddKeepsCurrentSetupAsFirstProfile() {
        val s = Profiles.add(base, "  Anya  ", "Me")
        assertEquals(listOf("Me", "Anya"), s.profiles.map { it.name })
        assertEquals(0, s.activeProfile)
        assertEquals(listOf("a", "b"), s.profiles[1].favorites)
        assertEquals(s, Profiles.add(s, "   ", "Me"))
    }

    @Test
    fun switchSavesTheProfileLeftAndLoadsTheOther() {
        val two = Profiles.add(base, "Anya", "Me")
        // Changes on the first profile, then over to the second.
        val changed = two.copy(favorites = listOf("c"), uiStyle = UiStyle.DARK)
        val anya = Profiles.switch(changed, 1)
        assertEquals(1, anya.activeProfile)
        assertEquals(listOf("a", "b"), anya.favorites)
        assertEquals(UiStyle.GLASS, anya.uiStyle)
        val back = Profiles.switch(anya.copy(hidden = listOf("y")), 0)
        assertEquals(listOf("c"), back.favorites)
        assertEquals(UiStyle.DARK, back.uiStyle)
        assertEquals(listOf("x"), back.hidden)
        assertEquals(listOf("y"), back.profiles[1].hidden)
        assertEquals(back, Profiles.switch(back, 0))
        assertEquals(back, Profiles.switch(back, 9))
    }

    @Test
    fun removingTheActiveOneSwitchesAndTheLastOneEndsProfiles() {
        var s = Profiles.add(base, "Anya", "Me")
        s = Profiles.add(s, "Guest", "Me")
        s = Profiles.switch(s.copy(favorites = listOf("mine")), 2)
        s = s.copy(favorites = listOf("guest"))
        val removed = Profiles.remove(s, 2)
        assertEquals(listOf("Me", "Anya"), removed.profiles.map { it.name })
        assertEquals(0, removed.activeProfile)
        assertEquals(listOf("mine"), removed.favorites)
        val single = Profiles.remove(removed, 1)
        assertTrue(single.profiles.isEmpty())
        assertEquals(listOf("mine"), single.favorites)
    }

    @Test
    fun removingOneBeforeTheActiveKeepsItActive() {
        var s = Profiles.add(base, "Anya", "Me")
        s = Profiles.add(s, "Guest", "Me")
        s = Profiles.switch(s, 2)
        val removed = Profiles.remove(s, 0)
        assertEquals(listOf("Anya", "Guest"), removed.profiles.map { it.name })
        assertEquals(1, removed.activeProfile)
        assertEquals("Guest", Profiles.active(removed)?.name)
    }

    @Test
    fun renameAndLimits() {
        var s = Profiles.add(base, "Anya", "Me")
        s = Profiles.rename(s, 1, "  Ann  ")
        assertEquals("Ann", s.profiles[1].name)
        repeat(10) { s = Profiles.add(s, "P$it", "Me") }
        assertEquals(Profiles.MAX, s.profiles.size)
        assertEquals(Profiles.MAX_NAME, Profiles.rename(s, 0, "x".repeat(40)).profiles[0].name.length)
    }
}

class ScreenTimeTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()
    private fun front(t: Long, p: String) = UsageEvent(t, UsageEvent.Kind.FRONT, p)
    private fun away(t: Long, p: String) = UsageEvent(t, UsageEvent.Kind.AWAY, p)
    private val min = 60_000L

    @Test
    fun sessionsSplitAtMidnight() {
        val events = listOf(front(at(20, 23, 30), "yt"), away(at(21, 0, 45), "yt"))
        val days = ScreenTimeCalc.perDay(events, at(15, 0), at(22, 12), zone, emptySet())
        assertEquals(30 * min, days[LocalDate.of(2026, 12, 20)]?.get("yt"))
        assertEquals(45 * min, days[LocalDate.of(2026, 12, 21)]?.get("yt"))
    }

    @Test
    fun screenOffEndsAndIgnoredAppsDoNotCount() {
        val events = listOf(
            front(at(21, 10), "launcher"),
            front(at(21, 11), "yt"),
            UsageEvent(at(21, 12), UsageEvent.Kind.SCREEN_OFF),
            front(at(21, 13), "netflix"),
        )
        val days = ScreenTimeCalc.perDay(events, at(15, 0), at(21, 13, 20), zone, setOf("launcher"))
        val day = days.getValue(LocalDate.of(2026, 12, 21))
        assertEquals(60 * min, day["yt"])
        assertEquals(20 * min, day["netflix"])
        assertNull(day["launcher"])
    }

    @Test
    fun appInFrontBeforeTheHistoryCountsFromItsStart() {
        val events = listOf(away(at(21, 9), "tv"), front(at(21, 10), "yt"), away(at(21, 10, 5), "yt"))
        val days = ScreenTimeCalc.perDay(events, at(21, 8), at(21, 12), zone, emptySet())
        val day = days.getValue(LocalDate.of(2026, 12, 21))
        assertEquals(60 * min, day["tv"])
        assertEquals(5 * min, day["yt"])
        assertEquals(listOf("tv" to 60 * min, "yt" to 5 * min), ScreenTimeCalc.top(day))
        assertEquals(listOf("tv" to 60 * min), ScreenTimeCalc.top(day, minMs = 10 * min))
    }
}

class VoiceCommandsTest {
    private fun parse(s: String) = VoiceCommands.parse(s)

    @Test
    fun inputs() {
        assertEquals(VoiceCommand.Input("hdmi 2"), parse("HDMI 2"))
        assertEquals(VoiceCommand.Input("hdmi 1"), parse("включи hdmi-1"))
        assertEquals(VoiceCommand.Input("av"), parse("АВ"))
        assertEquals(VoiceCommand.Input("tv"), parse("включи телевизор"))
    }

    @Test
    fun timers() {
        assertEquals(VoiceCommand.Timer(10), parse("Таймер 10 минут"))
        assertEquals(VoiceCommand.Timer(30), parse("таймер на полчаса"))
        assertEquals(VoiceCommand.Timer(90), parse("timer 1 hour 30 minutes"))
        assertEquals(VoiceCommand.Timer(15), parse("temporizador para 15 minutos"))
        assertEquals(VoiceCommand.Timer(0), parse("стоп таймер"))
        assertEquals(VoiceCommand.Sleep(60), parse("выключи телевизор через час"))
        assertEquals(VoiceCommand.Sleep(45), parse("sleep in 45 minutes"))
    }

    @Test
    fun appsScreensAndSearch() {
        assertEquals(VoiceCommand.OpenApp("ютуб"), parse("Открой ютуб"))
        assertEquals(VoiceCommand.Screen(VoiceScreen.WEATHER), parse("покажи погоду"))
        assertEquals(VoiceCommand.Screen(VoiceScreen.NEWS), parse("новости"))
        assertEquals(VoiceCommand.Screen(VoiceScreen.SCREEN_TIME), parse("экранное время"))
        assertEquals(VoiceCommand.Screen(VoiceScreen.CLOCKS), parse("время"))
        // A cartoon and the TV's own sound settings stay searches.
        assertNull(parse("время приключений"))
        assertNull(parse("настройки звука"))
        assertNull(parse("смешные видео с котами"))
        assertNull(parse(""))
    }

    @Test
    fun radioNotesAndProfiles() {
        assertEquals(VoiceCommand.Radio(null), parse("включи радио"))
        assertEquals(VoiceCommand.Radio("джаз"), parse("радио джаз"))
        assertEquals(VoiceCommand.StopRadio, parse("выключи радио"))
        assertEquals(VoiceCommand.StopRadio, parse("stop radio"))
        assertEquals(VoiceCommand.AddNote("молоко и хлеб"), parse("Запиши молоко и хлеб"))
        assertEquals(VoiceCommand.Profile("аня"), parse("профиль Аня"))
    }

    @Test
    fun voiceInputsPickByLabelThenOrder() {
        fun src(kind: InputKind, label: String = "", id: String = label) = TvSource(id = id.ifEmpty { kind.name }, label = label, kind = kind, device = null, connected = true)
        val sources = listOf(src(InputKind.TUNER, id = "t"), src(InputKind.HDMI, "HDMI 3", "h3"), src(InputKind.HDMI, "HDMI 1", "h1"), src(InputKind.COMPOSITE, id = "av"))
        assertEquals("h1", VoiceInputs.pick("hdmi 1", sources)?.id)
        assertEquals("h3", VoiceInputs.pick("hdmi 3", sources)?.id)
        assertEquals("h1", VoiceInputs.pick("hdmi 2", sources)?.id)
        assertNull(VoiceInputs.pick("hdmi 4", sources))
        assertEquals("t", VoiceInputs.pick("tv", sources)?.id)
        assertEquals("av", VoiceInputs.pick("av", sources)?.id)
    }
}

class RadioTest {
    @Test
    fun stationFromApi() {
        val o = buildJsonObject {
            put("stationuuid", "id1")
            put("name", "  Jazz FM ")
            put("url", "http://old")
            put("url_resolved", "https://stream.example/jazz")
            put("favicon", "javascript:alert(1)")
            put("tags", "jazz, smooth jazz,lounge,chill")
            put("countrycode", "GB")
            put("bitrate", 128)
        }
        val station = RadioRepository.station(o)!!
        assertEquals("Jazz FM", station.name)
        assertEquals("https://stream.example/jazz", station.url)
        assertEquals("", station.favicon)
        assertEquals("jazz · smooth jazz · lounge", station.tags)
        assertEquals(128, station.bitrate)
    }

    @Test
    fun onlyWebStreamsPlay() {
        assertTrue(RadioRepository.playable("http://a.example/stream.mp3"))
        assertFalse(RadioRepository.playable("file:///sdcard/x.mp3"))
        assertFalse(RadioRepository.playable("content://media/1"))
        assertFalse(RadioRepository.playable("not a url"))
        val noUrl = buildJsonObject {
            put("stationuuid", "id2")
            put("name", "Bad")
            put("url", "rtsp://x")
        }
        assertNull(RadioRepository.station(noUrl))
    }
}

class KitchenTimerTest {
    @Test
    fun clock() {
        assertEquals("0:05", KitchenTimer.clock(5))
        assertEquals("10:00", KitchenTimer.clock(600))
        assertEquals("1:02:03", KitchenTimer.clock(3723))
    }
}
