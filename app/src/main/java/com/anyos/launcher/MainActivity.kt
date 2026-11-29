package com.anyos.launcher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity(), BackendManager.InstallListener {

    private lateinit var store: LibraryStore
    private lateinit var rootStack: FrameLayout
    private lateinit var backdrop: Ps5BackdropView
    private lateinit var foregroundLayer: LinearLayout
    private lateinit var topBarContainer: FrameLayout
    private lateinit var bodyContainer: FrameLayout
    private lateinit var modalOverlay: FrameLayout
    private lateinit var modalTitle: TextView
    private lateinit var modalStatus: TextView
    private lateinit var modalProgress: ProgressBar

    private var railScrollView: HorizontalScrollView? = null
    private val tileViewsById = mutableMapOf<String, View>()

    private val bgWorker = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var clockTextView: TextView? = null

    private lateinit var settings: SettingsStore

    private var tab = TAB_GAMES
    private var detailGameId: String? = null
    private var settingsPlatformId: String = "ps5"
    private var platformFilter: String? = null
    private var searchQuery: String = ""
    private var searchVisible: Boolean = false
    private var selectedId: String? = null

    private var pendingInstallPlatformId: String? = null
    private var pendingLaunchGameId: String? = null
    private var awaitingInstallPermission: Boolean = false
    private var artworkTargetGameId: String? = null
    private var artworkTargetIsHero: Boolean = false

    private val isLandscape: Boolean
        get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private val filteredGames: List<Game>
        get() {
            val q = searchQuery.trim().lowercase()
            return store.games.filter { g ->
                (platformFilter == null || g.platformId == platformFilter) &&
                    (q.isEmpty() || g.title.lowercase().contains(q) ||
                        Catalog.platform(g.platformId).name.lowercase().contains(q))
            }
        }

    private val selectedGame: Game?
        get() {
            val visible = filteredGames
            return visible.firstOrNull { it.id == selectedId } ?: visible.firstOrNull()
        }

    private val clockTicker = object : Runnable {
        override fun run() {
            clockTextView?.text = clockFormat.format(Date())
            uiHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LibraryStore(this)
        settings = SettingsStore(this)
        BackendManager.activeListener = this

        rootStack = FrameLayout(this).apply {
            setBackgroundColor(Palette.BG)
        }
        backdrop = Ps5BackdropView(this)
        rootStack.addView(
            backdrop,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        foregroundLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        topBarContainer = FrameLayout(this)
        bodyContainer = FrameLayout(this)
        foregroundLayer.addView(
            topBarContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        foregroundLayer.addView(
            bodyContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        rootStack.addView(
            foregroundLayer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        modalOverlay = buildModalOverlay()
        rootStack.addView(
            modalOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(rootStack)
        store.games.forEach { settings.bindGame(it.id, it.platformId) }
        render()

        // Background pass to populate icons for any older library entries
        bgWorker.execute {
            val refreshed = store.refreshMissingIcons()
            if (refreshed > 0) {
                uiHandler.post { if (!isFinishing) render() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        BackendManager.activeListener = this
        uiHandler.removeCallbacks(clockTicker)
        uiHandler.post(clockTicker)

        // Resume queued backend installation if user just granted unknown-sources permission
        val pendingPlatId = pendingInstallPlatformId
        if (awaitingInstallPermission && pendingPlatId != null && BackendManager.canRequestPackageInstalls(this)) {
            awaitingInstallPermission = false
            val plat = Catalog.platform(pendingPlatId)
            startBackendActivation(plat)
            return
        }

        // Or if the backend finished installing while AnyOS was paused, launch the queued game!
        val queuedGameId = pendingLaunchGameId
        if (queuedGameId != null && pendingPlatId != null) {
            val plat = Catalog.platform(pendingPlatId)
            if (Launcher.isInstalled(this, plat)) {
                hideModal()
                pendingInstallPlatformId = null
                pendingLaunchGameId = null
                val game = store.games.firstOrNull { it.id == queuedGameId }
                render()
                if (game != null) executeDirectLaunch(game, plat)
                return
            }
        }
        render()
    }

    override fun onPause() {
        uiHandler.removeCallbacks(clockTicker)
        super.onPause()
    }

    override fun onDestroy() {
        if (BackendManager.activeListener === this) {
            BackendManager.activeListener = null
        }
        bgWorker.shutdownNow()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    // --------------------------------------------------------- PS5 Top Bar & Shell

    private fun render() {
        updateBackdropForSelection()
        topBarContainer.removeAllViews()
        topBarContainer.addView(buildPs5TopBar())

        bodyContainer.removeAllViews()
        val content = when (tab) {
            TAB_GAMES -> ps5HomeScreen()
            TAB_LIBRARY -> libraryGridScreen()
            TAB_MEDIA -> storeScreen()
            TAB_CORES -> coresScreen()
            TAB_DETAIL -> gameDetailScreen()
            else -> settingsScreen()
        }
        bodyContainer.addView(content)
    }

    private fun updateBackdropForSelection() {
        val current = if (tab == TAB_DETAIL) detailGame else selectedGame
        if (current == null || (tab != TAB_GAMES && tab != TAB_DETAIL)) {
            backdrop.updateScene(null, Palette.PS5_BLUE, 0xFF132D6B.toInt())
            return
        }
        val platform = Catalog.platform(current.platformId)
        val art = IconExtractor.loadCachedOrDecode(this, current.heroUri, 1280)
            ?: IconExtractor.loadCachedOrDecode(this, current.iconUri, 640)
        backdrop.updateScene(art, platform.accent, platform.glowColor)
    }

    private fun buildPs5TopBar(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = dpi(if (isLandscape) 28 else 16)
            setPadding(hPad, dpi(14), hPad, dpi(6))
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Left PS5 switcher: Games | Media | Cores
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf(
            TAB_GAMES to "Games",
            TAB_MEDIA to "Media",
            TAB_CORES to "Cores"
        ).forEachIndexed { idx, (tabId, label) ->
            val active = (tab == tabId) || (tabId == TAB_GAMES && tab == TAB_LIBRARY)
            val tv = text(
                label,
                if (active) 20f else 17f,
                if (active) Color.WHITE else withAlpha(Color.WHITE, 125),
                bold = active,
                shadow = true
            ).apply {
                setPadding(
                    if (idx == 0) 0 else dpi(18),
                    dpi(6),
                    dpi(6),
                    dpi(6)
                )
                isClickable = true
                setOnClickListener {
                    tab = tabId
                    render()
                }
            }
            tabsRow.addView(tv)
        }
        bar.addView(tabsRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Right PS5 utility icons: Search, Add (+), Settings, Clock + Status dot
        val rightCluster = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun topIconButton(symbol: String, active: Boolean = false, onClick: () -> Unit): TextView =
            text(symbol, 15f, if (active) Color.WHITE else Palette.SUBTEXT, true).apply {
                gravity = Gravity.CENTER
                background = rounded(
                    if (active) Palette.PS5_BLUE else Palette.GLASS_SOFT,
                    999,
                    Palette.STROKE
                )
                val s = dpi(36)
                layoutParams = LinearLayout.LayoutParams(s, s).apply { rightMargin = dpi(8) }
                isClickable = true
                setOnClickListener { onClick() }
            }

        rightCluster.addView(topIconButton("⌕", searchVisible) {
            searchVisible = !searchVisible
            if (!searchVisible) searchQuery = ""
            if (tab != TAB_GAMES && tab != TAB_LIBRARY) tab = TAB_GAMES
            render()
        })
        rightCluster.addView(topIconButton("+") { showImportChooserDialog() })
        rightCluster.addView(topIconButton("⚙", tab == TAB_SETUP) {
            tab = if (tab == TAB_SETUP) TAB_GAMES else TAB_SETUP
            if (tab == TAB_SETUP) settingsPlatformId = platformFilter ?: settingsPlatformId
            render()
        })

        val clock = text(clockFormat.format(Date()), 15f, Palette.TEXT, true, shadow = true).apply {
            setPadding(dpi(6), 0, 0, 0)
        }
        clockTextView = clock
        rightCluster.addView(clock)

        bar.addView(rightCluster)
        outer.addView(bar)

        if (searchVisible) {
            val searchBox = EditText(this).apply {
                hint = "Search games or platforms…"
                setHintTextColor(Palette.MUTED)
                setTextColor(Palette.TEXT)
                textSize = 14f
                setText(searchQuery)
                setSingleLine(true)
                background = rounded(Palette.GLASS_SOLID, 999, Palette.STROKE_STRONG, 1f)
                setPadding(dpi(18), dpi(10), dpi(18), dpi(10))
                setSelection(text.length)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        searchQuery = s?.toString().orEmpty()
                        updateBackdropForSelection()
                        bodyContainer.removeAllViews()
                        bodyContainer.addView(if (tab == TAB_LIBRARY) libraryGridScreen() else ps5HomeScreen())
                    }
                })
            }
            val sbParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpi(10) }
            outer.addView(searchBox, sbParams)
        }

        return outer
    }

    // --------------------------------------------------------- PS5 Home Screen

    private fun ps5HomeScreen(): View {
        val hPad = dpi(if (isLandscape) 28 else 16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpi(4), 0, dpi(if (isLandscape) 18 else 22))
        }

        // 1. Compact Console Filter Strip (All, PS5, PS4, PC, iOS, X360, NSW)
        root.addView(buildPlatformFilterStrip(hPad))

        // 2. Signature PS5 Top Game Icon Rail (with rounded-square focus zoom + Game Library tile)
        root.addView(buildPs5GameRail(hPad))

        // 3. Hero Stage pushed smoothly toward lower half of screen like real PS5
        val visible = filteredGames
        val activeGame = selectedGame

        if (isLandscape) {
            val spacer = View(this)
            root.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))
            val stage = buildLandscapeHeroStage(activeGame, visible.isEmpty(), hPad)
            root.addView(stage)
        } else {
            val scrollContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(hPad, dpi(18), hPad, dpi(24))
            }
            scrollContent.addView(buildPortraitHeroStage(activeGame, visible.isEmpty()))
            val sv = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(scrollContent)
            }
            root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        return root
    }

    private fun buildPlatformFilterStrip(hPad: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(hPad, dpi(2), hPad, dpi(8))
        }

        fun filterChip(label: String, id: String?, accent: Int, count: Int) {
            val active = platformFilter == id
            val fullLabel = if (count > 0) "$label  $count" else label
            val chip = text(
                fullLabel,
                11f,
                if (active) Color.WHITE else Palette.SUBTEXT,
                bold = active
            ).apply {
                setPadding(dpi(12), dpi(6), dpi(12), dpi(6))
                background = if (active) {
                    rounded(accent, 999, Color.WHITE, 1f)
                } else {
                    rounded(withAlpha(Palette.GLASS_SOLID, 150), 999, Palette.STROKE)
                }
                isClickable = true
                setOnClickListener {
                    platformFilter = id
                    render()
                }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dpi(7) }
            row.addView(chip, lp)
        }

        filterChip("All", null, Palette.PS5_BLUE, store.games.size)
        Catalog.platforms.forEach { p ->
            val count = store.games.count { it.platformId == p.id }
            filterChip(p.shortBadge, p.id, p.accent, count)
        }

        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun buildPs5GameRail(hPad: Int): View {
        tileViewsById.clear()
        val games = filteredGames
        val active = selectedGame

        val activeSize = dpi(if (isLandscape) 92 else 80)
        val idleSize = dpi(if (isLandscape) 66 else 58)
        val activeRadius = if (isLandscape) 20 else 18
        val idleRadius = if (isLandscape) 15 else 14

        val railRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(hPad, dpi(4), hPad, dpi(8))
        }

        games.forEach { game ->
            val platform = Catalog.platform(game.platformId)
            val isSelected = game.id == active?.id
            val boxSize = if (isSelected) activeSize else idleSize
            val radius = if (isSelected) activeRadius else idleRadius

            val itemGroup = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
            }

            // Outer focus ring wrapper
            val ringPad = if (isSelected) dpi(4) else dpi(2)
            val ringWrap = FrameLayout(this).apply {
                setPadding(ringPad, ringPad, ringPad, ringPad)
                if (isSelected) {
                    background = ps5FocusFrame(radius, platform.accent)
                }
                isClickable = true
                setOnClickListener {
                    if (selectedId == game.id) {
                        playGame(game)
                    } else {
                        selectedId = game.id
                        render()
                    }
                }
                setOnLongClickListener {
                    selectedId = game.id
                    showGameOptionsDialog(game)
                    true
                }
            }

            val tileCard = FrameLayout(this).apply {
                background = rounded(Palette.GLASS_SOLID, radius, Palette.STROKE)
                clipRounded(radius)
                alpha = if (isSelected) 1f else 0.86f
            }

            tileCard.bindGameIconLayered(game, platform, 384)

            // Subtle console corner tag on unselected tiles (or top-right tag)
            val miniTag = text(platform.shortBadge, 8.5f, Color.WHITE, true).apply {
                background = rounded(withAlpha(platform.accent, 220), 6)
                setPadding(dpi(5), dpi(2), dpi(5), dpi(2))
            }
            tileCard.addView(
                miniTag,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                ).apply {
                    rightMargin = dpi(4)
                    bottomMargin = dpi(4)
                }
            )

            ringWrap.addView(tileCard, FrameLayout.LayoutParams(boxSize, boxSize))
            itemGroup.addView(ringWrap)

            // Signature PS5 inline label right next to the bottom-right of the selected tile!
            if (isSelected && isLandscape) {
                val inlineTitle = text(game.title, 13f, Palette.TEXT, true, shadow = true).apply {
                    maxLines = 1
                    maxWidth = dpi(190)
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dpi(8), 0, dpi(6), dpi(6))
                }
                itemGroup.addView(inlineTitle)
            }

            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = dpi(10)
            }
            railRow.addView(itemGroup, lp)
            tileViewsById[game.id] = itemGroup
        }

        // End-of-rail PS5 "Game Library" tile (always visible just like PS5!)
        val libWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val libTile = FrameLayout(this).apply {
            background = rounded(Palette.GLASS, idleRadius, Palette.STROKE_STRONG, 1f)
            isClickable = true
            setOnClickListener {
                tab = TAB_LIBRARY
                render()
            }
        }
        libTile.addView(
            LibraryGridIconView(this),
            FrameLayout.LayoutParams(idleSize, idleSize)
        )
        libWrap.addView(libTile, LinearLayout.LayoutParams(idleSize, idleSize))
        libWrap.addView(
            text("Library", 10f, Palette.SUBTEXT, true, shadow = true).apply {
                setPadding(0, dpi(4), 0, 0)
            }
        )
        railRow.addView(
            libWrap,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpi(2) }
        )

        val hsv = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(railRow)
        }
        railScrollView = hsv

        active?.let { sel ->
            hsv.post {
                val v = tileViewsById[sel.id] ?: return@post
                val targetX = (v.left - dpi(48)).coerceAtLeast(0)
                hsv.smoothScrollTo(targetX, 0)
            }
        }
        return hsv
    }

    private fun buildLandscapeHeroStage(game: Game?, isEmpty: Boolean, hPad: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(hPad, dpi(8), hPad, dpi(4))
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        if (game == null || isEmpty) {
            leftCol.addView(buildEmptyHeroPrompt())
            row.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
            val rightSpacer = buildQuickCoresSummaryCard()
            row.addView(
                rightSpacer,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f).apply {
                    leftMargin = dpi(22)
                }
            )
            return row
        }

        val platform = Catalog.platform(game.platformId)
        populateHeroLeftDetails(leftCol, game, platform)
        row.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f))

        val rightCard = buildSelectedCoreActivityCard(game, platform)
        row.addView(
            rightCard,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f).apply {
                leftMargin = dpi(24)
            }
        )
        return row
    }

    private fun buildPortraitHeroStage(game: Game?, isEmpty: Boolean): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        if (game == null || isEmpty) {
            col.addView(buildEmptyHeroPrompt())
            col.addView(buildQuickCoresSummaryCard().apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpi(16) }
            })
            return col
        }

        val platform = Catalog.platform(game.platformId)

        // Large hero cover preview for portrait clarity
        val coverRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpi(6), 0, dpi(14))
        }
        val coverFrame = FrameLayout(this).apply {
            background = rounded(Palette.GLASS_SOLID, 22, platform.accent, 1.5f)
            clipRounded(22)
        }
        val coverImg = ImageView(this)
        coverImg.bindGameIcon(game, platform, 512)
        coverFrame.addView(coverImg, FrameLayout.LayoutParams(dpi(108), dpi(108)))
        coverRow.addView(coverFrame)

        val metaBeside = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(16), 0, 0, 0)
        }
        metaBeside.addView(buildPlatformStatusBadge(platform))
        metaBeside.addView(
            text(game.title, 24f, Color.WHITE, true, shadow = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpi(8), 0, dpi(4))
            }
        )
        val subLine = buildList {
            add(platform.name)
            add(Catalog.formatSize(game.sizeBytes))
            game.titleId?.let { add(it) }
        }.joinToString("  •  ")
        metaBeside.addView(text(subLine, 12f, Palette.SUBTEXT, shadow = true))
        coverRow.addView(metaBeside, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(coverRow)

        col.addView(buildPlayAndOptionsRow(game, platform))

        val coreCard = buildSelectedCoreActivityCard(game, platform)
        col.addView(
            coreCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpi(18) }
        )
        return col
    }

    private fun populateHeroLeftDetails(col: LinearLayout, game: Game, platform: Platform) {
        col.addView(buildPlatformStatusBadge(platform))
        col.addView(
            text(game.title, 32f, Color.WHITE, true, shadow = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpi(10), 0, dpi(6))
            }
        )
        val details = buildList {
            add(platform.name)
            add("via ${platform.backend}")
            add(Catalog.formatSize(game.sizeBytes))
            game.titleId?.let { add(it) }
        }.joinToString("   •   ")
        col.addView(text(details, 12.5f, Palette.SUBTEXT, shadow = true).apply {
            setPadding(0, 0, 0, dpi(18))
        })

        col.addView(buildPlayAndOptionsRow(game, platform))
    }

    private fun buildPlatformStatusBadge(platform: Platform): View {
        val state = BackendManager.state(this, platform)
        val (dotColor, stateText) = when (state) {
            BackendManager.CoreState.ACTIVE -> Palette.GOOD to "${platform.backend} • READY"
            BackendManager.CoreState.UPDATE_READY -> Palette.WARN to "${platform.backend} • UPDATE BUILT-IN"
            BackendManager.CoreState.BUNDLED_READY -> Palette.PS5_ICE to "${platform.backend} • BUILT-IN CORE"
            BackendManager.CoreState.EXTERNAL_ONLY -> Palette.WARN to "${platform.backend} • DOWNLOAD CORE"
        }

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(withAlpha(Palette.GLASS_SOLID, 210), 999, withAlpha(platform.accent, 180), 1f)
            setPadding(dpi(10), dpi(5), dpi(12), dpi(5))
        }
        val tag = text(platform.shortBadge, 10f, Color.WHITE, true).apply {
            background = rounded(platform.accent, 999)
            setPadding(dpi(7), dpi(2), dpi(7), dpi(2))
        }
        pill.addView(tag)
        val dot = View(this).apply {
            background = rounded(dotColor, 999)
        }
        pill.addView(dot, LinearLayout.LayoutParams(dpi(7), dpi(7)).apply {
            leftMargin = dpi(9)
            rightMargin = dpi(6)
        })
        pill.addView(text(stateText, 11f, Palette.TEXT, true))
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pill)
        }
    }

    private fun buildPlayAndOptionsRow(game: Game, platform: Platform): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val state = BackendManager.state(this, platform)
        val playLabel = when (state) {
            BackendManager.CoreState.ACTIVE, BackendManager.CoreState.UPDATE_READY -> "Play Game"
            BackendManager.CoreState.BUNDLED_READY -> "Play Game  (Activate Core)"
            BackendManager.CoreState.EXTERNAL_ONLY -> "Play Game"
        }

        val playBtn = ps5PillButton(playLabel, primaryWhite = true) {
            playGame(game)
        }.apply {
            minWidth = dpi(188)
        }
        row.addView(playBtn)

        // Iconic PS5 circular "•••" Options button
        val moreBtn = text("•••", 15f, Palette.TEXT, true).apply {
            gravity = Gravity.CENTER
            background = rounded(Palette.GLASS_SOFT, 999, Palette.STROKE_STRONG, 1f)
            val s = dpi(44)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { leftMargin = dpi(12) }
            isClickable = true
            isFocusable = true
            setOnClickListener { openGameDetail(game) }
        }
        row.addView(moreBtn)

        // Prominent main-menu Settings entry (per-platform configuration).
        val settingsBtn = text("⚙", 16f, Palette.TEXT, true).apply {
            gravity = Gravity.CENTER
            background = rounded(Palette.GLASS_SOFT, 999, Palette.STROKE_STRONG, 1f)
            val s = dpi(44)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { leftMargin = dpi(10) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                tab = TAB_SETUP
                settingsPlatformId = platform.id
                render()
            }
        }
        row.addView(settingsBtn)

        return row
    }

    /** Right-hand frosted PS5 Activity / Backend Card on the home screen. */
    private fun buildSelectedCoreActivityCard(game: Game, platform: Platform): View {
        val card = glassCard(radiusDp = 20, padDp = 16)
        val state = BackendManager.state(this, platform)
        val bundled = BackendManager.bundledInfo(this, platform.id)
        val installedVer = BackendManager.installedVersion(this, platform)

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            text("INTEGRATED BACKEND", 10f, Palette.PS5_ICE, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val statusBadge = when (state) {
            BackendManager.CoreState.ACTIVE -> "ACTIVE" to Palette.GOOD
            BackendManager.CoreState.UPDATE_READY -> "UPDATE READY" to Palette.WARN
            BackendManager.CoreState.BUNDLED_READY -> "BUILT-IN APK" to Palette.PS5_ICE
            BackendManager.CoreState.EXTERNAL_ONLY -> "NOT STAGED" to Palette.BAD
        }
        topRow.addView(text(statusBadge.first, 10f, statusBadge.second, true))
        card.addView(topRow)

        card.addView(
            text(platform.backend, 17f, Color.WHITE, true).apply {
                setPadding(0, dpi(6), 0, dpi(2))
            }
        )

        val verInfo = when {
            installedVer != null -> "Installed v${installedVer.first}"
            bundled != null -> "Bundled v${bundled.versionName} (${Catalog.formatSize(bundled.sizeBytes)} offline)"
            else -> "Source: ${platform.sourceDir}"
        }
        card.addView(text(verInfo, 11f, Palette.MUTED))

        val pathLine = game.realPath ?: game.uri
        card.addView(
            text(pathLine, 10.5f, Palette.SUBTEXT).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                setPadding(0, dpi(8), 0, dpi(12))
            }
        )

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        if (state == BackendManager.CoreState.ACTIVE || state == BackendManager.CoreState.UPDATE_READY) {
            btnRow.addView(
                ps5PillButton("Core Menu", primaryWhite = false) {
                    Launcher.openBackendSettings(this, platform)
                }
            )
        } else if (state == BackendManager.CoreState.BUNDLED_READY) {
            btnRow.addView(
                ps5PillButton("Activate Offline Core", primaryWhite = false, accentOverride = platform.accent) {
                    requestAndActivateCore(platform, queuedGame = null)
                }
            )
        }
        val changePlat = ps5PillButton("Platform: ${platform.shortBadge}", primaryWhite = false) {
            showPlatformPickerDialog(game)
        }
        btnRow.addView(
            changePlat,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dpi(8) }
        )
        card.addView(btnRow)
        return card
    }

    private fun buildEmptyHeroPrompt(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = if (store.games.isEmpty()) "Welcome to AnyOS" else "No matching games"
        val body = if (store.games.isEmpty()) {
            "Add your games folder or single ROM/.ipa/.exe files. AnyOS extracts game icons automatically " +
                "and launches PS5, PS4, PC, iOS, Xbox 360 and Switch titles straight through its 6 built-in backends."
        } else {
            "No games matched the active platform filter or search query."
        }
        col.addView(text("PS5 UNIFIED CONSOLE FRONTEND", 11f, Palette.PS5_ICE, true))
        col.addView(text(title, 30f, Color.WHITE, true, shadow = true).apply {
            setPadding(0, dpi(6), 0, dpi(8))
        })
        col.addView(text(body, 13f, Palette.SUBTEXT, shadow = true).apply {
            setPadding(0, 0, 0, dpi(18))
        })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(ps5PillButton("Import Games Folder", primaryWhite = true) { pickFolder() })
        actions.addView(
            ps5PillButton("Add Game File", primaryWhite = false) { pickSingleGameFile() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dpi(10) }
        )
        actions.addView(
            ps5PillButton("⚙ Settings", primaryWhite = false) {
                tab = TAB_SETUP
                render()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dpi(10) }
        )
        col.addView(actions)
        return col
    }

    private fun buildQuickCoresSummaryCard(): View {
        val card = glassCard(radiusDp = 20, padDp = 16)
        val activeCount = Catalog.platforms.count { Launcher.isInstalled(this, it) }
        val bundledCount = Catalog.platforms.count { BackendManager.hasBundledApk(this, it) }
        card.addView(text("BUILT-IN EMULATOR CORES", 10f, Palette.PS5_ICE, true))
        card.addView(
            text("$activeCount / ${Catalog.platforms.size} Cores Active on Device", 16f, Color.WHITE, true).apply {
                setPadding(0, dpi(6), 0, dpi(4))
            }
        )
        val sub = if (bundledCount > 0) {
            "$bundledCount backend APKs bundled inside AnyOS for instant offline activation."
        } else {
            "PS5 • PS4 • PC • iOS • Xbox 360 • Switch integrated in backends/."
        }
        card.addView(text(sub, 11.5f, Palette.MUTED).apply { setPadding(0, 0, 0, dpi(12)) })
        card.addView(ps5PillButton("Manage Cores", primaryWhite = false) {
            tab = TAB_CORES
            render()
        })
        return card
    }

    // --------------------------------------------------------- Full Game Library Grid

    private fun libraryGridScreen(): View {
        val hPad = dpi(if (isLandscape) 28 else 16)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dpi(8), hPad, dpi(28))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            text("Game Library  (${filteredGames.size})", 26f, Color.WHITE, true, shadow = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(ps5PillButton("+ Add Games", primaryWhite = true) { showImportChooserDialog() })
        col.addView(header)

        col.addView(buildPlatformFilterStrip(0).apply {
            setPadding(0, dpi(10), 0, dpi(14))
        })

        val games = filteredGames
        if (games.isEmpty()) {
            col.addView(glassCard().apply { addView(buildEmptyHeroPrompt()) })
            return ScrollView(this).apply { addView(col) }
        }

        val cols = if (isLandscape) 4 else 2
        games.chunked(cols).forEach { rowGames ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until cols) {
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) leftMargin = dpi(10)
                }
                val game = rowGames.getOrNull(i)
                if (game != null) {
                    row.addView(buildLibraryGridCard(game), lp)
                } else {
                    row.addView(View(this), lp)
                }
            }
            col.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpi(12) }
            )
        }
        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
    }

    private fun buildLibraryGridCard(game: Game): View {
        val platform = Catalog.platform(game.platformId)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Palette.GLASS, 18, Palette.STROKE)
            setPadding(dpi(8), dpi(8), dpi(8), dpi(12))
            isClickable = true
            setOnClickListener { openGameDetail(game) }
            setOnLongClickListener {
                showGameOptionsDialog(game)
                true
            }
        }
        val artWrap = FrameLayout(this).apply {
            background = rounded(Palette.GLASS_SOLID, 14)
            clipRounded(14)
        }
        artWrap.bindGameIconLayered(game, platform, 512)
        val badge = text(platform.shortBadge, 9.5f, Color.WHITE, true).apply {
            background = rounded(withAlpha(platform.accent, 230), 8)
            setPadding(dpi(7), dpi(3), dpi(7), dpi(3))
        }
        artWrap.addView(
            badge,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                leftMargin = dpi(6)
                topMargin = dpi(6)
            }
        )
        card.addView(
            artWrap,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpi(136)
            )
        )

        card.addView(
            text(game.title, 13.5f, Color.WHITE, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dpi(2), dpi(9), dpi(2), dpi(2))
            }
        )
        card.addView(
            text("${platform.backend}  •  ${Catalog.formatSize(game.sizeBytes)}", 10.5f, Palette.MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dpi(2), 0, dpi(2), 0)
            }
        )
        return card
    }

    // --------------------------------------------------------- Media / Store Tab

    private fun storeScreen(): View {
        val hPad = dpi(if (isLandscape) 28 else 16)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dpi(8), hPad, dpi(28))
        }
        col.addView(text("Media & Official Stores", 26f, Color.WHITE, true, shadow = true))
        col.addView(
            text(
                "Official publisher store pages. AnyOS never hosts or mirrors copyrighted game files.",
                12.5f,
                Palette.SUBTEXT
            ).apply { setPadding(0, dpi(4), 0, dpi(16)) }
        )

        Catalog.store.forEach { item ->
            val platform = Catalog.platform(item.platformId)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(Palette.GLASS, 18, Palette.STROKE)
                setPadding(dpi(14), dpi(12), dpi(14), dpi(12))
            }
            val badge = text(platform.shortBadge, 11f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = rounded(platform.accent, 12)
            }
            card.addView(badge, LinearLayout.LayoutParams(dpi(52), dpi(52)))

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpi(14), 0, dpi(10), 0)
            }
            info.addView(text(item.title, 15f, Color.WHITE, true))
            info.addView(text("${platform.name}  •  ${item.note}", 11f, Palette.MUTED))
            card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(ps5PillButton("Open", primaryWhite = true) { Launcher.openStore(this, item.url) })

            col.addView(
                card,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpi(10) }
            )
        }
        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
    }

    // --------------------------------------------------------- Integrated Cores Tab

    private fun coresScreen(): View {
        val hPad = dpi(if (isLandscape) 28 else 16)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dpi(8), hPad, dpi(28))
        }
        col.addView(text("Integrated Emulator Backends", 26f, Color.WHITE, true, shadow = true))
        col.addView(
            text(
                "All 6 console & OS emulator repositories live inside AnyOS and ship built-in so " +
                    "games boot straight into their native runtime offline.",
                12.5f,
                Palette.SUBTEXT
            ).apply { setPadding(0, dpi(4), 0, dpi(16)) }
        )

        Catalog.platforms.forEach { platform ->
            val state = BackendManager.state(this, platform)
            val bundled = BackendManager.bundledInfo(this, platform.id)
            val installedVer = BackendManager.installedVersion(this, platform)
            val installedPkg = BackendManager.findInstalledPackage(this, platform)

            val card = glassCard(radiusDp = 20, padDp = 16)

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val badge = text(platform.shortBadge, 11f, Color.WHITE, true).apply {
                background = rounded(platform.accent, 8)
                setPadding(dpi(8), dpi(4), dpi(8), dpi(4))
            }
            top.addView(badge)
            top.addView(
                text("  ${platform.name}  —  ${platform.backend}", 16.5f, Color.WHITE, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val (statusLabel, statusColor) = when (state) {
                BackendManager.CoreState.ACTIVE -> "ACTIVE" to Palette.GOOD
                BackendManager.CoreState.UPDATE_READY -> "UPDATE BUILT-IN" to Palette.WARN
                BackendManager.CoreState.BUNDLED_READY -> "BUILT-IN (OFFLINE)" to Palette.PS5_ICE
                BackendManager.CoreState.EXTERNAL_ONLY -> "EXTERNAL" to Palette.WARN
            }
            top.addView(text(statusLabel, 10.5f, statusColor, true))
            card.addView(top)

            val metaParts = mutableListOf<String>()
            metaParts.add("Repo path: ${platform.sourceDir}")
            if (installedPkg != null && installedVer != null) {
                metaParts.add("Active: $installedPkg (v${installedVer.first})")
            } else if (bundled != null) {
                metaParts.add("Bundled: ${bundled.packageName} v${bundled.versionName} (${Catalog.formatSize(bundled.sizeBytes)})")
            } else {
                metaParts.add("Package: ${platform.defaultPackageName}")
            }
            card.addView(
                text(metaParts.joinToString("   •   "), 11f, Palette.PS5_ICE).apply {
                    setPadding(0, dpi(8), 0, dpi(4))
                }
            )
            card.addView(text("Formats: ${platform.formatsHint}", 11.5f, Palette.SUBTEXT))
            card.addView(
                text(platform.requirements, 11f, Palette.MUTED).apply {
                    setPadding(0, dpi(4), 0, dpi(12))
                }
            )

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            when (state) {
                BackendManager.CoreState.ACTIVE -> {
                    actions.addView(ps5PillButton("Open Core UI", primaryWhite = true) {
                        Launcher.openBackendSettings(this, platform)
                    })
                    if (BackendManager.hasBundledApk(this, platform)) {
                        actions.addView(
                            ps5PillButton("Reinstall Built-in", primaryWhite = false) {
                                requestAndActivateCore(platform, queuedGame = null)
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { leftMargin = dpi(8) }
                        )
                    }
                }
                BackendManager.CoreState.UPDATE_READY -> {
                    actions.addView(
                        ps5PillButton("Update Built-in Core", primaryWhite = true) {
                            requestAndActivateCore(platform, queuedGame = null)
                        }
                    )
                    actions.addView(
                        ps5PillButton("Open Core UI", primaryWhite = false) {
                            Launcher.openBackendSettings(this, platform)
                        },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { leftMargin = dpi(8) }
                    )
                }
                BackendManager.CoreState.BUNDLED_READY -> {
                    actions.addView(
                        ps5PillButton("Activate Built-in Core", primaryWhite = true) {
                            requestAndActivateCore(platform, queuedGame = null)
                        }
                    )
                }
                BackendManager.CoreState.EXTERNAL_ONLY -> {
                    actions.addView(
                        ps5PillButton("Download Release", primaryWhite = true) {
                            Launcher.openStore(this, "${platform.repo}/releases")
                        }
                    )
                }
            }
            actions.addView(
                ps5PillButton("GitHub", primaryWhite = false) {
                    Launcher.openStore(this, platform.repo)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dpi(8) }
            )
            card.addView(actions)

            col.addView(
                card,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpi(12) }
            )
        }
        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
    }

    // --------------------------------------------------------- Setup & Settings Tab

    // --------------------------------------------------------- Game Detail & Per-Game Config

    private val detailGame: Game?
        get() = detailGameId?.let { id -> store.games.firstOrNull { it.id == id } }

    private fun openGameDetail(game: Game) {
        detailGameId = game.id
        selectedId = game.id
        settings.bindGame(game.id, game.platformId)
        tab = TAB_DETAIL
        render()
    }

    private fun formatLabel(game: Game): String {
        val source = game.realPath ?: game.uri
        if (game.isDirectory) return "Game Folder"
        val ext = source.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "ipa" -> "iOS App Package (.ipa)"
            "app" -> "iOS App Bundle (.app)"
            "nsp" -> "Switch NSP"
            "xci" -> "Switch XCI"
            "nro" -> "Switch NRO"
            "nup" -> "Switch 2 NUP"
            "exefs" -> "Switch 2 ExeFS"
            "pkg" -> "PlayStation PKG"
            "iso" -> "Disc Image (.iso)"
            "xex" -> "Xbox 360 Executable (.xex)"
            "exe" -> "Windows Executable (.exe)"
            "msi" -> "Windows Installer (.msi)"
            "bat" -> "Windows Batch (.bat)"
            "" -> "Mounted Container"
            else -> ".${ext} file"
        }
    }

    private fun buildMetaChip(label: String, value: String, accent: Int): View {
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(withAlpha(Palette.GLASS_SOLID, 205), 14, withAlpha(accent, 110), 1f)
            setPadding(dpi(12), dpi(8), dpi(12), dpi(8))
        }
        chip.addView(text(label.uppercase(), 9f, withAlpha(Palette.PS5_ICE, 235), true))
        chip.addView(
            text(value, 13f, Color.WHITE, true).apply {
                setPadding(0, dpi(3), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        return chip
    }

    /**
     * One configurable option row. [overridden] marks a per-game override that shadows
     * the platform default; tapping the value pill opens the option chooser.
     */
    private fun buildSettingRow(
        spec: SettingSpec,
        currentLabel: String,
        overridden: Boolean,
        accent: Int,
        footer: String? = null,
        onChoose: () -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(withAlpha(Palette.GLASS_SOLID, 190), 16, Palette.STROKE, 1f)
            setPadding(dpi(14), dpi(11), dpi(14), dpi(11))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            text(spec.label, 13.5f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (overridden) {
            titleRow.addView(
                text("CUSTOM", 8.5f, Color.WHITE, true).apply {
                    background = rounded(withAlpha(accent, 225), 999)
                    setPadding(dpi(7), dpi(2), dpi(7), dpi(2))
                }
            )
        }
        row.addView(titleRow)
        row.addView(
            text(footer ?: spec.detail, 10.5f, Palette.MUTED).apply {
                setPadding(0, dpi(3), 0, dpi(8))
            }
        )
        row.addView(
            text("${currentLabel}  ▾", 12.5f, Palette.TEXT, true).apply {
                gravity = Gravity.CENTER
                background = rounded(withAlpha(accent, 200), 999, Palette.STROKE, 1f)
                setPadding(dpi(16), dpi(8), dpi(16), dpi(8))
                isClickable = true
                isFocusable = true
                setOnClickListener { onChoose() }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return row
    }

    private fun chooseGameSetting(game: Game, platform: Platform, spec: SettingSpec) {
        val platformDefaultLabel = spec.displayFor(settings.platformWire(platform.id, spec.key))
        val labels = spec.values.map { display ->
            if (display == platformDefaultLabel) "$display   (platform default)" else display
        } + "Follow platform default"
        AlertDialog.Builder(this)
            .setTitle(spec.label)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < spec.values.size) {
                    settings.setGameOverride(game.id, platform.id, spec.key, spec.values[which])
                } else {
                    settings.clearGameOverride(game.id, spec.key)
                }
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun choosePlatformSetting(platform: Platform, spec: SettingSpec) {
        val labels = spec.values.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("${platform.name} · ${spec.label}")
            .setItems(labels) { _, which ->
                settings.setPlatformValue(platform.id, spec.key, spec.values[which])
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun gameDetailScreen(): View {
        val hPad = dpi(if (isLandscape) 28 else 16)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dpi(6), hPad, dpi(28))
        }
        val game = detailGame
        if (game == null) {
            col.addView(glassCard().apply { addView(text("This game is no longer in the library.", 14f, Palette.TEXT, true)) })
            return ScrollView(this).apply { addView(col) }
        }
        val platform = Catalog.platform(game.platformId)
        val state = BackendManager.state(this, platform)
        val bundled = BackendManager.bundledInfo(this, platform.id)
        val installed = BackendManager.installedVersion(this, platform)
        val overrideCount = settings.overrideCount(game.id, platform.id)

        // Back / title row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            ps5PillButton("‹ Library", primaryWhite = false) {
                tab = TAB_LIBRARY
                render()
            }
        )
        header.addView(
            text("GAME DETAILS", 10.5f, Palette.PS5_ICE, true).apply {
                setPadding(dpi(14), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(
            ps5PillButton("⚙ Platform Settings", primaryWhite = false) {
                tab = TAB_SETUP
                settingsPlatformId = platform.id
                render()
            }
        )
        col.addView(header)

        // Hero: sharp icon + platform / format / size / status
        val hero = LinearLayout(this).apply {
            orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(0, dpi(16), 0, dpi(4))
        }
        val artSize = dpi(if (isLandscape) 190 else 132)
        val artWrap = FrameLayout(this).apply {
            background = rounded(withAlpha(platform.accent, 55), 22, withAlpha(platform.accent, 190), 1.4f)
            clipRounded(22)
            setPadding(dpi(8), dpi(8), dpi(8), dpi(8))
        }
        val art = ImageView(this)
        art.bindGameArtwork(game, platform, 640, crisp = true)
        artWrap.addView(art, FrameLayout.LayoutParams(artSize, artSize))
        hero.addView(artWrap)

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (isLandscape) setPadding(dpi(20), 0, 0, 0) else setPadding(0, dpi(14), 0, 0)
        }
        info.addView(buildPlatformStatusBadge(platform))
        info.addView(
            text(game.title, 30f, Color.WHITE, true, shadow = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpi(8), 0, dpi(10))
            }
        )

        // Platform / format / size / core chips — "what platform is this game on?"
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = listOf(
            Triple("Platform", platform.name, platform.accent),
            Triple("Backend Core", platform.backend, platform.accent),
            Triple("Format", formatLabel(game), Palette.PS5_BLUE),
            Triple("Size", Catalog.formatSize(game.sizeBytes), Palette.PS5_BLUE)
        )
        chips.forEachIndexed { idx, (label, value, accent) ->
            chipRow.addView(
                buildMetaChip(label, value, accent),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = dpi(7)
                }
            )
        }
        info.addView(chipRow)

        val stateLabel = when (state) {
            BackendManager.CoreState.ACTIVE -> "Core active${installed?.let { " · v${it.first}" } ?: ""}"
            BackendManager.CoreState.UPDATE_READY -> "Bundled update ready"
            BackendManager.CoreState.BUNDLED_READY -> "Built-in core ready to activate offline"
            BackendManager.CoreState.EXTERNAL_ONLY -> "Core not installed yet"
        }
        info.addView(
            text(
                "$stateLabel${bundled?.let { " · ${Catalog.formatSize(it.sizeBytes)} embedded" } ?: ""}",
                11f,
                when (state) {
                    BackendManager.CoreState.ACTIVE -> Palette.GOOD
                    BackendManager.CoreState.EXTERNAL_ONLY -> Palette.WARN
                    else -> Palette.PS5_ICE
                }
            ).apply { setPadding(0, dpi(10), 0, dpi(6)) }
        )
        info.addView(
            text(game.realPath ?: game.uri, 10.5f, Palette.MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }
        )
        hero.addView(
            info,
            if (isLandscape) {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            } else {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
        )
        col.addView(hero)

        // Per-game configuration
        val configHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpi(20), 0, 0)
        }
        configHeader.addView(
            text("PER-GAME CONFIG", 11f, Palette.PS5_ICE, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (overrideCount > 0) {
            configHeader.addView(
                text("$overrideCount override${if (overrideCount == 1) "" else "s"}", 10.5f, withAlpha(platform.accent, 240), true)
            )
        }
        col.addView(configHeader)
        col.addView(
            text(
                "These values apply to ${game.title} only and override the ${platform.name} platform defaults.",
                11f,
                Palette.MUTED
            ).apply { setPadding(0, dpi(4), 0, dpi(12)) }
        )

        PlatformSettings.specs(platform.id).forEach { spec ->
            val overridden = settings.hasOverride(game.id, spec.key)
            val current = settings.effectiveDisplay(game.id, platform.id, spec.key)
            val defaultLabel = spec.displayFor(settings.platformWire(platform.id, spec.key))
            col.addView(
                buildSettingRow(
                    spec = spec,
                    currentLabel = current,
                    overridden = overridden,
                    accent = platform.accent,
                    footer = if (overridden) "Overrides platform default: $defaultLabel" else spec.detail,
                    onChoose = { chooseGameSetting(game, platform, spec) }
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpi(8) }
            )
        }

        // Actions
        val actions = LinearLayout(this).apply {
            orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(0, dpi(14), 0, 0)
        }
        val playLabel = when (state) {
            BackendManager.CoreState.ACTIVE, BackendManager.CoreState.UPDATE_READY -> "▶  Play ${game.title}"
            BackendManager.CoreState.BUNDLED_READY -> "▶  Play  (Activate Core)"
            BackendManager.CoreState.EXTERNAL_ONLY -> "▶  Play  (Download Core)"
        }
        val playBtn = ps5PillButton(playLabel, primaryWhite = true) { playGame(game) }.apply {
            minWidth = dpi(230)
        }
        actions.addView(playBtn)
        if (overrideCount > 0) {
            actions.addView(
                ps5PillButton("Reset Per-Game Config", primaryWhite = false) {
                    settings.clearGameOverrides(game.id, platform.id)
                    render()
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (isLandscape) leftMargin = dpi(10) else topMargin = dpi(10) }
            )
        }
        if (state == BackendManager.CoreState.ACTIVE || state == BackendManager.CoreState.UPDATE_READY) {
            actions.addView(
                ps5PillButton("Open ${platform.backend} Menu", primaryWhite = false) {
                    Launcher.openBackendSettings(this, platform)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (isLandscape) leftMargin = dpi(10) else topMargin = dpi(10) }
            )
        }
        col.addView(actions)

        // Secondary maintenance actions
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpi(14), 0, 0)
        }
        tools.addView(ps5PillButton("Change Platform", primaryWhite = false) { showPlatformPickerDialog(game) })
        tools.addView(
            ps5PillButton("•••  More", primaryWhite = false) { showGameOptionsDialog(game) },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dpi(8) }
        )
        col.addView(tools)

        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
    }

    // --------------------------------------------------------- Settings (per-platform panels)

    private fun settingsScreen(): View {
        val hPad = dpi(if (isLandscape) 28 else 16)
        val platform = Catalog.platform(settingsPlatformId)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dpi(6), hPad, dpi(28))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            text("Settings", 26f, Color.WHITE, true, shadow = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(ps5PillButton("‹ Back to PS5 Home", primaryWhite = false) {
            store.markSetupDone()
            tab = TAB_GAMES
            render()
        })
        col.addView(header)
        col.addView(
            text(
                "Per-platform configuration for all 6 integrated backends. Each game can override " +
                    "these defaults on its own Game Details screen.",
                12f,
                Palette.SUBTEXT
            ).apply { setPadding(0, dpi(4), 0, dpi(14)) }
        )

        // Platform selector
        val selector = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        Catalog.platforms.forEachIndexed { idx, p ->
            val active = p.id == platform.id
            selector.addView(
                text(p.shortBadge, 11.5f, if (active) Color.WHITE else Palette.SUBTEXT, bold = active).apply {
                    gravity = Gravity.CENTER
                    background = if (active) rounded(p.accent, 999, Color.WHITE, 1f)
                    else rounded(withAlpha(Palette.GLASS_SOLID, 160), 999, Palette.STROKE)
                    setPadding(dpi(14), dpi(8), dpi(14), dpi(8))
                    isClickable = true
                    setOnClickListener {
                        settingsPlatformId = p.id
                        render()
                    }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = dpi(6)
                }
            )
        }
        col.addView(selector)

        // Platform panel
        val panel = glassCard(radiusDp = 20, padDp = 16).apply {
            setPadding(dpi(16), dpi(16), dpi(16), dpi(16))
        }
        panel.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }.also { row ->
                row.addView(
                    text(platform.shortBadge, 10.5f, Color.WHITE, true).apply {
                        background = rounded(platform.accent, 999)
                        setPadding(dpi(9), dpi(3), dpi(9), dpi(3))
                    }
                )
                row.addView(
                    text("  ${platform.name}  ·  ${platform.backend}", 16f, Color.WHITE, true),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
                row.addView(
                    text(
                        when (BackendManager.state(this, platform)) {
                            BackendManager.CoreState.ACTIVE -> "ACTIVE"
                            BackendManager.CoreState.UPDATE_READY -> "UPDATE READY"
                            BackendManager.CoreState.BUNDLED_READY -> "BUILT-IN"
                            BackendManager.CoreState.EXTERNAL_ONLY -> "NOT INSTALLED"
                        },
                        10f,
                        if (BackendManager.state(this, platform) == BackendManager.CoreState.ACTIVE) Palette.GOOD else Palette.WARN,
                        true
                    )
                )
            }
        )
        panel.addView(
            text(platform.requirements, 11f, Palette.MUTED).apply { setPadding(0, dpi(8), 0, dpi(4)) }
        )
        panel.addView(
            text("Formats: ${platform.formatsHint}", 10.5f, Palette.MUTED).apply {
                setPadding(0, 0, 0, dpi(14))
            }
        )

        PlatformSettings.specs(platform.id).forEach { spec ->
            panel.addView(
                buildSettingRow(
                    spec = spec,
                    currentLabel = settings.platformDisplay(platform.id, spec.key),
                    overridden = false,
                    accent = platform.accent,
                    onChoose = { choosePlatformSetting(platform, spec) }
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpi(8) }
            )
        }

        val panelActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpi(8), 0, 0)
        }
        panelActions.addView(
            ps5PillButton("Reset ${platform.shortBadge} Defaults", primaryWhite = false) {
                settings.resetPlatform(platform.id)
                render()
            }
        )
        when (BackendManager.state(this, platform)) {
            BackendManager.CoreState.BUNDLED_READY -> panelActions.addView(
                ps5PillButton("Activate Offline Core", primaryWhite = true) {
                    requestAndActivateCore(platform, queuedGame = null)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dpi(8) }
            )
            BackendManager.CoreState.ACTIVE, BackendManager.CoreState.UPDATE_READY -> panelActions.addView(
                ps5PillButton("Open Core Menu", primaryWhite = false) {
                    Launcher.openBackendSettings(this, platform)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dpi(8) }
            )
            else -> Unit
        }
        panel.addView(panelActions)
        col.addView(panel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpi(14) })

        // System / permissions
        val system = glassCard(radiusDp = 20, padDp = 16).apply {
            setPadding(dpi(16), dpi(16), dpi(16), dpi(16))
        }
        system.addView(text("SYSTEM & LIBRARY", 10.5f, Palette.PS5_ICE, true))
        fun systemRow(title: String, ok: Boolean, detail: String, actionText: String?, action: (() -> Unit)?) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dpi(9), 0, dpi(9))
            }
            row.addView(
                text(if (ok) "●" else "○", 15f, if (ok) Palette.GOOD else Palette.WARN, true),
                LinearLayout.LayoutParams(dpi(22), ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(text(title, 13.5f, Color.WHITE, true))
            info.addView(text(detail, 10.5f, Palette.MUTED))
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (actionText != null && action != null) {
                row.addView(ps5PillButton(actionText, primaryWhite = !ok) { action() })
            }
            system.addView(row)
        }
        systemRow(
            "All-Files Storage Access",
            hasFileAccess(),
            "Lets AnyOS and every backend read game dumps and extract icons.",
            if (hasFileAccess()) "Manage" else "Grant",
            ::requestFileAccess
        )
        systemRow(
            "Built-in Core Activation",
            BackendManager.canRequestPackageInstalls(this),
            "One-time permission so AnyOS can install its embedded backend APKs offline.",
            if (BackendManager.canRequestPackageInstalls(this)) null else "Allow",
            { BackendManager.openInstallPermissionSettings(this) }
        )
        systemRow(
            "Game Library",
            store.games.isNotEmpty(),
            "${store.games.size} titles across all 6 platforms.",
            "Import",
            ::pickFolder
        )
        val activeCores = Catalog.platforms.count { Launcher.isInstalled(this, it) }
        systemRow(
            "Activated Backends",
            activeCores == Catalog.platforms.size,
            "$activeCores / ${Catalog.platforms.size} cores active on this device.",
            "Cores",
            { tab = TAB_CORES; render() }
        )
        col.addView(system, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpi(14) })

        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
    }

    private fun setupScreen(): View {
        val hPad = dpi(if (isLandscape) 28 else 16)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dpi(8), hPad, dpi(28))
        }
        col.addView(text("System Settings & Setup", 26f, Color.WHITE, true, shadow = true))
        col.addView(
            text(
                "Grant storage access so AnyOS and its built-in console cores can read game folders " +
                    "and extract embedded game icons directly.",
                12.5f,
                Palette.SUBTEXT
            ).apply { setPadding(0, dpi(4), 0, dpi(16)) }
        )

        val statusCard = glassCard(radiusDp = 20, padDp = 16)
        fun checkRow(title: String, ok: Boolean, detail: String, buttonText: String?, onClick: (() -> Unit)?) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dpi(8), 0, dpi(8))
            }
            val dot = text(if (ok) "●" else "○", 16f, if (ok) Palette.GOOD else Palette.WARN, true)
            row.addView(dot, LinearLayout.LayoutParams(dpi(24), ViewGroup.LayoutParams.WRAP_CONTENT))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(text(title, 14.5f, Color.WHITE, true))
            info.addView(text(detail, 11f, Palette.MUTED))
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (buttonText != null && onClick != null) {
                row.addView(ps5PillButton(buttonText, primaryWhite = !ok) { onClick() })
            }
            statusCard.addView(row)
        }

        val storageOk = hasFileAccess()
        checkRow(
            "All-Files Storage Access",
            storageOk,
            if (storageOk) "Granted — fast folder scanning & direct backend paths enabled."
            else "Required so PS5, Switch 2, iOS & PC cores can read game dumps directly.",
            if (storageOk) "Settings" else "Grant",
            ::requestFileAccess
        )

        val installOk = BackendManager.canRequestPackageInstalls(this)
        checkRow(
            "Built-in Core Activation Permission",
            installOk,
            if (installOk) "Granted — AnyOS can activate its embedded backend APKs offline."
            else "Needed once so Android allows AnyOS to install its bundled backend cores.",
            if (installOk) null else "Allow",
            { BackendManager.openInstallPermissionSettings(this) }
        )

        val hasGames = store.games.isNotEmpty()
        checkRow(
            "Game Library (${store.games.size} titles)",
            hasGames,
            "Scan folders containing .ipa, .nsp/.xci/exefs, PS4/PS5 dumps, .iso/.xex, or .exe.",
            "Import Folder",
            ::pickFolder
        )

        val activeCores = Catalog.platforms.count { Launcher.isInstalled(this, it) }
        checkRow(
            "Activated Backends ($activeCores / ${Catalog.platforms.size})",
            activeCores > 0,
            "Manage or pre-activate all 6 built-in console cores.",
            "Cores",
            { tab = TAB_CORES; render() }
        )

        col.addView(statusCard)

        val toolsCard = glassCard(radiusDp = 20, padDp = 16)
        toolsCard.addView(text("LIBRARY MAINTENANCE", 10.5f, Palette.PS5_ICE, true))
        toolsCard.addView(
            text(
                "Re-extract embedded icons from .ipa, .exe, .nro, .pkg and sce_sys folders.",
                11.5f,
                Palette.MUTED
            ).apply { setPadding(0, dpi(6), 0, dpi(12)) }
        )
        val toolBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        toolBtns.addView(ps5PillButton("Rescan Game Icons", primaryWhite = false) {
            showModal("Scanning Artwork", "Extracting embedded icons from library…", indeterminate = true)
            bgWorker.execute {
                val count = store.refreshMissingIcons()
                uiHandler.post {
                    hideModal()
                    Toast.makeText(this, "Updated $count game icon(s)", Toast.LENGTH_SHORT).show()
                    render()
                }
            }
        })
        toolBtns.addView(
            ps5PillButton("Back to PS5 Home", primaryWhite = true) {
                store.markSetupDone()
                tab = TAB_GAMES
                render()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dpi(10) }
        )
        toolsCard.addView(toolBtns)

        col.addView(
            toolsCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpi(14) }
        )

        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
    }

    // --------------------------------------------------------- Launch & Core Activation

    private fun playGame(game: Game) {
        val platform = Catalog.platform(game.platformId)
        if (Launcher.isInstalled(this, platform)) {
            executeDirectLaunch(game, platform)
            return
        }
        if (BackendManager.hasBundledApk(this, platform)) {
            requestAndActivateCore(platform, queuedGame = game)
            return
        }
        Toast.makeText(
            this,
            "${platform.backend} is not installed yet — opening release downloads",
            Toast.LENGTH_LONG
        ).show()
        Launcher.openStore(this, "${platform.repo}/releases")
    }

    private fun executeDirectLaunch(game: Game, platform: Platform) {
        store.markPlayed(game.id)
        Launcher.launchGame(this, game, platform, settings).onSuccess {
            Toast.makeText(
                this,
                "Launching ${game.title} via ${platform.backend}",
                Toast.LENGTH_SHORT
            ).show()
        }.onFailure { err ->
            Toast.makeText(
                this,
                "Could not launch ${platform.backend}: ${err.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun requestAndActivateCore(platform: Platform, queuedGame: Game?) {
        pendingInstallPlatformId = platform.id
        pendingLaunchGameId = queuedGame?.id

        if (!BackendManager.canRequestPackageInstalls(this)) {
            val gameNote = if (queuedGame != null) {
                "\n\nOnce allowed, AnyOS will activate ${platform.backend} offline and boot ${queuedGame.title} automatically."
            } else ""
            AlertDialog.Builder(this)
                .setTitle("Allow Built-in Core Activation")
                .setMessage(
                    "Android requires a one-time permission so AnyOS can activate its built-in " +
                        "${platform.backend} backend from inside the APK.$gameNote"
                )
                .setPositiveButton("Allow in Settings") { _, _ ->
                    awaitingInstallPermission = true
                    BackendManager.openInstallPermissionSettings(this)
                }
                .setNegativeButton("Cancel") { _, _ ->
                    pendingInstallPlatformId = null
                    pendingLaunchGameId = null
                }
                .show()
            return
        }
        startBackendActivation(platform)
    }

    private fun startBackendActivation(platform: Platform) {
        showModal(
            "Activating ${platform.backend}",
            "Streaming built-in ${platform.name} backend offline…",
            indeterminate = false
        )
        modalProgress.progress = 2
        BackendManager.installBundledCore(this, platform)
    }

    override fun onProgress(platformId: String, percent: Int, statusText: String) {
        modalProgress.isIndeterminate = false
        modalProgress.progress = percent
        modalStatus.text = statusText
    }

    override fun onAwaitingConfirmation(platformId: String) {
        val plat = Catalog.platform(platformId)
        modalProgress.isIndeterminate = true
        modalStatus.text = "Tap 'Install' on the Android prompt to finish activating ${plat.backend}…"
    }

    override fun onFinished(platformId: String, success: Boolean, errorMessage: String?) {
        hideModal()
        val plat = Catalog.platform(platformId)
        val queuedId = pendingLaunchGameId
        pendingInstallPlatformId = null
        pendingLaunchGameId = null
        render()

        if (success) {
            if (queuedId != null) {
                val game = store.games.firstOrNull { it.id == queuedId }
                if (game != null) {
                    executeDirectLaunch(game, plat)
                    return
                }
            }
            Toast.makeText(this, "${plat.backend} is now active!", Toast.LENGTH_SHORT).show()
        } else if (!errorMessage.isNullOrBlank()) {
            Toast.makeText(this, errorMessage, Toast.LENGTH_LONG).show()
        }
    }

    // --------------------------------------------------------- Dialogs & Pickers

    private fun showImportChooserDialog() {
        val items = arrayOf(
            "Import Games Folder (PS5 / PS4 / Switch / iOS / Xbox / PC)",
            "Add Single Game File (.ipa, .nsp, .xci, .nup, .exe, .iso, .pkg)"
        )
        AlertDialog.Builder(this)
            .setTitle("Add Games to AnyOS")
            .setItems(items) { _, which ->
                if (which == 0) pickFolder() else pickSingleGameFile()
            }
            .show()
    }

    private fun showGameOptionsDialog(game: Game) {
        val platform = Catalog.platform(game.platformId)
        val entries = mutableListOf<Pair<String, () -> Unit>>()

        entries.add("Game Details & Per-Game Config" to { openGameDetail(game) })
        entries.add("Play via ${platform.backend}" to { playGame(game) })
        entries.add("Change Platform (currently ${platform.name})" to { showPlatformPickerDialog(game) })
        entries.add("Set Custom Game Icon…" to {
            artworkTargetGameId = game.id
            artworkTargetIsHero = false
            pickCustomImage()
        })
        entries.add("Set Custom PS5 Hero Background…" to {
            artworkTargetGameId = game.id
            artworkTargetIsHero = true
            pickCustomImage()
        })
        if (game.platformId == "pc") {
            val curId = game.localGameId ?: "not set"
            entries.add("Set GameHub Local Game ID ($curId)…" to { showLocalGameIdDialog(game) })
        }
        if (Launcher.isInstalled(this, platform)) {
            entries.add("Open ${platform.backend} Settings" to {
                Launcher.openBackendSettings(this, platform)
            })
        } else if (BackendManager.hasBundledApk(this, platform)) {
            entries.add("Activate Built-in ${platform.backend} Core" to {
                requestAndActivateCore(platform, queuedGame = null)
            })
        }
        entries.add("Remove from Library" to {
            store.removeGame(game.id)
            if (selectedId == game.id) selectedId = null
            render()
        })

        AlertDialog.Builder(this)
            .setTitle(game.title)
            .setItems(entries.map { it.first }.toTypedArray()) { _, which ->
                entries[which].second.invoke()
            }
            .show()
    }

    private fun showPlatformPickerDialog(game: Game) {
        val labels = Catalog.platforms.map { "${it.name}  (${it.backend})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Select Platform Backend")
            .setItems(labels) { _, which ->
                val picked = Catalog.platforms[which]
                store.setPlatform(game.id, picked.id)
                settings.bindGame(game.id, picked.id)
                render()
            }
            .show()
    }

    private fun showLocalGameIdDialog(game: Game) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "e.g. local_1739201 (copied from GameHub Lite+)"
            setText(game.localGameId.orEmpty())
        }
        AlertDialog.Builder(this)
            .setTitle("GameHub Lite+ Local Game ID")
            .setMessage("Setting a Local Game ID lets AnyOS boot this PC game directly via gamehub.lite.Plus.LAUNCH_GAME.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                store.setLocalGameId(game.id, input.text?.toString())
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --------------------------------------------------------- Modal Progress Overlay

    private fun buildModalOverlay(): FrameLayout {
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(withAlpha(Color.BLACK, 195))
            visibility = View.GONE
            isClickable = true
        }
        val box = glassCard(radiusDp = 24, padDp = 24).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        modalTitle = text("Working…", 19f, Color.WHITE, true)
        modalStatus = text("Please wait…", 12.5f, Palette.SUBTEXT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dpi(10), 0, dpi(16))
        }
        modalProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
        }
        box.addView(modalTitle)
        box.addView(modalStatus)
        box.addView(
            modalProgress,
            LinearLayout.LayoutParams(dpi(280), ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        scrim.addView(
            box,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                leftMargin = dpi(24)
                rightMargin = dpi(24)
            }
        )
        return scrim
    }

    private fun showModal(title: String, status: String, indeterminate: Boolean) {
        modalTitle.text = title
        modalStatus.text = status
        modalProgress.isIndeterminate = indeterminate
        modalOverlay.visibility = View.VISIBLE
    }

    private fun hideModal() {
        modalOverlay.visibility = View.GONE
    }

    // --------------------------------------------------------- Gamepad / D-Pad Controller UX

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (modalOverlay.visibility == View.VISIBLE) return true

        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                cycleFilter(-1)
                return true
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                cycleFilter(1)
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_MENU -> {
                selectedGame?.let {
                    showGameOptionsDialog(it)
                    return true
                }
            }
        }

        if (tab == TAB_GAMES && !searchVisible) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    moveRailSelection(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    moveRailSelection(1)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A -> {
                    selectedGame?.let { playGame(it) } ?: showImportChooserDialog()
                    return true
                }
            }
        }

        if (keyCode == KeyEvent.KEYCODE_BACK && tab != TAB_GAMES) {
            tab = if (tab == TAB_DETAIL) TAB_LIBRARY else TAB_GAMES
            render()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun moveRailSelection(delta: Int) {
        val list = filteredGames
        if (list.isEmpty()) return
        val curIdx = list.indexOfFirst { it.id == selectedGame?.id }.coerceAtLeast(0)
        val nextIdx = (curIdx + delta).coerceIn(0, list.lastIndex)
        if (list[nextIdx].id != selectedId) {
            selectedId = list[nextIdx].id
            render()
        }
    }

    private fun cycleFilter(delta: Int) {
        val options = listOf<String?>(null) + Catalog.platforms.map { it.id }
        val cur = options.indexOf(platformFilter).coerceAtLeast(0)
        val next = (cur + delta + options.size) % options.size
        platformFilter = options[next]
        render()
    }

    // --------------------------------------------------------- Permissions & SAF Intents

    private fun hasFileAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestFileAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            if (runCatching { startActivity(intent) }.isFailure) {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        } else {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ),
                REQ_PERMISSION
            )
        }
    }

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        runCatching { startActivityForResult(intent, REQ_FOLDER) }.onFailure {
            Toast.makeText(this, "System folder picker unavailable on this device", Toast.LENGTH_LONG).show()
        }
    }

    private fun pickSingleGameFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        runCatching { startActivityForResult(intent, REQ_SINGLE_GAME) }.onFailure {
            Toast.makeText(this, "System file picker unavailable", Toast.LENGTH_LONG).show()
        }
    }

    private fun pickCustomImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivityForResult(intent, REQ_CUSTOM_IMAGE) }.onFailure {
            Toast.makeText(this, "Image picker unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!

        when (requestCode) {
            REQ_FOLDER -> {
                showModal("Scanning Folder", "Discovering games & extracting icons…", indeterminate = true)
                bgWorker.execute {
                    val added = store.addFolder(uri)
                    uiHandler.post {
                        hideModal()
                        val msg = if (added == 0) "No new games found in folder" else "$added game(s) added"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        selectedId = store.games.firstOrNull()?.id
                        tab = TAB_GAMES
                        render()
                    }
                }
            }
            REQ_SINGLE_GAME -> {
                showModal("Importing Game", "Reading metadata & icon…", indeterminate = true)
                bgWorker.execute {
                    val game = store.addSingleFile(uri)
                    uiHandler.post {
                        hideModal()
                        if (game != null) {
                            selectedId = game.id
                            tab = TAB_GAMES
                            Toast.makeText(this, "Added ${game.title}", Toast.LENGTH_SHORT).show()
                        }
                        render()
                    }
                }
            }
            REQ_CUSTOM_IMAGE -> {
                val targetId = artworkTargetGameId ?: return
                val isHero = artworkTargetIsHero
                bgWorker.execute {
                    val ok = store.setCustomArtwork(targetId, uri, isHero)
                    uiHandler.post {
                        Toast.makeText(
                            this,
                            if (ok) "Artwork updated" else "Could not decode image",
                            Toast.LENGTH_SHORT
                        ).show()
                        render()
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSION) render()
    }

    private companion object {
        const val TAB_GAMES = 0
        const val TAB_LIBRARY = 1
        const val TAB_MEDIA = 2
        const val TAB_CORES = 3
        const val TAB_SETUP = 4
        const val TAB_DETAIL = 5

        const val REQ_FOLDER = 10
        const val REQ_PERMISSION = 11
        const val REQ_SINGLE_GAME = 12
        const val REQ_CUSTOM_IMAGE = 13
    }
}
