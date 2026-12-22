package io.github.soichi11208.zinna.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.KeyboardStyle
import java.io.File

/**
 * User-tunable appearance settings.
 *
 * Separate from [io.github.soichi11208.zinna.theme.KeyboardTheme]: a theme is a shareable file describing a look,
 * while these are per-device choices layered on top of whichever theme is active. Pure black is
 * about this screen's panel, and a background photo belongs to this user — neither travels with a
 * theme someone hands you.
 *
 * Backed by SharedPreferences rather than DataStore because the IME reads them synchronously while
 * building its input view, on a path where suspending would mean rendering the keyboard twice.
 */
class ImeSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private val backgroundDir = File(context.applicationContext.filesDir, BACKGROUND_DIR)

    /** Forces a true-black panel. On OLED those pixels are switched off entirely. */
    var pureBlack: Boolean
        get() = prefs.getBoolean(KEY_PURE_BLACK, false)
        set(value) = prefs.edit().putBoolean(KEY_PURE_BLACK, value).apply()

    var zenzaiPlusEnabled: Boolean
        get() = prefs.getBoolean(KEY_ZENZAI_PLUS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ZENZAI_PLUS, value).apply()
            bumpRevision()
        }

    var zenzaiMozcEnabled: Boolean
        get() = prefs.getBoolean(KEY_ZENZAI_MOZC, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ZENZAI_MOZC, value).apply()
            bumpRevision()
        }

    /** Vibrate on each key tap. Off by default in this build. */
    var keyHaptics: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HAPTICS, value).apply()
            bumpRevision()
        }

    /** 変換候補を mozc の順番（学習・予測をまぜた順）のまま出すか。オフだと読みどおりの候補を先に出す。 */
    var keepEngineOrder: Boolean
        get() = prefs.getBoolean(KEY_ENGINE_ORDER, true)
        set(value) = prefs.edit().putBoolean(KEY_ENGINE_ORDER, value).apply()

    /** 変換候補を2行で出し、▼でひろげる。 */
    var twoLineCandidates: Boolean
        get() = prefs.getBoolean(KEY_TWO_LINE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TWO_LINE, value).apply()
            bumpRevision()
        }

    /** 色のテーマ。[ColorPreset] の id。 */
    var colorPreset: String
        get() = prefs.getString(KEY_COLOR_PRESET, null) ?: "auto"
        set(value) {
            prefs.edit().putString(KEY_COLOR_PRESET, value).apply()
            bumpRevision()
        }

    /** キーの形。"flat"（文字だけ）・"outline"（枠線）・"filled"（ボタン）。 */
    var keyShape: String
        get() = prefs.getString(KEY_KEY_SHAPE, null) ?: "flat"
        set(value) {
            prefs.edit().putString(KEY_KEY_SHAPE, value).apply()
            bumpRevision()
        }

    /** ピン留めして保存したクリップボードの文章。 */
    var pinnedClips: List<String>
        get() = runCatching {
            val array = org.json.JSONArray(prefs.getString(KEY_PINNED_CLIPS, "[]"))
            (0 until array.length()).map { array.getString(it) }
        }.getOrDefault(emptyList())
        set(value) = prefs.edit().putString(KEY_PINNED_CLIPS, org.json.JSONArray(value).toString()).apply()

    /** サブキーボードの😊に出す絵文字。 */
    var favoriteEmojis: List<String>
        get() = favoriteEmojiRows.flatten()
        set(value) {
            // 1段目・2段目の分け方は残し、消えたものを除いて、新しいものは2段目の最後に足す
            val rows = favoriteEmojiRows
            val first = rows.getOrElse(0) { emptyList() }.filter { it in value }
            val second = value.filter { it !in first }
            favoriteEmojiRows = if (rows.size >= 2) listOf(first, second) else listOf(value)
        }

    /** 😊タブの段ごとの並び。1段だけなら、表示するときに半分ずつに分ける。 */
    var favoriteEmojiRows: List<List<String>>
        get() = splitRows(prefs.getString(KEY_EMOJIS, null) ?: DEFAULT_EMOJIS)
        set(value) {
            prefs.edit().putString(KEY_EMOJIS, joinRows(value)).apply()
            bumpRevision()
        }

    /** タスクメモ。本文と、済んだかどうか。 */
    var memos: List<Pair<String, Boolean>>
        get() = runCatching {
            val array = org.json.JSONArray(prefs.getString(KEY_MEMOS, "[]"))
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                o.getString("t") to o.optBoolean("d", false)
            }
        }.getOrDefault(emptyList())
        set(value) {
            val array = org.json.JSONArray()
            value.forEach { (t, d) -> array.put(org.json.JSONObject().put("t", t).put("d", d)) }
            prefs.edit().putString(KEY_MEMOS, array.toString()).apply()
        }

    /** 「じぶんで」の色。背景・キー・文字・アクセントの順に #RRGGBB。 */
    var customColors: List<String>
        get() = (prefs.getString(KEY_CUSTOM_COLORS, null) ?: DEFAULT_CUSTOM_COLORS).split(',')
            .takeIf { it.size == 4 } ?: DEFAULT_CUSTOM_COLORS.split(',')
        set(value) {
            prefs.edit().putString(KEY_CUSTOM_COLORS, value.joinToString(",")).apply()
            bumpRevision()
        }

    /** 候補の段のツールの並び。1段目と2段目の id のリスト。 */
    var toolbarRows: List<List<String>>
        get() = (prefs.getString(KEY_TOOLBAR, null) ?: ToolbarTools.DEFAULT).split('|')
            .map { row -> row.split(' ').filter { it.isNotBlank() } }
            .let { if (it.size < 2) it + listOf(emptyList()) else it.take(2) }
        set(value) {
            prefs.edit().putString(KEY_TOOLBAR, value.joinToString("|") { it.joinToString(" ") }).apply()
            bumpRevision()
        }

    /** 電卓メモ。「式 = 答え」、新しい順。 */
    var calcHistory: List<String>
        get() = (prefs.getString(KEY_CALC, null) ?: "").split('\n').filter { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_CALC, value.joinToString("\n")).apply()

    /** キーボードの下書きメモの中身。 */
    var scratchText: String
        get() = prefs.getString(KEY_SCRATCH, null) ?: ""
        set(value) = prefs.edit().putString(KEY_SCRATCH, value).apply()

    /** 日付パネルの書式の番号。 */
    var dateFormat: Int
        get() = prefs.getInt(KEY_DATE_FORMAT, 0)
        set(value) = prefs.edit().putInt(KEY_DATE_FORMAT, value).apply()

    /** 呼び出すアプリ。1行に「名前 URL」。 */
    var appLinksText: String
        get() = prefs.getString(KEY_APP_LINKS, null) ?: DEFAULT_APP_LINKS
        set(value) {
            prefs.edit().putString(KEY_APP_LINKS, value).apply()
            bumpRevision()
        }

    val appLinks: List<Pair<String, String>>
        get() = appLinksText.lines().mapNotNull { line ->
            val trimmed = line.trim()
            val at = trimmed.indexOf("http")
            if (at <= 0) return@mapNotNull null
            val name = trimmed.substring(0, at).trim()
            val url = trimmed.substring(at).trim()
            if (name.isEmpty()) null else name to url
        }

    /** キーボードの上に「文具箱の段」をいつも出すか。 */
    var stationeryBarVisible: Boolean
        get() = prefs.getBoolean(KEY_STATIONERY_BAR, true)
        set(value) {
            prefs.edit().putBoolean(KEY_STATIONERY_BAR, value).apply()
            bumpRevision()
        }

    /** 文具箱の定型文。1行に1つ。 */
    var phrases: List<String>
        get() = phrasesRaw.split('\n').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        set(value) {
            prefs.edit().putString(KEY_PHRASES, value.joinToString("\n")).apply()
            bumpRevision()
        }

    /** 設定画面で編集する、見出し（# 仕事 など）も含めた定型文の全文。 */
    val phrasesRaw: String
        get() = prefs.getString(KEY_PHRASES, null) ?: DEFAULT_PHRASES

    /** 「# 見出し」の行で分けた定型文。見出しより前のものは「その他」。 */
    val phraseGroups: List<Pair<String, List<String>>>
        get() {
            val groups = LinkedHashMap<String, MutableList<String>>()
            var current = "その他"
            for (line in phrasesRaw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }) {
                if (line.startsWith("#")) {
                    current = line.trimStart('#').trim().ifEmpty { "その他" }
                    continue
                }
                groups.getOrPut(current) { mutableListOf() }.add(line)
            }
            return groups.map { it.key to it.value.toList() }
        }

    /** ★をつけた定型文（「略称|本文」の行そのもの）。 */
    var pinnedPhrases: List<String>
        get() = (prefs.getString("pinned_phrases", null) ?: "").split('\n').filter { it.isNotEmpty() }
        set(value) = prefs.edit().putString("pinned_phrases", value.joinToString("\n")).apply()

    /** 文具箱の記号。空白区切り。 */
    var stationerySymbols: List<String>
        get() = stationerySymbolRows.flatten()
        set(value) {
            stationerySymbolRows = listOf(value)
        }

    /** 記号タブの段ごとの並び。1段だけなら、表示するときに半分ずつに分ける。 */
    var stationerySymbolRows: List<List<String>>
        get() = splitRows(prefs.getString(KEY_SYMBOLS, null) ?: DEFAULT_SYMBOLS)
        set(value) {
            prefs.edit().putString(KEY_SYMBOLS, joinRows(value)).apply()
            bumpRevision()
        }

    private fun splitRows(raw: String): List<List<String>> =
        raw.split('\n').map { line -> line.split(' ', '　').map { it.trim() }.filter { it.isNotEmpty() } }
            .filter { it.isNotEmpty() }.take(2)

    private fun joinRows(rows: List<List<String>>): String =
        rows.filter { it.isNotEmpty() }.joinToString("\n") { it.joinToString(" ") }

    /** How strongly the background image shows through, 0f–1f. */
    var backgroundOpacity: Float
        get() = prefs.getFloat(KEY_BACKGROUND_OPACITY, DEFAULT_BACKGROUND_OPACITY)
        set(value) = prefs.edit().putFloat(KEY_BACKGROUND_OPACITY, value.coerceIn(0f, 1f)).apply()

    /**
     * Multiplier on the theme's key height.
     *
     * A scale rather than an absolute height so it composes with whatever theme is active instead
     * of overriding a value the theme author chose. The range stops well short of filling the
     * screen: past that the candidate strip and the editor stop sharing the display usefully.
     *
     * Defaults slightly above the theme's own height. The theme value read well in the layout
     * editor and short in the hand, and 106% is where it stopped feeling cramped without eating
     * screen. Anyone who has already moved the slider keeps what they chose — this is only the
     * value for a setting nobody has touched.
     */
    /** 英数をフローティング（かなの上に浮かぶパネル）で出す。v2 の初期値はオン。 */
    var floatingAlnum: Boolean
        get() = prefs.getBoolean(KEY_FLOATING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_FLOATING, value).apply()
            bumpRevision()
        }

    /** 英数パネルの位置・大きさ・透明度・配列など。 */
    var floatState: io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel.State
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(KEY_FLOAT_STATE, null) ?: "{}")
            val d = io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel.State()
            io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel.State(
                layout = o.optString("layout", d.layout),
                scale = o.optDouble("scale", d.scale.toDouble()).toFloat(),
                alpha = o.optDouble("alpha", d.alpha.toDouble()).toFloat(),
                x = o.optDouble("x", d.x.toDouble()).toFloat(),
                y = o.optDouble("y", d.y.toDouble()).toFloat(),
                pinned = o.optBoolean("pinned", d.pinned),
                docked = o.optBoolean("docked", d.docked),
                autoHide = o.optBoolean("autoHide", d.autoHide),
                heightScale = o.optDouble("heightScale", d.heightScale.toDouble()).toFloat(),
            )
        }.getOrDefault(io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel.State())
        set(v) = prefs.edit().putString(KEY_FLOAT_STATE, org.json.JSONObject()
            .put("layout", v.layout).put("scale", v.scale.toDouble()).put("alpha", v.alpha.toDouble())
            .put("x", v.x.toDouble()).put("y", v.y.toDouble()).put("pinned", v.pinned)
            .put("docked", v.docked).put("autoHide", v.autoHide)
            .put("heightScale", v.heightScale.toDouble()).toString()).apply()

    /** 英数パネルを出していたか（ピン留め中なら次も出す）。 */
    var floatVisible: Boolean
        get() = prefs.getBoolean(KEY_FLOAT_VISIBLE, false)
        set(value) = prefs.edit().putBoolean(KEY_FLOAT_VISIBLE, value).apply()

    /**
     * v2（コンパクト版）に初めて切り替えたときに一度だけ、見た目の初期値を合わせる。
     * 登録した記号・絵文字・定型文・背景画像などのデータはそのまま残す。
     */
    fun migrateToV2IfNeeded() {
        migrateDesignIfNeeded()
        if (prefs.getBoolean(KEY_V2_DONE, false)) return
        prefs.edit()
            .putBoolean(KEY_STATIONERY_BAR, false)
            .putBoolean(KEY_TWO_LINE, false)
            .putString(KEY_TOOLBAR, ToolbarTools.V2_DEFAULT)
            .putFloat(KEY_STRIP_SCALE, 1f)
            .putBoolean(KEY_V2_DONE, true)
            .apply()
        bumpRevision()
    }

    /** v2 デザイン：キーをカード型に。英数パネルは勝手にしまわない。1回だけ。 */
    private fun migrateDesignIfNeeded() {
        if (!prefs.getBoolean("v2_merge_emoji_done", false)) {
            // 絵文字と記号は同じ一覧なので、ボタンは「絵文字」1つにまとめる
            val rows = toolbarRows
            if (rows.flatten().contains("emoji") && rows.flatten().contains("symbol")) {
                toolbarRows = rows.map { r -> r.filter { it != "symbol" } }
            }
            prefs.edit().putBoolean("v2_merge_emoji_done", true).apply()
            bumpRevision()
        }
        if (!prefs.getBoolean("v2_look2_done", false)) {
            // クリップボードと連番のボタンが並びに無ければ、定型文（無ければ先頭）のとなりに足す
            val rows = toolbarRows.map { it.toMutableList() }
            val missing = listOf("clipboard", "number").filter { id -> rows.none { id in it } }
            val row = rows.firstOrNull { "phrase" in it } ?: rows[0]
            row.addAll(if ("phrase" in row) row.indexOf("phrase") + 1 else 0, missing)
            toolbarRows = rows
            prefs.edit()
                .putString(KEY_COLOR_PRESET, "starry")
                .putString(KEY_KEY_SHAPE, "glass")
                .putBoolean("v2_look2_done", true)
                .apply()
            bumpRevision()
        }
        if (!prefs.getBoolean("v2_tools1_done", false)) {
            // ツールは1段に。よく使うものを先頭に、連番・日付は後ろへ
            val now = toolbarRows.flatten()
            val first = listOf("alnum", "emoji", "phrase", "edit", "copy", "paste", "clipboard", "mypanel", "profile")
            val last = listOf("number", "date")
            toolbarRows = listOf(first + now.filter { it !in first && it !in last && it != "symbol" } + last)
            bumpRevision()
            prefs.edit().putBoolean("v2_tools1_done", true).apply()
        }
        if (prefs.getBoolean("v2_design_done", false)) return
        floatState = floatState.copy(autoHide = false)
        prefs.edit()
            .putString(KEY_KEY_SHAPE, "glass")
            .putBoolean("v2_design_done", true)
            .apply()
        bumpRevision()
    }

    /** アプリごとに切り替わるセット。先頭はいつも「共通」。 */
    var profiles: List<Profile>
        get() = runCatching {
            val a = org.json.JSONArray(prefs.getString("profiles", null) ?: return Profile.DEFAULTS)
            List(a.length()) { Profile.fromJson(a.getJSONObject(it)) }
        }.getOrNull()?.takeIf { it.firstOrNull()?.id == Profile.COMMON } ?: Profile.DEFAULTS
        set(value) {
            val a = org.json.JSONArray()
            value.forEach { a.put(it.toJson()) }
            prefs.edit().putString("profiles", a.toString()).apply()
            bumpRevision()
        }

    fun updateProfile(next: Profile) {
        profiles = profiles.map { if (it.id == next.id) next else it }
    }

    /** アプリ（パッケージ名）→ セットの id とアプリの名前。 */
    var appProfiles: Map<String, Pair<String, String>>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString("app_profiles", null) ?: "{}")
            o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { it.getString(0) to it.getString(1) } }
        }.getOrDefault(emptyMap())
        set(value) {
            val o = org.json.JSONObject()
            value.forEach { (k, v) -> o.put(k, org.json.JSONArray(listOf(v.first, v.second))) }
            prefs.edit().putString("app_profiles", o.toString()).apply()
            bumpRevision()
        }

    fun profileFor(packageName: String?): Profile {
        val all = profiles
        val id = packageName?.let { appProfiles[it]?.first }
        return all.firstOrNull { it.id == id } ?: all[0]
    }

    /** キーの濃さ（0 で透明、1 で不透明）。キーの形ごとに覚える。 */
    fun keyAlpha(shape: String): Float = prefs.getFloat("key_alpha_$shape", when (shape) {
        "glass" -> 0.16f
        "card" -> 0.92f
        else -> 0.85f
    })

    fun setKeyAlpha(shape: String, value: Float) {
        prefs.edit().putFloat("key_alpha_$shape", value.coerceIn(0f, 1f)).apply()
        bumpRevision()
    }

    /** 背景写真の明るさ（1 で元のまま）。 */
    var backgroundBrightness: Float
        get() = prefs.getFloat("background_brightness", 1f)
        set(value) {
            prefs.edit().putFloat("background_brightness", value.coerceIn(0.2f, 1.5f)).apply()
            bumpRevision()
        }

    /** 連番の形（[io.github.soichi11208.zinna.keyboard.Numbering] の型）。 */
    var numberFormat: String
        get() = prefs.getString("number_format", null) ?: io.github.soichi11208.zinna.keyboard.Numbering.BUILT_IN[0]
        set(value) = prefs.edit().putString("number_format", value).apply()

    var numberNext: Int
        get() = prefs.getInt("number_next", 1)
        set(value) = prefs.edit().putInt("number_next", value.coerceIn(1, 200)).apply()

    /** 番号で始まる行で改行したとき、次の番号を付けるか。 */
    var numberAuto: Boolean
        get() = prefs.getBoolean("number_auto", true)
        set(value) = prefs.edit().putBoolean("number_auto", value).apply()

    /** 自分で足した連番の形の見本（1行に1つ。「第1話」など）。 */
    var numberSamples: String
        get() = prefs.getString("number_samples", null) ?: ""
        set(value) = prefs.edit().putString("number_samples", value).apply()

    val numberCustom: List<String>
        get() = numberSamples.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            .map { io.github.soichi11208.zinna.keyboard.Numbering.fromSample(it) }.distinct()

    /** 英数パネルが動ける透明な場所の高さ（dp）。 */
    var floatAreaDp: Float
        get() = prefs.getFloat("float_area_dp", 300f)
        set(value) {
            prefs.edit().putFloat("float_area_dp", value.coerceIn(200f, 600f)).apply()
            bumpRevision()
        }

    /** キーボードが止まってしまったときの記録。次に開けるよう、英数パネルは出さない状態に戻す。 */
    fun recordCrash(text: String) {
        prefs.edit().putString("last_crash", text).putBoolean(KEY_FLOAT_VISIBLE, false).commit()
    }

    var lastCrash: String?
        get() = prefs.getString("last_crash", null)
        set(value) = prefs.edit().putString("last_crash", value).apply()

    /** サブキーボード（記号・英数…の段）の高さと文字の大きさ。メインのキーを押しやすくするため、初期は小さめ。 */
    var barScale: Float
        get() = prefs.getFloat(KEY_BAR_SCALE, 0.72f)
        set(value) {
            prefs.edit().putFloat(KEY_BAR_SCALE, value.coerceIn(0.5f, 1.2f)).apply()
            bumpRevision()
        }

    /** 変換候補・ツールの段の高さ。 */
    var stripScale: Float
        get() = prefs.getFloat(KEY_STRIP_SCALE, 0.85f)
        set(value) {
            prefs.edit().putFloat(KEY_STRIP_SCALE, value.coerceIn(0.6f, 1.2f)).apply()
            bumpRevision()
        }

    var keyHeightScale: Float
        get() = prefs.getFloat(KEY_HEIGHT_SCALE, DEFAULT_KEY_HEIGHT_SCALE)
        set(value) = prefs.edit()
            .putFloat(KEY_HEIGHT_SCALE, value.coerceIn(MIN_KEY_HEIGHT_SCALE, MAX_KEY_HEIGHT_SCALE))
            .apply()

    /**
     * Flick, qwerty, or one of each. See [KeyboardStyle].
     *
     * Stored by name so adding a combination later does not invalidate what is on disk; an
     * unreadable value falls back to flick rather than leaving the user with no keyboard.
     */
    var keyboardStyle: KeyboardStyle
        get() = KeyboardStyle.of(prefs.getString(KEY_KEYBOARD_STYLE, null))
        set(value) {
            prefs.edit().putString(KEY_KEYBOARD_STYLE, value.name).apply()
            bumpRevision()
        }

    /**
     * What a flick key shows while it is held. See [FlickGuideStyle].
     *
     * Defaults to the preview: the cross of four directions covers the neighbouring keys, which is
     * where the eye is looking, and most of the time only one of the four is wanted.
     */
    var flickGuideStyle: FlickGuideStyle
        get() = FlickGuideStyle.of(prefs.getString(KEY_FLICK_GUIDE, null))
        set(value) {
            prefs.edit().putString(KEY_FLICK_GUIDE, value.name).apply()
            bumpRevision()
        }

    /**
     * Overrides [flickGuideStyle] with the full cross on the symbol plane.
     *
     * The preview answers "what will this type", which is enough on the kana plane because the four
     * directions of か are already known. The symbol plane is the opposite case: nobody remembers
     * that ※ hides on 7 or that ≦ is up from ±, and the preview only speaks once the finger is
     * already moving the right way. On by default for that reason — the plane it affects is small,
     * and it is the one place the cross earns the keys it covers.
     */
    var showAllDirectionsOnSymbolPlane: Boolean
        get() = prefs.getBoolean(KEY_SYMBOL_ALL_DIRECTIONS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SYMBOL_ALL_DIRECTIONS, value).apply()
            bumpRevision()
        }

    /**
     * The keyboard background image, or null for a plain colour.
     *
     * A copy under our own files directory, not the content URI the user picked: the IME runs in a
     * process that never held the SAF grant, and the picked document can be deleted or unmounted
     * at any time. Copying makes the setting survive both.
     */
    val backgroundImage: File?
        get() = File(backgroundDir, BACKGROUND_FILE).takeIf { it.isFile }

    /** Replaces the background image with [bytes]. */
    fun setBackgroundImage(bytes: ByteArray) {
        backgroundDir.mkdirs()
        File(backgroundDir, BACKGROUND_FILE).writeBytes(bytes)
        bumpRevision()
    }

    fun clearBackgroundImage() {
        File(backgroundDir, BACKGROUND_FILE).delete()
        bumpRevision()
    }

    /**
     * Changes whenever anything here does.
     *
     * The IME compares this against the value it built its current view from, so it can rebuild
     * exactly when something moved instead of on every input session.
     */
    val revision: Int
        get() = prefs.getInt(KEY_REVISION, 0) +
            (if (pureBlack) 1 shl 16 else 0) +
            (backgroundOpacity * 100).toInt() * (1 shl 8) +
            (keyHeightScale * 100).toInt() * (1 shl 20)

    private fun bumpRevision() {
        prefs.edit().putInt(KEY_REVISION, prefs.getInt(KEY_REVISION, 0) + 1).apply()
    }

    companion object {
        /** Also the name [io.github.soichi11208.zinna.mozc.ProfileBackup] stores these under. */
        const val NAME = "ime_settings"
        private const val KEY_PURE_BLACK = "pure_black"
        private const val KEY_ZENZAI_PLUS = "zenzai_plus_enabled"
        private const val KEY_ZENZAI_MOZC = "zenzai_mozc_enabled"
        private const val KEY_BACKGROUND_OPACITY = "background_opacity"
        private const val KEY_REVISION = "revision"
        const val BACKGROUND_DIR = "backgrounds"
        private const val BACKGROUND_FILE = "keyboard_background"
        private const val KEY_HEIGHT_SCALE = "key_height_scale"
        private const val KEY_KEYBOARD_STYLE = "keyboard_style"
        private const val KEY_FLICK_GUIDE = "flick_guide_style"
        private const val KEY_SYMBOL_ALL_DIRECTIONS = "symbol_all_directions"
        private const val KEY_HAPTICS = "key_haptics"
        private const val KEY_STATIONERY_BAR = "stationery_bar_visible"
        private const val KEY_ENGINE_ORDER = "keep_engine_order"
        private const val KEY_TWO_LINE = "two_line_candidates"
        private const val KEY_COLOR_PRESET = "color_preset"
        private const val KEY_KEY_SHAPE = "key_shape"
        private const val KEY_PINNED_CLIPS = "pinned_clips"
        private const val KEY_APP_LINKS = "app_links"
        private const val KEY_EMOJIS = "favorite_emojis"
        private const val KEY_DATE_FORMAT = "date_format"
        private const val KEY_MEMOS = "memos"
        private const val KEY_SCRATCH = "scratch_text"
        private const val KEY_TOOLBAR = "toolbar_rows"
        private const val KEY_CALC = "calc_history"
        private const val KEY_BAR_SCALE = "bar_scale"
        private const val KEY_FLOATING = "floating_alnum"
        private const val KEY_FLOAT_STATE = "float_state"
        private const val KEY_FLOAT_VISIBLE = "float_visible"
        private const val KEY_V2_DONE = "v2_migrated"
        private const val KEY_STRIP_SCALE = "strip_scale"
        private const val KEY_CUSTOM_COLORS = "custom_colors"
        const val DEFAULT_CUSTOM_COLORS = "#E8F4EF,#FFFFFF,#2F4F44,#5FAF92"
        const val DEFAULT_EMOJIS = "😊 🥰 😆 🤣 😭 🥺 🙏 👍 👏 ✨ 🎉 💕 ❤️ ♡ 🙇‍♀️ 💦 ☕ 🌸"
        const val DEFAULT_APP_LINKS = """ぺたっと帳 https://claude.ai/artifact/GhMEugQVzeFPoTyKNTkf8H
ことのは文具箱 https://claude.ai/artifact/S8xrezkCDEetB1VJbeQWDQ
返信おまかせ屋 https://claude.ai/artifact/VtJq25W4zHVPx5JCvCaGmE
トーク預かり所 https://claude.ai/artifact/JU1e7t4SmvhX4GbWa6EH2k
ぱっとメモ https://claude.ai/artifact/Q7xSy7rGVP7oAAW6ZVi5Rj
けいさん帖 https://claude.ai/artifact/SSgvdHk3kciCeWQAfCWdM7
わたしのアプリ棚 https://claude.ai/artifact/YLK6jV6Q4Vm4ue4ZgyVfZ1"""
        private const val KEY_PHRASES = "stationery_phrases"
        private const val KEY_SYMBOLS = "stationery_symbols"
        const val DEFAULT_PHRASES =
            "おつかれ|お疲れ様です。\nよろしく|よろしくお願いいたします。\nありがとう|ありがとうございます！\nすばらしい|素晴らしいです♡"
        /** 対になるかっこは1つの記号として扱い、間にカーソルを置く。 */
        const val DEFAULT_SYMBOLS =
            "（） 「」 『』 【】 〜 ・ ① ② ③ ④ ⑤ ⑥ ⑦ ⑧ ⑨ ⑩ ♡ ☆ ♪ ※ → … ー ！ ？ ： ／"
        const val DEFAULT_BACKGROUND_OPACITY = 0.45f
        const val DEFAULT_KEY_HEIGHT_SCALE = 1.06f
        const val MIN_KEY_HEIGHT_SCALE = 0.7f
        const val MAX_KEY_HEIGHT_SCALE = 1.5f
    }
}
