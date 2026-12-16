package com.odinwinchester.windowshome

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.app.AlertDialog
import android.app.Dialog
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.DragEvent
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.ListView
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import java.util.concurrent.Executors

class LauncherActivity : Activity() {
    private val appIconDisplay by lazy { AppIconDisplay(this) }
    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var body: FrameLayout
    private lateinit var appList: ListView
    private var appRows = emptyList<DrawerRow>()
    private var appsQuery = ""
    private val appReader = Executors.newSingleThreadExecutor()
    private var appReadVersion = 0

    private sealed interface DrawerRow {
        data class Section(val letter: String) : DrawerRow
        data class App(val entry: InstalledApp) : DrawerRow
        data object Empty : DrawerRow
    }
    private lateinit var data: TileData
    private lateinit var weather: Weather
    private lateinit var drawer: AppDrawer
    private lateinit var coordinator: TileCoordinator
    private var apps = emptyList<InstalledApp>()
    private var tiles = emptyList<Tile>()
    private var photoSelection = emptyList<Uri>()
    private var readablePhotos = emptyList<Uri>()
    private var page = Page.HOME
    private var editing = false
        set(value) {
            if (field == value) return
            field = value
            if (::coordinator.isInitialized) syncTileMotion()
        }
    private var selectedTile: String? = null
    private val widgetHost by lazy { AppWidgetHost(this, 3702) }
    private val widgetManager by lazy { AppWidgetManager.getInstance(this) }
    private var pendingWidget = AppWidgetManager.INVALID_APPWIDGET_ID
    private var editPresentation: (() -> Unit)? = null
    private var backdropPresentation: ((Int) -> Unit)? = null
    private var pendingBoardPhotoTile: String? = null
    private var forcePartitionOnPick = false
    private var boardPhotoUri: Uri? = null
    private var pendingHomeBackgroundMode: BackdropMode? = null
    private var pendingHomeBackgroundPhoto: Uri? = null
    private var pendingHomeBackgroundOpacity: Int? = null
    private var pendingHomeBackgroundColor: Int? = null
    private var pendingHomeBackgroundPhotoRemoved = false
    private var reopenHomeBackgroundAfterMosaic = false
    private var reopenHomeBackgroundAfterGallery = false
    private var homeBackgroundPreview: HomeBackgroundPreviewView? = null
    private var homeScroll = 0
    private val tileVisualStates = mutableMapOf<String, TileVisualState>()
    private var photoForTile: String? = null
    private var running = false
    private val updates by lazy { LimiarUpdates(this, { running && !editing }) { scheduleChanged ->
        if (running) coordinator.redrawUpdates(scheduleChanged)
    } }
    private var locationRequest: CancellationSignal? = null
    private var lastCalendarMinute = -1L
    private lateinit var appearance: AppearancePreferences
    private var tileFaces = emptyList<TileFace>()
    private var sharedPhotoLayer: SharedPhotoLayer? = null
    private var sharedPhotoController: SharedPhotoRoundController? = null
    private val homeAccentButtons = mutableListOf<Button>()
    private var appSearchField: EditText? = null
    private var appMoreButton: Button? = null
    private val wallpaperContrast by lazy { EdgeWallpaperContrast(dp(16)) }
    private var gestureInsetLeft = 0
    private var gestureInsetRight = 0
    private var pressedX = 0f
    private var pressedY = 0f
    private var back: android.window.OnBackInvokedCallback? = null
    private val animationSetting = object : android.database.ContentObserver(
        android.os.Handler(android.os.Looper.getMainLooper())
    ) {
        override fun onChange(selfChange: Boolean) = syncTileMotion()
    }

    private fun motionShouldBePaused(): Boolean {
        val interactive = getSystemService(android.os.PowerManager::class.java)?.isInteractive != false
        val locked = getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == true
        val scale = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        return !running || editing || !interactive || locked || scale == 0f
    }

    private fun syncTileMotion() {
        val paused = motionShouldBePaused()
        coordinator.setMotionSuspended(paused)
        sharedPhotoController?.setPaused(paused, android.os.SystemClock.uptimeMillis())
    }

