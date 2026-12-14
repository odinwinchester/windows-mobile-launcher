package com.odinwinchester.windowshome

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

internal data class SolidTileColor(val name: String, val argb: Int)

// Microsoft Windows UX guide (2014), p. 150, Windows Phone 8 column.
// https://download.microsoft.com/download/f/c/4/fc4b7011-14f1-4cc1-8959-3d838d7e6419/windows8_uxguide.pdf#page=150
internal val solidTileColors = listOf(
    SolidTileColor("Lima", 0xffa4c400.toInt()),
    SolidTileColor("Verde", 0xff60a917.toInt()),
    SolidTileColor("Esmeralda", 0xff008a00.toInt()),
    SolidTileColor("Verde-azulado", 0xff00aba9.toInt()),
    SolidTileColor("Ciano", 0xff1ba1e2.toInt()),
    SolidTileColor("Cobalto", 0xff0050ef.toInt()),
    SolidTileColor("Índigo", 0xff6a00ff.toInt()),
    SolidTileColor("Violeta", 0xffaa00ff.toInt()),
    SolidTileColor("Rosa", 0xfff472d0.toInt()),
    SolidTileColor("Magenta", 0xffd80073.toInt()),
    SolidTileColor("Carmesim", 0xffa20025.toInt()),
    SolidTileColor("Vermelho", 0xffe51400.toInt()),
    SolidTileColor("Laranja", 0xfffa6800.toInt()),
    SolidTileColor("Âmbar", 0xfff0a30a.toInt()),
    SolidTileColor("Amarelo", 0xffe3c800.toInt()),
    SolidTileColor("Marrom", 0xff825a2c.toInt()),
    SolidTileColor("Oliva", 0xff6d8764.toInt()),
    SolidTileColor("Aço", 0xff647687.toInt()),
    SolidTileColor("Malva", 0xff76608a.toInt()),
    SolidTileColor("Siena", 0xffa0522d.toInt()),

    // Tons claros e variações adicionais para a paleta Metro.
    SolidTileColor("Branco", Color.WHITE),
    SolidTileColor("Prata", 0xffe5e5e5.toInt()),
    SolidTileColor("Azul-céu", 0xff00a4ef.toInt()),
    SolidTileColor("Azul-claro", 0xff00bcf2.toInt()),
    SolidTileColor("Azul-real", 0xff2d89ef.toInt()),
    SolidTileColor("Azul-marinho", 0xff2b5797.toInt()),
    SolidTileColor("Azul-profundo", 0xff00188f.toInt()),
    SolidTileColor("Turquesa", 0xff00b7c3.toInt()),
    SolidTileColor("Verde-menta", 0xff00cc6a.toInt()),
    SolidTileColor("Verde-folha", 0xff00a300.toInt()),
    SolidTileColor("Verde-floresta", 0xff008272.toInt()),
    SolidTileColor("Verde-vivo", 0xff7fba00.toInt()),
    SolidTileColor("Laranja-claro", 0xffff8c00.toInt()),
    SolidTileColor("Tangerina", 0xfff7630c.toInt()),
    SolidTileColor("Coral", 0xffff5722.toInt()),
    SolidTileColor("Cobre", 0xffda3b01.toInt()),

    SolidTileColor("Azul (Limiar)", 0xff0063b1.toInt()),
    SolidTileColor("Ciano (Limiar)", 0xff007c91.toInt()),
    SolidTileColor("Verde (Limiar)", 0xff107c10.toInt()),
    SolidTileColor("Lima (Limiar)", 0xff537900.toInt()),
    SolidTileColor("Vermelho (Limiar)", 0xffe81123.toInt()),
    SolidTileColor("Laranja (Limiar)", 0xffc44e00.toInt()),
    SolidTileColor("Amarelo (Limiar)", 0xff927200.toInt()),
    SolidTileColor("Rosa (Limiar)", 0xffe3008c.toInt()),
    SolidTileColor("Violeta (Limiar)", 0xff744da9.toInt()),
    SolidTileColor("Magenta (Limiar)", 0xffa80072.toInt()),
    SolidTileColor("Cinza (Limiar)", 0xff767676.toInt()),
    SolidTileColor("Preto absoluto", Color.BLACK)
)

