package io.github.remdee13.pavlovtv.search

/** PavlovTV screens a voice command can open. */
enum class VoiceScreen { WEATHER, NEWS, RATES, CALENDAR, CLOCKS, NOTES, SCREEN_TIME, SETTINGS, PHONE_REMOTE, GUEST_WIFI, QUICK }

sealed interface VoiceCommand {
    /** "open YouTube": the app whose name matches best. */
    data class OpenApp(val name: String) : VoiceCommand
    /** "HDMI 2", "AV", "TV": matched against the TV's inputs by name. */
    data class Input(val name: String) : VoiceCommand
    /** A kitchen timer; 0 stops it. */
    data class Timer(val minutes: Int) : VoiceCommand
    /** The sleep timer; 0 turns it off. */
    data class Sleep(val minutes: Int) : VoiceCommand
    data class Screen(val screen: VoiceScreen) : VoiceCommand
    /** The radio; with words, a station or genre to look for. */
    data class Radio(val query: String?) : VoiceCommand
    data object StopRadio : VoiceCommand
    /** "write down milk": a line on the notes. */
    data class AddNote(val text: String) : VoiceCommand
    data class Profile(val name: String) : VoiceCommand
}

/**
 * Turns what was said into a command, in any of PavlovTV's languages. Anything it does not
 * recognize stays a search, as before. Recognizers write numbers as digits ("timer 10 minutes"),
 * and a few words ("half an hour", "полчаса") cover the rest.
 */
object VoiceCommands {
    private val NUMBER = Regex("""\d{1,3}""")
    private val PUNCTUATION = Regex("""[.,!?¡¿«»"“”]""")
    private val SPACES = Regex("""\s+""")

    private val OPEN = listOf(
        "открой", "открыть", "запусти", "запустить", "включи", "включить", "покажи", "показать",
        "open", "launch", "start", "show", "play",
        "abre", "abrir", "muestra", "pon", "inicia",
        "aç", "başlat", "göster",
        "öffne", "öffnen", "starte", "zeige", "zeig",
        "ouvre", "ouvrir", "lance", "montre", "affiche",
        "abra", "mostra", "mostre", "liga", "inicie",
    )

    private val TIMER = listOf("таймер", "timer", "temporizador", "zamanlayıcı", "zamanlayici", "minuteur", "minuterie", "cronômetro", "cronometro", "kurzzeitwecker")
    private val SLEEP = listOf(
        "выключи", "выключись", "выключение", "выключить", "сон", "спать",
        "sleep", "turn off", "switch off", "shut down",
        "apaga", "apagar", "apágate", "kapat", "kapan", "uyku",
        "ausschalten", "schalte aus", "schlaf", "éteins", "éteindre", "veille", "desliga", "desligar", "dormir",
    )
    private val STOP = listOf("стоп", "отмена", "отмени", "выключи", "выкл", "stop", "cancel", "off", "para", "cancela", "durdur", "iptal", "kapat", "aus", "abbrechen", "arrête", "annule", "pare", "cancele")
    private val MINUTES = listOf("мин", "min", "dakika", "dk")
    private val HOURS = listOf("час", "hour", "hora", "saat", "stunde", "heure")
    private val HALF_HOUR = listOf("полчаса", "half an hour", "half hour", "media hora", "yarım saat", "halbe stunde", "eine halbe stunde", "demi-heure", "demi heure", "meia hora")

    private val NOTE = listOf(
        "запиши", "записать", "добавь в список", "добавь в заметки", "заметка", "купить",
        "note", "write down", "add to the list", "add to list", "remember",
        "anota", "apunta", "añade a la lista", "not al", "listeye ekle", "notiere", "notiz", "schreib auf",
        "note", "ajoute à la liste", "anote", "adicione à lista",
    )
    private val PROFILE = listOf("профиль", "profile", "perfil", "profil")
    private val RADIO = listOf("радио", "radio", "rádio", "radyo")