    private val timeEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    coordinator.setMotionSuspended(true)
                    sharedPhotoController?.setPaused(true, android.os.SystemClock.uptimeMillis())
                    return
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    syncTileMotion()
                    return
                }
            }
            lastCalendarMinute = -1
            refreshVisibleData()
            coordinator.redraw()
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("limiar", MODE_PRIVATE)
        val appearanceStore = getSharedPreferences("limiar_appearance", MODE_PRIVATE)
        LimiarBackup.applyPending(prefs, appearanceStore)
        appearance = AppearancePreferences(appearanceStore)
        val persisted = prefs.getString("tiles", null)
        tiles = if (persisted == null) initialTiles() else runCatching { TileCodec.decode(persisted) }.getOrElse {
            runCatching { TileCodec.decode(prefs.getString("tiles_previous", "[]") ?: "[]") }.getOrDefault(emptyList())
        }
        // Persist the canonical layout after legacy duplicate widget IDs have been sanitized.
        if (persisted != null) {
            val canonical = TileCodec.encode(tiles)
            if (canonical != persisted && !prefs.edit()
                    .putString("tiles_previous", canonical).putString("tiles", canonical).commit()) {
                android.util.Log.w("LimiarWidgets", "Could not persist the sanitized widget layout")
            }
        }
        val clockTiles = tiles.map(::associateClockTile)
        if (clockTiles != tiles && prefs.edit()
                .putString("tiles_previous", TileCodec.encode(tiles))
                .putString("tiles", TileCodec.encode(clockTiles)).commit()) tiles = clockTiles
        if (!prefs.getBoolean("limiar_settings_pinned", false)) {
            val settingsPackage = Intent(Settings.ACTION_SETTINGS).resolveActivity(packageManager)?.packageName
            val next = installSettingsTile(tiles, settingsPackage)
            if (next.any { it.app == LIMIAR_SETTINGS_KEY } && prefs.edit()
                    .putString("tiles", TileCodec.encode(next))
                    .putString("tiles_previous", TileCodec.encode(tiles))
                    .putBoolean("limiar_settings_pinned", true).commit()) tiles = next
        }
        val selection = runCatching { JSONArray(prefs.getString("photos", "[]")) }.getOrDefault(JSONArray())
        photoSelection = (0 until selection.length()).map { Uri.parse(selection.getString(it)) }
        page = savedInstanceState?.getString("page")?.let(Page::valueOf) ?: Page.HOME
        editing = savedInstanceState?.getBoolean("edit") ?: false
        homeScroll = savedInstanceState?.getInt("scroll") ?: 0
        appsQuery = savedInstanceState?.getString("query").orEmpty()
        photoForTile = savedInstanceState?.getString("photoTile")
        pendingBoardPhotoTile = savedInstanceState?.getString("pendingBoardPhotoTile")
        forcePartitionOnPick = savedInstanceState?.getBoolean("forcePartitionOnPick") == true
        pendingWidget = savedInstanceState?.getInt("pendingWidget", AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        savedInstanceState?.getBundle("motion")?.let { bundle ->
            for (tile in tiles) if (bundle.containsKey(tile.id)) {
                tileVisualStates[tile.id] = TileVisualState(tile.id, bundle.getLong(tile.id))
            }
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        configureLauncherWindow(window)
        root.setOnApplyWindowInsetsListener { view, insets ->
            applyLightSystemIndicators(view)
            val (bars, safe, gestures) = launcherInsets(insets)
            gestureInsetLeft = gestures.left
            gestureInsetRight = gestures.right
            wallpaperContrast.updateInsets(bars)
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        data = TileData(applicationContext) {
            if (running) {
                coordinator.redraw()
                sharedPhotoLayer?.invalidate()
                homeBackgroundPreview?.invalidate()
                root.invalidate()
            }
        }
        weather = Weather(prefs) {
            if (running) {
                data.prepareWeatherPhotos(weather.photoPlan)
                coordinator.redraw()
            }
        }
        coordinator = TileCoordinator(::minute)
        drawer = AppDrawer(this) { if (running) refreshApps() }
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = android.window.OnBackInvokedCallback { goBack() }
            back = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        }
        render()
    }

    override fun onStart() {
        super.onStart()
        runCatching { widgetHost.startListening() }
        drawer.start()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(timeEvents, filter, RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(timeEvents, filter)
        }
        contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, animationSetting
        )
    }

    override fun onResume() {
        super.onResume()
        running = true
        releaseUnusedImageAccess()
        refreshWindowWallpaper()
        NoticeFeed.changed = { runOnUiThread { if (running) coordinator.redraw() } }
        refreshApps()
        refreshVisibleData()
        syncTileMotion()
        coordinator.setActive(true)
        coordinator.redraw()
        updates.start()
    }

    override fun onPause() {
        running = false
        updates.stop()
        locationRequest?.cancel()
        locationRequest = null
        NoticeFeed.changed = null
        sharedPhotoController?.setPaused(true, android.os.SystemClock.uptimeMillis())
        coordinator.setActive(false)
        data.stop()
        super.onPause()
    }

    override fun onStop() {
        runCatching { widgetHost.stopListening() }
        unregisterReceiver(timeEvents)
        contentResolver.unregisterContentObserver(animationSetting)
        drawer.stop()
        super.onStop()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) back?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
        appReadVersion++
        appReader.shutdownNow()
        data.close()
        weather.close()
        updates.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("page", page.name)
        outState.putBoolean("edit", editing)
        outState.putInt("scroll", homeScroll)
        outState.putString("query", appsQuery)
        outState.putString("photoTile", photoForTile)
        outState.putString("pendingBoardPhotoTile", pendingBoardPhotoTile)
        outState.putBoolean("forcePartitionOnPick", forcePartitionOnPick)
        outState.putInt("pendingWidget", pendingWidget)
        val now = android.os.SystemClock.uptimeMillis()
        outState.putBundle("motion", Bundle().apply {
            tileVisualStates.forEach { (id, state) -> putLong(id, state.clock.elapsed(now)) }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val wasEditing = editing
        editing = false
        if (page == Page.HOME && wasEditing) render() else navigate(Page.HOME)
    }

    // API 33+ is handled by the registered OnBackInvokedCallback.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Used on Android versions before predictive back")
    override fun onBackPressed() = goBack()

    private fun goBack() {
        if (editing) {
            editing = false
            selectedTile = null
            editPresentation?.invoke()
            coordinator.redraw()
        } else navigate(Page.HOME)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedX = event.x
                pressedY = event.y
            }
            MotionEvent.ACTION_UP -> {
                val next = Navigation.swipe(page, event.x - pressedX, event.y - pressedY, dp(46).toFloat())
                val left = maxOf(dp(20), root.paddingLeft, gestureInsetLeft)
                val right = maxOf(dp(20), root.paddingRight, gestureInsetRight)
                if (!editing && pressedX > left && pressedX < root.width - right && next != page) {
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    navigate(next)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun initialTiles() = listOf(Kind.CLOCK, Kind.CALENDAR, Kind.PEOPLE, Kind.PHOTOS,
        Kind.WEATHER, Kind.NOTIFICATIONS).fold(emptyList<Tile>()) { grid, kind ->
        TileGrid.place(grid, Tile(kind = kind, size = if (kind == Kind.PHOTOS) Size.WIDE else Size.MEDIUM))
    }

    private fun refreshApps() {
        val version = ++appReadVersion
        appReader.execute {
            val result = runCatching(drawer::read).getOrNull() ?: return@execute
            runOnUiThread {
                if (version != appReadVersion || !running) return@runOnUiThread
                apps = result
                if (page == Page.APPS && ::appList.isInitialized) fillApps(appsQuery) else render()
            }
        }
    }

    private fun refreshVisibleData() {
        data.refresh(tiles.mapTo(mutableSetOf(), Tile::kind), readablePhotos)
        if (tiles.any { it.kind == Kind.WEATHER }) weather.refresh()
    }

    private fun minute() {
        val current = System.currentTimeMillis() / 60_000
        val expired = data.appointments.firstOrNull()?.let { !it.allDay &&
            !TileTime.isUpcoming(it.end, java.time.Instant.now()) } == true
        if (lastCalendarMinute < 0 || expired || current - lastCalendarMinute >= 15 ||
            java.time.Instant.ofEpochMilli(lastCalendarMinute * 60_000)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate() != java.time.LocalDate.now()) {
            lastCalendarMinute = current
            refreshVisibleData()
        } else if (tiles.any { it.kind == Kind.WEATHER }) weather.refresh()
        coordinator.redraw()
    }

    private fun widgetProviderPackage(id: Int): String? =
        runCatching { widgetManager.getAppWidgetInfo(id)?.provider?.packageName }.getOrNull()

    private fun hasWidgetFromPackage(packageName: String): Boolean =
        WidgetProviderIdentity.hasProvider(tiles, packageName, ::widgetProviderPackage)

    private fun update(next: List<Tile>, restoredAppearance: JSONObject? = null) {
        // Validate only newly introduced host IDs. Existing layouts with multiple instances
        // remain untouched; this rule must never delete a widget the user already configured.
        val existingWidgetIds = tiles.mapNotNull { widgetId(it.app) }.toSet()
        val occupiedPackages = tiles.mapNotNull { widgetId(it.app)?.let(::widgetProviderPackage) }.toMutableSet()
        val addedWidgetIds = next.mapNotNull { widgetId(it.app) }.filterNot { it in existingWidgetIds }
        for (id in addedWidgetIds) {
            val packageName = widgetProviderPackage(id) ?: continue
            if (!occupiedPackages.add(packageName)) {
                toast("O Limiar permite apenas um widget por aplicativo")
                return
            }
        }
        val safeNext = WidgetIdentity.uniqueInstances(next)
        if (safeNext.size != next.size) toast("Uma instância de widget repetida foi removida do layout")
        if (safeNext == tiles && restoredAppearance == null) return
        val editor = prefs.edit().putString("tiles_previous", TileCodec.encode(tiles))
            .putString("tiles", TileCodec.encode(safeNext))
        if (restoredAppearance != null) editor.putString(PENDING_APPEARANCE_RESTORE, restoredAppearance.toString())
            .remove("photos")
        if (!editor.commit()) {
            toast("Falha ao salvar os blocos")
            return
        }
        val retainedWidgets = safeNext.mapNotNull { widgetId(it.app) }.toSet()
        for (id in tiles.mapNotNull { widgetId(it.app) }) if (id !in retainedWidgets)
            runCatching { widgetHost.deleteAppWidgetId(id) }
        val changedKinds = tiles.map(Tile::kind).toSet() != safeNext.map(Tile::kind).toSet()
        tiles = safeNext
        if (restoredAppearance != null) {
            recreate()
            return
        }
        if (changedKinds && running) refreshVisibleData()
        releaseUnusedImageAccess()
        render()
    }

    private fun navigate(next: Page) {
        if (page == next) return
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0)
        editing = false
        selectedTile = null
        page = next
        render()
    }

    private fun render() {
        coordinator.setVisible(emptySet())
        editPresentation = null
        backdropPresentation = null
        sharedPhotoLayer = null
        sharedPhotoController = null
        refreshWindowWallpaper()
        tileFaces = emptyList()
        homeAccentButtons.clear()
        appSearchField = null
        appMoreButton = null
        tileVisualStates.keys.retainAll(tiles.mapTo(mutableSetOf(), Tile::id))
        root.removeAllViews()
        body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        if (page == Page.HOME) renderGrid() else renderApps()
    }

    private fun renderGrid() {
        val container = FrameLayout(this)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        body.addView(scroll)
        scroll.addView(container, FrameLayout.LayoutParams(-1, -2))
        container.post {
            if (!container.isAttachedToWindow) return@post
            val inset = dp(12)
            val stride = (container.width - inset * 2).coerceAtLeast(6) / TileGrid.columns
            val gap = dp(5)
            val faces = mutableListOf<TileFace>()
            val widgetViews = mutableListOf<Pair<TileFace, View>>()
            val installed = apps.associateBy(InstalledApp::key)
            val bottom = tiles.maxOfOrNull { it.cell.row + it.size.height } ?: 1
            val renderedWidgetIds = mutableSetOf<Int>()
            val gridWidth = stride * TileGrid.columns
            val viewportHeight = scroll.height.coerceAtLeast(stride)
            // Keep the shared-photo crop anchored to the visible Home viewport.
            val gridHeight = boardHeightForViewport(viewportHeight, 0, stride)
            container.minimumHeight = maxOf(scroll.height, bottom * stride + dp(85))
            val photoLayer = SharedPhotoLayer(this) { uri, pixels -> data.image(uri, pixels) }
            sharedPhotoLayer = photoLayer
            container.addView(photoLayer, 0, FrameLayout.LayoutParams(-1, gridHeight))
            for (t in tiles) {
                val app = installed[t.app]
                val face = TileFace(this, t, data, weather, { readablePhotos },
                    if (t.app == LIMIAR_SETTINGS_KEY) appIconDisplay.settingsIcon()
                    else if (t.app == LIMIAR_UPDATES_KEY) getDrawable(R.drawable.limiar_updates)
                    else app?.let(::displayIcon), app?.component?.packageName,
                    app?.key?.substringBefore("|")?.toLongOrNull(), false, tileVisualStates.getOrPut(t.id) { TileVisualState(t.id) },
                    if (t.app == LIMIAR_UPDATES_KEY) ({ updates.state }) else null,
                    { appearance.iconStyle }) { editing }
                face.updateGlobalColor(appearance.tileColor)
                val params = FrameLayout.LayoutParams(t.size.width * stride - gap, t.size.height * stride - gap)
                params.leftMargin = inset + t.cell.column * stride
                params.topMargin = t.cell.row * stride
                face.setOnClickListener { val current = tiles.firstOrNull { it.id == t.id } ?: return@setOnClickListener
                    if (editing) {
                        if (selectedTile == null) {
                            selectedTile = current.id
                            editPresentation?.invoke()
                        } else if (selectedTile != current.id) goBack()
                    } else activate(current)
                }
                var anchorX = .5f
                var anchorY = .5f
                var downX = 0f
                var downY = 0f
                var moving = false
                face.setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            anchorX = (event.x / view.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            anchorY = (event.y / view.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            downX = event.rawX
                            downY = event.rawY
                            moving = false
                            if (editing && selectedTile == t.id) view.parent.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
                            if (editing && selectedTile == t.id && !moving &&
                                kotlin.math.hypot(event.rawX - downX, event.rawY - downY) > slop) {
                                view.cancelLongPress()
                                moving = face.startDragAndDrop(ClipData.newPlainText("tile", t.id),
                                    TileDragShadow(face, anchorX, anchorY), TileDrag(t.id, anchorX, anchorY), 0)
                                if (moving) view.isPressed = false
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            view.parent.requestDisallowInterceptTouchEvent(false)
                    }
                    moving
                }
                face.setOnLongClickListener {
                    editing = true
                    selectedTile = t.id
                    face.parent.requestDisallowInterceptTouchEvent(true)
                    editPresentation?.invoke()
                    coordinator.redraw()
                    true
                }
                container.addView(face, params)
                faces.add(face)
                val id = widgetId(t.app)
                if (id != null) {
                    if (!renderedWidgetIds.add(id)) {
                        android.util.Log.e("LimiarWidgets", "Duplicate AppWidgetHost ID $id; refusing a second host view")
                        showWidgetFallback(container, params, face, "Widget duplicado")
                    } else {
                        val info = runCatching { widgetManager.getAppWidgetInfo(id) }
                            .onFailure { android.util.Log.w("LimiarWidgets", "Widget provider lookup failed", it) }
                            .getOrNull()
                        if (info == null) {
                            showWidgetFallback(container, params, face, "Widget indisponível")
                        } else {
                            runCatching {
                                val hosted = widgetHost.createView(this, id, info)
                                val frame = WidgetTouchFrame(this) { face.performLongClick() }
                                frame.addView(hosted, FrameLayout.LayoutParams(-1, -1))
                                val widgetWidth = (params.width / resources.displayMetrics.density).toInt()
                                val widgetHeight = (params.height / resources.displayMetrics.density).toInt()
                                if (Build.VERSION.SDK_INT >= 31) {
                                    hosted.updateAppWidgetSize(Bundle(), listOf(android.util.SizeF(widgetWidth.toFloat(), widgetHeight.toFloat())))
                                } else {
                                    @Suppress("DEPRECATION")
                                    hosted.updateAppWidgetSize(null, widgetWidth, widgetHeight, widgetWidth, widgetHeight)
                                }
                                container.addView(frame, FrameLayout.LayoutParams(params))
                                widgetViews.add(face to frame)
                            }.onFailure {
                                android.util.Log.w("LimiarWidgets", "Widget view could not be attached", it)
                                showWidgetFallback(container, params, face, "Falha ao carregar widget")
                            }
                        }
                    }
                }
            }
            tileFaces = faces
            val widgetTileIds = tiles.filter { widgetId(it.app) != null }.mapTo(mutableSetOf(), Tile::id)
            val sharedPhotoUris = if (appearance.sharedPhotosEnabled) appearance.sharedPhotos.toList() else emptyList()
            var activeSharedPhotoUri = sharedPhotoUris.firstOrNull()
            val hasPhotoWindows = SharedPhotoGeometry.windows(
                tiles, stride, inset, gap, widgetTileIds
            ).isNotEmpty()
            fun updateSharedPhotoViewport(scrollY: Int) {
                val windows = SharedPhotoGeometry.windows(
                    tiles, stride, inset, gap, widgetTileIds, verticalOffset = scrollY
                )
                photoLayer.translationY = scrollY.toFloat()
                photoLayer.configure(
                    activeSharedPhotoUri, gridWidth, gridHeight, inset, windows
                )
            }
            updateSharedPhotoViewport(scroll.scrollY)
            val sharedPhotoConfigs = faces.asSequence()
                .filterNot { it.tile.id in widgetTileIds }
                .associate { face -> face.tile.id to (face.tile.motion ?: TileMotionConfig.automaticFor(face.tile)) }
            sharedPhotoController = if (sharedPhotoUris.isNotEmpty() &&
                hasPhotoWindows && sharedPhotoConfigs.isNotEmpty()) {
                SharedPhotoRoundController(
                    sharedPhotoConfigs, sharedPhotoUris.size, android.os.SystemClock.uptimeMillis()
                )
            } else null
            sharedPhotoController?.setPaused(
                motionShouldBePaused(), android.os.SystemClock.uptimeMillis()
            )
            var activeSharedPhotoIndex = -1
            faces.forEach { face ->
                face.setSharedPhotoFrameProvider(
                    provider = { now -> sharedPhotoController?.frame(face.tile.id, now) },
                    onDeferred = { now ->
                        sharedPhotoController?.deferForBudget(face.tile.id, now)
                    },
                    onApplied = { frame, now ->
                        sharedPhotoController?.markBudgetFrameApplied(face.tile.id, now, frame)
                        val roundActive = frame?.roundActive
                            ?: (sharedPhotoController?.isRoundActive(now) == true)
                        if (roundActive && frame != null && frame.phase == SharedPhotoPhase.ENTERING &&
                            frame.photoIndex != activeSharedPhotoIndex) {
                            activeSharedPhotoIndex = frame.photoIndex
                            activeSharedPhotoUri = sharedPhotoUris.getOrNull(frame.photoIndex)
                            updateSharedPhotoViewport(scroll.scrollY)
                            photoLayer.showPhoto()
                        } else if (!roundActive && activeSharedPhotoIndex >= 0) {
                            // Only an applied frame may expose or hide the global photo.
                            // This prevents the image from appearing behind a tile
                            // whose entrance is still waiting for an animation slot.
                            photoLayer.hidePhoto()
                            activeSharedPhotoIndex = -1
                        }
                    },
                    isBudgetBlocked = {
                        sharedPhotoController?.isBudgetBlocked(face.tile.id) == true
                    }
                )
            }
            backdropPresentation = { scrollY ->
                for (face in faces) {
                    val mode = appearance.mode(face.tile.id)
                    face.updateBackdrop(if (mode == BackdropMode.SOLID) null else TileBackdrop(
                        mode, appearance.opacity(face.tile.id), face.tile.cell.column * stride,
                        tileViewportTop(face.tile.cell.row, stride, scrollY), gridWidth, gridHeight
                    ) { boardPhotoUri?.let { data.image(it, 600) } })
                }
            }
            backdropPresentation?.invoke(scroll.scrollY)
            val homeActions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val add = button("Adicionar blocos") { if (editing) showHomeEditMenu() else addOptions() }.apply {
                textSize = 13f
                setPadding(dp(4), 0, dp(4), 0)
            }
            val addWidget = button("Adicionar widgets", ::chooseWidget).apply {
                textSize = 11f
                setPadding(dp(2), 0, dp(2), 0)
                contentDescription = "Adicionar widgets Android"
            }
            val opacity = button("Transparência") { chooseOpacity(null) }.apply {
                textSize = 11f
                setPadding(dp(2), 0, dp(2), 0)
                contentDescription = "Ajustar transparência global dos blocos"
            }
            add.textSize = 11f
            homeActions.addView(add, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginEnd = dp(3)
            })
            homeActions.addView(addWidget, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
            homeActions.addView(opacity, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(3)
            })
            container.addView(homeActions, FrameLayout.LayoutParams(-1, -2).apply {
                topMargin = bottom * stride + dp(8)
                leftMargin = inset
                rightMargin = inset
            })
            fun visible() {
                val viewport = Rect()
                if (!scroll.getGlobalVisibleRect(viewport)) {
                    coordinator.setVisible(emptySet())
                    sharedPhotoController?.updateParticipants(
                        emptyMap(), android.os.SystemClock.uptimeMillis()
                    )
                    return
                }
                val visibleFaces = faces.filterTo(linkedSetOf()) {
                    val r = Rect()
                    it.getGlobalVisibleRect(r) && Rect.intersects(viewport, r)
                }
                coordinator.setVisible(visibleFaces)
                val participants = visibleFaces.asSequence()
                    .filterNot { it.tile.id in widgetTileIds }
                    .associate { face -> face.tile.id to (face.tile.motion ?: TileMotionConfig.automaticFor(face.tile)) }
                sharedPhotoController?.updateParticipants(
                    participants, android.os.SystemClock.uptimeMillis()
                )
            }
            val controls = FrameLayout(this)
            val unpin = button("−") {
                selectedTile?.let { id -> update(tiles.filterNot { it.id == id }) }
            }.apply { contentDescription = "Desafixar bloco" }
            val color = button("◈") {
                tiles.firstOrNull { it.id == selectedTile }?.let(::chooseIndividualColor)
            }.apply { contentDescription = "Alterar cor individual" }
            val resize = button("↘") {
                tiles.firstOrNull { it.id == selectedTile }?.let(::chooseTileSize)
            }.apply { contentDescription = "Redimensionar bloco. Pressione e arraste para ajustar." }
            val corners = listOf(
                unpin to (Gravity.TOP or Gravity.LEFT),
                color to (Gravity.TOP or Gravity.RIGHT),
                resize to (Gravity.BOTTOM or Gravity.RIGHT)
            )
            for ((control, gravity) in corners) {
                control.minWidth = 0
                control.minimumWidth = 0
                control.minHeight = 0
                control.minimumHeight = 0
                control.setPadding(0, 0, 0, 0)
                control.setTextColor(Color.WHITE)
                control.setBackgroundColor(0xee202831.toInt())
                controls.addView(control, FrameLayout.LayoutParams(dp(48), dp(48), gravity))
            }
            val hint = View(this).apply {
                visibility = View.GONE
                background = appSearchOutline(controlAccent(), 2)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            container.addView(hint)
            container.addView(controls)
            fun positionControls() {
                val selected = faces.firstOrNull { it.tile.id == selectedTile } ?: return
                val tile = selected.tile
                val width = tile.size.width * stride - gap
                val height = tile.size.height * stride - gap
                val left = inset + tile.cell.column * stride
                val top = tile.cell.row * stride
                val previous = controls.layoutParams as? FrameLayout.LayoutParams
                if (previous?.leftMargin == left && previous.topMargin == top &&
                    previous.width == width && previous.height == height) return
                val size = minOf(dp(48), width / 3, height / 3).coerceAtLeast(1)
                for ((control, gravity) in corners) {
                    control.layoutParams = FrameLayout.LayoutParams(size, size, gravity)
                    control.textSize = if (size < dp(32)) 13f else 18f
                }
                controls.layoutParams = FrameLayout.LayoutParams(width, height).apply {
                    leftMargin = left
                    topMargin = top
                }
            }
            val applySelection = {
                val selected = faces.firstOrNull { it.tile.id == selectedTile }
                for (face in faces) face.alpha = if (editing && selected != null && face !== selected) .55f else 1f
                controls.visibility = if (editing && selected != null) View.VISIBLE else View.GONE
                add.text = if (editing) "Opções de edição" else "Adicionar blocos"
                for ((face, frame) in widgetViews) {
                    frame.visibility = if (editing) View.INVISIBLE else View.VISIBLE
                    face.visibility = if (editing) View.VISIBLE else View.INVISIBLE
                }
                if (editing && selected != null) positionControls()
            }
            editPresentation = applySelection
            applySelection()
            container.setOnClickListener { if (editing) goBack() }
            scroll.setOnScrollChangeListener { _, _, y, _, _ ->
                homeScroll = y
                updateSharedPhotoViewport(y)
                backdropPresentation?.invoke(y)
                if (editing && controls.visibility == View.VISIBLE) positionControls()
                visible()
            }
            visible()
            var resizeX = 0f
            var resizeY = 0f
            var resizeStarted = false
            resize.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        resizeX = event.rawX
                        resizeY = event.rawY
                        resizeStarted = false
                        view.parent.requestDisallowInterceptTouchEvent(true)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
                        if (kotlin.math.hypot(event.rawX - resizeX, event.rawY - resizeY) > slop) {
                            if (!resizeStarted) {
                                val id = selectedTile
                                if (id != null) {
                                    resizeStarted = view.startDragAndDrop(ClipData.newPlainText("tile-size", id),
                                        EmptyDragShadow(), TileDrag(id, 0f, 0f, resizing = true), 0)
                                    if (resizeStarted) {
                                        view.isPressed = false
                                        view.parent.requestDisallowInterceptTouchEvent(false)
                                    }
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        view.parent.requestDisallowInterceptTouchEvent(false)
                        if (!resizeStarted) view.performClick()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        view.parent.requestDisallowInterceptTouchEvent(false)
                        true
                    }
                    else -> true
                }
            }
            var shown: Pair<Cell, Size>? = null
            var pendingDrop: List<Tile>? = null
            fun proposal(event: DragEvent, drag: TileDrag, tile: Tile): Pair<Cell, Size> =
                if (drag.resizing) {
                    val info = widgetId(tile.app)?.let(widgetManager::getAppWidgetInfo)
                    val size = if (info == null) {
                        nearestTileSize(
                            (event.x - inset) / stride - tile.cell.column,
                            event.y / stride - tile.cell.row,
                            TileGrid.columns - tile.cell.column
                        )
                    } else {
                        nearestWidgetSize(
                            (event.x - inset) / stride - tile.cell.column,
                            event.y / stride - tile.cell.row,
                            widgetSizes(info, tile.size).filter {
                                it.width <= TileGrid.columns - tile.cell.column
                            }
                        ) ?: tile.size
                    }
                    tile.cell to size
                } else tileDestination((event.x - inset) / stride, event.y / stride,
                    drag.anchorX, drag.anchorY, tile.size) to tile.size
            fun clearDrag() {
                hint.visibility = View.GONE
                shown = null
                faces.forEach { it.visibility = View.VISIBLE }
                applySelection()
            }
            container.setOnDragListener { _, event ->
                val drag = event.localState as? TileDrag ?: return@setOnDragListener false
                val tile = tiles.firstOrNull { it.id == drag.id }
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> {
                        if (!editing || tile == null) return@setOnDragListener false
                        pendingDrop = null
                        controls.visibility = View.GONE
                        if (!drag.resizing) faces.firstOrNull { it.tile.id == drag.id }?.visibility = View.INVISIBLE
                        true
                    }
                    DragEvent.ACTION_DRAG_LOCATION -> {
                        if (tile == null) return@setOnDragListener false
                        val y = event.y - scroll.scrollY
                        if (y < dp(35)) scroll.scrollBy(0, -dp(10))
                        if (y > scroll.height - dp(35)) scroll.scrollBy(0, dp(10))
                        val destination = proposal(event, drag, tile)
                        if (destination != shown) {
                            shown = destination
                            val (cell, size) = destination
                            hint.layoutParams = FrameLayout.LayoutParams(size.width * stride - gap,
                                size.height * stride - gap).apply {
                                leftMargin = inset + cell.column * stride
                                topMargin = cell.row * stride
                            }
                            hint.alpha = if (TileGrid.fits(tiles, tile.copy(size = size), cell)) 1f else .4f
                            hint.visibility = View.VISIBLE
                        }
                        true
                    }
                    DragEvent.ACTION_DROP -> {
                        if (tile == null || !editing) return@setOnDragListener false
                        val (cell, size) = proposal(event, drag, tile)
                        pendingDrop = settleTileEdit(tiles, tile.copy(size = size), cell).takeIf { it != tiles }
                        hint.visibility = View.GONE
                        true
                    }
                    DragEvent.ACTION_DRAG_EXITED -> { hint.visibility = View.GONE; shown = null; true }
                    DragEvent.ACTION_DRAG_ENDED -> {
                        val next = pendingDrop
                        pendingDrop = null
                        if (event.result && next != null) container.post {
                            if (container.isAttachedToWindow && editing) update(next)
                            if (container.isAttachedToWindow) clearDrag()
                        } else clearDrag()
                        true
                    }
                    else -> true
                }
            }
            scroll.post { if (container.isAttachedToWindow) { scroll.scrollTo(0, homeScroll); visible() } }
        }
    }

    private fun showWidgetFallback(
        container: FrameLayout,
        params: FrameLayout.LayoutParams,
        face: TileFace,
        message: String
    ) {
        val fallback = FrameLayout(this).apply {
            setBackgroundColor(0xe61b1724.toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "$message. Toque para tentar novamente; pressione e segure para editar."
        }
        val label = TextView(this).apply {
            text = "$message\nToque para tentar novamente"
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        fallback.addView(label, FrameLayout.LayoutParams(-1, -1))
        fallback.setOnClickListener {
            if (page == Page.HOME) render()
        }
        fallback.setOnLongClickListener { face.performLongClick() }
        container.addView(fallback, FrameLayout.LayoutParams(params))
    }

    private fun renderApps() {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        body.addView(column)
        val searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val field = EditText(this).apply {
            hint = "Pesquisar aplicativos"
            isSingleLine = true
            setText(appsQuery)
            textSize = 17f
            minHeight = dp(48)
            setTextColor(Color.WHITE)
            setHintTextColor(0xffc1c7ce.toInt())
            background = appSearchBackground(controlAccent())
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
        }
        searchRow.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        val more = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = "⋯"
            setTextColor(controlAccent())
            contentDescription = "Mais opções da lista de aplicativos"
            textSize = 22f
            minWidth = dp(48)
            minimumWidth = dp(48)
            minHeight = dp(48)
            setPadding(0, 0, 0, 0)
            setOnClickListener { showAppListMenu(it) }
        }
        appSearchField = field
        appMoreButton = more
        searchRow.addView(more, LinearLayout.LayoutParams(-2, -2))
        column.addView(searchRow)
        appList = ListView(this).apply {
            itemsCanFocus = true
            divider = null
            isVerticalScrollBarEnabled = false
        }
        column.addView(appList, LinearLayout.LayoutParams(-1, 0, 1f))
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                appsQuery = s?.toString().orEmpty()
                fillApps(appsQuery)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        column.isFocusableInTouchMode = true
        column.requestFocus()
        appList.adapter = AppRowsAdapter()
        fillApps(appsQuery)
    }

    private fun controlAccent() = accentForeground(appearance.tileColor, 0xffa4f1e0.toInt())

    private fun appSearchBackground(accent: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), appSearchOutline(accent, 2))
        addState(intArrayOf(), appSearchOutline(0xff818a94.toInt(), 1))
    }

    private fun selectAppearanceColor(color: Int?) {
        val next = if (color == null) tiles else resetThemedTileColors(tiles)
        if (next != tiles && !prefs.edit()
                .putString("tiles_previous", TileCodec.encode(tiles))
                .putString("tiles", TileCodec.encode(next)).commit()) {
            toast("Falha ao salvar as cores dos blocos")
            return
        }
        tiles = next
        appearance.tileColor = color
        applyAppearance(color)
    }

    private fun applyAppearance(color: Int?) {
        val byId = tiles.associateBy(Tile::id)
        tileFaces.forEach { face ->
            byId[face.tile.id]?.let { face.updateGlobalColor(color, it.color) }
        }
        val accent = controlAccent()
        homeAccentButtons.forEach { it.setTextColor(accent) }
        appSearchField?.background = appSearchBackground(accent)
        appMoreButton?.setTextColor(accent)
        if (page == Page.APPS) (appList.adapter as? BaseAdapter)?.notifyDataSetChanged()
    }

    private fun appSearchOutline(color: Int, widthDp: Int) = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        setStroke(dp(widthDp), color)
    }

    private fun showAppListMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Início").setOnMenuItemClickListener { navigate(Page.HOME); true }
            menu.add("Letra").setOnMenuItemClickListener { jumpToLetter(); true }
            menu.add("Opções do launcher").setOnMenuItemClickListener { options(); true }
            show()
        }
    }

    private fun fillApps(query: String) {
        val results = AppSearch.filter(apps, query, InstalledApp::label)
        appRows = if (results.isEmpty()) listOf(DrawerRow.Empty) else buildList {
            for ((section, entries) in results.groupBy { AppSearch.section(it.label) }) {
                add(DrawerRow.Section(section))
                entries.forEach { add(DrawerRow.App(it)) }
            }
        }
        (appList.adapter as BaseAdapter).notifyDataSetChanged()
    }

    private inner class AppRowsAdapter : BaseAdapter() {
        override fun getCount() = appRows.size
        override fun getItem(position: Int) = appRows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 3
        override fun getItemViewType(position: Int) = when (appRows[position]) {
            is DrawerRow.Section -> 0
            is DrawerRow.App -> 1
            DrawerRow.Empty -> 2
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = getItem(position)) {
                is DrawerRow.Section -> ((convertView as? TextView) ?: label("", 20f).apply {
                    setPadding(dp(12), dp(12), 0, dp(6))
                    setOnClickListener { jumpToLetter() }
                }).apply {
                    text = row.letter
                    setTextColor(accentForeground(appearance.tileColor, 0xff75e1cb.toInt()))
                }
                DrawerRow.Empty -> convertView ?: label("Nenhum aplicativo encontrado", 17f)
                is DrawerRow.App -> {
                    val app = row.entry
                    val line = (convertView as? LinearLayout) ?: LinearLayout(this@LauncherActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        isFocusable = true
                        accessibilityDelegate = object : View.AccessibilityDelegate() {
                            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                                super.onInitializeAccessibilityNodeInfo(host, info)
                                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
                                info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                                    AccessibilityNodeInfo.ACTION_LONG_CLICK, "Abrir opções de fixação"))
                            }
                        }
                        setPadding(dp(10), 0, 0, 0)
                        addView(ImageView(this@LauncherActivity), LinearLayout.LayoutParams(dp(40), dp(40)))
                        addView(label("", 17f).apply { setPadding(dp(12), 0, 0, 0) },
                            LinearLayout.LayoutParams(0, dp(50), 1f))
                    }
                    (line.getChildAt(0) as ImageView).apply {
                        val iconSize = dp(if (appearance.iconStyle == AppIconStyle.MINIMAL) 46 else 40)
                        layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                        setBackgroundColor(appearance.tileColor ?: 0xff313c48.toInt())
                        setImageDrawable(displayIcon(app))
                    }
                    (line.getChildAt(1) as TextView).text = app.label
                    line.setOnClickListener { openApp(app.key) }
                    line.setOnLongClickListener {
                        showAppActions(app)
                        true
                    }
                    line.setOnKeyListener { view, keyCode, event ->
                        val menuKey = keyCode == KeyEvent.KEYCODE_MENU ||
                            (keyCode == KeyEvent.KEYCODE_F10 && event.isShiftPressed)
                        if (menuKey && event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                            view.performLongClick()
                        }
                        menuKey
                    }
                    line
                }
            }
    }

    private fun showAppActions(app: InstalledApp) {
        val pinned = tiles.firstOrNull { it.app == app.key }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        val inFolder = tiles.firstOrNull { tile -> tile.children.any { it.key == app.key } }
        if (pinned == null && inFolder == null) actions += "Fixar na tela inicial" to { pin(app) }
        else if (pinned != null) {
            actions += "Desafixar" to { update(tiles.filterNot { it.id == pinned.id }) }
            actions += "Editar" to { editTile(pinned) }
        } else if (inFolder != null) {
            actions += "Desafixar da pasta" to {
                update(tiles.mapNotNull { tile ->
                    if (tile.id != inFolder.id) tile else {
                        val remaining = tile.children.filterNot { it.key == app.key }
                        when (remaining.size) {
                            0 -> null
                            1 -> tile.copy(kind = Kind.APP, app = remaining.single().key,
                                title = remaining.single().label, children = emptyList())
                            else -> tile.copy(children = remaining)
                        }
                    }
                })
            }
        }
        if (app.key != LIMIAR_UPDATES_KEY) actions += "Escolher ícone" to { chooseAppIcon(app.key, app.label) }
        addSystemAppActions(actions, app)
        metroMenu(app.label, actions)
    }

    private fun addSystemAppActions(actions: MutableList<Pair<String, () -> Unit>>, app: InstalledApp) {
        if (app.key == LIMIAR_UPDATES_KEY) return
        actions += "Informações do aplicativo" to {
            runCatching {
                if (app.user == android.os.Process.myUserHandle()) startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.component.packageName, null)))
                else getSystemService(android.content.pm.LauncherApps::class.java)
                    .startAppDetailsActivity(app.component, app.user, null, null)
            }.onFailure { toast("Informações indisponíveis para este perfil") }
        }
        if (app.user == android.os.Process.myUserHandle()) actions += "Desinstalar" to {
            runCatching {
                startActivity(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.component.packageName, null)))
            }.onFailure { toast("Desinstalação indisponível") }
        }
    }

    private fun metroMenu(
        title: String,
        actions: List<Pair<String, () -> Unit>>,
        swatches: List<Int?> = emptyList()
    ) {
        val dialog = android.app.Dialog(this)
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            setBackgroundColor(0xff202831.toInt())
        }
        scroll.addView(list)
        list.addView(label(title, 23f).apply { setPadding(0, 0, 0, dp(12)); setAccessibilityHeading(true) })
        for ((index, item) in actions.withIndex()) {
            val (caption, action) = item
            list.addView(label(caption, 17f).apply {
                swatches.getOrNull(index)?.let { color ->
                    val sample = android.graphics.drawable.ColorDrawable(color)
                    sample.setBounds(0, 0, dp(28), dp(28))
                    setCompoundDrawablesRelative(sample, null, null, null)
                    compoundDrawablePadding = dp(12)
                }
                minHeight = dp(48)
                val style = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)
                setBackgroundResource(style.resourceId)
                isFocusable = true
                setOnClickListener { dialog.dismiss(); action() }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        dialog.setContentView(scroll)
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout((root.width - dp(48)).coerceAtLeast(dp(220)), -2)
    }

    private fun showHomeEditMenu() = metroMenu("Editar Início", buildList {
        tiles.firstOrNull { it.id == selectedTile }?.let { selected ->
            add("Opções avançadas do bloco" to { editTile(selected) })
        }
        add("Plano de fundo" to { showHomeBackgroundSettings() })
        add("Preferências do Limiar" to ::options)
        add("Concluir edição" to ::goBack)
    })

    private fun refreshWindowWallpaper() {
        // O fundo geral permanece em cor; as fotografias ficam somente nos blocos.
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        root.setBackgroundColor(if (appearance.lightTheme && appearance.backgroundColor == Color.BLACK)
            Color.WHITE else appearance.backgroundColor)
    }

    private fun refreshBackdrops() {
        releaseUnusedImageAccess()
        refreshWindowWallpaper()
        backdropPresentation?.invoke(homeScroll)
    }

    private fun setBackdrop(tileId: String?, mode: BackdropMode?) {
        if (tileId == null) appearance.applyHomeBackdrop(mode ?: BackdropMode.SOLID)
        else appearance.setMode(tileId, mode)
        refreshBackdrops()
    }

    private fun showBackdropOptions(tileId: String?) {
        if (tileId == null) {
            showHomeBackgroundSettings()
            return
        }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (tileId != null) actions += "Herdar aparência global" to { setBackdrop(tileId, null) }
        for (mode in BackdropMode.entries.filterNot { it == BackdropMode.FULL_SCREEN }) actions += mode.label to {
            if (mode == BackdropMode.PARTITIONED && boardPhotoUri == null) pickBoardPhoto(tileId, true)
            else setBackdrop(tileId, mode)
        }
        actions += "Escolher imagem de fundo" to { pickBoardPhoto(tileId, true) }
        // Animated shared-photo sequences are managed in Configurações > Blocos dinâmicos > Fotos > Mosaico.
        if (appearance.boardPhoto != null) actions += "Remover fotografia de fundo" to {
            appearance.boardPhoto = null
            refreshBackdrops()
        }
        metroMenu(if (tileId == null) "Plano de fundo" else "Aparência do bloco", actions)
    }

    private fun showHomeBackgroundSettings(openPhotosGallery: () -> Unit = { activate(Tile(kind = Kind.PHOTOS)) }) {
        if (pendingHomeBackgroundMode == null) pendingHomeBackgroundMode = appearance.homeBackdrop
        if (pendingHomeBackgroundPhoto == null) pendingHomeBackgroundPhoto = boardPhotoUri
        if (pendingHomeBackgroundOpacity == null) pendingHomeBackgroundOpacity = appearance.opacity()
        if (pendingHomeBackgroundColor == null) pendingHomeBackgroundColor = appearance.backgroundColor

        var selectedMode = pendingHomeBackgroundMode ?: BackdropMode.SOLID
        var selectedOpacity = pendingHomeBackgroundOpacity ?: appearance.opacity()
        var selectedColor = appearance.tileColor ?: 0xff0063b1.toInt()
        var selectedBackgroundColor = pendingHomeBackgroundColor ?: appearance.backgroundColor
        val dialog = android.app.Dialog(this, R.style.AppTheme)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(24))
            setBackgroundColor(if (appearance.lightTheme) Color.WHITE else Color.BLACK)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(if (appearance.lightTheme) Color.WHITE else Color.BLACK)
            setOnApplyWindowInsetsListener { view, insets ->
                if (appearance.lightTheme) applyDarkSystemIndicators(view) else applyLightSystemIndicators(view)
                val safe = launcherInsets(insets).safe
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        }
        scroll.addView(page)
        fun metroAction(title: String, click: () -> Unit) {
            page.addView(TextView(this).apply {
                text = title
                textSize = 19f
                setTextColor(if (appearance.lightTheme) 0xff171717.toInt() else Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(54)
                isFocusable = true
                val selectable = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
                setBackgroundResource(selectable.resourceId)
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        fun sectionTitle(value: String) {
            page.addView(label(value, 16f).apply {
                setTextColor(if (appearance.lightTheme) 0xff555555.toInt() else 0xffbdbdbd.toInt())
                setPadding(0, dp(18), 0, dp(6))
            })
        }
        metroAction("‹  Voltar") {
            pendingHomeBackgroundMode = null
            pendingHomeBackgroundPhoto = null
            pendingHomeBackgroundOpacity = null
            pendingHomeBackgroundColor = null
            pendingHomeBackgroundPhotoRemoved = false
            releaseUnusedImageAccess()
            dialog.dismiss()
        }
        page.addView(label("plano de fundo", 34f).apply {
            setTextColor(if (appearance.lightTheme) 0xff171717.toInt() else Color.WHITE)
            typeface = resources.getFont(R.font.selawik_light)
            setPadding(0, dp(10), 0, dp(14))
            setAccessibilityHeading(true)
        })
        val preview = HomeBackgroundPreviewView(this, selectedMode, {
            if (pendingHomeBackgroundPhotoRemoved) null
            else (pendingHomeBackgroundPhoto ?: boardPhotoUri)?.let { data.image(it, 900) }
        }, selectedOpacity, selectedColor,
            if (appearance.lightTheme && selectedBackgroundColor == Color.BLACK) Color.WHITE else selectedBackgroundColor
        ).also { homeBackgroundPreview = it }
        val previewFrame = android.widget.FrameLayout(this)
        previewFrame.addView(preview, android.widget.FrameLayout.LayoutParams(-1, -1))
        val animationPreview = SharedPhotoAnimationPreviewView(this) {
            appearance.sharedPhotos.firstOrNull()?.let(Uri::parse)?.let { data.image(it, 1200) }
        }.apply { visibility = View.GONE }
        page.addView(previewFrame, LinearLayout.LayoutParams(-1, dp(188)))

        sectionTitle("Aparência da tela inicial")
        val choices = homeBackdropChoices
        val group = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        val radios = choices.map { (_, title) ->
            android.widget.RadioButton(this).apply {
                id = View.generateViewId()
                text = title
                textSize = 16f
                setTextColor(if (appearance.lightTheme) 0xff171717.toInt() else Color.WHITE)
                buttonTintList = android.content.res.ColorStateList.valueOf(0xff60cdff.toInt())
                minHeight = dp(48)
            }.also(group::addView)
        }
        page.addView(group)
        sectionTitle("Cor do fundo")
        metroAction("Escolher cor do fundo") {
            showColorGrid("Cor do fundo", solidTileColors.map { it.name to it.argb },
                selectedBackgroundColor) { color ->
                selectedBackgroundColor = color ?: Color.BLACK
                pendingHomeBackgroundColor = selectedBackgroundColor
                preview.update(selectedMode, selectedOpacity, selectedColor,
                    if (appearance.lightTheme && selectedBackgroundColor == Color.BLACK) Color.WHITE else selectedBackgroundColor)
            }
        }
        metroAction("Restaurar fundo preto") {
            selectedBackgroundColor = Color.BLACK
            pendingHomeBackgroundColor = selectedBackgroundColor
            preview.update(selectedMode, selectedOpacity, selectedColor, selectedBackgroundColor)
        }

        sectionTitle("Fotografia")
        metroAction("Escolher fotografia") {
            selectedMode = BackdropMode.PARTITIONED
            pendingHomeBackgroundMode = selectedMode
            pendingHomeBackgroundOpacity = selectedOpacity
            pendingHomeBackgroundColor = selectedBackgroundColor
            pendingHomeBackgroundPhotoRemoved = false
            dialog.dismiss()
            pickHomeBackgroundPhoto()
        }
        if (pendingHomeBackgroundPhoto != null || boardPhotoUri != null) {
            metroAction("Remover fotografia salva") {
                pendingHomeBackgroundPhoto = null
                pendingHomeBackgroundPhotoRemoved = true
                selectedMode = BackdropMode.SOLID
                pendingHomeBackgroundMode = selectedMode
                group.check(radios.first().id)
                preview.update(selectedMode, selectedOpacity, selectedColor, selectedBackgroundColor)
            }
        }
        sectionTitle("Conteúdo dos blocos")
        metroAction("Fotos da galeria") {
            reopenHomeBackgroundAfterGallery = true
            dialog.dismiss()
            pickPhotos(null)
        }
        metroAction(if (appearance.sharedPhotosEnabled) "Usar modo clássico" else "Ativar Mosaico") {
            if (appearance.sharedPhotosEnabled) {
                appearance.sharedPhotosEnabled = false
                render()
                toast("Modo clássico ativado; fotos do Mosaico preservadas")
            } else if (appearance.sharedPhotos.isNotEmpty()) {
                appearance.sharedPhotosEnabled = true
                render()
                toast("Mosaico ativado")
            } else {
                toast("Selecione fotos para o Mosaico primeiro")
            }
        }
        metroAction("Selecionar fotos para o Mosaico") {
            reopenHomeBackgroundAfterMosaic = true
            pendingHomeBackgroundMode = selectedMode
            pendingHomeBackgroundOpacity = selectedOpacity
            pendingHomeBackgroundColor = selectedBackgroundColor
            dialog.dismiss()
            pickMosaicPhotos(reopenSettings = true)
        }
        metroAction("Pré-visualizar animação") {
            previewFrame.removeView(preview)
            previewFrame.addView(animationPreview, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        metroAction("Voltar à prévia de aparência") {
            previewFrame.removeView(animationPreview)
            previewFrame.addView(preview, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        if (appearance.sharedPhotos.isNotEmpty()) {
            metroAction("Limpar Mosaico") {
                appearance.sharedPhotos = emptyList()
                releaseUnusedImageAccess()
                render()
                previewFrame.removeView(animationPreview)
                if (preview.parent == null) previewFrame.addView(preview, android.widget.FrameLayout.LayoutParams(-1, -1))
                toast("Mosaico limpo")
            }
        }

        sectionTitle("Transparência automática dos blocos")
        val opacityLabel = label("$selectedOpacity%", 15f).apply {
            setTextColor(if (appearance.lightTheme) 0xff171717.toInt() else Color.WHITE)
        }
        page.addView(opacityLabel)
        val slider = android.widget.SeekBar(this).apply {
            max = 100
            progress = selectedOpacity
            isEnabled = selectedMode != BackdropMode.SOLID
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar, value: Int, fromUser: Boolean) {
                    selectedOpacity = value
                    pendingHomeBackgroundOpacity = value
                    opacityLabel.text = "$value%"
                    preview.update(selectedMode, value, selectedColor,
                        if (appearance.lightTheme && selectedBackgroundColor == Color.BLACK) Color.WHITE else selectedBackgroundColor)
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar) = Unit
                override fun onStopTrackingTouch(bar: android.widget.SeekBar) = Unit
            })
        }
        page.addView(slider)
        group.setOnCheckedChangeListener { _, checkedId ->
            val index = radios.indexOfFirst { it.id == checkedId }
            if (index >= 0) {
                selectedMode = choices[index].first
                pendingHomeBackgroundMode = selectedMode
                slider.isEnabled = selectedMode != BackdropMode.SOLID
                preview.update(selectedMode, selectedOpacity, selectedColor, selectedBackgroundColor)
            }
        }
        choices.indexOfFirst { it.first == selectedMode }.takeIf { it >= 0 }?.let { group.check(radios[it].id) }

        sectionTitle("Confirmar alterações")
        metroAction("Aplicar") {
            val photo = pendingHomeBackgroundPhoto ?: boardPhotoUri
            if (selectedMode in setOf(BackdropMode.PARTITIONED, BackdropMode.FULL_SCREEN) && photo == null) {
                toast("Escolha uma fotografia primeiro")
                pendingHomeBackgroundMode = selectedMode
                pendingHomeBackgroundOpacity = selectedOpacity
                dialog.dismiss()
                pickHomeBackgroundPhoto()
                return@metroAction
            }
            if (pendingHomeBackgroundPhotoRemoved) {
                appearance.boardPhoto = null
                boardPhotoUri = null
            } else pendingHomeBackgroundPhoto?.let {
                appearance.boardPhoto = it.toString()
                boardPhotoUri = it
            }
            appearance.backgroundColor = selectedBackgroundColor
            appearance.showSystemWallpaper = false
            appearance.applyHomeBackdrop(selectedMode)
            appearance.setOpacity(null, selectedOpacity)
            pendingHomeBackgroundMode = null
            pendingHomeBackgroundPhoto = null
            pendingHomeBackgroundOpacity = null
            pendingHomeBackgroundColor = null
            pendingHomeBackgroundPhotoRemoved = false
            releaseUnusedImageAccess()
            refreshBackdrops()
            coordinator.redraw()
            dialog.dismiss()
        }
        metroAction("Cancelar") {
            pendingHomeBackgroundMode = null
            pendingHomeBackgroundPhoto = null
            pendingHomeBackgroundOpacity = null
            pendingHomeBackgroundColor = null
            pendingHomeBackgroundPhotoRemoved = false
            releaseUnusedImageAccess()
            dialog.dismiss()
        }

        dialog.setContentView(scroll)
        dialog.setOnCancelListener {
            pendingHomeBackgroundMode = null
            pendingHomeBackgroundPhoto = null
            pendingHomeBackgroundOpacity = null
            pendingHomeBackgroundColor = null
            pendingHomeBackgroundPhotoRemoved = false
            releaseUnusedImageAccess()
        }
        dialog.setOnDismissListener {
            if (homeBackgroundPreview === preview) homeBackgroundPreview = null
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
        dialog.window?.setLayout(-1, -1)
        dialog.window?.let(::configureLauncherWindow)
        scroll.requestApplyInsets()
    }

    private fun showAdvancedHomeBackdropOptions() {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += "Cor do fundo" to {
            showColorGrid("Cor do fundo", solidTileColors.map { it.name to it.argb },
                appearance.backgroundColor) { color ->
                appearance.backgroundColor = color ?: Color.BLACK
                appearance.showSystemWallpaper = false
                appearance.applyHomeBackdrop(BackdropMode.SOLID)
                refreshWindowWallpaper()
            }
        }
        if (appearance.boardPhoto != null) actions += "Remover fotografia salva" to {
            appearance.boardPhoto = null
            appearance.applyHomeBackdrop(BackdropMode.SOLID)
            releaseUnusedImageAccess()
            refreshBackdrops()
        }
        actions += "Restaurar fundo preto" to {
            appearance.backgroundColor = Color.BLACK
            appearance.showSystemWallpaper = false
            appearance.applyHomeBackdrop(BackdropMode.SOLID)
            refreshBackdrops()
        }
        metroMenu("Outras opções de fundo", actions)
    }

    @Suppress("DEPRECATION")
    private fun pickHomeBackgroundPhoto() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        runCatching { startActivityForResult(intent, 46) }
            .onFailure {
                toast("Seletor de imagens indisponível")
                showHomeBackgroundSettings()
            }
    }

    private fun chooseOpacity(tileId: String?) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), 0, dp(18), 0) }
        val current = label("${appearance.opacity(tileId)}%", 17f)
        val slider = android.widget.SeekBar(this).apply {
            max = 100
            progress = appearance.opacity(tileId)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar, value: Int, fromUser: Boolean) {
                    current.text = "$value%"
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar) = Unit
                override fun onStopTrackingTouch(bar: android.widget.SeekBar) = Unit
            })
        }
        box.addView(current)
        box.addView(slider)
        val title = if (tileId == null) "Transparência global" else "Transparência do bloco"
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Aplicar") { _, _ -> appearance.setOpacity(tileId, slider.progress); refreshBackdrops() }
            .setNegativeButton("Cancelar", null)
        if (tileId != null) dialog.setNeutralButton("Usar transparência global") { _, _ ->
            appearance.setOpacity(tileId, null)
            refreshBackdrops()
        }
        dialog.show()
    }

    @Suppress("DEPRECATION")
    private fun pickMosaicPhotos(reopenSettings: Boolean = false) {
        reopenHomeBackgroundAfterMosaic = reopenSettings
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        runCatching { startActivityForResult(intent, 45) }
            .onFailure { toast("Seletor de imagens indisponível") }
    }

    @Suppress("DEPRECATION")
    private fun pickBoardPhoto(tileId: String?, enablePartition: Boolean) {
        pendingBoardPhotoTile = tileId
        forcePartitionOnPick = enablePartition
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 44)
        }.onFailure { toast("Seletor de imagens indisponível") }
    }

    private fun chooseWidget() {
        val profiles = getSystemService(android.os.UserManager::class.java)?.userProfiles
            .orEmpty().ifEmpty { listOf(android.os.Process.myUserHandle()) }
        val providers = profiles.flatMap { profile ->
            runCatching { widgetManager.getInstalledProvidersForProfile(profile) }
                .onFailure { android.util.Log.w("LimiarWidgets", "Provider discovery failed", it) }
                .getOrDefault(emptyList())
        }.distinctBy { it.provider to it.profile }.sortedBy { it.loadLabel(packageManager) }
        if (providers.isEmpty()) { toast("Nenhum widget Android disponível"); return }
        val availableProviders = providers.filterNot { hasWidgetFromPackage(it.provider.packageName) }
        if (availableProviders.isEmpty()) {
            toast("Você já adicionou um widget de cada aplicativo disponível")
            return
        }
        metroMenu("Adicionar widget", availableProviders.map { info ->
            info.loadLabel(packageManager) to { bindWidget(info) }
        })
    }

    @Suppress("DEPRECATION")
    private fun bindWidget(info: AppWidgetProviderInfo) {
        if (pendingWidget != AppWidgetManager.INVALID_APPWIDGET_ID) return
        if (hasWidgetFromPackage(info.provider.packageName)) {
            toast("O Limiar permite apenas um widget por aplicativo")
            return
        }
        runCatching {
            val id = widgetHost.allocateAppWidgetId()
            pendingWidget = id
            if (widgetManager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null))
                configureWidget()
            else startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile), 42)
        }.onFailure {
            android.util.Log.w("LimiarWidgets", "Widget binding failed", it)
            cancelWidget()
            toast("Vínculo do widget indisponível")
        }
    }

    private fun configureWidget() {
        val info = widgetManager.getAppWidgetInfo(pendingWidget)
        if (info == null) {
            cancelWidget()
            toast("O Android não confirmou o vínculo do widget")
            return
        }
        val optional = Build.VERSION.SDK_INT >= 31 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure == null || optional) finishWidget(info)
        else runCatching { widgetHost.startAppWidgetConfigureActivityForResult(this, pendingWidget, 0, 43, null) }
            .onFailure {
                android.util.Log.w("LimiarWidgets", "Provider configuration failed", it)
                cancelWidget()
                toast("Configuração do widget indisponível")
            }
    }

    private fun widgetSizes(info: AppWidgetProviderInfo, currentSize: Size? = null): List<Size> {
        val cellPixels = (root.width - root.paddingLeft - root.paddingRight - dp(24))
            .coerceAtLeast(TileGrid.columns) / TileGrid.columns
        return availableWidgetSizes(
            dp(info.minWidth), dp(info.minHeight),
            dp(info.minResizeWidth), dp(info.minResizeHeight),
            info.resizeMode, cellPixels, dp(5), currentSize
        )
    }

    private fun finishWidget(info: AppWidgetProviderInfo) {
        val id = pendingWidget
        if (hasWidgetFromPackage(info.provider.packageName)) {
            cancelWidget()
            toast("O Limiar permite apenas um widget por aplicativo")
            return
        }
        val size = widgetSizes(info).firstOrNull()
        if (size == null) {
            cancelWidget()
            toast("Este widget exige um tamanho maior que os blocos disponíveis")
            return
        }
        val tile = Tile(kind = Kind.APP, size = size, app = "widget:$id", title = info.loadLabel(packageManager))
        update(TileGrid.place(tiles, tile))
        if (tiles.any { it.app == tile.app }) pendingWidget = AppWidgetManager.INVALID_APPWIDGET_ID
        else {
            cancelWidget()
            toast("Não foi possível salvar o widget na grade")
        }
    }

    private fun cancelWidget() {
        if (pendingWidget != AppWidgetManager.INVALID_APPWIDGET_ID)
            runCatching { widgetHost.deleteAppWidgetId(pendingWidget) }
        pendingWidget = AppWidgetManager.INVALID_APPWIDGET_ID
    }

    private fun jumpToLetter() {
        val positions = appRows.mapIndexedNotNull { i, row -> (row as? DrawerRow.Section)?.let { i to it.letter } }
        if (positions.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Ir para").setItems(positions.map { it.second }.toTypedArray()) { _, i ->
            appList.setSelection(positions[i].first)
        }.show()
    }

    private fun displayIcon(app: InstalledApp) =
        if (app.key == LIMIAR_UPDATES_KEY) getDrawable(R.drawable.limiar_updates) else appIconDisplay.icon(app, appearance.iconStyle, appearance.customIcon(app.key))

    private fun chooseAppIcon(appKey: String, label: String) {
        val choices = listOf("Lumia automático" to null, "Ícone original Android" to AppIconStyle.ANDROID.name) +
            MetroSymbol.entries.map { it.label to it.name }
        val current = appearance.customIcon(appKey)
        choose("Ícone · $label", choices.map { (name, value) -> if (current == value) "✓  $name" else name }) { index ->
            appearance.setCustomIcon(appKey, choices[index].second)
            appearance.iconStyle = AppIconStyle.CUSTOM
            refreshIcons()
        }
    }

    private fun refreshIcons() {
        val installed = apps.associateBy(InstalledApp::key)
        tileFaces.forEach { face ->
            if (face.tile.kind == Kind.APP && face.tile.app !in setOf(LIMIAR_SETTINGS_KEY, LIMIAR_UPDATES_KEY))
                face.updateAppIcon(installed[face.tile.app]?.let(::displayIcon))
        }
        if (page == Page.APPS) (appList.adapter as? BaseAdapter)?.notifyDataSetChanged()
    }

    private fun pin(app: InstalledApp) {
        if (tiles.any { it.app == app.key || it.children.any { member -> member.key == app.key } }) {
            toast("Já está fixado")
            return
        }
        update(TileGrid.place(tiles, associateClockTile(Tile(kind = Kind.APP, title = app.label, app = app.key))))
        toast("Fixado em Início")
    }

    private fun selectHomeBackgroundColor() {
        showColorGrid("Cor do fundo", solidTileColors.map { it.name to it.argb }, appearance.backgroundColor) { color ->
            appearance.backgroundColor = color ?: Color.BLACK
            appearance.showSystemWallpaper = false
            appearance.applyHomeBackdrop(BackdropMode.SOLID)
            refreshWindowWallpaper()
        }
    }

    private fun options() {
        AppearanceSettings(this, appearance, ::selectAppearanceColor, ::refreshWindowWallpaper, ::startEditing,
            ::addOptions, ::pinSettings, ::requestHomeRole, ::aboutLauncher,
            { kind -> activate(Tile(kind = kind)) }, ::refreshIcons,
            { showHomeBackgroundSettings { activate(Tile(kind = Kind.PHOTOS)) } }, ::selectHomeBackgroundColor, { updates.show() }, ::showBackupOptions, ::applyThemePresetSelection).show()
    }

    private fun showMosaicAnimationPreview() {
        val uri = appearance.sharedPhotos.firstOrNull()?.let(Uri::parse)
        val dialog = android.app.Dialog(this, R.style.AppTheme)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            setBackgroundColor(if (appearance.lightTheme) Color.WHITE else Color.BLACK)
            setOnApplyWindowInsetsListener { view, insets ->
                if (appearance.lightTheme) applyDarkSystemIndicators(view) else applyLightSystemIndicators(view)
                val safe = launcherInsets(insets).safe
                view.setPadding(dp(16) + safe.left, dp(12) + safe.top,
                    dp(16) + safe.right, dp(16) + safe.bottom)
                insets
            }
        }
        page.addView(label("prévia da animação", 26f).apply {
            setTextColor(if (appearance.lightTheme) 0xff171717.toInt() else Color.WHITE)
            typeface = resources.getFont(R.font.selawik_light)
        })
        page.addView(label(if (uri == null) "Exemplo do mosaico compartilhado" else "A fotografia será revelada em uma única imagem contínua", 14f).apply {
            setTextColor(if (appearance.lightTheme) 0xff555555.toInt() else 0xffbdbdbd.toInt())
        })
        val preview = SharedPhotoAnimationPreviewView(this) {
            uri?.let { data.image(it, 1200) }
        }
        page.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        val close = button("Fechar") { dialog.dismiss() }
        page.addView(close)
        dialog.setOnDismissListener { homeAccentButtons.remove(close) }
        dialog.setContentView(page)
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(
            if (appearance.lightTheme) Color.WHITE else Color.BLACK
        ))
        dialog.window?.setLayout(-1, -1)
        dialog.window?.let(::configureLauncherWindow)
    }

    private fun clearSharedPhotos() {
        appearance.sharedPhotos = emptyList()
        releaseUnusedImageAccess()
        render()
    }

    private fun startEditing() {
        if (page != Page.HOME) navigate(Page.HOME)
        editing = true
        editPresentation?.invoke()
        coordinator.redraw()
    }

    private fun pinSettings() {
        if (tiles.any { it.app == LIMIAR_SETTINGS_KEY ||
                it.children.any { member -> member.key == LIMIAR_SETTINGS_KEY } }) {
            toast("Configurações já estão fixadas")
            return
        }
        update(TileGrid.place(tiles, Tile(kind = Kind.APP, app = LIMIAR_SETTINGS_KEY, title = LIMIAR_SETTINGS_TITLE)))
    }

    @Suppress("DEPRECATION")
    private fun requestHomeRole() {
        val manager = getSystemService(RoleManager::class.java)
        if (manager?.isRoleHeld(RoleManager.ROLE_HOME) == true) toast("Limiar já é a tela inicial")
        else if (manager?.isRoleAvailable(RoleManager.ROLE_HOME) == true)
            startActivityForResult(manager.createRequestRoleIntent(RoleManager.ROLE_HOME), 200)
        else startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
    }

    private fun showBackupOptions() {
        val detail = "O arquivo contém organização, cores e preferências visuais. Fotos, widgets, posição meteorológica e permissões devem ser configurados novamente."
        AlertDialog.Builder(this).setTitle("Cópia das personalizações").setMessage(detail)
            .setPositiveButton("Exportar") { _, _ -> pickBackup(true) }
            .setNeutralButton("Importar") { _, _ -> pickBackup(false) }
            .setNegativeButton("Cancelar", null).show()
    }

    @Suppress("DEPRECATION")
    private fun pickBackup(export: Boolean) {
        val intent = Intent(if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
        if (export) intent.putExtra(Intent.EXTRA_TITLE, "Limiar-personalizacoes.json")
        runCatching { startActivityForResult(intent, if (export) 90 else 91) }
            .onFailure { toast("Seletor de arquivos indisponível") }
    }

    private fun handleBackup(export: Boolean, uri: Uri) {
        if (export) {
            val text = LimiarBackup.encode(tiles, getSharedPreferences("limiar_appearance", MODE_PRIVATE).all)
            val result = runCatching {
                val bytes = text.toByteArray()
                require(bytes.size <= BACKUP_LIMIT)
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            }
            toast(if (result.isSuccess) "Cópia das personalizações salva" else "Não foi possível salvar a cópia")
            return
        }
        val restored = runCatching {
            val bytes = requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= BACKUP_LIMIT)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            require(bytes.size <= BACKUP_LIMIT)
            LimiarBackup.validate(bytes.toString(Charsets.UTF_8))
        }.getOrElse { toast("Cópia inválida ou incompatível"); return }
        AlertDialog.Builder(this).setTitle("Importar personalizações")
            .setMessage("A cópia substituirá o layout e as preferências visuais atuais.")
            .setPositiveButton("Importar") { _, _ ->
                // Reuse the normal tile update path to release removed widget bindings.
                update(TileCodec.decode(restored.first), restored.second)
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun aboutLauncher() {
        AlertDialog.Builder(this).setTitle("Limiar")
            .setMessage("Fotos, contatos, agenda e notificações são tratados no aparelho. O bloco Clima envia coordenadas escolhidas ou aproximadas ao Open-Meteo. A beta usa esse serviço para avaliação não comercial. Dados: Open-Meteo (CC BY 4.0), com temperaturas arredondadas.")
            .setNegativeButton("Licença dos dados") { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://creativecommons.org/licenses/by/4.0/"))) }
            }
            .setNeutralButton("Open-Meteo") { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open-meteo.com/"))) }
            }
            .setPositiveButton("Fechar", null).show()
    }

    private fun addOptions() {
        val kinds = Kind.entries.filter { it != Kind.APP && it != Kind.FOLDER }
        choose("Adicionar bloco", listOf("Aplicativo") + kinds.map(Kind::title)) {
            if (it == 0) navigate(Page.APPS) else update(TileGrid.place(tiles, Tile(kind = kinds[it - 1])))
        }
    }

    private fun chooseTileSize(tile: Tile) {
        val info = widgetId(tile.app)?.let(widgetManager::getAppWidgetInfo)
        val choices = info?.let {
            widgetSizes(it, tile.size).filter { size ->
                size.width <= TileGrid.columns - tile.cell.column
            }
        } ?: Size.entries
        if (choices.isEmpty()) {
            toast("Este widget não permite outro tamanho")
            return
        }
        choose("Tamanho", choices.map(Size::label)) { index ->
            update(TileGrid.place(tiles, tile.copy(size = choices[index]), tile.cell))
        }
    }

    private fun showColorGrid(title: String, choices: List<Pair<String, Int?>>, selected: Int?, pick: (Int?) -> Unit) {
        val dialog = android.app.Dialog(this)
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.BLACK) }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        panel.addView(label(title, 24f).apply { setAccessibilityHeading(true); setPadding(0, 0, 0, dp(12)) })
        panel.addView(MetroColorGrid(this, choices, selected) { color -> pick(color); dialog.dismiss() })
        scroll.addView(panel)
        dialog.setContentView(scroll)
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
        dialog.window?.setLayout((root.width - dp(32)).coerceAtLeast(dp(220)), -2)
    }

    private fun chooseIndividualColor(tile: Tile) {
        showColorGrid("Cor do bloco · ↺ herda a cor global", individualTileColors(tile.color), tile.color) { color ->
            val next = tiles.map { if (it.id == tile.id) it.copy(color = color) else it }
            if (next != tiles && prefs.edit().putString("tiles_previous", TileCodec.encode(tiles))
                    .putString("tiles", TileCodec.encode(next)).commit()) {
                tiles = next
                tileFaces.firstOrNull { it.tile.id == tile.id }?.updateGlobalColor(appearance.tileColor, color)
            } else if (next != tiles) toast("Falha ao salvar a cor do bloco")
        }
    }

    private fun applyThemePresetSelection(index: Int) {
        when (index) {
            0 -> applyThemePreset(null, Color.BLACK, BackdropMode.SOLID, 55, true)
            1 -> applyThemePreset(0xff0050ef.toInt(), Color.BLACK, BackdropMode.SOLID, 55, false)
            2 -> applyThemePreset(0xffaa00ff.toInt(), 0xff211631.toInt(), BackdropMode.TRANSPARENT, 55, false)
            3 -> {
                if (boardPhotoUri == null) pickBoardPhoto(null, true)
                else applyThemePreset(appearance.tileColor, Color.BLACK, BackdropMode.PARTITIONED, 55, false)
            }
        }
    }

    private fun applyThemePreset(color: Int?, background: Int, mode: BackdropMode, opacity: Int, systemWallpaper: Boolean) {
        appearance.tileColor = color
        appearance.backgroundColor = background
        appearance.applyHomeBackdrop(mode)
        appearance.setOpacity(null, opacity)
        appearance.showSystemWallpaper = false
        applyAppearance(color)
        refreshBackdrops()
        coordinator.redraw()
    }

    private fun editTile(tile: Tile) {
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "Redimensionar" to { chooseTileSize(tile) },
            "Mover por coordenadas" to { moveTile(tile) },
            "Cor do bloco" to { chooseIndividualColor(tile) },
            "Transparência do bloco" to { chooseOpacity(tile.id) },
            "Aparência do bloco" to { showBackdropOptions(tile.id) },
            "Escolher imagem" to { pickPhotos(tile.id) },
            "Remover imagem" to { replace(tile.copy(image = null)) },
            "Renomear" to { input("Nome do bloco", tile.title) { replace(tile.copy(title = it.take(60))) } },
            "Remover da tela inicial" to { update(tiles.filterNot { it.id == tile.id }) }
        )
        if (tile.app == LIMIAR_SETTINGS_KEY) actions.add(0, "Abrir configurações" to ::options)
        else if (tile.app == LIMIAR_UPDATES_KEY) actions.add(0, "Abrir atualizações" to updates::show)
        else tile.app?.takeIf { widgetId(it) == null }?.let { key -> actions.add(0, "Escolher ícone" to { chooseAppIcon(key, tile.title) }) }
        if (tile.kind == Kind.FOLDER) actions.add(0, "Editar pasta" to { folder(tile, true) })
        if (widgetId(tile.app) == null && (tile.kind == Kind.APP || tile.kind == Kind.FOLDER))
            actions.add(0, "Agrupar" to { groupTile(tile) })
        apps.firstOrNull { it.key == tile.app }?.let { addSystemAppActions(actions, it) }
        if (tile.kind in Kind.PEOPLE..Kind.WEATHER) actions.add(0, "Configurar bloco" to { activate(tile) })
        metroMenu(tile.title, actions)
    }

    private fun groupTile(tile: Tile) {
        val candidates = tiles.filter {
            it.id != tile.id && widgetId(it.app) == null && (it.kind == Kind.APP || (tile.kind == Kind.APP && it.kind == Kind.FOLDER))
        }
        if (candidates.isEmpty()) { toast("Fixe outro aplicativo para agrupar"); return }
        choose("Agrupar com", candidates.map(Tile::title)) { index ->
            val other = candidates[index]
            if (tile.kind == Kind.FOLDER) update(TileGrid.group(tiles, other, tile))
            else update(TileGrid.group(tiles, tile, other))
        }
    }

    private fun replace(tile: Tile) = update(tiles.map { if (it.id == tile.id) tile else it })

    private fun moveTile(tile: Tile) {
        input("Coluna (1–6), linha", "${tile.cell.column + 1}, ${tile.cell.row + 1}") { value ->
            val p = value.split(",").map { it.trim().toIntOrNull() }
            if (p.size != 2 || p.any { it == null }) { toast("Informe coluna e linha"); return@input }
            val x = p[0]!!
            val y = p[1]!!
            if (x !in 1..6 || y !in 1..10000) { toast("Coordenadas inválidas"); return@input }
            update(TileGrid.place(tiles, tile, Cell(x - 1, y - 1)))
        }
    }

    private fun folder(tile: Tile, edit: Boolean) {
        choose(tile.title, tile.children.map(FolderApp::label) + if (edit) emptyList() else listOf("Editar pasta")) { i ->
            if (i == tile.children.size) folder(tile, true)
            else {
                val member = tile.children[i]
                if (edit) AlertDialog.Builder(this).setTitle(member.label)
                    .setMessage("Mover este aplicativo para fora da pasta?")
                    .setPositiveButton("Mover") { _, _ -> update(TileGrid.removeFromFolder(tiles, tile, member.key)) }
                    .setNegativeButton("Cancelar", null).show()
                else openApp(member.key)
            }
        }
    }

    private fun activate(tile: Tile) {
        when (tile.kind) {
            Kind.APP -> openApp(tile.app)
            Kind.FOLDER -> folder(tile, false)
            Kind.PHOTOS -> choose("Fotos", listOf("Escolher fotos", "Limpar seleção")) {
                if (it == 0) pickPhotos(null) else setPhotos(emptyList())
            }
            Kind.PEOPLE -> permission(Manifest.permission.READ_CONTACTS, 31, "Contatos")
            Kind.CALENDAR -> permission(Manifest.permission.READ_CALENDAR, 32, "Calendário")
            Kind.NOTIFICATIONS -> AlertDialog.Builder(this).setTitle("Acesso a notificações")
                .setMessage("O bloco mostra contagens e apenas títulos públicos. O acesso pode ser revogado nas configurações.")
                .setPositiveButton("Abrir configurações") { _, _ -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                .setNegativeButton("Cancelar", null).show()
            Kind.WEATHER -> placeDialog()
            Kind.CLOCK -> {
                val linked = apps.firstOrNull { it.key == tile.app }
                if (linked != null && drawer.open(linked)) return
                val intent = Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                runCatching { startActivity(intent) }.onFailure { toast("Relógio do sistema indisponível") }
            }
        }
    }

    private fun permission(name: String, request: Int, title: String) {
        val already = data.allowed(name)
        AlertDialog.Builder(this).setTitle(title)
            .setMessage(if (already) "Acesso autorizado. Gerencie a permissão nas configurações do Android."
                else "O acesso será usado somente para exibir este conteúdo na tela inicial.")
            .setPositiveButton(if (already) "Configurações" else "Autorizar") { _, _ ->
                if (already) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                else requestPermissions(arrayOf(name), request)
            }.setNegativeButton("Cancelar", null).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 33 && data.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) useLocation()
        refreshVisibleData()
        coordinator.redraw()
    }

    private fun openApp(key: String?) {
        if (key == LIMIAR_UPDATES_KEY) { updates.show(); return }
        if (key == LIMIAR_SETTINGS_KEY) {
            options()
            return
        }
        val app = apps.firstOrNull { it.key == key }
        if (app == null || !drawer.open(app)) toast("Aplicativo indisponível neste perfil")
    }

    private fun pickPhotos(tileId: String?) {
        photoForTile = tileId
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, tileId == null)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        @Suppress("DEPRECATION")
        startActivityForResult(intent, 40)
    }

    @Deprecated("Framework result callback for the system document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, result: Intent?) {
        super.onActivityResult(requestCode, resultCode, result)
        if (requestCode == 90 || requestCode == 91) {
            if (resultCode == RESULT_OK) result?.data?.let { handleBackup(requestCode == 90, it) }
            return
        }
        if (requestCode == 42 || requestCode == 43) {
            val id = result?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingWidget) ?: pendingWidget
            if (id != pendingWidget || resultCode != RESULT_OK) {
                cancelWidget()
                toast(if (requestCode == 42) "Vínculo do widget cancelado" else "Configuração do widget cancelada")
            } else if (requestCode == 42) configureWidget()
            else {
                val info = widgetManager.getAppWidgetInfo(pendingWidget)
                if (info != null) finishWidget(info)
                else {
                    cancelWidget()
                    toast("O widget deixou de estar disponível")
                }
            }
            return
        }
        if (requestCode == 45) {
            if (resultCode == RESULT_OK && result != null) {
                val picked = result.clipData?.let { clips ->
                    (0 until minOf(clips.itemCount, 9)).map { clips.getItemAt(it).uri }
                } ?: listOfNotNull(result.data)
                val verified = picked.distinct().filter {
                    runCatching {
                        contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }.isSuccess
                }
                if (verified.isEmpty()) {
                    toast("As imagens selecionadas não estão disponíveis")
                } else {
                    appearance.sharedPhotos = verified.map(Uri::toString)
                    releaseUnusedImageAccess()
                    render()
                    toast("${verified.size} foto(s) adicionada(s) ao Mosaico")
                }
            }
            if (reopenHomeBackgroundAfterMosaic) {
                reopenHomeBackgroundAfterMosaic = false
                showHomeBackgroundSettings { activate(Tile(kind = Kind.PHOTOS)) }
            }
            return
        }
        if (requestCode == 46) {
            if (resultCode == RESULT_OK) {
                val uri = result?.data
                if (uri != null && runCatching {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }.isSuccess) {
                    pendingHomeBackgroundPhotoRemoved = false
                    pendingHomeBackgroundPhoto = uri
                } else if (uri != null) toast("A fotografia não está disponível")
            }
            showHomeBackgroundSettings { activate(Tile(kind = Kind.PHOTOS)) }
            return
        }
        if (requestCode == 44) {
            val uri = if (resultCode == RESULT_OK) result?.data else null
            if (uri != null) {
                val granted = runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isSuccess
                if (granted) {
                    appearance.boardPhoto = uri.toString()
                    if (forcePartitionOnPick) setBackdrop(pendingBoardPhotoTile, BackdropMode.PARTITIONED)
                    else refreshBackdrops()
                } else toast("A fotografia não está disponível")
            }
            pendingBoardPhotoTile = null
            forcePartitionOnPick = false
            return
        }
        if (requestCode != 40) return
        if (resultCode == RESULT_OK && result != null) {
            val limit = if (photoForTile == null) 9 else 1
            val picked = result.clipData?.let { clips -> (0 until minOf(clips.itemCount, limit)).map { clips.getItemAt(it).uri } }
                ?: listOfNotNull(result.data)
            val verified = picked.distinct().filter {
                runCatching {
                    contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isSuccess
            }
            if (verified.isEmpty()) toast("As imagens selecionadas não estão disponíveis")
            else {
                val custom = tiles.firstOrNull { it.id == photoForTile }
                if (custom != null) replace(custom.copy(image = verified.first().toString()))
                else if (photoForTile == null) setPhotos(verified)
            }
        }
        photoForTile = null
        if (reopenHomeBackgroundAfterGallery) {
            reopenHomeBackgroundAfterGallery = false
            showHomeBackgroundSettings { activate(Tile(kind = Kind.PHOTOS)) }
        }
    }

    private fun setPhotos(selection: List<Uri>) {
        photoSelection = selection
        prefs.edit().putString("photos", JSONArray(selection.map(Uri::toString)).toString()).apply()
        releaseUnusedImageAccess()
        if (running) refreshVisibleData()
        coordinator.redraw()
    }

    private fun releaseUnusedImageAccess() {
        val used = photoSelection.mapTo(mutableSetOf(), Uri::toString)
        tiles.mapNotNullTo(used, Tile::image)
        appearance.boardPhoto?.let(used::add)
        pendingHomeBackgroundPhoto?.toString()?.let(used::add)
        appearance.sharedPhotos.forEach(used::add)
        val permissions = contentResolver.persistedUriPermissions
        val readable = permissions.asSequence().filter { it.isReadPermission }.map { it.uri }.toSet()
        readablePhotos = photoSelection.filter { it in readable }
        boardPhotoUri = appearance.boardPhoto?.let(Uri::parse)?.takeIf { it in readable }
        for (permission in permissions) {
            if (permission.uri.toString() !in used && permission.isReadPermission) {
                runCatching {
                    contentResolver.releasePersistableUriPermission(permission.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }

    private fun placeDialog() {
        val places = listOf(WeatherPlace("São Paulo", -23.55, -46.63), WeatherPlace("Rio de Janeiro", -22.91, -43.17),
            WeatherPlace("Brasília", -15.79, -47.88), WeatherPlace("Lisboa", 38.72, -9.14))
        choose("Clima · Open-Meteo", places.map(WeatherPlace::label) +
            listOf("Inserir coordenadas", "Usar localização aproximada")) {
            if (it < places.size) weather.select(places[it])
            else if (it == places.size + 1) showLocationPrompt()
            else input("Latitude, longitude", weather.place?.key().orEmpty()) { raw ->
                val coords = raw.split(",").map { v -> v.trim().toDoubleOrNull() }
                if (coords.size == 2 && coords[0] != null && coords[1] != null &&
                    coords[0]!! in -90.0..90.0 && coords[1]!! in -180.0..180.0) {
                    weather.select(WeatherPlace("Local escolhido", coords[0]!!, coords[1]!!))
                } else toast("Coordenadas inválidas")
            }
        }
    }

    private fun showLocationPrompt() {
        AlertDialog.Builder(this).setTitle("Localização aproximada")
            .setMessage("Usar uma posição aproximada uma vez? As coordenadas arredondadas serão enviadas ao Open-Meteo para consultar a previsão.")
            .setPositiveButton("Usar localização") { _, _ ->
                if (data.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) useLocation()
                else requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 33)
            }.setNegativeButton("Cancelar", null).show()
    }

    @SuppressLint("MissingPermission")
    private fun useLocation() {
        if (!data.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) return
        val manager = getSystemService(LocationManager::class.java)
        if (manager == null || !manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            toast("Localização indisponível. Escolha uma cidade.")
            return
        }

        fun select(result: Location?) {
            if (result == null) {
                toast("Localização indisponível. Escolha uma cidade.")
                return
            }
            fun approximate(value: Double) = kotlin.math.round(value * 50) / 50
            weather.select(WeatherPlace("Local aproximado", approximate(result.latitude), approximate(result.longitude)))
        }

        runCatching {
            locationRequest?.cancel()
            if (Build.VERSION.SDK_INT >= 30) {
                val signal = CancellationSignal()
                locationRequest = signal
                manager.getCurrentLocation(LocationManager.NETWORK_PROVIDER, signal, mainExecutor) {
                    if (locationRequest == signal && running) select(it)
                    if (locationRequest == signal) locationRequest = null
                }
            } else select(manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
        }.onFailure { toast("Localização indisponível. Escolha uma cidade.") }
    }

    private fun choose(title: String, items: List<String>, choose: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray()) { _, index -> choose(index) }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun input(title: String, value: String, accept: (String) -> Unit) {
        val field = EditText(this).apply { setText(value); selectAll(); isSingleLine = true }
        AlertDialog.Builder(this).setTitle(title).setView(field).setPositiveButton("Salvar") { _, _ ->
            field.text.toString().trim().takeIf(String::isNotEmpty)?.let(accept)
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun label(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(Color.WHITE)
    }

    private fun button(value: String, action: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = value
        isAllCaps = false
        setTextColor(controlAccent())
        homeAccentButtons.add(this)
        setOnClickListener { action() }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