internal fun individualTileColors(current: Int?): List<Pair<String, Int?>> =
    tileColorChoices(current, "Padrão", "Cor personalizada atual")

internal fun globalTileColors(current: Int?): List<Pair<String, Int?>> =
    tileColorChoices(current, "Padrão do Limiar", "Cor anterior")

private fun tileColorChoices(current: Int?, defaultLabel: String, savedLabel: String): List<Pair<String, Int?>> =
    listOf(defaultLabel to null) + solidTileColors.map { it.name to it.argb } +
        listOfNotNull(current?.takeUnless { color -> solidTileColors.any { it.argb == color } }
            ?.let { savedLabel to it })

internal fun Kind.followsGlobalColor(): Boolean = when (this) {
    Kind.PEOPLE, Kind.PHOTOS, Kind.WEATHER -> false
    else -> true
}

internal fun resetThemedTileColors(tiles: List<Tile>): List<Tile> = tiles.map {
    if (it.kind.followsGlobalColor() && it.color != null) it.copy(color = null) else it
}

internal fun resolveTileColor(individual: Int?, global: Int?, default: Int): Int =
    individual ?: global ?: default

// The accent's original RGB is used on tile surfaces. Lighten the foreground
// variant for labels and controls on the launcher's dark backgrounds.
internal fun accentForeground(selected: Int?, fallback: Int): Int {
    if (selected == null || selected == Color.BLACK) return fallback
    fun lighten(shift: Int): Int {
        val channel = (selected ushr shift) and 255
        return channel + (255 - channel) * 45 / 100
    }
    return (0xff shl 24) or (lighten(16) shl 16) or (lighten(8) shl 8) or lighten(0)
}

internal class AppearancePreferences(private val store: SharedPreferences) {
    var lightTheme: Boolean
        get() = store.getBoolean("light_theme", false)
        set(value) { store.edit().putBoolean("light_theme", value).apply() }
    var homeBackdrop: BackdropMode
        get() = backdropMode(BackdropMode.SOLID, store.getString("home_backdrop", null))
        set(value) {
            val normalized = backdropMode(BackdropMode.SOLID, value.name)
            store.edit().putString("home_backdrop", normalized.name).apply()
        }

    /** Applies one Lumia-style home mode consistently instead of leaving stale per-tile overrides. */
    fun applyHomeBackdrop(value: BackdropMode) {
        val normalized = backdropMode(BackdropMode.SOLID, value.name)
        val edit = store.edit().putString("home_backdrop", normalized.name)
        store.all.keys.filter { it.startsWith("backdrop:") }.forEach { key -> edit.remove(key) }
        edit.apply()
    }

    var backgroundColor: Int
        get() = store.getInt("home_background_color", Color.BLACK)
        set(value) { store.edit().putInt("home_background_color", value).apply() }

    var showSystemWallpaper: Boolean
        get() = store.getBoolean("show_system_wallpaper", true)
        set(value) { store.edit().putBoolean("show_system_wallpaper", value).apply() }

    var boardPhoto: String?
        get() = store.getString("board_photo", null)
        set(value) { store.edit().putString("board_photo", value).apply() }

    /** Temporary animated photos are kept separate from the persistent backdrop photo. */
    var sharedPhotos: List<String>
        get() = SharedPhotoSequenceCodec.decode(store.getString("shared_photo_sequence", null))
        set(value) {
            store.edit().putString("shared_photo_sequence", SharedPhotoSequenceCodec.encode(value)).apply()
        }

    fun removeWallpaper() {
        store.edit().remove("board_photo").putBoolean("show_system_wallpaper", false).apply()
    }

    fun mode(tileId: String): BackdropMode = backdropMode(homeBackdrop, store.getString("backdrop:$tileId", null))

    fun setMode(tileId: String, mode: BackdropMode?) {
        store.edit().putString("backdrop:$tileId", mode?.name).apply()
    }

    fun opacity(tileId: String? = null): Int {
        val global = store.getInt("home_opacity", 55)
        return if (tileId == null) global else store.getInt("opacity:$tileId", global)
    }

