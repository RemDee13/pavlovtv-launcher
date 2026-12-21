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
import io.github.remdee13.pavlovtv.ui.search.SearchActions
import io.github.remdee13.pavlovtv.ui.search.SearchScreen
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
        visuals = AppVisualCache(applicationContext)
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
    // Key of the favorite being moved along its row, if any.
    var moving by remember { mutableStateOf<String?>(null) }
    var allAppsRequest by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var spoken by remember { mutableIntStateOf(0) }

    LaunchedEffect(wallpaper) { backdrop.image = BackdropRenderer.render(activity, wallpaper) }
    backdrop.dim = settings.wallpaper.dim / 100f

    LaunchedEffect(Unit) {
        homePressed.collect {
            layer = null
            appOptions = null
            moving = null
            listState.animateScrollToItem(0)
        }
    }
    // Give focus back to whatever was focused before an overlay opened.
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
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) {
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
                RemoteAction.SETTINGS -> Layer.Settings(SettingsPage.APPEARANCE)
            }
            // The same button again closes what it opened, if it is on screen.
            layer = if (toggle && layer?.javaClass == target.javaClass) null else target
        }
        // Main thread throughout: nothing can slip in between taking the pending press and subscribing.
        graph.buttons.takePending()?.let { perform(it, toggle = false) }
        graph.buttons.presses.collect { perform(it.action, it.toggle) }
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
                if (!graph.apps.launch(activity, app)) Toast.makeText(activity, R.string.app_launch_failed, Toast.LENGTH_SHORT).show()
            },
            appOptions = { appOptions = it },
            openProgram = { graph.recommendations.open(activity, it) },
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
        )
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
                is Layer.Settings -> SettingsScreen(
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
                        openAccessibility = {
                            // Android TV hides the standard screen behind a stub; its own one comes first.
                            if (!activity.start(Intent(ACCESSIBILITY_TV), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) {
                                Toast.makeText(activity, R.string.buttons_accessibility_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ),
                )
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
                            if (!activity.start(intent)) Toast.makeText(activity, R.string.app_launch_failed, Toast.LENGTH_SHORT).show()
                        },
                    ),
                )
            }

            appOptions?.let { app ->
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
                        uninstall = { graph.apps.uninstall(activity, app) },
                    ),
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
            if (slides.isNotEmpty()) Screensaver(slides, settings, weather, rates)
        }
    }
}

private const val EXTRA_REOPEN_SETTINGS = "io.github.remdee13.pavlovtv.REOPEN_SETTINGS"
private const val ACCESSIBILITY_TV = "android.settings.ACCESSIBILITY_TV_OEM_LINK"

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
