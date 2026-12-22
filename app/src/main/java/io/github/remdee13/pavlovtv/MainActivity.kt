package io.github.remdee13.pavlovtv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.remdee13.pavlovtv.buttons.RemoteAction
import io.github.remdee13.pavlovtv.buttons.RemoteButtons
import io.github.remdee13.pavlovtv.data.AppEntry
import io.github.remdee13.pavlovtv.search.SearchTargets
import io.github.remdee13.pavlovtv.search.SearchMatch
import io.github.remdee13.pavlovtv.search.VoiceCommand
import io.github.remdee13.pavlovtv.search.VoiceCommands
import io.github.remdee13.pavlovtv.search.VoiceInputs
import io.github.remdee13.pavlovtv.search.VoiceScreen
import io.github.remdee13.pavlovtv.ui.tools.GuestWifiDialog
import io.github.remdee13.pavlovtv.ui.tools.MorningScreen
import io.github.remdee13.pavlovtv.ui.tools.MorningWindow
import io.github.remdee13.pavlovtv.ui.tools.NotesScreen
import io.github.remdee13.pavlovtv.ui.tools.PhoneRemoteDialog
import io.github.remdee13.pavlovtv.ui.tools.RadioScreen
import io.github.remdee13.pavlovtv.ui.tools.ScreenTimeScreen
import io.github.remdee13.pavlovtv.ui.settings.ProfilePickerDialog
import io.github.remdee13.pavlovtv.ui.search.SearchActions
import io.github.remdee13.pavlovtv.ui.search.SearchScreen
import io.github.remdee13.pavlovtv.ui.quick.QuickActions
import io.github.remdee13.pavlovtv.ui.quick.QuickPanel
import io.github.remdee13.pavlovtv.ui.settings.SendFromPhoneDialog
import io.github.remdee13.pavlovtv.data.PhoneLinks
import io.github.remdee13.pavlovtv.ui.lock.PinDialog
import io.github.remdee13.pavlovtv.data.AppLocale
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.rateIds
import io.github.remdee13.pavlovtv.data.RecommendationsRepository
import io.github.remdee13.pavlovtv.saver.Screensaver
import io.github.remdee13.pavlovtv.saver.Slide
import io.github.remdee13.pavlovtv.saver.loadSlides
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.FocusMemory
import io.github.remdee13.pavlovtv.ui.components.ScreenLayer
import io.github.remdee13.pavlovtv.ui.home.AppOptionsActions
import io.github.remdee13.pavlovtv.ui.home.AppCoverDialog
import io.github.remdee13.pavlovtv.ui.home.AppOptionsDialog
import io.github.remdee13.pavlovtv.ui.home.AppVisualCache
import io.github.remdee13.pavlovtv.ui.home.HomeActions
import io.github.remdee13.pavlovtv.ui.home.HomeScreen
import io.github.remdee13.pavlovtv.ui.home.LocalAppVisuals
import io.github.remdee13.pavlovtv.ui.news.NewsScreen
import io.github.remdee13.pavlovtv.ui.rates.RatesScreen
import io.github.remdee13.pavlovtv.ui.calendar.CalendarScreen
import io.github.remdee13.pavlovtv.ui.rates.rememberFavoriteRates
import io.github.remdee13.pavlovtv.ui.settings.SettingsActions
import io.github.remdee13.pavlovtv.ui.settings.SettingsPage
import io.github.remdee13.pavlovtv.ui.settings.SettingsScreen
import io.github.remdee13.pavlovtv.ui.theme.Backdrop
import io.github.remdee13.pavlovtv.ui.theme.BackdropRenderer
import io.github.remdee13.pavlovtv.ui.theme.LocalBackdrop
import io.github.remdee13.pavlovtv.ui.theme.LocalUiStyle
import io.github.remdee13.pavlovtv.ui.theme.PavlovTheme
import io.github.remdee13.pavlovtv.ui.widgets.ClockScreen
import io.github.remdee13.pavlovtv.ui.widgets.WeatherScreen
import io.github.remdee13.pavlovtv.wallpaper.Gradients
import io.github.remdee13.pavlovtv.wallpaper.WallpaperModel
import io.github.remdee13.pavlovtv.wallpaper.WallpaperComposer
import io.github.remdee13.pavlovtv.wallpaper.drawGradientPreset
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