    fun setOpacity(tileId: String?, percentage: Int?) {
        val edit = store.edit()
        if (tileId == null) {
            // A global adjustment takes control back from every previous per-tile override.
            store.all.keys.filter { it.startsWith("opacity:") }.forEach { key -> edit.remove(key) }
            if (percentage == null) edit.remove("home_opacity")
            else edit.putInt("home_opacity", percentage.coerceIn(0, 100))
        } else {
            val key = "opacity:$tileId"
            if (percentage == null) edit.remove(key)
            else edit.putInt(key, percentage.coerceIn(0, 100))
        }
        edit.apply()
    }

    var iconStyle: AppIconStyle
        get() = AppIconStyle.entries.firstOrNull {
            it != AppIconStyle.MINIMAL && it.name == store.getString("icon_style", null)
        } ?: AppIconStyle.default
        set(value) { store.edit().putString("icon_style", value.name).apply() }

    fun customIcon(appKey: String): String? = store.getString("icon_for:$appKey", null)

    fun setCustomIcon(appKey: String, value: String?) {
        val edit = store.edit()
        val key = "icon_for:$appKey"
        if (value == null) edit.remove(key) else edit.putString(key, value)
        edit.apply()
    }

    var tileColor: Int?
        get() = if (store.contains("tile_color")) store.getInt("tile_color", 0) else null
        set(value) {
            val edit = store.edit()
            if (value == null) edit.remove("tile_color") else edit.putInt("tile_color", value)
            edit.apply()
        }
}

internal const val LIMIAR_SETTINGS_KEY = "limiar:settings"
internal const val LIMIAR_SETTINGS_TITLE = "Configurações do Limiar"

internal fun installSettingsTile(tiles: List<Tile>, platformSettingsPackage: String?): List<Tile> {
    if (tiles.any { it.app == LIMIAR_SETTINGS_KEY || it.children.any { member -> member.key == LIMIAR_SETTINGS_KEY } })
        return tiles
    val index = tiles.indexOfFirst {
        val packageName = it.app?.substringAfter('|', "")?.substringBefore('/')
        it.kind == Kind.APP && packageName != null &&
            (packageName == "com.android.settings" || packageName == platformSettingsPackage)
    }
    if (index < 0) return TileGrid.place(tiles, Tile(kind = Kind.APP, app = LIMIAR_SETTINGS_KEY, title = LIMIAR_SETTINGS_TITLE))
    return tiles.mapIndexed { i, tile ->
        if (i == index) tile.copy(app = LIMIAR_SETTINGS_KEY, title = LIMIAR_SETTINGS_TITLE, image = null)
        else tile
    }
}