    private val SCREENS: List<Pair<VoiceScreen, List<String>>> = listOf(
        VoiceScreen.SCREEN_TIME to listOf("экранное время", "экранного времени", "screen time", "tiempo de pantalla", "tiempo en pantalla", "ekran süresi", "bildschirmzeit", "temps d'écran", "temps d’écran", "tempo de tela", "tempo de ecrã"),
        VoiceScreen.GUEST_WIFI to listOf("wi-fi для гостей", "wifi для гостей", "вай фай для гостей", "вайфай для гостей", "гостевой", "guest wi-fi", "guest wifi", "wifi de invitados", "wi-fi de invitados", "misafir", "gäste-wlan", "gäste wlan", "wifi invités", "wi-fi invités", "wi-fi de convidados", "wifi de convidados", "wi-fi для гостя"),
        VoiceScreen.PHONE_REMOTE to listOf("пульт на телефоне", "пульт", "phone remote", "remote", "control remoto", "mando", "kumanda", "fernbedienung", "télécommande", "controle remoto"),
        VoiceScreen.WEATHER to listOf("погод", "weather", "forecast", "tiempo", "clima", "hava", "wetter", "météo", "meteo", "previsão"),
        VoiceScreen.NEWS to listOf("новост", "news", "noticias", "haber", "nachrichten", "actualités", "infos", "notícias", "noticias"),
        VoiceScreen.RATES to listOf("курс", "валют", "rates", "exchange", "currency", "cambio", "divisas", "döviz", "kur", "wechselkurs", "kurse", "devises", "taux", "câmbio", "cotação", "moedas"),
        VoiceScreen.CALENDAR to listOf("календар", "calendar", "calendario", "takvim", "kalender", "calendrier", "calendário"),
        VoiceScreen.NOTES to listOf("заметк", "список покупок", "notes", "shopping list", "notas", "lista de la compra", "lista de compras", "notlar", "alışveriş listesi", "notizen", "einkaufsliste", "liste de courses", "lista de compras"),
        VoiceScreen.CLOCKS to listOf("часы", "время", "мировое время", "clock", "clocks", "world time", "reloj", "hora mundial", "dünya saati", "uhr", "weltzeit", "horloge", "relógio"),
        VoiceScreen.SETTINGS to listOf("настройки", "settings", "ajustes", "configuración", "ayarlar", "einstellungen", "paramètres", "réglages", "configurações", "definições"),
        VoiceScreen.QUICK to listOf("быстрые настройки", "quick settings", "ajustes rápidos", "hızlı ayarlar", "schnelleinstellungen", "réglages rapides", "configurações rápidas"),
    )

    private val EXACT = setOf(VoiceScreen.CLOCKS, VoiceScreen.SETTINGS)

    private val INPUT = Regex("""^(?:hdmi|хдми|эйч ди эм ай|ашдими|аш ди эм ай)\s*(\d)$""")
    private val INPUT_WORDS = mapOf(
        "av" to listOf("av", "ав", "эй ви", "а в", "composite"),
        "tv" to listOf("tv", "тв", "телевизор", "эфир", "антенна", "телевидение", "antenna", "televisión", "tele", "televizyon", "fernsehen", "télé", "televisão"),
    )

    fun parse(spoken: String): VoiceCommand? {
        val text = spoken.lowercase().replace(PUNCTUATION, " ").replace(SPACES, " ").trim()
        if (text.isEmpty()) return null
        val rest = stripLeading(text, OPEN)

        input(rest)?.let { return it }
        if (startsWithAny(text, TIMER) || TIMER.any { " $it" in " $text " }) {
            // A time first: Spanish and Portuguese "para" is both "for" and "stop".
            duration(text)?.let { return VoiceCommand.Timer(it) }
            if (STOP.any { word(text, it) }) return VoiceCommand.Timer(0)
        }
        if (SLEEP.any { phrase(text, it) }) {
            val minutes = duration(text)
            if (minutes != null) return VoiceCommand.Sleep(minutes)
        }
        NOTE.firstOrNull { text.startsWith("$it ") }?.let { verb ->
            val what = text.removePrefix(verb).trim()
            if (what.isNotEmpty()) return VoiceCommand.AddNote(what)
        }
        PROFILE.firstOrNull { rest.startsWith("$it ") }?.let { word ->
            val name = rest.removePrefix(word).trim()
            if (name.isNotEmpty()) return VoiceCommand.Profile(name)
        }
        RADIO.firstOrNull { rest == it || rest.startsWith("$it ") }?.let { word ->
            val query = rest.removePrefix(word).trim()
            if (STOP.any { it == query }) return VoiceCommand.StopRadio
            return VoiceCommand.Radio(query.ifEmpty { null })
        }
        if (RADIO.any { word(text, it) } && STOP.any { word(text, it) }) return VoiceCommand.StopRadio
        // A screen by its name: short phrases only, so "news about Tesla" still reads the news,
        // but a longer question goes to search.
        if (rest.split(' ').size <= 4) {
            SCREENS.firstOrNull { (screen, words) ->
                // "Время приключений" is a cartoon, "настройки звука" the TV's own: these two only as the whole phrase.
                words.any { w -> if (screen in EXACT) rest == w else stemMatch(rest, w) }
            }?.let { return VoiceCommand.Screen(it.first) }
        }
        if (rest != text && rest.isNotEmpty()) return VoiceCommand.OpenApp(rest)
        return null
    }