private sealed interface Layer {
    /** [read]: open the story itself; Back then shows all headlines. */
    data class News(val index: Int, val read: Boolean) : Layer
    /** Weather and time of every city; [index] is the city tab, kept when switching between them. */
    data class Weather(val index: Int = 0) : Layer
    data class Clocks(val index: Int = 0) : Layer
    data object Rates : Layer
    data object Calendar : Layer
    data class Settings(val page: SettingsPage) : Layer
    data object SaverPreview : Layer
    data object Search : Layer
    /** Sleep timer and shortcuts to the TV's own settings. */
    data object Quick : Layer
    /** A link or words typed on the phone open on the TV. */
    data object Send : Layer
    /** The phone as a remote: its QR code and the services it needs. */
    data object Remote : Layer
    data object Notes : Layer
    /** [query]: a station or genre said by voice. */
    data class Radio(val query: String? = null) : Layer
    data object ScreenTime : Layer
    data object Wifi : Layer
    data object Morning : Layer
    data object Profiles : Layer
    /** The screensaver over the radio; Back returns to the radio. */
    data object RadioSaver : Layer
}

class MainActivity : ComponentActivity() {
    private val vm: LauncherViewModel by viewModels()
    private val homePressed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private lateinit var visuals: AppVisualCache

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        visuals = AppVisualCache(applicationContext, applicationContext.graph.covers)
        setContent {
            PavlovTheme {
                CompositionLocalProvider(LocalAppVisuals provides visuals) {
                    Root(vm, homePressed)
                }
            }
        }
        // The wallpaper layer always covers the screen; a window background under it is wasted GPU work.
        window.setBackgroundDrawable(null)
    }

    override fun onResume() {
        super.onResume()
        graph.buttons.resumed = true
        vm.onResume()
    }

    override fun onPause() {
        graph.buttons.resumed = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Pressing Home while already home: close overlays and jump to the top.
        if (intent.action == Intent.ACTION_MAIN) homePressed.tryEmit(Unit)
    }

    /** Remote buttons the user tied to PavlovTV screens, while PavlovTV is in front. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val hub = graph.buttons
        when (hub.captureKey(event)) {
            true -> return true
            false -> return super.dispatchKeyEvent(event)
            null -> Unit
        }
        val action = RemoteButtons.find(graph.settings.current.buttons, event) ?: return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) hub.perform(action)
        return true
    }

    fun start(intent: Intent, fallback: Intent? = null): Boolean {
        val ok = runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        return ok || (fallback != null && runCatching { startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess)
    }
}

@Composable
private fun Root(vm: LauncherViewModel, homePressed: SharedFlow<Unit>) {
    val activity = androidx.compose.ui.platform.LocalContext.current as MainActivity
    val graph = activity.graph
    val settings by vm.settings.collectAsState()
    val wallpaper by vm.wallpaper.collectAsState()
    val backdrop = remember { Backdrop() }
    val listState = rememberLazyListState()
    val homeMemory = remember { FocusMemory() }
    val scope = rememberCoroutineScope()
    var layer by remember {
        // After a language switch the activity is recreated; reopen settings where the user was.
        val reopen = activity.intent.getStringExtra(EXTRA_REOPEN_SETTINGS)
        activity.intent.removeExtra(EXTRA_REOPEN_SETTINGS)
        mutableStateOf<Layer?>(SettingsPage.entries.firstOrNull { it.name == reopen }?.let { Layer.Settings(it) })
    }
    var appOptions by remember { mutableStateOf<AppEntry?>(null) }
    /** The app whose tile is getting a cover of the user's own. */
    var coverFor by remember { mutableStateOf<AppEntry?>(null) }
    // Key of the favorite being moved along its row, if any.
    var moving by remember { mutableStateOf<String?>(null) }
    var allAppsRequest by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var spoken by remember { mutableIntStateOf(0) }
    // Parental lock: what waits for the PIN, and a tick that moves when it was entered.
    var pinRequest by remember { mutableStateOf<PinRequest?>(null) }
    var unlockTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(wallpaper) { backdrop.image = BackdropRenderer.render(activity, wallpaper) }
    backdrop.dim = settings.wallpaper.dim / 100f

    LaunchedEffect(Unit) {
        homePressed.collect {
            layer = null
            appOptions = null
            coverFor = null
            moving = null
            pinRequest = null
            listState.animateScrollToItem(0)
        }
    }
    // Give focus back to whatever was focused before an overlay opened.
    // Out of the settings and app options: the next visit asks for the PIN again.
    LaunchedEffect(layer is Layer.Settings || appOptions != null) {
        if (layer !is Layer.Settings && appOptions == null) graph.pinGate.lock()
    }
    LaunchedEffect(layer, appOptions) {
        if (layer == null && appOptions == null) {
            delay(60)
            homeMemory.restorePinned()
        } else {
            homeMemory.pin()
        }
    }

    val recPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshRecommendations() }
    LaunchedEffect(Unit) {
        val flags = activity.getSharedPreferences("launcher_flags", Context.MODE_PRIVATE)
        if (settings.showRecommendations && !graph.recommendations.hasPermission() && !flags.getBoolean("asked_recs", false)) {
            flags.edit().putBoolean("asked_recs", true).apply()
            delay(1500)
            runCatching { recPermission.launch(RecommendationsRepository.PERMISSION) }
        }
    }

    // onResume refreshes on the way in; this keeps a home screen that stays open for hours current.
    // Stopped while another app or the screensaver is in front.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(STALE_CHECK_MS)
                vm.refreshStale()
            }
        }
    }
    // A TV often shows the launcher before its Wi-Fi is up: catch up as soon as the internet answers,
    // instead of up to ten minutes later (or tomorrow, for the picture of the day).
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            internetBack(activity).collect { vm.refreshStale() }
        }
    }

    // The TV's own speech recognizer (Google on Android TV): no microphone permission needed here.
    // Set below, once the actions it uses exist: "HDMI 2", "timer 10 minutes", "open YouTube"…
    // A plain holder, not state: it changes with every composition and nothing redraws from it.
    val voiceCommand = remember { arrayOf<(String) -> Boolean>({ false }) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank() && !voiceCommand[0](text)) {
            searchQuery = text
            spoken++
        }
    }
    val listen: () -> Unit = remember {
        {
            val language = activity.resources.configuration.locales[0].toLanguageTag()
            if (runCatching { voice.launch(SearchTargets.voice(language)) }.isFailure) {
                Toast.makeText(activity, R.string.search_voice_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val openSearch: () -> Unit = remember {
        {
            appOptions = null
            moving = null
            searchQuery = ""
            layer = Layer.Search
            listen()
        }
    }

    LaunchedEffect(Unit) {
        fun perform(action: RemoteAction, toggle: Boolean) {
            appOptions = null
            moving = null
            val target = when (action) {
                RemoteAction.ALL_APPS -> {
                    layer = null
                    allAppsRequest++
                    return
                }
                RemoteAction.SEARCH -> return openSearch()
                RemoteAction.INPUTS -> {
                    layer = null
                    if (!graph.inputs.openPicker(activity)) Toast.makeText(activity, R.string.input_open_failed, Toast.LENGTH_SHORT).show()
                    return
                }
                RemoteAction.NEWS -> Layer.News(0, read = false)
                RemoteAction.WEATHER -> Layer.Weather()
                RemoteAction.CLOCKS -> Layer.Clocks()
                RemoteAction.RATES -> Layer.Rates
                RemoteAction.CALENDAR -> Layer.Calendar
                // Here only while the buttons service is off: the panel explains how to turn it on.
                RemoteAction.QUICK, RemoteAction.SLEEP_TIMER -> Layer.Quick
                RemoteAction.SETTINGS -> Layer.Settings(SettingsPage.APPEARANCE)
            }
            // The same button again closes what it opened, if it is on screen.
            layer = if (toggle && layer?.javaClass == target.javaClass) null else target
        }
        // Main thread throughout: nothing can slip in between taking the pending press and subscribing.
        graph.buttons.takePending()?.let { perform(it, toggle = false) }
        graph.buttons.presses.collect { perform(it.action, it.toggle) }
    }
    // Words from the phone remote: PavlovTV's search, with them already typed in.
    LaunchedEffect(Unit) {
        fun show(words: String) {
            appOptions = null
            moving = null
            searchQuery = words
            layer = Layer.Search
        }
        graph.buttons.takePendingSearch()?.let(::show)
        graph.buttons.searches.collect(::show)
    }
    // The first time PavlovTV comes up in the morning: the day at a glance (when turned on).
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val flags = activity.getSharedPreferences("launcher_flags", Context.MODE_PRIVATE)
            val now = java.time.ZonedDateTime.now()
            if (layer == null && appOptions == null && MorningWindow.due(graph.settings.current, now, flags.getString("morning_shown", null))) {
                flags.edit().putString("morning_shown", now.toLocalDate().toString()).apply()
                layer = Layer.Morning
            }
        }
    }

    BackHandler(enabled = layer == null && appOptions == null && moving == null) {
        scope.launch { listState.animateScrollToItem(0) }
    }

    // Shared by the home button and Settings → About.
    val runUpdate: () -> Unit = remember {
        {
            if (!graph.updates.install()) {
                Toast.makeText(activity, R.string.update_permission_hint, Toast.LENGTH_LONG).show()
                graph.updates.openPermissionScreen(activity)
            }
        }
    }

    val homeActions = remember {
        HomeActions(
            openLauncherSettings = { layer = Layer.Settings(SettingsPage.APPEARANCE) },
            openSystemSettings = { activity.start(Intent(Settings.ACTION_SETTINGS)) },
            openWeather = { layer = Layer.Weather() },
            openRates = { layer = Layer.Rates },
            openCalendar = { layer = Layer.Calendar },
            openNews = { layer = Layer.News(it, read = true) },
            launchApp = { app ->
                val launch = {
                    if (!graph.apps.launch(activity, app)) Toast.makeText(activity, R.string.app_launch_failed, Toast.LENGTH_SHORT).show()
                }
                if (needsPin(graph.settings.current, app.packageName)) pinRequest = PinRequest(app.label, launch) else launch()
            },
            // A locked app's options (app info can open it, uninstall removes it) need the PIN too.
            appOptions = { app ->
                if (needsPin(graph.settings.current, app.packageName) && !graph.pinGate.unlocked) {
                    pinRequest = PinRequest(app.label) { appOptions = app }
                } else {
                    appOptions = app
                }
            },
            openProgram = { program ->
                val open: () -> Unit = { graph.recommendations.open(activity, program) }
                if (needsPin(graph.settings.current, program.packageName)) pinRequest = PinRequest(program.title, open) else open()
            },
            requestRecPermission = { runCatching { recPermission.launch(RecommendationsRepository.PERMISSION) } },
            openInput = { source ->
                if (!graph.inputs.open(activity, source)) Toast.makeText(activity, R.string.input_open_failed, Toast.LENGTH_SHORT).show()
            },
            openInputPicker = {
                if (!graph.inputs.openPicker(activity)) Toast.makeText(activity, R.string.input_open_failed, Toast.LENGTH_SHORT).show()
            },
            update = runUpdate,
            toggleFavorite = { vm.toggleFavoriteWallpaper { favoriteToast(activity, it) } },
            search = openSearch,
            openQuick = { layer = Layer.Quick },
            openNotes = { layer = Layer.Notes },
            openRadio = { layer = Layer.Radio() },
            openProfiles = { layer = Layer.Profiles },
        )
    }
    voiceCommand[0] = { text -> runVoice(activity, vm, graph, text, homeActions) { layer = it } }
    val openAccessibility: () -> Unit = remember {
        {
            // Android TV hides the standard screen behind a stub; its own one comes first.
            if (!activity.start(Intent(ACCESSIBILITY_TV), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) {
                Toast.makeText(activity, R.string.buttons_accessibility_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    /** The TV's own settings screen for [action], or its main settings if this TV has no such screen. */
    fun openTvSettings(vararg actions: String) {
        val intents = actions.map { Intent(it) } + Intent(Settings.ACTION_SETTINGS)
        if (intents.none { runCatching { activity.startActivity(Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }) {
            Toast.makeText(activity, R.string.app_launch_failed, Toast.LENGTH_SHORT).show()
        }
    }
    /** Brings PavlovTV back to the front from behind the app a link went to. */
    fun bringToFront() {
        if (!graph.buttons.resumed) {
            runCatching { activity.startActivity(Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    /** From the phone page: a link opens in its app, plain words in PavlovTV's search. The name shown on the phone, or null. */
    val openFromPhone: suspend (String) -> String? = remember {
        { input -> withContext(Dispatchers.Main) {
            val link = PhoneLinks.parse(input)
            if (link != null) {
                val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
                if (lockedFor(activity, graph.settings.current, view)) {
                    // A locked app could take the link: the PIN first, on the TV.
                    pinRequest = PinRequest(PhoneLinks.host(link)) {
                        if (!activity.start(view)) Toast.makeText(activity, R.string.app_launch_failed, Toast.LENGTH_SHORT).show()
                    }
                    bringToFront()
                    activity.getString(R.string.send_needs_pin, PhoneLinks.host(link))
                } else if (activity.start(view)) {
                    PhoneLinks.host(link)
                } else {
                    null
                }
            } else {
                val words = input.trim().take(200)
                if (words.isEmpty()) {
                    null
                } else {
                    // After the answer has gone back to the phone: closing this page stops its server.
                    scope.launch {
                        delay(400)
                        appOptions = null
                        moving = null
                        searchQuery = words
                        layer = Layer.Search
                        bringToFront()
                    }
                    words
                }
            }
        } }
    }

    CompositionLocalProvider(LocalBackdrop provides backdrop, LocalUiStyle provides settings.uiStyle) {
        Box(Modifier.fillMaxSize().onSizeChanged { backdrop.screen = it }) {
            WallpaperLayer(wallpaper, settings.wallpaper.dim)
            // Full-screen layers sit on the wallpaper alone; the home screen fades out underneath.
            val homeAlpha by animateFloatAsState(if (layer == null) 1f else 0f, tween(220), label = "home")
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = homeAlpha }) {
                HomeScreen(
                    vm, listState, homeMemory, homeActions,
                    active = layer == null && appOptions == null,
                    moving = moving,
                    onMoveEnd = { moving = null },
                    allAppsRequest = allAppsRequest,
                )
            }

            when (val l = layer) {
                null -> Unit
                is Layer.News -> NewsScreen(vm, l.index, l.read, onBack = { layer = null }, onOpenSettings = { layer = Layer.Settings(SettingsPage.NEWS) })
                is Layer.Weather -> WeatherScreen(
                    vm, l.index, onBack = { layer = null },
                    onOpenSettings = { layer = Layer.Settings(SettingsPage.WEATHER) },
                    onOpenTime = { layer = Layer.Clocks(it) },
                )
                is Layer.Clocks -> ClockScreen(
                    vm, l.index, onBack = { layer = null },
                    onOpenSettings = { layer = Layer.Settings(SettingsPage.WEATHER) },
                    onOpenWeather = { layer = Layer.Weather(it) },
                )
                Layer.Rates -> RatesScreen(vm, onBack = { layer = null }, onOpenSettings = { layer = Layer.Settings(SettingsPage.RATES) })
                Layer.Calendar -> CalendarScreen(vm, onBack = { layer = null }, onOpenSettings = { layer = Layer.Settings(SettingsPage.CALENDAR) })
                is Layer.Settings -> if (settingsLocked(settings, graph, unlockTick)) {
                    PinDialog(settings.pinHash, stringResource(R.string.lock_for_settings), onSuccess = { unlockTick++ }, onDismiss = { layer = null }, unlocks = true)
                } else SettingsScreen(
                    vm = vm,
                    initialPage = l.page,
                    onBack = { layer = null },
                    actions = SettingsActions(
                        openSystemSettings = { activity.start(Intent(Settings.ACTION_SETTINGS)) },
                        openDreamSettings = { activity.start(Intent(Settings.ACTION_DREAM_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
                        openHomeSettings = {
                            if (!activity.start(Intent(Settings.ACTION_HOME_SETTINGS))) {
                                Toast.makeText(activity, R.string.home_make_default_fallback, Toast.LENGTH_LONG).show()
                            }
                        },
                        previewScreensaver = { layer = Layer.SaverPreview },
                        requestRecPermission = { runCatching { recPermission.launch(RecommendationsRepository.PERMISSION) } },
                        installUpdate = runUpdate,
                        setLanguage = { tag, page ->
                            AppLocale.store(activity, tag)
                            activity.intent.putExtra(EXTRA_REOPEN_SETTINGS, page.name)
                            activity.recreate()
                        },
                        openAccessibility = openAccessibility,
                    ),
                )
                Layer.Quick -> QuickPanel(
                    use24h = settings.use24h,
                    onBack = { layer = null },
                    actions = QuickActions(
                        openNetwork = { openTvSettings(Settings.ACTION_WIFI_SETTINGS) },
                        openAccessories = { openTvSettings(ACCESSORIES_TV, Settings.ACTION_BLUETOOTH_SETTINGS) },
                        openPicture = { openTvSettings(PICTURE_TV, Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SOUND_SETTINGS) },
                        openInputs = homeActions.openInputPicker,
                        openSystemSettings = homeActions.openSystemSettings,
                        openLauncherSettings = { layer = Layer.Settings(SettingsPage.APPEARANCE) },
                        sendFromPhone = { layer = Layer.Send },
                        openAccessibility = openAccessibility,
                        openRemote = { layer = Layer.Remote },
                        openNotes = { layer = Layer.Notes },
                        openRadio = { layer = Layer.Radio() },
                        openScreenTime = { layer = Layer.ScreenTime },
                        openWifi = { layer = Layer.Wifi },
                        openProfiles = if (settings.profiles.size > 1) ({ layer = Layer.Profiles }) else null,
                    ),
                    profileName = io.github.remdee13.pavlovtv.data.Profiles.active(settings)?.name,
                )
                Layer.Remote -> PhoneRemoteDialog(onDismiss = { layer = null }, openAccessibility = openAccessibility)
                Layer.Notes -> NotesScreen(vm, onBack = { layer = null }, openRemote = { layer = Layer.Remote })
                is Layer.Radio -> RadioScreen(vm, l.query, onBack = { layer = null }, openScreensaver = { layer = Layer.RadioSaver })
                Layer.RadioSaver -> SaverPreview(vm, onBack = { layer = Layer.Radio() })
                Layer.ScreenTime -> ScreenTimeScreen(onBack = { layer = null })
                Layer.Wifi -> GuestWifiDialog(onDismiss = { layer = null })
                Layer.Morning -> MorningScreen(vm, onBack = { layer = null }, openNews = { layer = Layer.News(it, read = true) })
                Layer.Profiles -> ProfilePickerDialog(vm, settings, onManage = { layer = Layer.Settings(SettingsPage.PROFILES) }, onDismiss = { layer = null })
                Layer.Send -> SendFromPhoneDialog(open = openFromPhone, onDismiss = { layer = null })
                Layer.SaverPreview -> SaverPreview(vm, onBack = { layer = Layer.Settings(SettingsPage.SCREENSAVER) })
                Layer.Search -> SearchScreen(
                    vm = vm,
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    spoken = spoken,
                    onBack = { layer = null },
                    actions = SearchActions(
                        listen = listen,
                        launchApp = homeActions.launchApp,
                        appOptions = homeActions.appOptions,
                        openInput = homeActions.openInput,
                        open = { intent ->
                            val open: () -> Unit = {
                                if (!activity.start(intent)) Toast.makeText(activity, R.string.app_launch_failed, Toast.LENGTH_SHORT).show()
                            }
                            // "In YouTube" goes straight to the app: locked, it asks for the PIN like its tile.
                            if (lockedFor(activity, graph.settings.current, intent)) pinRequest = PinRequest(null, open) else open()
                        },
                    ),
                )
            }

            appOptions?.let { app ->
              if (settingsLocked(settings, graph, unlockTick)) {
                PinDialog(settings.pinHash, stringResource(R.string.lock_for_settings), onSuccess = { unlockTick++ }, onDismiss = { appOptions = null }, unlocks = true)
              } else {
                val favorites by vm.favorites.collectAsState()
                val index = favorites.indexOfFirst { it.key == app.key }
                AppOptionsDialog(
                    app = app,
                    isFavorite = index >= 0,
                    favoriteIndex = index,
                    favoriteCount = favorites.size,
                    onDismiss = { appOptions = null },
                    actions = AppOptionsActions(
                        toggleFavorite = { vm.toggleFavorite(app) },
                        // From search too: the row it moves along is on home.
                        startMove = {
                            layer = null
                            moving = app.key
                        },
                        hide = { vm.hide(app) },
                        info = { graph.apps.openAppInfo(activity, app) },
                        cover = { coverFor = app },
                        uninstall = { graph.apps.uninstall(activity, app) },
                        toggleLock = if (settings.pinHash == null) null else {
                            {
                                val key = app.key
                                if (key in settings.lockedApps) {
                                    val unlock = { vm.update { it.copy(lockedApps = it.lockedApps - key) } }
                                    if (graph.pinGate.unlocked) unlock() else pinRequest = PinRequest(app.label, unlock)
                                } else {
                                    vm.update { it.copy(lockedApps = (it.lockedApps + key).distinct()) }
                                }
                            }
                        },
                    ),
                    locked = app.key in settings.lockedApps,
                )
              }
            }
            coverFor?.let { app -> AppCoverDialog(app, onDismiss = { coverFor = null }) }
            pinRequest?.let { request ->
                PinDialog(
                    settings.pinHash,
                    request.subtitle,
                    onSuccess = {
                        pinRequest = null
                        request.onSuccess()
                    },
                    onDismiss = { pinRequest = null },
                )
            }
        }
    }
}

@Composable
private fun WallpaperLayer(model: WallpaperModel, dim: Int) {
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        // One pre-composed opaque picture (wallpaper + gradient + dimming); the previous one stays
        // on screen until the next is ready.
        val picture by produceState<ImageBitmap?>(null, model, dim, width, height) {
            WallpaperComposer.render(context, model, dim, width, height)?.let { value = it }
        }
        Crossfade(targetState = picture, animationSpec = tween(700), label = "wallpaper") { bitmap ->
            if (bitmap != null) {
                Image(bitmap, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            } else {
                Canvas(Modifier.fillMaxSize()) { drawGradientPreset(Gradients.get(0)) }
            }
        }
    }
}

@Composable
private fun SaverPreview(vm: LauncherViewModel, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by vm.settings.collectAsState()
    val weather by vm.weather.collectAsState()
    val rates = rememberFavoriteRates(vm.rateQuotes, vm::refreshRates, if (settings.screensaver.showRates) settings.rateIds.take(LauncherSettings.HOME_RATES) else emptyList())
    val slides by produceState(emptyList<Slide>()) { value = loadSlides(context.graph, settings) }
    val focus = remember { FocusRequester() }
    ScreenLayer(onBack = onBack, scrim = Color.Black, initialFocus = focus) {
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(focus)
                .focusable()
                .onKeyEvent { if (it.type == KeyEventType.KeyDown) { onBack(); true } else false },
        ) {
            val agenda = io.github.remdee13.pavlovtv.saver.rememberSaverAgenda(context.graph, settings)
            val radio by context.graph.radioPlayer.state.collectAsState()
            if (slides.isNotEmpty()) Screensaver(slides, settings, weather, rates, agenda, nowPlaying = (radio as? io.github.remdee13.pavlovtv.data.RadioState.Playing)?.station?.name)
        }
    }
}

/** Something the parental PIN guards, waiting for it: [subtitle] says what it opens. */
private class PinRequest(val subtitle: String?, val onSuccess: () -> Unit)

/** Some app the parent locked could answer [intent]: the one it names, or any that handles it. */
private fun lockedFor(context: Context, settings: LauncherSettings, intent: Intent): Boolean {
    if (settings.pinHash == null || settings.lockedApps.isEmpty()) return false
    val named = setOfNotNull(intent.`package`, intent.component?.packageName)
    val handlers = named.ifEmpty {
        runCatching {
            context.packageManager.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }.toSet()
        }.getOrDefault(emptySet())
    }
    return handlers.any { it in settings.lockedApps }
}

/** Apps the parent locked open only with the PIN, every time. */
private fun needsPin(settings: LauncherSettings, packageName: String) = settings.pinHash != null && packageName in settings.lockedApps

/** Settings and app options ask for the PIN, unless it was entered a few minutes ago. */
@Composable
private fun settingsLocked(settings: LauncherSettings, graph: Graph, tick: Int): Boolean {
    if (settings.pinHash == null || !settings.lockSettings) return false
    return !remember(tick) { graph.pinGate.unlocked }
}

/**
 * A voice command, if [text] is one: true when it was carried out (or answered with a message),
 * false to search for the words as before.
 */
private fun runVoice(activity: MainActivity, vm: LauncherViewModel, graph: Graph, text: String, actions: HomeActions, setLayer: (Layer?) -> Unit): Boolean {
    fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    when (val command = VoiceCommands.parse(text) ?: return false) {
        is VoiceCommand.OpenApp -> {
            val app = SearchMatch.rank(command.name, vm.visibleApps.value, limit = 1) { it.label }.firstOrNull() ?: return false
            setLayer(null)
            actions.launchApp(app)
        }
        is VoiceCommand.Input -> {
            val source = VoiceInputs.pick(command.name, vm.inputs.value) ?: return false
            setLayer(null)
            actions.openInput(source)
        }
        is VoiceCommand.Timer -> {
            setLayer(null)
            graph.kitchenTimer.set(command.minutes.takeIf { it > 0 })
            toast(if (command.minutes > 0) activity.getString(R.string.timer_set, command.minutes) else activity.getString(R.string.remote_timer_off))
        }
        is VoiceCommand.Sleep -> {
            setLayer(null)
            if (!io.github.remdee13.pavlovtv.buttons.SleepTimer.supported) {
                toast(activity.getString(R.string.sleep_unsupported))
            } else {
                graph.sleepTimer.set(command.minutes.takeIf { it > 0 })
                toast(if (command.minutes > 0) activity.getString(R.string.sleep_in, command.minutes) else activity.getString(R.string.sleep_off))
            }
        }
        is VoiceCommand.Screen -> setLayer(
            when (command.screen) {
                VoiceScreen.WEATHER -> Layer.Weather()
                VoiceScreen.NEWS -> Layer.News(0, read = false)
                VoiceScreen.RATES -> Layer.Rates
                VoiceScreen.CALENDAR -> Layer.Calendar
                VoiceScreen.CLOCKS -> Layer.Clocks()
                VoiceScreen.NOTES -> Layer.Notes
                VoiceScreen.SCREEN_TIME -> Layer.ScreenTime
                VoiceScreen.SETTINGS -> Layer.Settings(SettingsPage.APPEARANCE)
                VoiceScreen.PHONE_REMOTE -> Layer.Remote
                VoiceScreen.GUEST_WIFI -> Layer.Wifi
                VoiceScreen.QUICK -> Layer.Quick
            },
        )
        is VoiceCommand.Radio -> setLayer(Layer.Radio(command.query))
        VoiceCommand.StopRadio -> {
            setLayer(null)
            graph.radioPlayer.stop()
        }
        is VoiceCommand.AddNote -> {
            setLayer(null)
            vm.update { it.copy(notes = io.github.remdee13.pavlovtv.data.Notes.add(it.notes, command.text)) }
            toast(activity.getString(R.string.notes_added, command.text))
        }
        is VoiceCommand.Profile -> {
            val profiles = graph.settings.current.profiles
            val index = SearchMatch.rank(command.name, profiles.indices.toList(), limit = 1) { profiles[it].name }.firstOrNull()
            setLayer(null)
            if (index == null) {
                toast(activity.getString(R.string.profiles_not_found, command.name))
            } else {
                vm.update { io.github.remdee13.pavlovtv.data.Profiles.switch(it, index) }
                toast(profiles[index].name)
            }
        }
    }
    return true
}

private const val EXTRA_REOPEN_SETTINGS = "io.github.remdee13.pavlovtv.REOPEN_SETTINGS"
private const val ACCESSIBILITY_TV = "android.settings.ACCESSIBILITY_TV_OEM_LINK"
/** Android TV's "Remotes & accessories" (pairing Bluetooth devices). */
private const val ACCESSORIES_TV = "com.google.android.intent.action.CONNECT_INPUT"
/** Picture and sound of MediaTek TVs (Hisense, Toshiba, TCL and others). */
private const val PICTURE_TV = "android.settings.PQAQ.SETTINGS"

/** How often an open home screen or screensaver checks for old weather and news. */
/** [result]: true saved, false removed, null failed to download. */
internal fun favoriteToast(context: android.content.Context, result: Boolean?) {
    val text = when (result) {
        true -> R.string.fav_saved
        false -> R.string.fav_removed
        null -> R.string.fav_failed
    }
    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}

internal const val STALE_CHECK_MS = 10 * 60_000L

/** Emits each time the default network turns into one that reaches the internet. */
private fun internetBack(context: Context): Flow<Unit> = callbackFlow {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    if (connectivity == null) {
        close()
        return@callbackFlow
    }
    // Offline now, or online: only a change from offline to online is news.
    val current = runCatching { connectivity.getNetworkCapabilities(connectivity.activeNetwork) }.getOrNull()
    val callback = object : ConnectivityManager.NetworkCallback() {
        var online = current?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        var tracked: Network? = runCatching { connectivity.activeNetwork }.getOrNull()

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val now = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (now && !online) trySend(Unit)
            online = now
            tracked = network
        }

        override fun onLost(network: Network) {
            // A late "lost" for the network the TV just left must not count as going offline.
            if (network == tracked) online = false
        }
    }
    runCatching { connectivity.registerDefaultNetworkCallback(callback) }.onFailure { close() }
    awaitClose { runCatching { connectivity.unregisterNetworkCallback(callback) } }
}