internal class AppearanceSettings(
    private val activity: Activity,
    private val preferences: AppearancePreferences,
    private val onColorChanged: (Int?) -> Unit,
    private val onThemeChanged: () -> Unit,
    private val editHome: () -> Unit,
    private val addTiles: () -> Unit,
    private val pinSettings: () -> Unit,
    private val requestHome: () -> Unit,
    private val about: () -> Unit,
    private val configureTile: (Kind) -> Unit,
    private val onIconsChanged: () -> Unit,
    private val onWallpaper: () -> Unit,
    private val onBackgroundColor: () -> Unit,
    private val checkUpdates: () -> Unit,
    private val backup: () -> Unit,
    private val presets: (Int) -> Unit,
    private val openMosaic: () -> Unit,
    private val previewMosaic: () -> Unit,
    private val clearMosaic: () -> Unit,
    private val hasMosaic: () -> Boolean
) : Dialog(activity, R.style.AppTheme) {
    private enum class Section(val title: String) {
        SETTINGS("configurações"), PERSONALIZATION("personalização"), START("início"),
        COLORS("cor de destaque"), ICONS("ícones"), LIVE_TILES("blocos dinâmicos"),
        PHOTOS("fotos"), SYSTEM("sistema"), MAINTENANCE("cópia de segurança e atualização"),
        ABOUT("sobre"), THEMES("temas"), APPEARANCE_THEME("tema")
    }

    private val screenColor get() = if (preferences.lightTheme) Color.WHITE else Color.BLACK
    private val primaryText get() = if (preferences.lightTheme) 0xff171717.toInt() else Color.WHITE
    private val accent get() = preferences.tileColor ?: 0xff60cdff.toInt()
    private val secondary get() = if (preferences.lightTheme) 0xff555555.toInt() else 0xffbdbdbd.toInt()
    private lateinit var content: LinearLayout
    private val sections = ArrayDeque<Section>()

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        window?.let(::configureLauncherWindow)
        open(Section.SETTINGS)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::goBack
            )
        } else {
            installLegacyBackHandler()
        }
    }

    // Android 12 and earlier do not provide OnBackInvokedDispatcher.
    @SuppressLint("GestureBackNavigation")
    private fun installLegacyBackHandler() {
        setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) goBack()
            true
        }
    }

    private fun open(section: Section) {
        sections.addLast(section)
        display(section)
    }

    private fun goBack() {
        if (sections.size <= 1) {
            dismiss()
        } else {
            sections.removeLast()
            display(sections.last())
        }
    }

    private fun display(section: Section) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(screenColor)
            setOnApplyWindowInsetsListener { view, insets ->
                if (preferences.lightTheme) applyDarkSystemIndicators(view) else applyLightSystemIndicators(view)
                val safe = launcherInsets(insets).safe
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        }

        // Lumia-style fixed title bar: navigation stays visible while the page scrolls.
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), 0, dp(16), 0)
            minimumHeight = dp(70)
        }
        if (sections.size > 1) {
            header.addView(text("‹", 34f).apply {
                gravity = Gravity.CENTER
                setTextColor(accent)
                isFocusable = true
                contentDescription = "Voltar"
                setOnClickListener { goBack() }
            }, LinearLayout.LayoutParams(dp(42), -1))
        } else {
            header.addView(text("⚙", 25f).apply {
                gravity = Gravity.CENTER
                setTextColor(accentForeground(preferences.tileColor, accent))
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(42), -1))
        }
        header.addView(text("Configurações", 20f).apply {
            typeface = context.resources.getFont(R.font.selawik_semibold)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, 0, 0)
            setAccessibilityHeading(true)
        }, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(header, LinearLayout.LayoutParams(-1, dp(70)))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            setVerticalScrollBarEnabled(false)
        }
        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(30))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestApplyInsets()

        content.addView(text(section.title, 36f).apply {
            typeface = context.resources.getFont(R.font.selawik_light)
            setAccessibilityHeading(true)
            setPadding(0, dp(8), 0, dp(24))
        })

        when (section) {
            Section.SETTINGS -> {
                category("◈", "Personalização", "Tema claro/escuro, cor de destaque e ícones") { open(Section.PERSONALIZATION) }
                category("▦", "Início", "Plano de fundo e organização dos blocos") { open(Section.START) }
                category("▣", "Blocos dinâmicos", "Fotos, pessoas, calendário, clima e mais") { open(Section.LIVE_TILES) }
                category("⚙", "Sistema", "Launcher padrão e integração Android") { open(Section.SYSTEM) }
                category("↻", "Cópia de segurança e atualização", "Exportar, importar e atualizar") { open(Section.MAINTENANCE) }
                category("ⓘ", "Sobre", "Versão, créditos e informações") { open(Section.ABOUT) }
            }
            Section.PERSONALIZATION -> {
                action("Tema claro/escuro") { open(Section.APPEARANCE_THEME) }
                action("Cor de destaque") { open(Section.COLORS) }
                action("Ícones") { open(Section.ICONS) }
                action("Temas") { open(Section.THEMES) }
            }
            Section.START -> {
                action("Cor de fundo") { onBackgroundColor() }
                action("Imagem atrás dos blocos") { onWallpaper() }
                category("▧", "Fotografia nos blocos", "Mosaico compartilhado e animação da imagem") { open(Section.PHOTOS) }
                action("Organizar início") { dismiss(); editHome() }
                action("Adicionar blocos") { dismiss(); addTiles() }
                action("Fixar Configurações do Limiar") { dismiss(); pinSettings() }
            }
            Section.LIVE_TILES -> {
                category("♙", "Pessoas", "Retratos dos contatos") { dismiss(); configureTile(Kind.PEOPLE) }
                category("▦", "Calendário", "Próximos compromissos") { dismiss(); configureTile(Kind.CALENDAR) }
                category("☼", "Clima", "Condições e previsão") { dismiss(); configureTile(Kind.WEATHER) }
                category("◷", "Relógio", "Hora e alarmes") { dismiss(); configureTile(Kind.CLOCK) }
                category("▤", "Notificações", "Acesso e conteúdo das notificações") { dismiss(); configureTile(Kind.NOTIFICATIONS) }
            }
            Section.THEMES -> {
                action("Padrão do Limiar") { presets(0); display(Section.THEMES) }
                action("Lumia Cobalto") { presets(1); display(Section.THEMES) }
                action("Violeta Translúcido") { presets(2); display(Section.THEMES) }
                action("Imagem nos blocos") { presets(3); display(Section.THEMES) }
                description("Escolha a aparência da tela inicial. A fotografia aparece através dos blocos translúcidos.")
            }
            Section.PHOTOS -> {
                action("Fotos da galeria") { dismiss(); configureTile(Kind.PHOTOS) }
                action("Mosaico") { dismiss(); openMosaic() }
                action("Pré-visualizar animação") { dismiss(); previewMosaic() }
                description("A fotografia é uma única imagem contínua: cada bloco deve revelar apenas sua região correspondente, sem miniaturas repetidas.")
                if (hasMosaic()) action("Limpar Mosaico") { dismiss(); clearMosaic() }
                description("O Mosaico revela uma fotografia contínua através dos blocos da tela inicial.")
            }
            Section.SYSTEM -> {
                action("Usar como tela inicial") { dismiss(); requestHome() }
                action("Configurações do Android") { openAndroidSettings() }
            }
            Section.MAINTENANCE -> {
                action("Cópia de segurança") { dismiss(); backup() }
                action("Atualizações") { dismiss(); checkUpdates() }
            }
            Section.ABOUT -> action("Informações e créditos") { dismiss(); about() }
            Section.APPEARANCE_THEME -> {
                action(if (preferences.lightTheme) "✓  Claro" else "Claro") {
                    preferences.lightTheme = true
                    onThemeChanged()
                    display(Section.APPEARANCE_THEME)
                }.isSelected = preferences.lightTheme
                action(if (!preferences.lightTheme) "✓  Escuro" else "Escuro") {
                    preferences.lightTheme = false
                    onThemeChanged()
                    display(Section.APPEARANCE_THEME)
                }.isSelected = !preferences.lightTheme
                description("Alterna o fundo padrão entre claro e escuro. A cor de destaque permanece independente.")
            }
            Section.COLORS -> showColors()
            Section.ICONS -> {
                for (style in AppIconStyle.entries.filterNot { it == AppIconStyle.MINIMAL }) {
                    val checked = style == preferences.iconStyle
                    action(if (checked) "✓  ${style.label}" else style.label) {
                        preferences.iconStyle = style
                        onIconsChanged()
                        display(Section.ICONS)
                    }.isSelected = checked
                }
                description("No modo Personalizado, escolha o ícone pelo menu individual do aplicativo.")
            }
        }
    }

    private fun openAndroidSettings() {
        try {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, "Ajustes do Android indisponíveis.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showColors() {
        description("Escolher uma cor redefine as cores individuais dos blocos temáticos. Você pode personalizá-los novamente depois.")
        content.addView(MetroColorGrid(context, globalTileColors(preferences.tileColor), preferences.tileColor, onColorChanged))
    }


    private fun previewCard(symbol: String, title: String, summary: String, click: () -> Unit) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isFocusable = true
            val style = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)
            setBackgroundResource(style.resourceId)
            setOnClickListener { click() }
        }
        val preview = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xff171717.toInt())
            minimumHeight = dp(112)
        }
        when (title) {
            "Fundo da tela inicial" -> {
                preview.addView(text("TELA INICIAL", 11f).apply {
                    setTextColor(secondary)
                    gravity = Gravity.CENTER
                })
                val rows = listOf(
                    listOf(0xff0063b1.toInt(), 0xff107c10.toInt(), 0xffc44e00.toInt()),
                    listOf(0xff744da9.toInt(), 0xff007c91.toInt()),
                    listOf(0xff537900.toInt(), 0xff2b5797.toInt(), 0xff767676.toInt())
                )
                rows.forEach { colors ->
                    val line = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                    }
                    colors.forEach { color ->
                        line.addView(android.view.View(context).apply {
                            setBackgroundColor(color)
                        }, LinearLayout.LayoutParams(0, dp(22), 1f).apply {
                            setMargins(dp(2), dp(2), dp(2), dp(2))
                        })
                    }
                    preview.addView(line, LinearLayout.LayoutParams(dp(190), -2))
                }
            }
            "Aparência dos blocos" -> {
                preview.addView(text("MOSAICO  •  IMAGEM CONTÍNUA", 11f).apply {
                    setTextColor(secondary)
                    gravity = Gravity.CENTER
                })
                val line = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                val mosaic = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                repeat(2) { row ->
                    val tileRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    repeat(2) { col ->
                        tileRow.addView(android.view.View(context).apply {
                            setBackgroundColor(if ((row + col) % 2 == 0) 0xff007c91.toInt() else 0xff744da9.toInt())
                        }, LinearLayout.LayoutParams(dp(30), dp(25)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                    }
                    mosaic.addView(tileRow)
                }
                val shared = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                repeat(2) { row ->
                    val tileRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    repeat(2) { col ->
                        tileRow.addView(android.view.View(context).apply {
                            setBackgroundColor(listOf(0xff285b45.toInt(), 0xff477a59.toInt(), 0xff8c7549.toInt(), 0xff385e78.toInt())[row * 2 + col])
                        }, LinearLayout.LayoutParams(dp(30), dp(25)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                    }
                    shared.addView(tileRow)
                }
                line.addView(mosaic)
                line.addView(text("→", 20f).apply { setTextColor(accent); setPadding(dp(8), 0, dp(8), 0) })
                line.addView(shared)
                preview.addView(line)
            }
            "Tela de bloqueio" -> {
                preview.addView(text("09:41", 34f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                })
                preview.addView(text("sexta-feira  •  prévia conceitual", 12f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(secondary)
                })
            }
        }
        card.addView(preview, LinearLayout.LayoutParams(-1, dp(112)))
        card.addView(text(summary, 14f).apply {
            setTextColor(secondary)
            setPadding(0, dp(8), 0, dp(2))
        })
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        })
    }

    private fun category(symbol: String, title: String, summary: String, click: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            isFocusable = true
            val style = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)
            setBackgroundResource(style.resourceId)
            setOnClickListener { click() }
        }
        row.addView(text(symbol, 27f).apply {
            gravity = Gravity.CENTER
            setTextColor(accentForeground(preferences.tileColor, accent))
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(48), -1))
        row.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(title, 19f).apply {
                typeface = context.resources.getFont(R.font.selawik_semibold)
            })
            addView(text(summary, 13f).apply {
                setTextColor(secondary)
                setPadding(0, dp(2), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("›", 25f).apply {
            gravity = Gravity.CENTER
            setTextColor(0xff777777.toInt())
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(24), -1))
        content.addView(row, LinearLayout.LayoutParams(-1, dp(72)))
        content.addView(android.view.View(context).apply {
            setBackgroundColor(0xff252525.toInt())
        }, LinearLayout.LayoutParams(-1, dp(1)))
    }

    private fun description(message: String) {
        content.addView(text(message, 16f).apply {
            setTextColor(secondary)
            setPadding(0, 0, 0, dp(16))
        })
    }

    private fun action(title: String, click: () -> Unit): TextView = text(title, 20f).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(52)
        val selectable = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
        setBackgroundResource(selectable.resourceId)
        isFocusable = true
        setOnClickListener { click() }
        content.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun text(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(primaryText)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}