    /** "hdmi 2", "ав", "телевизор". */
    private fun input(text: String): VoiceCommand.Input? {
        val compact = text.replace("-", " ").replace(SPACES, " ").trim()
        INPUT.find(compact)?.let { return VoiceCommand.Input("hdmi ${it.groupValues[1]}") }
        INPUT_WORDS.forEach { (name, words) -> if (compact in words) return VoiceCommand.Input(name) }
        return null
    }

    /** Minutes in "10 минут", "на 2 часа", "полчаса", "1 hour 30 minutes"; null without a time. */
    fun duration(text: String): Int? {
        if (HALF_HOUR.any { it in text }) return 30
        val numbers = NUMBER.findAll(text).toList()
        if (numbers.isEmpty()) {
            // "таймер на час", "sleep in an hour".
            return if (HOURS.any { word(text, it) || text.contains(" $it") }) 60 else null
        }
        var total = 0
        numbers.forEach { m ->
            val value = m.value.toInt()
            val after = text.substring(m.range.last + 1).trimStart()
            total += when {
                HOURS.any { after.startsWith(it) } -> value * 60
                MINUTES.any { after.startsWith(it) } -> value
                // A bare number is minutes: "таймер 10".
                else -> value
            }
        }
        return total.takeIf { it in 1..MAX_MINUTES }
    }

    private fun stripLeading(text: String, verbs: List<String>): String {
        val verb = verbs.firstOrNull { text.startsWith("$it ") } ?: return text
        return text.removePrefix(verb).trim()
    }

    private fun startsWithAny(text: String, words: List<String>) = words.any { text == it || text.startsWith("$it ") }

    private fun word(text: String, w: String) = " $text ".contains(" $w ")

    private fun phrase(text: String, p: String) = " $text ".contains(" $p")

    /** The whole phrase is the screen's name, give or take a Russian ending ("погоду", "новости"). */
    private fun stemMatch(text: String, w: String): Boolean = text == w || text.startsWith("$w ") || text.endsWith(" $w") ||
        (w.length >= 4 && text.split(' ').any { it.startsWith(w) && it.length - w.length <= 3 } && text.split(' ').size <= 3)

    private const val MAX_MINUTES = 24 * 60
}

/** "hdmi 2", "av", "tv" from [VoiceCommands] against the TV's own inputs. */
object VoiceInputs {
    fun pick(name: String, sources: List<io.github.remdee13.pavlovtv.data.TvSource>): io.github.remdee13.pavlovtv.data.TvSource? {
        return when {
            name == "tv" -> sources.firstOrNull { it.kind == io.github.remdee13.pavlovtv.data.InputKind.TUNER }
            name == "av" -> sources.firstOrNull { it.kind == io.github.remdee13.pavlovtv.data.InputKind.COMPOSITE }
            name.startsWith("hdmi") -> {
                val n = name.removePrefix("hdmi").trim().toIntOrNull() ?: return null
                val hdmi = sources.filter { it.kind == io.github.remdee13.pavlovtv.data.InputKind.HDMI }
                // "HDMI 2" by its own label first; TVs that call every port "HDMI" by their order.
                hdmi.firstOrNull { source -> Regex("""\d+""").findAll(source.label).any { it.value.toInt() == n } }
                    ?: hdmi.getOrNull(n - 1)
            }
            else -> null
        }
    }
}
