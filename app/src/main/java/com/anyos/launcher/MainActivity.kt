package com.anyos.launcher

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var store: LibraryStore
    private lateinit var body: FrameLayout
    private lateinit var nav: LinearLayout

    private var tab = 0
    private var platformFilter: String? = null
    private var selectedId: String? = null

    private val selectedGame: Game?
        get() = store.games.firstOrNull { it.id == selectedId } ?: store.games.firstOrNull()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LibraryStore(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
        }
        body = FrameLayout(this)
        nav = buildNav()
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
        render()
    }

    // ---------------------------------------------------------------- shell

    private fun buildNav(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Palette.CARD)
            setPadding(dpi(6), dpi(4), dpi(6), dpi(8))
        }
        val labels = listOf("Home", "Library", "Store", "Platforms", "Setup")
        labels.forEachIndexed { index, label ->
            val item = text(label, 12f, Palette.MUTED, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dpi(12), 0, dpi(12))
                isClickable = true
                setOnClickListener {
                    tab = index
                    render()
                }
            }
            row.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    private fun render() {
        for (index in 0 until nav.childCount) {
            val item = nav.getChildAt(index) as TextView
            val active = index == tab
            item.setTextColor(if (active) Palette.ACCENT else Palette.MUTED)
            item.setBackgroundColor(if (active) Palette.CARD_SOFT else Palette.CARD)
        }
        body.removeAllViews()
        val screen = when (tab) {
            0 -> homeScreen()
            1 -> libraryScreen()
            2 -> storeScreen()
            3 -> platformsScreen()
            else -> setupScreen()
        }
        body.addView(screen)
    }

    private fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpi(18), dpi(18), dpi(18), dpi(28))
    }

    private fun scroll(content: LinearLayout): ScrollView = ScrollView(this).apply {
        isFillViewport = false
        addView(content)
    }

    private fun sectionLabel(value: String): TextView = text(value, 11f, Palette.MUTED, true).apply {
        letterSpacing = 0.12f
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.topMargin = dpi(22)
        params.bottomMargin = dpi(10)
        layoutParams = params
    }

    // ----------------------------------------------------------------- home

    private fun homeScreen(): View {
        val col = column()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            text("AnyOS", 30f, Palette.TEXT, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(text(store.games.size.toString() + " games", 12f, Palette.MUTED))
        col.addView(header)
        col.addView(text("Every platform, one library", 12f, Palette.MUTED).apply {
            setPadding(0, dpi(4), 0, dpi(18))
        })

        col.addView(heroPanel(selectedGame))
        col.addView(sectionLabel("PLATFORMS"))
        col.addView(platformRail())
        col.addView(sectionLabel("YOUR LIBRARY"))

        val filtered = store.games.filter { platformFilter == null || it.platformId == platformFilter }
        if (filtered.isEmpty()) col.addView(emptyState()) else col.addView(gamesRail(filtered))
        return scroll(col)
    }

    private fun heroPanel(game: Game?): View {
        val card = cardColumn()
        if (game == null) {
            card.addView(text("No game selected", 20f, Palette.TEXT, true))
            card.addView(text("Import a folder of games you own and the tiles appear here.", 12f, Palette.MUTED).apply {
                setPadding(0, dpi(6), 0, dpi(14))
            })
            card.addView(importButton())
            return card
        }

        val platform = Catalog.platform(game.platformId)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(platform.accent, 20)
        }
        loadIcon(icon, game)
        row.addView(icon, LinearLayout.LayoutParams(dpi(96), dpi(96)))

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(16), 0, 0, 0)
        }
        info.addView(text(platform.name.uppercase() + "   " + Catalog.formatSize(game.sizeBytes), 10f, platform.accent, true))
        info.addView(text(game.title, 22f, Palette.TEXT, true).apply { setPadding(0, dpi(6), 0, dpi(6)) })
        info.addView(text(game.uri, 10f, Palette.MUTED).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpi(16), 0, 0)
        }
        actions.addView(actionButton("PLAY", true) { play(game, platform) })
        val change = actionButton("Change platform", false) { cyclePlatform(game) }
        val changeParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        changeParams.leftMargin = dpi(10)
        actions.addView(change, changeParams)
        card.addView(actions)

        if (!Launcher.isInstalled(this, platform)) {
            card.addView(text(platform.backend + " is not installed yet - PLAY opens its releases page.", 11f, Palette.BAD).apply {
                setPadding(0, dpi(12), 0, 0)
            })
        }
        return card
    }

    private fun platformRail(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        fun chip(label: String, id: String?, accent: Int) {
            val active = platformFilter == id
            val view = text(label, 12f, if (active) android.graphics.Color.WHITE else Palette.TEXT, true).apply {
                setPadding(dpi(14), dpi(9), dpi(14), dpi(9))
                background = if (active) rounded(accent, 999) else rounded(Palette.CARD_SOFT, 999, Palette.STROKE)
                isClickable = true
                setOnClickListener {
                    platformFilter = id
                    render()
                }
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.rightMargin = dpi(8)
            row.addView(view, params)
        }

        chip("All", null, Palette.ACCENT)
        Catalog.platforms.forEach { chip(it.name, it.id, it.accent) }

        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun gamesRail(games: List<Game>): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        games.forEach { game ->
            val platform = Catalog.platform(game.platformId)
            val selected = game.id == selectedGame?.id
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Palette.CARD, 18, if (selected) platform.accent else Palette.STROKE)
                setPadding(dpi(8), dpi(8), dpi(8), dpi(10))
                isClickable = true
                setOnClickListener {
                    selectedId = game.id
                    render()
                }
            }
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(platform.accent, 12)
            }
            loadIcon(thumb, game)
            card.addView(thumb, LinearLayout.LayoutParams(dpi(190), dpi(108)))
            card.addView(text(game.title, 13f, Palette.TEXT, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpi(8), 0, 0)
            })
            card.addView(text(platform.name, 10f, Palette.MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val params = LinearLayout.LayoutParams(dpi(206), ViewGroup.LayoutParams.WRAP_CONTENT)
            params.rightMargin = dpi(10)
            row.addView(card, params)
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    // -------------------------------------------------------------- library

    private fun libraryScreen(): View {
        val col = column()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            text("Library", 30f, Palette.TEXT, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(importButton())
        col.addView(header)
        col.addView(text(store.games.size.toString() + " games scanned from your folders", 12f, Palette.MUTED).apply {
            setPadding(0, dpi(4), 0, dpi(16))
        })

        if (store.games.isEmpty()) {
            col.addView(emptyState())
            return scroll(col)
        }

        store.games.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { index, game ->
                val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (index == 0) params.rightMargin = dpi(6) else params.leftMargin = dpi(6)
                row.addView(gridTile(game), params)
            }
            if (pair.size == 1) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            val rowParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            rowParams.bottomMargin = dpi(12)
            col.addView(row, rowParams)
        }
        return scroll(col)
    }

    private fun gridTile(game: Game): View {
        val platform = Catalog.platform(game.platformId)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Palette.CARD, 18, Palette.STROKE)
            setPadding(dpi(8), dpi(8), dpi(8), dpi(12))
            isClickable = true
            setOnClickListener {
                selectedId = game.id
                tab = 0
                render()
            }
        }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(platform.accent, 14)
        }
        loadIcon(thumb, game)
        card.addView(thumb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(126)))
        card.addView(text(game.title, 13f, Palette.TEXT, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dpi(8), 0, dpi(2))
        })
        card.addView(text(platform.name + "  /  " + Catalog.formatSize(game.sizeBytes), 10f, Palette.MUTED).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val badge = text("Platform: " + platform.name, 10f, platform.accent, true).apply {
            setPadding(0, dpi(8), 0, 0)
            isClickable = true
            setOnClickListener { cyclePlatform(game) }
        }
        card.addView(badge)
        return card
    }

    private fun emptyState(): View {
        val card = cardColumn()
        card.addView(text("Nothing here yet", 17f, Palette.TEXT, true))
        card.addView(text(
            "Point AnyOS at a folder with games you own. It reads the folder, works out the platform, " +
                "picks up icon0.png or cover.jpg when present, and keeps everything on the device.",
            12f,
            Palette.MUTED
        ).apply { setPadding(0, dpi(8), 0, dpi(14)) })
        card.addView(importButton())
        return card
    }

    private fun importButton(): TextView = actionButton("Import folder", true) { pickFolder() }

    // ---------------------------------------------------------------- store

    private fun storeScreen(): View {
        val col = column()
        col.addView(text("Store", 30f, Palette.TEXT, true))
        col.addView(text(
            "Hot picks below. Every button opens the publisher's own page - AnyOS never hosts or " +
                "downloads game files.",
            12f,
            Palette.MUTED
        ).apply { setPadding(0, dpi(4), 0, dpi(16)) })

        Catalog.store.forEach { item ->
            val platform = Catalog.platform(item.platformId)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(Palette.CARD, 16, Palette.STROKE)
                setPadding(dpi(12), dpi(12), dpi(12), dpi(12))
            }
            val art = ImageView(this).apply { background = rounded(platform.accent, 12) }
            card.addView(art, LinearLayout.LayoutParams(dpi(58), dpi(58)))

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpi(12), 0, dpi(8), 0)
            }
            info.addView(text(item.title, 15f, Palette.TEXT, true))
            info.addView(text(platform.name + " - " + item.note, 10f, Palette.MUTED).apply { maxLines = 2 })
            card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(actionButton("Open", true) { Launcher.openStore(this, item.url) })

            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.bottomMargin = dpi(10)
            col.addView(card, params)
        }

        col.addView(sectionLabel("ACCOUNTS"))
        val accounts = cardColumn()
        accounts.addView(text(
            "Steam, Epic and EA do not let other apps read or download your library, and AnyOS will " +
                "never ask for your password. These open the official sign-in pages in your browser.",
            12f,
            Palette.MUTED
        ))
        val accountRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpi(14), 0, 0)
        }
        listOf(
            Triple("Steam", "https://store.steampowered.com/login/", 0),
            Triple("Epic", "https://www.epicgames.com/id/login", 1),
            Triple("EA", "https://www.ea.com/login", 2)
        ).forEach { entry ->
            val button = actionButton(entry.first, false) { Launcher.openStore(this, entry.second) }
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (entry.third > 0) params.leftMargin = dpi(8)
            accountRow.addView(button, params)
        }
        accounts.addView(accountRow)
        col.addView(accounts)

        return scroll(col)
    }

    // ------------------------------------------------------------ platforms

    private fun platformsScreen(): View {
        val col = column()
        col.addView(text("Platforms", 30f, Palette.TEXT, true))
        col.addView(text(
            "Backends are separate apps. AnyOS detects them, hands a game straight to them, and keeps " +
                "its own library in front.",
            12f,
            Palette.MUTED
        ).apply { setPadding(0, dpi(4), 0, dpi(16)) })

        Catalog.platforms.forEach { platform ->
            val installed = Launcher.isInstalled(this, platform)
            val card = cardColumn()

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(
                text(platform.name, 17f, Palette.TEXT, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val hasBackend = platform.packageName.isNotBlank()
            val status = when {
                installed -> "INSTALLED"
                hasBackend -> "NOT INSTALLED"
                else -> "NO CORE"
            }
            top.addView(text(status, 10f, if (installed) Palette.GOOD else Palette.BAD, true))
            card.addView(top)

            card.addView(text(platform.backend, 12f, platform.accent, true).apply {
                setPadding(0, dpi(6), 0, dpi(4))
            })
            card.addView(text(platform.requirements, 11f, Palette.MUTED))

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dpi(12), 0, 0)
            }
            if (installed) {
                actions.addView(actionButton("Open", true) { Launcher.openApp(this, platform) })
            } else {
                actions.addView(actionButton("Get backend", true) { Launcher.openStore(this, platform.repo + "/releases") })
            }
            val source = actionButton("Source", false) { Launcher.openStore(this, platform.repo) }
            val sourceParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            sourceParams.leftMargin = dpi(10)
            actions.addView(source, sourceParams)
            card.addView(actions)

            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.bottomMargin = dpi(12)
            col.addView(card, params)
        }
        return scroll(col)
    }

    // ---------------------------------------------------------------- setup

    private fun setupScreen(): View {
        val col = column()
        col.addView(text("Setup", 30f, Palette.TEXT, true))
        col.addView(text(
            "Two things: let AnyOS read your game folders, then pick the folder to scan. " +
                "Nothing is uploaded anywhere.",
            12f,
            Palette.MUTED
        ).apply { setPadding(0, dpi(4), 0, dpi(14)) })

        fun check(title: String, ok: Boolean, hint: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dpi(10), 0, dpi(10))
            }
            row.addView(text((if (ok) "[ok]  " else "[  ]  ") + title, 14f, if (ok) Palette.GOOD else Palette.TEXT, true))
            row.addView(text(hint, 11f, Palette.MUTED).apply { setPadding(dpi(28), dpi(2), 0, 0) })
            col.addView(row)
        }

        check("File access", hasFileAccess(), "Needed to scan and open the games you already own.")
        check("Game folder", store.games.isNotEmpty(), "A folder AnyOS can list titles, icons and sizes from.")
        check("Backend installed", Catalog.platforms.any { Launcher.isInstalled(this, it) }, "At least one platform app, for example KytyPS5 Plus or Eden SX2A.")

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpi(16), 0, 0)
        }
        actions.addView(actionButton("Grant access", false) { requestFileAccess() })
        val folder = actionButton("Choose folder", false) { pickFolder() }
        val folderParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        folderParams.leftMargin = dpi(8)
        actions.addView(folder, folderParams)
        col.addView(actions)

        val finish = actionButton("Finish setup", true) {
            store.markSetupDone()
            tab = 0
            render()
        }
        val finishParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        finishParams.topMargin = dpi(14)
        col.addView(finish, finishParams)

        col.addView(sectionLabel("REQUIREMENTS"))
        val requirements = cardColumn()
        requirements.addView(text(
            "Android 8.0 or newer (API 24). 8 GB RAM recommended. A Vulkan-capable GPU for the " +
                "PS4/PS5/Xbox/Switch backends. Your own game files, firmware and keys - AnyOS ships none. " +
                "Games run inside the backend app you install, not inside AnyOS itself.",
            12f,
            Palette.MUTED
        ))
        col.addView(requirements)

        return scroll(col)
    }

    // ------------------------------------------------------------- plumbing

    private fun play(game: Game, platform: Platform) {
        Launcher.launchGame(this, game, platform).onSuccess {
            Toast.makeText(this, "Opening " + game.title, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(
                this,
                platform.backend + " is not installed - opening its downloads",
                Toast.LENGTH_LONG
            ).show()
            Launcher.openStore(this, platform.repo + "/releases")
        }
    }

    private fun cyclePlatform(game: Game) {
        val ids = Catalog.platforms.map { it.id }
        val current = ids.indexOf(game.platformId)
        val next = ids[(current + 1) % ids.size]
        store.setPlatform(game.id, next)
        render()
    }

    private fun loadIcon(view: ImageView, game: Game) {
        val value = game.iconUri ?: return
        runCatching {
            contentResolver.openInputStream(Uri.parse(value))?.use { stream ->
                BitmapFactory.decodeStream(stream)?.let { view.setImageBitmap(it) }
            }
        }
    }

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
                Uri.parse("package:" + packageName)
            )
            val opened = runCatching { startActivity(intent) }.isSuccess
            if (!opened) {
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
            Toast.makeText(this, "No folder picker available on this device", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FOLDER && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val added = store.addFolder(uri)
            val message = if (added == 0) "No new games found in that folder" else added.toString() + " games added"
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            render()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSION) render()
    }

    private companion object {
        const val REQ_FOLDER = 10
        const val REQ_PERMISSION = 11
    }
}
