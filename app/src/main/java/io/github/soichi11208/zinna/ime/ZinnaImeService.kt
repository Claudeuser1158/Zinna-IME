package io.github.soichi11208.zinna.ime

import android.content.Context
import android.content.ClipboardManager
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.UnderlineSpan
import android.util.Log
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding
import io.github.soichi11208.zinna.R
import io.github.soichi11208.zinna.keyboard.CandidateStripView
import io.github.soichi11208.zinna.keyboard.FlickDirection
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.FlickKeyboardView
import io.github.soichi11208.zinna.keyboard.InputStyle
import io.github.soichi11208.zinna.keyboard.KeyAction
import io.github.soichi11208.zinna.keyboard.KeyOutput
import io.github.soichi11208.zinna.keyboard.KeySpec
import io.github.soichi11208.zinna.keyboard.KeyboardLayout
import io.github.soichi11208.zinna.keyboard.KeyboardPanelView
import io.github.soichi11208.zinna.keyboard.LayoutRepository
import io.github.soichi11208.zinna.keyboard.ToolPanelView
import io.github.soichi11208.zinna.keyboard.StationeryBarView
import io.github.soichi11208.zinna.settings.ImeSettings
import io.github.soichi11208.zinna.theme.KeyboardTheme
import io.github.soichi11208.zinna.theme.MaterialYouTheme
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Context as MozcContext
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.KeyEvent
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The input method itself.
 *
 * Responsibilities are kept narrow on purpose: translate [KeyOutput]s into mozc calls, and push
 * mozc's resulting [MozcSession.State] into the editor and the candidate strip. Flick geometry
 * lives in [FlickKeyboardView], conversion lives in mozc, and layout/theme data lives in
 * [LayoutRepository].
 */
class ZinnaImeService : InputMethodService() {

    private lateinit var repository: LayoutRepository
    private lateinit var settings: ImeSettings
    private lateinit var session: ConversionSession
    private lateinit var zenzai: ZenzaiEngine
    private var zenzaiCandidate: MozcSession.Candidate? = null
    private var zenzaiDictionary = emptyList<io.github.soichi11208.zinna.mozc.UserDictionary.Entry>()
    private val conversionSettingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "zenzai_plus_enabled" || key == "zenzai_mozc_enabled") {
            if (isComposing) render(session.submit())
            cancelZenzai()
            session.setZenzaiEnabled(settings.zenzaiPlusEnabled, settings.zenzaiMozcEnabled)
            if (settings.zenzaiPlusEnabled && settings.zenzaiMozcEnabled) {
                io.github.soichi11208.zinna.mozc.UserDictionary(this).sync()
            }
            zenzai.setEnabled(settings.zenzaiPlusEnabled)
            lastState = null
            isComposing = false
            if (settings.zenzaiPlusEnabled) zenzai.syncDictionary { zenzaiDictionary = it }
            else zenzaiDictionary = emptyList()
            showIdleActions()
        } else if (key == io.github.soichi11208.zinna.mozc.UserDictionary.REVISION_KEY && settings.zenzaiPlusEnabled) {
            zenzai.syncDictionary { zenzaiDictionary = it }
        }
    }

    private var keyboardView: FlickKeyboardView? = null
    private var toolPanel: ToolPanelView? = null
    private var stationeryBar: StationeryBarView? = null
    /** 変換候補とツールの列を重ねて入れる箱。打っていないときはツール、打っているときは候補。 */
    private var stripBox: android.widget.FrameLayout? = null
    private var idleToolbar: View? = null
    private var barHeightPx = 0
    private var candidateView: CandidateStripView? = null
    private var layout: KeyboardLayout? = null
    private var theme: KeyboardTheme = KeyboardTheme.Default

    /**
     * Whether mozc currently holds a composition. Mirrors the last rendered state so Enter can
     * decide between 確定 and the editor's action *before* it submits and destroys the evidence.
     */
    private var isComposing = false

    /** [ImeSettings.revision] the current input view was built from. */
    private var builtFromRevision = Int.MIN_VALUE

    /** 今入力しているアプリと、そのアプリに割り当てたセット。 */
    private var currentPackage: String? = null
    private var activeProfile = io.github.soichi11208.zinna.settings.Profile.DEFAULTS[0]

    private fun appLabel(packageName: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    private val clipboard = ClipboardHistory(limit = 40)
    private var clipboardManager: ClipboardManager? = null
    private enum class StripContent { IDLE_ACTIONS, CANDIDATES, CLIPBOARD }
    private var stripContent = StripContent.IDLE_ACTIONS
    private val clipboardUiHandler = Handler(Looper.getMainLooper())
    private val clipboardPoller = Executors.newSingleThreadScheduledExecutor()
    private var clipboardPollingActive = false
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (clipboard.record(clipboardManager)) refreshClipboardDisplay()
    }

    private fun refreshClipboardDisplay() {
        // Composition can still exist while the strip shows actions or clipboard history.
        // Refresh what is actually displayed, even if the input window is temporarily hidden.
        when (stripContent) {
            StripContent.CLIPBOARD -> showClipboard()
            StripContent.IDLE_ACTIONS -> showIdleActions()
            StripContent.CANDIDATES -> Unit
        }
    }

    /** The table key the previous keystroke sent, for [endTogglingIfRepeat]. */
    private var lastTableKey: String? = null

    /**
     * Whether [MozcSession.clientContext] still describes where the cursor actually is.
     *
     * Reading the text around the cursor is a round trip to the edited app, so it is not something
     * to do per keystroke. It only has to be right when a composition *starts* — that is the moment
     * mozc rebuilds its history from it — and the cursor cannot move under us while one is in
     * progress without [onUpdateSelection] saying so.
     */
    private var clientContextValid = false

    /** What the strip is worth when it is not covering the keyboard. */
    private var collapsedStripHeight = 0

    /** The last state mozc rendered, so the expand chip can redraw from it. */
    private var lastState: MozcSession.State? = null

    /**
     * The system-bar insets last dispatched to us.
     *
     * Kept because a view built mid-session may never be handed them again: the window's insets
     * have not changed, so nothing re-dispatches, and a fresh panel would sit at zero padding with
     * its bottom row under the navigation bar. Seeding from these makes the rebuilt view correct on
     * its first frame instead of waiting for a dispatch that may not come.
     */
    private var systemInsetLeft = 0
    private var systemInsetRight = 0
    private var systemInsetBottom = 0

    override fun onCreate() {
        super.onCreate()
        repository = LayoutRepository(this)
        settings = ImeSettings(this)
        settings.migrateToV2IfNeeded()
        installCrashRecorder()
        session = ConversionSession(this)
        zenzai = ZenzaiEngine(this) {
            Toast.makeText(this, "zenzai-plusの処理に失敗しました。かな入力は引き続き利用できます", Toast.LENGTH_LONG).show()
        }
        getSharedPreferences(ImeSettings.NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(conversionSettingsListener)
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipboardListener)
        clipboardPollingActive = true
        val manager = clipboardManager
        // Capture while the keyboard is hidden too. Clipboard IPC runs off the UI thread so
        // missing notifications or a slow clipboard service cannot delay keystrokes.
        clipboardPoller.scheduleWithFixedDelay({
            val text = ClipboardHistory.readText(manager)
            if (text != null) clipboardUiHandler.post {
                if (clipboardPollingActive && clipboard.add(text)) refreshClipboardDisplay()
            }
        }, 0, 250, TimeUnit.MILLISECONDS)
        if (!session.isAvailable) {
            // Without the native engine there is nothing useful to do; the keyboard still renders
            // so the user can switch away rather than being stuck with a dead input field.
            Log.e(TAG, "mozc engine unavailable — conversion disabled")
        }
    }

    override fun onCreateInputView(): View {
        scratchActive = false
        val loaded = repository.loadLayout(settings.keyboardStyle.defaultLayoutId)
            ?: repository.loadLayout(LayoutRepository.DEFAULT_LAYOUT_ID)
        if (loaded == null) Log.e(TAG, "default layout missing from assets")
        layout = loaded
        activeProfile = settings.profileFor(currentPackage)
        theme = resolveTheme()

        val root = KeyboardPanelView(this).apply {
            // The IME window runs edge-to-edge from targetSdk 35, so it extends underneath the
            // navigation bar and the bottom key row ends up beneath the gesture pill. Padding the
            // panel lifts the keys clear while its own background keeps covering the strip behind
            // the bar, so the keyboard still reaches the bottom of the screen.
            background = io.github.soichi11208.zinna.theme.ThemeResolver.background(this@ZinnaImeService.theme)
            setBackgroundImage(settings.backgroundImage, settings.backgroundOpacity, settings.backgroundBrightness)
            // Start from what we already know, so a rebuild triggered by a settings change is
            // padded before it draws rather than after the next dispatch — which, since the
            // window's insets did not change, may never arrive.
            updatePadding(
                left = systemInsetLeft,
                right = systemInsetRight,
                bottom = systemInsetBottom,
            )
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.navigationBars() or
                        WindowInsetsCompat.Type.displayCutout()
                )
                systemInsetLeft = bars.left
                systemInsetRight = bars.right
                systemInsetBottom = bars.bottom
                view.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
                WindowInsetsCompat.CONSUMED
            }
            // And ask for a fresh dispatch once attached, so a stale seed (after a rotation, say)
            // is corrected rather than persisting for the rest of the session.
            doOnAttach { ViewCompat.requestApplyInsets(it) }
        }

        val candidates = CandidateStripView(this, twoLines = settings.twoLineCandidates).apply {
            theme = this@ZinnaImeService.theme
            listener = CandidateStripView.OnCandidateSelectedListener(::onCandidateSelected)
            // Expanding covers the keyboard rather than squeezing it: a two-row keyboard is not
            // usable, and there is nothing to type while reading the list anyway.
            expandedListener = CandidateStripView.OnExpandedChangeListener { open ->
                keyboardView?.visibility = if (open) View.GONE else View.VISIBLE
                stationeryBar?.visibility =
                    if (open || !settings.stationeryBarVisible) View.GONE else View.VISIBLE
                stripBox?.let { box ->
                    (box.layoutParams as? LinearLayout.LayoutParams)?.let {
                        it.height =
                            if (open) LinearLayout.LayoutParams.MATCH_PARENT else collapsedStripHeight
                        box.layoutParams = it
                    }
                }
            }
        }
        val stripRows = if (settings.twoLineCandidates) 1.55f else 1f
        val stripHeight = (theme.keyHeightDp * 0.8f * stripRows * settings.stripScale * resources.displayMetrics.density).toInt()
            .let { if (theme.cardKeys) it.coerceAtLeast((50 * resources.displayMetrics.density).toInt()) else it }
        collapsedStripHeight = stripHeight

        val keyboard = FlickKeyboardView(this).apply {
            theme = this@ZinnaImeService.theme
            layout = loaded
            guideOverflowTop = stripHeight.toFloat()
            guideStyle = guideStyleFor(loaded)
            listener = FlickKeyboardView.OnKeyOutputListener(::onKeyOutput)
        }

        // サブキーボード → 変換候補（打っていないときはツールの列）→ キーボード の順
        val barHeight = (StationeryBarView.HEIGHT_DP * settings.barScale * resources.displayMetrics.density).toInt()
        val bar = StationeryBarView(
            context = this,
            theme = theme,
            haptics = settings.keyHaptics,
            symbols = settings.stationerySymbolRows,
            phrases = settings.phrases,
            emojis = settings.favoriteEmojiRows,
            onText = { text, cursorBack -> toolListener.onToolText(text, cursorBack, close = false) },
            onBackspace = { handleBackspace() },
            onMoreEmoji = { openToolPanel(ToolPanelView.Mode.EMOJI) },
            textScale = settings.barScale,
            withAlnum = !settings.floatingAlnum,
        )
        // 英数タブのときは変換候補の段を隠して、その高さぶんサブキーボードを大きくする
        barHeightPx = barHeight
        bar.onWideChanged = { _ ->
            candidates.expanded = false
            applyBarLayout()
        }
        if (!settings.stationeryBarVisible) bar.visibility = View.GONE
        // 下書きメモはサブキーボードと同じ場所に、少し高めに出す
        val scratch = buildScratchView().apply { visibility = View.GONE }
        scratchView = scratch
        root.addView(scratch, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, barHeight + (24 * resources.displayMetrics.density).toInt()))
        root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, barHeight))
        stationeryBar = bar
        val toolbar = buildToolbar()
        val box = android.widget.FrameLayout(this).apply {
            addView(candidates, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            ))
            // ツールは候補の段いっぱいに広げる（2段ならちょうど埋まる。1段なら真ん中に）
            val toolbarHeight = android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            addView(toolbar, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                toolbarHeight,
                android.view.Gravity.CENTER_VERTICAL,
            ))
        }
        stripBox = box
        idleToolbar = toolbar
        root.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, stripHeight))
        root.addView(
            keyboard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val panel = ToolPanelView(
            context = this,
            theme = theme,
            haptics = settings.keyHaptics,
            symbols = settings.stationerySymbols,
            phrases = settings.phrases,
            listener = toolListener,
            clipHistory = {
                clipboard.record(clipboardManager)
                clipboard.items()
            },
            pinnedClips = { settings.pinnedClips },
            apps = settings.appLinks,
            favoriteEmojis = { settings.favoriteEmojis },
            dateFormat = settings.dateFormat,
            memos = { settings.memos },
            calcHistory = { settings.calcHistory },
            phraseGroups = settings.phraseGroups,
            pinnedPhrases = { settings.pinnedPhrases },
            clipTime = { clipboard.timeOf(it) },
            numbers = settings,
            profile = activeProfile,
            appName = { currentPackage?.let { appLabel(it) } },
        ).apply { visibility = View.GONE }
        root.addView(
            panel,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0),
        )
        toolPanel = panel

        candidateView = candidates
        stripContent = StripContent.IDLE_ACTIONS
        keyboardView = keyboard
        builtFromRevision = settings.revision
        loaded?.let { session.applyInputStyle(it.inputStyle) }
        keyboardRoot = root
        floatPanel = null
        if (!settings.floatingAlnum) {
            floatArea = null
            return root
        }
        // キーボードの上に、英数パネルを浮かべるための透明な置き場所を足す。
        // ここはタッチを素通りさせ（onComputeInsets）、アプリの画面も縮めない。
        val area = android.widget.FrameLayout(this).apply { clipChildren = false }
        floatArea = area
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(area, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                // 設定の高さ。ただし画面の半分は超えない
                (settings.floatAreaDp * resources.displayMetrics.density).toInt()
                    .coerceAtMost((resources.displayMetrics.heightPixels * 0.5f).toInt()),
            ))
            addView(root, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        // ピン留めしたまま閉じたパネルは、次に開いたときも出しておく
        if (settings.floatState.pinned && settings.floatVisible) area.post { safely("restore") { showFloating() } }
        return outer
    }

    // ---- 英数フローティング ---------------------------------------------------------------------

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        // キーボードを閉じたら、ピン留めしていない英数パネルもしまう
        floatPanel?.let { p -> if (p.visibility == View.VISIBLE && !p.state.pinned) hideFloating() }
    }

    private var keyboardRoot: View? = null
    private var floatArea: android.widget.FrameLayout? = null
    private var floatPanel: io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel? = null
    private var dragBase: Pair<Int, Int>? = null

    /** 止まってしまったときに原因を残し、次は英数パネルを出さずに開けるようにする。 */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashRecorder) return
        Thread.setDefaultUncaughtExceptionHandler(CrashRecorder(settings, previous))
    }

    private class CrashRecorder(
        val settings: ImeSettings,
        val previous: Thread.UncaughtExceptionHandler?,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching {
                val time = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.JAPAN).format(java.util.Date())
                settings.recordCrash("$time\n" + android.util.Log.getStackTraceString(e).take(5000))
            }
            previous?.uncaughtException(t, e)
        }
    }

    /** 英数パネルまわりで何か起きても、キーボードごと止めない。 */
    private inline fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            android.util.Log.e("ZinnaFloat", what, e)
            val time = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.JAPAN).format(java.util.Date())
            settings.lastCrash = "$time（止まらずに続行）$what\n" + android.util.Log.getStackTraceString(e).take(3000)
        }
    }

    private fun toggleFloating() {
        if (floatArea == null) {
            stationeryBar?.showAlnum()
            return
        }
        if (floatPanel?.visibility == View.VISIBLE) hideFloating() else showFloating()
    }

    private fun showFloating() {
        val area = floatArea ?: return
        val panel = floatPanel ?: io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel(
            this, theme, settings.keyHaptics, settings.floatState.copy(layout = "qwerty"),
            object : io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel.Callbacks {
                override fun onText(text: String) = toolListener.onToolText(text, 0, close = false)
                override fun onBackspace() = handleBackspace()
                override fun onEnter() = handleEnter()
                override fun onClose() = hideFloating()
                override fun onStateChanged(state: io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel.State) {
                    settings.floatState = state
                    area.post { positionFloating() }
                }
            },
        ).also { p ->
            p.onDrag = { dx, dy, finished -> dragFloating(dx, dy, finished) }
            p.onResize = { ws, hs, finished -> resizeFloating(ws, hs, finished) }
            area.addView(p, io.github.soichi11208.zinna.keyboard.FloatingAlnumPanel.layoutParams())
            floatPanel = p
        }
        // 開くときは、いつもパソコンと同じ並び（QWERTY）から
        if (panel.visibility != View.VISIBLE && panel.state.layout != "qwerty") panel.setState(panel.state.copy(layout = "qwerty"))
        panel.visibility = View.VISIBLE
        settings.floatVisible = true
        area.post { positionFloating() }
    }

    private fun hideFloating() {
        floatPanel?.visibility = View.GONE
        settings.floatVisible = false
        floatArea?.requestLayout()
    }

    /** 保存してある割合の位置に置く。ドッキング中は、かなキーボードのすぐ上に横いっぱいで置く。 */
    private fun positionFloating() {
        safely("positionFloating") {
            val area = floatArea ?: return@safely
            val panel = floatPanel ?: return@safely
            if (panel.visibility != View.VISIBLE || area.width == 0) return@safely
            val state = panel.state
            val width = panel.panelWidth(area.width)
            panel.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(area.height, View.MeasureSpec.AT_MOST),
            )
            val h = panel.measuredHeight
            val lp = panel.layoutParams as android.widget.FrameLayout.LayoutParams
            lp.width = width
            lp.leftMargin = if (state.docked) 0 else ((area.width - width) * state.x).toInt().coerceAtLeast(0)
            lp.topMargin = if (state.docked) (area.height - h).coerceAtLeast(0) else ((area.height - h) * state.y).toInt().coerceAtLeast(0)
            panel.layoutParams = lp
        }
    }

    /** 右下のつまみで大きさを変える。引っぱっている間は幅だけ、離したらキーの高さも変える。 */
    private fun resizeFloating(widthScale: Float, heightScale: Float, finished: Boolean) {
        safely("resizeFloating") {
            val area = floatArea ?: return@safely
            val panel = floatPanel ?: return@safely
            val lp = panel.layoutParams as android.widget.FrameLayout.LayoutParams
            val w = (resources.displayMetrics.density * 300 * widthScale).toInt().coerceIn(1, area.width.coerceAtLeast(1))
            lp.width = w
            lp.leftMargin = lp.leftMargin.coerceIn(0, (area.width - w).coerceAtLeast(0))
            panel.layoutParams = lp
            if (finished) {
                val x = if (area.width - w > 0) lp.leftMargin.toFloat() / (area.width - w) else 0.5f
                val y = if (panel.state.docked) 1f else panel.state.y
                val next = panel.state.copy(scale = widthScale, heightScale = heightScale, docked = false, x = x, y = y)
                settings.floatState = next
                panel.post { safely("resizeSet") { panel.setState(next); positionFloating() } }
            }
        }
    }

    /** 見出しをつまんで動かす。離したら、置き場所に対する割合で位置を覚える。 */
    private fun dragFloating(dx: Float, dy: Float, finished: Boolean) {
        safely("dragFloating") {
            val area = floatArea ?: return@safely
            val panel = floatPanel ?: return@safely
            val lp = panel.layoutParams as android.widget.FrameLayout.LayoutParams
            if (dragBase == null) {
                if (panel.state.docked) {
                    // つまんで動かしたら、ドッキングは外して自由に動かせるようにする
                    lp.width = (resources.displayMetrics.density * 300 * panel.state.scale).toInt().coerceAtMost(area.width)
                }
                dragBase = lp.leftMargin to lp.topMargin
            }
            val (bx, by) = dragBase ?: return@safely
            val w = lp.width.takeIf { it > 0 } ?: panel.width
            val h = panel.height
            lp.leftMargin = (bx + dx).toInt().coerceIn(0, (area.width - w).coerceAtLeast(0))
            lp.topMargin = (by + dy).toInt().coerceIn(0, (area.height - h).coerceAtLeast(0))
            panel.layoutParams = lp
            if (finished) {
                dragBase = null
                val fx = if (area.width - w > 0) lp.leftMargin.toFloat() / (area.width - w) else 0.5f
                val fy = if (area.height - h > 0) lp.topMargin.toFloat() / (area.height - h) else 1f
                val next = panel.state.copy(docked = false, x = fx, y = fy)
                settings.floatState = next
                // 指を離した処理の途中で見出しを作りなおさないよう、少しあとで
                panel.post { safely("setState") { panel.setState(next); positionFloating() } }
            }
        }
    }

    override fun onComputeInsets(outInsets: android.inputmethodservice.InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val area = floatArea ?: return
        val kb = keyboardRoot ?: return
        if (isFullscreenMode || !kb.isShown) return
        val loc = IntArray(2)
        kb.getLocationInWindow(loc)
        val top = loc[1]
        // アプリの画面はキーボードの上端まで。透明な置き場所の分は縮めない
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = android.inputmethodservice.InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(loc[0], top, loc[0] + kb.width, top + kb.height)
        safely("insets") {
            floatPanel?.takeIf { it.visibility == View.VISIBLE && it.isShown && it.width > 0 }?.let { p ->
                val pl = IntArray(2)
                p.getLocationInWindow(pl)
                // かなキーボードに重なる分は数えない（キーボードの上端で切る）
                val bottom = minOf(pl[1] + p.height, top)
                if (bottom > pl[1]) {
                    outInsets.touchableRegion.op(pl[0], pl[1], pl[0] + p.width, bottom, android.graphics.Region.Op.UNION)
                }
            }
        }
        area.hashCode()
    }

    /**
     * Material You unless the user has dropped a theme file in.
     *
     * A user override wins because they asked for it explicitly; otherwise we follow the system
     * palette, which also means the keyboard tracks light/dark without a setting.
     */
    private fun resolveTheme(): KeyboardTheme =
        io.github.soichi11208.zinna.theme.ThemeResolver.resolve(
            this, repository, settings, activeProfile.theme ?: settings.colorPreset)

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        zenzai.setEnabled(settings.zenzaiPlusEnabled)
        session.setZenzaiEnabled(settings.zenzaiPlusEnabled, settings.zenzaiMozcEnabled)
        if (settings.zenzaiPlusEnabled) zenzai.syncDictionary { zenzaiDictionary = it }
        else zenzaiDictionary = emptyList()
        cancelZenzai()
        lastState = null
        // Settings live in another process's Activity, so this is the first moment we can notice
        // they changed. Rebuilding only on a revision bump keeps the common case free.
        currentPackage = info?.packageName
        if (settings.revision != builtFromRevision || settings.profileFor(currentPackage).id != activeProfile.id) {
            setInputView(onCreateInputView())
        }
        if (!restarting) session.resetContext()
        lastTableKey = null
        clientContextValid = false
        isComposing = false
        // Also capture the current clip in case it changed while this service was not running.
        clipboard.record(clipboardManager)
        closeToolPanel()
        showIdleActions()
    }

    /**
     * Rebuilds the keyboard so a light/dark switch or a wallpaper recolour is picked up. The
     * dynamic palette is read at view-creation time, so without this the keyboard keeps the colours
     * it was born with until the IME process restarts.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        setInputView(onCreateInputView())
    }

    /**
     * The cursor moved, or the app changed the text under us.
     *
     * Two things go stale at once: what mozc was told is to the left of the cursor, and our own
     * belief that a composition is in progress. Neither survives the editor being edited by anyone
     * but us, and a composition that the app has already dropped must not keep Backspace routed
     * into mozc.
     */
    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd,
        )
        clientContextValid = false
        // candidatesStart < 0 means the editor is no longer showing a composing region.
        if (candidatesStart < 0 && isComposing) {
            cancelZenzai()
            session.resetContext()
            isComposing = false
            lastTableKey = null
            showIdleActions()
        }
    }

    override fun onFinishInput() {
        // 別の入力欄に移ったら下書きは閉じる（中身は残しておく）
        if (scratchActive) {
            scratchActive = false
            scratchView?.visibility = View.GONE
            stationeryBar?.visibility = if (settings.stationeryBarVisible) View.VISIBLE else View.GONE
            settings.scratchText = scratchBuffer.toString()
        }
        super.onFinishInput()
        cancelZenzai()
        lastState = null
        // Anything half-composed at this point can no longer be committed anywhere sensible.
        session.resetContext()
        currentInputConnection?.finishComposingText()
        lastTableKey = null
        candidateView?.clear()
        closeToolPanel()
        stripContent = StripContent.IDLE_ACTIONS
    }

    override fun onDestroy() {
        getSharedPreferences(ImeSettings.NAME, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(conversionSettingsListener)
        zenzai.close()
        clipboardPollingActive = false
        clipboardPoller.shutdownNow()
        clipboardUiHandler.removeCallbacksAndMessages(null)
        clipboardManager?.removePrimaryClipChangedListener(clipboardListener)
        clipboardManager = null
        session.close()
        super.onDestroy()
    }

    private fun onKeyOutput(output: KeyOutput, key: KeySpec, direction: FlickDirection) {
        when (val action = output.action) {
            is KeyAction.Input -> {
                // 自動収納（オンにしたときだけ）：かなを打ち始めたら英数パネルをしまう
                floatPanel?.let { p ->
                    if (p.visibility == View.VISIBLE && !p.state.pinned && p.state.autoHide) hideFloating()
                }
                refreshClientContext()
                endTogglingIfRepeat(action.text)
                render(session.sendText(action.text, output.label))
                lastTableKey = action.text
            }

            // The dakuten/small-kana cycle is a table entry, not a session command: mozc's flick
            // table maps '*' onto "advance the preceding kana one step" (あ→ぁ→あ, は→ば→ぱ→は).
            // Deliberately outside endTogglingIfRepeat: the cycle *is* mozc's toggling, so ending
            // it between two presses of this key resets は→ば→ぱ back to は.
            is KeyAction.ModifyChar -> render(session.sendText(CYCLE_MODIFIER_KEY))

            is KeyAction.InsertSymbol -> handleSymbol(action.text)

            is KeyAction.Undo -> render(session.undo())

            is KeyAction.Backspace -> handleBackspace()

            is KeyAction.Space -> handleSpace()

            // With something composing, this converts; with nothing to convert it behaves as
            // Enter. Inserting a space there would be the desktop behaviour and is not what a
            // 確定 key on a phone should do.
            is KeyAction.Convert -> {
                val neural = zenzaiCandidate
                if (isComposing && neural != null) onCandidateSelected(neural)
                else if (isComposing) render(session.sendSpecialKey(KeyEvent.SpecialKey.SPACE))
                else handleEnter()
            }

            is KeyAction.Enter -> handleEnter()

            is KeyAction.MoveCursor -> handleCursorMove(action.delta)

            is KeyAction.SwitchLayout -> switchLayout(action.layoutId)

            // Consumed by the keyboard view, which owns the shift state because it has to draw it.
            // Reaching here would mean the view stopped intercepting it.
            is KeyAction.Shift -> Log.w(TAG, "shift reached the service; view did not consume it")

            is KeyAction.ShowImePicker -> {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }

            is KeyAction.OpenTool -> when (action.name) {
                "emoji" -> { toolPanel?.showFavoritesFirst(); openToolPanel(ToolPanelView.Mode.EMOJI) }
                "clipboard" -> openToolPanel(ToolPanelView.Mode.CLIPBOARD)
                "scratch" -> toggleScratch()
                "alnum" -> toggleFloating()
                else -> Log.w(TAG, "unknown tool ${action.name}")
            }
        }
        // Anything that is not a character ends the run, so the key after it starts a new one.
        if (output.action !is KeyAction.Input) lastTableKey = null
    }

    /**
     * Tells mozc what is to the left of the cursor, so it can convert in context.
     *
     * mozc turns `preceding_text` into history segments the moment a composition begins, and ranks
     * against them. That is the difference between "main" + にまーじしました coming out as
     * mainにマージしました and as main二マージしました — without it every phrase is converted from a
     * standing start, and a short particle loses to whatever homophone has the better unigram cost.
     *
     * Only refreshed when no composition is in progress: that is the only moment mozc reads it, and
     * `getTextBeforeCursor` is an IPC round trip to the app being typed into.
     *
     * Password fields get the type but no text. mozc adjusts its own behaviour for them, and the
     * contents of a password box are not something to feed a converter that learns.
     */
    private fun refreshClientContext() {
        if (clientContextValid && isComposing) return

        val info = currentInputEditorInfo
        val password = isPasswordField(info?.inputType ?: 0)
        val builder = MozcContext.newBuilder().setInputFieldType(
            if (password) MozcContext.InputFieldType.PASSWORD else MozcContext.InputFieldType.NORMAL
        )
        if (!password) {
            val before = currentInputConnection?.getTextBeforeCursor(PRECEDING_TEXT_CHARS, 0)
            if (!before.isNullOrEmpty()) builder.precedingText = before.toString()
        }
        session.clientContext = builder.build()
        clientContextValid = true
    }

    /**
     * mozc must not see, learn from, or convert with what is typed into a password box. The four
     * variations below are every way Android says "this is a password".
     */
    private fun isPasswordField(inputType: Int): Boolean {
        val variation = inputType and EditorInfo.TYPE_MASK_VARIATION
        return when (inputType and EditorInfo.TYPE_MASK_CLASS) {
            EditorInfo.TYPE_CLASS_TEXT -> variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
            EditorInfo.TYPE_CLASS_NUMBER -> variation == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /**
     * Stops mozc's toggling when the same table key arrives twice in a row.
     *
     * A 12-key plane sends mozc a table key, and the same one twice advances that key's cycle
     * instead of repeating it: "22" gives b rather than aa, and "11" on the symbol plane gives ☆
     * rather than 11. That is how a phone without flick input reaches the other characters — but
     * every one of them is on a flick direction here, so the cycle only ever gets in the way.
     *
     * STOP_KEY_TOGGLING is mozc's own command for it: it settles the pending character so the next
     * press begins a new one. Sent only on a repeat, so an ordinary keystroke still costs one round
     * trip.
     *
     * The dakuten key is deliberately not routed through here. Its cycle は→ば→ぱ *is* mozc's
     * toggling, and ending it between presses drops the character back to は.
     */
    private fun endTogglingIfRepeat(tableKey: String) {
        if (lastTableKey == tableKey) session.stopKeyToggling()
    }

    /**
     * Symbols finalise whatever is composing and then go straight into the editor.
     *
     * They are not conversion input — nobody wants "あ(" offered as a candidate — and committing
     * first means the symbol lands after the kana rather than in the middle of it.
     */
    private fun handleSymbol(text: String) {
        if (isComposing) render(session.submit())
        currentInputConnection?.commitText(text, 1)
    }

    /**
     * Lets Mozc handle conversion or space insertion, with a fallback for unconsumed keys.
     *
     * With an empty composition, a half-width space is returned unconsumed for the client to
     * insert. Rendering that response alone would silently swallow the keystroke.
     */
    private fun handleSpace() {
        if (session.zenzaiEnabled && isComposing) {
            zenzaiCandidate?.let { onCandidateSelected(it); return }
        }
        val state = session.sendSpecialKey(KeyEvent.SpecialKey.SPACE)
        if (state == null || !state.consumed) {
            val fullWidth = layout?.inputStyle?.fullWidthSpace ?: false
            currentInputConnection?.commitText(if (fullWidth) FULL_WIDTH_SPACE else " ", 1)
        }
        render(state)
    }

    private fun handleBackspace() {
        // Route from the state before sending Backspace. Deleting the final composing character
        // returns an empty Mozc state, but that must not turn the same key into an editor delete.
        val hadComposition = isComposing
        val state = session.sendSpecialKey(KeyEvent.SpecialKey.BACKSPACE)
        val ic = currentInputConnection
        if (ic != null) {
            // Asked rather than remembered: the editor moves its own selection — a long-press, a
            // drag of the handles, Select All from its own menu — and only some of that reaches
            // onUpdateSelection. A null answer means the editor will not say, so the ordinary
            // single-character delete stands.
            val hasSelection = !ic.getSelectedText(0).isNullOrEmpty()
            when (BackspaceRouting.editorDeletion(hadComposition, hasSelection)) {
                EditorDeletion.NONE -> Unit
                // Committing empty text is what replaces a selection; deleting around it would not.
                EditorDeletion.SELECTION -> ic.commitText("", 1)
                EditorDeletion.PRECEDING_CHARACTER -> ic.deleteSurroundingText(1, 0)
            }
        }
        render(state)
    }

    /**
     * 確定 when something is composing, otherwise the editor's own Enter.
     *
     * The composing check has to happen *before* submitting — after a successful SUBMIT the
     * composition is by definition gone, so inspecting the resulting state would make every Enter
     * also fire the editor action and send the message you were only trying to finalise.
     */
    /** 改行する。自動連番がオンで、今の行が番号で始まっていれば、次の行に次の番号を付ける。 */
    private fun commitNewline(ic: android.view.inputmethod.InputConnection) {
        val format = settings.numberFormat
        val line = if (!settings.numberAuto) null
        else ic.getTextBeforeCursor(500, 0)?.toString()?.substringAfterLast('\n')
        when (val next = line?.let { io.github.soichi11208.zinna.keyboard.Numbering.onNewline(format, it) }) {
            null -> ic.commitText("\n", 1)
            io.github.soichi11208.zinna.keyboard.Numbering.Next.Finish -> {
                ic.deleteSurroundingText(line?.length ?: 0, 0)
                settings.numberNext = 1
            }
            is io.github.soichi11208.zinna.keyboard.Numbering.Next.Continue -> {
                ic.commitText("\n" + io.github.soichi11208.zinna.keyboard.Numbering.marker(format, next.number), 1)
                settings.numberNext = next.number + 1
            }
        }
    }

    private fun handleEnter() {
        val ic = currentInputConnection ?: return
        if (isComposing) {
            zenzaiCandidate?.let {
                onCandidateSelected(it)
                return
            }
            render(session.submit())
            return
        }
        if (scratchActive) {
            commitNewline(ic)
            return
        }
        val info = currentInputEditorInfo
        val imeOptions = info?.imeOptions ?: 0
        val inputType = info?.inputType ?: 0
        val target = EnterRouting.targetFor(imeOptions, inputType)

        // Logged because which branch a field lands in is not knowable from here — the descriptor
        // is whatever the app chose to declare. When Enter misbehaves somewhere, this says why.
        Log.d(TAG, "enter: imeOptions=0x${imeOptions.toString(16)} " +
            "inputType=0x${inputType.toString(16)} -> $target")

        when (target) {
            EnterRouting.Target.ACTION ->
                ic.performEditorAction(imeOptions and EditorInfo.IME_MASK_ACTION)

            EnterRouting.Target.NEWLINE -> commitNewline(ic)

            EnterRouting.Target.KEY_EVENT -> {
                val now = android.os.SystemClock.uptimeMillis()
                val enter = android.view.KeyEvent.KEYCODE_ENTER
                ic.sendKeyEvent(
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, enter, 0)
                )
                ic.sendKeyEvent(
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, enter, 0)
                )
            }
        }
    }

    private fun handleCursorMove(delta: Int) {
        session.stopKeyToggling()
        val special = if (delta < 0) KeyEvent.SpecialKey.LEFT else KeyEvent.SpecialKey.RIGHT
        val state = session.sendSpecialKey(special)
        if (state != null && state.hasComposition) {
            render(state)
            return
        }
        // Outside a composition, move the editor caret instead.
        val ic = currentInputConnection ?: return
        val extracted = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) ?: return
        val target = (extracted.selectionStart + delta).coerceIn(0, extracted.text?.length ?: 0)
        ic.setSelection(target, target)
    }

    private fun switchLayout(layoutId: String) {
        // The layouts point inside their own family; the user's style decides which family the
        // kana and alphabet planes actually come from, so every switch goes through it.
        val resolved = settings.keyboardStyle.resolve(layoutId)
        val next = repository.loadLayout(resolved)
        if (next == null) {
            Log.w(TAG, "layout $resolved not found; staying on ${layout?.id}")
            return
        }
        // Finalise before swapping planes so a half-typed kana is not silently discarded.
        render(session.submit())
        lastTableKey = null
        layout = next
        keyboardView?.layout = next
        // Set alongside the layout, not once at view creation: the guide depends on which plane is
        // showing, and switching planes never rebuilds the view.
        keyboardView?.guideStyle = guideStyleFor(next)
        session.applyInputStyle(next.inputStyle)
    }

    /**
     * The guide to draw on [layout], which is the user's choice everywhere except the symbol plane.
     *
     * Keyed on the input style rather than the layout id so a hand-written layout gets the same
     * treatment, and so the plain number pad — where no key offers a flick worth previewing — is
     * left out.
     */
    private fun guideStyleFor(layout: KeyboardLayout?): FlickGuideStyle =
        if (settings.showAllDirectionsOnSymbolPlane &&
            layout?.inputStyle == InputStyle.TOGGLE_FLICK_NUMBER
        ) {
            FlickGuideStyle.DIRECTIONS
        } else {
            settings.flickGuideStyle
        }

    /**
     * Moves the caret to where mozc put it inside the composition.
     *
     * `setComposingText` cannot do this itself: its `newCursorPosition` is measured from outside
     * the span — past its end for a positive value, before its start for anything else — so the
     * one place it cannot leave the caret is in the middle. Pressing ◀ over a half-typed word
     * therefore moved mozc's cursor while the editor kept drawing the caret at the end, and the
     * next keystroke appeared somewhere the user was not looking.
     *
     * Only runs when the caret is not already at the end, which is every ordinary keystroke, so
     * typing pays nothing for it. Must follow `endBatchEdit`, or the position read back is the one
     * from before this render.
     */
    private fun placeComposingCaret(ic: InputConnection, state: MozcSession.State) {
        if (state.preedit.isEmpty() || state.preeditCursor >= state.preedit.length) return
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        // setComposingText left the caret just past the composition, which is the only fixed point
        // we can measure its start from — the editor never tells us where it put the span.
        val start = extracted.startOffset + extracted.selectionStart - state.preedit.length
        if (start < 0) return
        val target = start + state.preeditCursor
        ic.setSelection(target, target)
    }

    private fun render(state: MozcSession.State?) {
        val ic = currentInputConnection ?: return
        if (state == null) {
            recoverFromLostSession(ic)
            return
        }

        cancelZenzai()

        val hadComposition = isComposing
        if (state.committedText.isNotEmpty() && !state.hasComposition && hadComposition) {
            learnConfirmed(state.committedText)
        }
        val removeOldEditorComposition =
            BackspaceRouting.shouldRemoveOldEditorComposition(
                hadComposition = hadComposition,
                nextHasComposition = state.hasComposition,
                committedText = state.committedText,
            )
        ic.beginBatchEdit()
        if (state.committedText.isNotEmpty()) {
            ic.commitText(state.committedText, 1)
        }
        if (state.preedit.isEmpty()) {
            if (removeOldEditorComposition) {
                // finishComposingText would confirm the stale one-character span instead.
                ic.commitText("", 1)
            } else {
                ic.finishComposingText()
            }
        } else {
            val styled = SpannableString(state.preedit).apply {
                setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            ic.setComposingText(styled, 1)
        }
        ic.endBatchEdit()

        placeComposingCaret(ic, state)

        isComposing = state.hasComposition
        lastState = state

        // 打ち終わったら（下線がなくなったら）予測は出さず、ツールの列に戻す
        if (state.candidates.isEmpty() || !state.hasComposition) {
            candidateView?.expanded = false
            showIdleActions()
        } else {
            stripContent = StripContent.CANDIDATES
            idleToolbar?.visibility = View.GONE
            candidateView?.setCandidates(zenzaiBaseCandidates(state), state.focusedCandidateIndex)
        }
        applyBarLayout()
        requestZenzai(state)
    }

    /**
     * 英数タブは、候補を出していないときだけ候補の段の場所まで広げる。かなを打って候補が出たら、
     * 英数タブのまま元の高さに戻して候補の段を見せる（記号タブには戻さない）。
     */
    private fun applyBarLayout() {
        val bar = stationeryBar ?: return
        val box = stripBox ?: return
        if (scratchActive || toolPanel?.visibility == View.VISIBLE) return
        val expand = bar.isWide && stripContent != StripContent.CANDIDATES
        box.visibility = if (expand) View.GONE else View.VISIBLE
        (bar.layoutParams as? LinearLayout.LayoutParams)?.let {
            val h = if (expand) barHeightPx + collapsedStripHeight else barHeightPx
            if (it.height != h) {
                it.height = h
                bar.layoutParams = it
            }
        }
    }

    private fun cancelZenzai() {
        zenzai.cancel()
        zenzaiCandidate = null
    }

    private fun requestZenzai(state: MozcSession.State) {
        if (!ZenzaiConversion.canConvert(
                enabled = settings.zenzaiPlusEnabled,
                composing = state.hasComposition,
                japanese = layout?.inputStyle?.fullWidthSpace == true,
                password = isPasswordField(currentInputEditorInfo?.inputType ?: 0),
            )) return
        val prompt = ZenzaiConversion.prompt(
            state.preeditReading,
            session.clientContext?.precedingText.orEmpty(),
        ) ?: return
        val base = zenzaiBaseCandidates(state)
        zenzai.request(prompt) { candidate ->
            // Candidate taps and editor changes may finish composition while inference runs.
            if (lastState !== state || !isComposing) return@request
            zenzaiCandidate = candidate
            if (stripContent == StripContent.CLIPBOARD) return@request
            val candidates = ZenzaiConversion.candidates(base, candidate)
            stripContent = StripContent.CANDIDATES
            idleToolbar?.visibility = View.GONE
            candidateView?.setCandidates(candidates, 0)
        }
    }

    private fun zenzaiBaseCandidates(state: MozcSession.State): List<MozcSession.Candidate> {
        if (!session.zenzaiEnabled) return state.candidates
        val key = ZenzaiConversion.prompt(state.preeditReading, "") ?: return state.candidates
        val registered = zenzaiDictionary.filter { ZenzaiConversion.prompt(it.reading, "") == key }
            .mapIndexed { index, entry -> MozcSession.Candidate(-100 - index, entry.word) }
        return (registered + state.candidates).distinctBy { it.text }
    }

    private fun learnConfirmed(output: String) {
        if (!session.zenzaiEnabled || !settings.zenzaiPlusEnabled || isPasswordField(currentInputEditorInfo?.inputType ?: 0) ||
            (currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return
        val reading = lastState?.preeditReading.orEmpty()
        zenzai.confirm(reading, session.clientContext?.precedingText.orEmpty(), output)
    }


    /**
     * Puts the keyboard back into a usable state after mozc failed to answer.
     *
     * A null response means the call across JNI did not complete, so what mozc believes is now
     * unknown — but the editor is still showing the composing span from the last successful render,
     * and [isComposing] still says a composition exists. Leaving both is what wedges the keyboard:
     * Backspace routes to mozc because a composition is believed to exist, mozc has nothing to
     * delete, and the key stops doing anything at all.
     *
     * The composition is finished rather than dropped. The characters were typed on purpose, so
     * they stay in the editor as ordinary text; only the ability to keep converting them is lost.
     */
    private fun recoverFromLostSession(ic: android.view.inputmethod.InputConnection) {
        cancelZenzai()
        Log.w(TAG, "no response from mozc; finishing the composition and resetting state")
        if (isComposing) ic.finishComposingText()
        isComposing = false
        lastTableKey = null
        showIdleActions()
    }

    /**
     * Commits a candidate the user tapped.
     *
     * mozc's candidates are selected by id so it can learn from the choice. Anything with an id we
     * made up is not mozc's to select, so it is committed as plain text after telling mozc to
     * finish what it was composing.
     */
    private fun onCandidateSelected(candidate: MozcSession.Candidate) {
        if (candidate.id < 0 && isComposing) learnConfirmed(candidate.text)
        cancelZenzai()
        candidateView?.expanded = false
        if (candidate.id >= 0) {
            val after = session.selectCandidate(candidate.id)
            render(after)
            // 前のほうだけ変換したあと、残りに候補が出ていなければ、残りを変換して候補を出す
            if (after != null && after.hasComposition && after.candidates.isEmpty()) {
                render(session.sendSpecialKey(KeyEvent.SpecialKey.SPACE))
            }
            return
        }
        session.revert()
        isComposing = false
        currentInputConnection?.commitText(candidate.text, 1)
        lastTableKey = null
        showIdleActions()
    }

    /**
     * What the strip shows when there is nothing to convert.
     *
     * Undo, and a way into the clipboard — the two things Gboard puts there, and the two that are
     * otherwise unreachable without leaving the keyboard.
     */
    private fun showIdleActions() {
        stripContent = StripContent.IDLE_ACTIONS
        val view = candidateView ?: return
        // 打っていないときは、候補の段にツールの列を出す
        view.setActions(emptyList())
        idleToolbar?.visibility = View.VISIBLE
    }

    /**
     * Swaps the strip over to the stored clippings, each one pasting itself.
     *
     * Labels are cut down to a chip's worth of text; the whole clipping is still what gets pasted.
     */
    private fun showClipboard() {
        val view = candidateView ?: return
        // Opening history must show the current clip even if its change callback is still queued.
        clipboard.record(clipboardManager)
        stripContent = StripContent.CLIPBOARD
        val actions = mutableListOf<CandidateStripView.Action>()
        actions += CandidateStripView.Action(BACK_LABEL) { showIdleActions() }
        for (text in clipboard.items()) {
            actions += CandidateStripView.Action(chipLabel(text)) {
                if (isComposing) render(session.submit())
                currentInputConnection?.commitText(text, 1)
                showIdleActions()
            }
        }
        view.setActions(actions)
    }

    private fun chipLabel(text: String): String {
        val flattened = text.replace(Regex("\\s+"), " ").trim()
        return if (flattened.length <= CLIP_LABEL_LIMIT) flattened
        else flattened.take(CLIP_LABEL_LIMIT) + "…"
    }

    // ---- 文具箱・編集パネル ----------------------------------------------------------------------

    /** キーボードと入れ替えてパネルを出す。高さはキーボードと同じにする。 */
    private fun openToolPanel(mode: ToolPanelView.Mode) {
        val panel = toolPanel ?: return
        val keyboard = keyboardView ?: return
        // 同じボタンをもう一度押したら、普通のキーボードに戻る
        if (panel.visibility == View.VISIBLE && panel.mode == mode) {
            closeToolPanel()
            return
        }
        if (panel.visibility == View.VISIBLE) closeToolPanel()
        if (isComposing) render(session.submit())
        candidateView?.expanded = false
        var height = keyboard.height.takeIf { it > 0 } ?: keyboard.measuredHeight
        // クリップボード・メモ・絵文字は、上のサブキーボードと候補の段の場所まで使って広く出す
        val full = mode == ToolPanelView.Mode.CLIPBOARD || mode == ToolPanelView.Mode.MEMO ||
            mode == ToolPanelView.Mode.EMOJI || mode == ToolPanelView.Mode.CALC || mode == ToolPanelView.Mode.DATE || mode == ToolPanelView.Mode.PHRASES ||
            mode == ToolPanelView.Mode.NUMBERING || mode == ToolPanelView.Mode.MYPANEL
        if (full) {
            stationeryBar?.takeIf { it.visibility == View.VISIBLE }?.let {
                height += it.height
                it.visibility = View.GONE
            }
            stripBox?.takeIf { it.visibility == View.VISIBLE }?.let {
                height += it.height
                it.visibility = View.GONE
            }
        }
        // 広く使うパネルは、キーボードが低めでもつぶれないよう最低の高さをとる
        if (full) height = height.coerceAtLeast((320 * resources.displayMetrics.density).toInt())
        (panel.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.height = if (height > 0) height else LinearLayout.LayoutParams.WRAP_CONTENT
            panel.layoutParams = it
        }
        panel.mode = mode
        keyboard.visibility = View.GONE
        panel.visibility = View.VISIBLE
    }

    /**
     * いちばん上の細いツールの列。サブキーボードと押し間違えないよう、キーの形にせず
     * アイコンだけを並べ、下に区切り線を引く。
     */
    /** ツールの id ごとの動き。表示名とアイコンは [io.github.soichi11208.zinna.settings.ToolbarTools]。 */
    private fun runTool(id: String) {
        when (id) {
            "clipboard" -> openToolPanel(ToolPanelView.Mode.CLIPBOARD)
            "copy" -> copySelection()
            "paste" -> pasteClipboard()
            "scratch" -> toggleScratch()
            "memo" -> openToolPanel(ToolPanelView.Mode.MEMO)
            "date" -> openToolPanel(ToolPanelView.Mode.DATE)
            "time" -> openToolPanel(ToolPanelView.Mode.TIME)
            "edit" -> openToolPanel(ToolPanelView.Mode.EDIT)
            "linestart" -> moveLineEdge(start = true)
            "lineend" -> moveLineEdge(start = false)
            "home" -> jumpToEdge(start = true)
            "end" -> jumpToEdge(start = false)
            "copyall" -> copyAll()
            "clearall" -> clearAll()
            "apps" -> openToolPanel(ToolPanelView.Mode.APPS)
            "emoji" -> { toolPanel?.showFavoritesFirst(); openToolPanel(ToolPanelView.Mode.EMOJI) }
            "symbol" -> {
                toolPanel?.showSymbolsFirst()
                openToolPanel(ToolPanelView.Mode.EMOJI)
            }
            "phrase" -> openToolPanel(ToolPanelView.Mode.PHRASES)
            "alnum" -> toggleFloating()
            "calc" -> openToolPanel(ToolPanelView.Mode.CALC)
            "number" -> openToolPanel(ToolPanelView.Mode.NUMBERING)
            "mypanel" -> openToolPanel(ToolPanelView.Mode.MYPANEL)
            "profile" -> openToolPanel(ToolPanelView.Mode.PROFILES)
            "undo" -> render(session.undo())
            "settings" -> openSettings()
        }
    }

    /**
     * 打っていないときに候補の段に出すツール。並びと段（1段か2段か）は設定で決める。
     * 上のサブキーボードと押し間違えないよう、上に区切り線を引く。
     */
    private fun buildToolbar(): View {
        val density = resources.displayMetrics.density
        val color = theme.labelColor
        val rows = listOf(activeProfile.tools?.takeIf { it.isNotEmpty() } ?: settings.toolbarRows.flatten())
        val card = theme.cardKeys
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (2 * density).toInt()
            setPadding(p, p, p, p)
        }
        if (!card) {
            column.addView(View(this).apply {
                setBackgroundColor(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 0x40))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (1 * density).toInt().coerceAtLeast(1)))
        }
        val tileFill = androidx.core.graphics.ColorUtils.setAlphaComponent(theme.keyColor, android.graphics.Color.alpha(theme.keyColor) * 7 / 10)
        val tileFillFirst = androidx.core.graphics.ColorUtils.setAlphaComponent(theme.flickGuideColor, 0x47)
        for (ids in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            // 多いときは押しやすい幅のまま横に並べ、すべらせて続きを見る（端が半分見えるように 7.5 個分）
            val tileWidth = if (ids.size > 8) (resources.displayMetrics.widthPixels / 7.5f).toInt() else 0
            val tileWeight = if (tileWidth > 0) 0f else 1f
            for ((i, id) in ids.withIndex()) {
                val tool = io.github.soichi11208.zinna.settings.ToolbarTools.find(id) ?: continue
                val tile = io.github.soichi11208.zinna.settings.ToolbarTools.tile(id)
                val click = View.OnClickListener {
                    if (settings.keyHaptics) it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    runTool(id)
                }
                if (tile == null) {
                    row.addView(android.widget.TextView(this).apply {
                        text = tool.icon
                        setTextColor(color)
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                        gravity = android.view.Gravity.CENTER
                        setOnClickListener(click)
                    }, LinearLayout.LayoutParams(tileWidth, LinearLayout.LayoutParams.MATCH_PARENT, tileWeight))
                    continue
                }
                // アイコンの下に小さく名前。角の丸いタイルにのせる
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER
                    if (card) {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = 12 * density
                            setColor(if (i == 0) tileFillFirst else tileFill)
                        }
                    } else {
                        background = android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 0x30)), null, null,
                        )
                    }
                    setOnClickListener(click)
                }
                val iconSize = (20 * density).toInt()
                cell.addView(android.widget.ImageView(this).apply {
                    setImageResource(tile.first)
                    imageTintList = android.content.res.ColorStateList.valueOf(color)
                }, LinearLayout.LayoutParams(iconSize, iconSize))
                if (rows.size == 1) cell.addView(android.widget.TextView(this).apply {
                    text = if (id == "profile") activeProfile.name else tile.second
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(color)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    includeFontPadding = false
                    isSingleLine = true
                    gravity = android.view.Gravity.CENTER
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (1 * density).toInt()
                })
                val m = (2 * density).toInt()
                row.addView(cell, LinearLayout.LayoutParams(tileWidth, LinearLayout.LayoutParams.MATCH_PARENT, tileWeight).apply { setMargins(m, m, m, m) })
            }
            val holder: View = if (tileWidth > 0) android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            } else row
            column.addView(holder, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        return column
    }

    /** 今いる行の頭か末尾へカーソルを動かす。 */
    private fun moveLineEdge(start: Boolean) {
        if (isComposing) render(session.submit())
        val ic = currentInputConnection ?: return
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
        val text = extracted?.text?.toString()
        if (text != null) {
            val caret = (extracted.selectionEnd).coerceIn(0, text.length)
            val pos = if (start) {
                text.lastIndexOf('\n', caret - 1).let { if (it < 0) 0 else it + 1 }
            } else {
                text.indexOf('\n', caret).let { if (it < 0) text.length else it }
            }
            val abs = extracted.startOffset + pos
            ic.setSelection(abs, abs)
        } else {
            val code = if (start) android.view.KeyEvent.KEYCODE_MOVE_HOME else android.view.KeyEvent.KEYCODE_MOVE_END
            val now = android.os.SystemClock.uptimeMillis()
            ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0))
            ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0))
        }
    }

    /** 入力欄の先頭か末尾へカーソルを動かす。 */
    private fun jumpToEdge(start: Boolean) {
        if (isComposing) render(session.submit())
        val ic = currentInputConnection ?: return
        if (start) {
            ic.setSelection(0, 0)
            return
        }
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (extracted?.text != null) {
            val end = extracted.startOffset + extracted.text.length
            ic.setSelection(end, end)
        } else {
            val now = android.os.SystemClock.uptimeMillis()
            val meta = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
            ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MOVE_END, 0, meta))
            ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MOVE_END, 0, meta))
        }
    }

    /** 入力欄の文章を全部コピーする。うっかり上書きしないよう、選択は解いて末尾に戻す。 */
    private fun copyAll() {
        if (isComposing) render(session.submit())
        val ic = currentInputConnection ?: return
        ic.performContextMenuAction(android.R.id.selectAll)
        ic.performContextMenuAction(android.R.id.copy)
        jumpToEdge(start = false)
        android.widget.Toast.makeText(this, "全文をコピーしました", android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 選んでいるところをコピー。何も選んでいなければ、そう知らせる。 */
    private fun copySelection() {
        if (isComposing) render(session.submit())
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (selected.isNullOrEmpty()) {
            toast("コピーしたいところを選んでください（⇔の「選択」でも選べます）")
            return
        }
        ic.performContextMenuAction(android.R.id.copy)
        if (scratchActive) clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("scratch", selected))
        toast("コピーしました")
    }

    private fun pasteClipboard() {
        if (isComposing) render(session.submit())
        val ic = currentInputConnection ?: return
        if (scratchActive) {
            ClipboardHistory.readText(clipboardManager)?.let { ic.commitText(it, 1) }
            return
        }
        ic.performContextMenuAction(android.R.id.paste)
    }

    /** 入力欄を全部消す。消した文はクリップボードに入れておくので、貼付で戻せる。 */
    private fun clearAll() {
        if (isComposing) render(session.submit())
        val ic = currentInputConnection ?: return
        val all = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString().orEmpty()
        if (all.isEmpty()) return
        clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("cleared", all))
        if (scratchActive) {
            scratchBuffer.clear()
            refreshScratch()
        } else {
            ic.performContextMenuAction(android.R.id.selectAll)
            ic.commitText("", 1)
        }
        toast("全部消しました（貼付で戻せます）")
    }

    private fun toast(text: String) =
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    // ---- 下書きメモ（キーボードの中の仮入力スペース） -------------------------------------------

    /** 下書きメモを開いている間は、打った文字をアプリの入力欄ではなくここに入れる。 */
    private var scratchActive = false
    private val scratchBuffer = android.text.SpannableStringBuilder()
    private var scratchView: View? = null
    private var scratchText: android.widget.TextView? = null
    private var scratchConnection: ScratchConnection? = null

    override fun getCurrentInputConnection(): InputConnection? =
        if (scratchActive) scratchConnection else super.getCurrentInputConnection()

    private inner class ScratchConnection(view: View) : android.view.inputmethod.BaseInputConnection(view, true) {
        override fun getEditable(): android.text.Editable = scratchBuffer

        override fun endBatchEdit(): Boolean {
            val r = super.endBatchEdit()
            refreshScratch()
            return r
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
            super.commitText(text, newCursorPosition).also { refreshScratch() }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean =
            super.setComposingText(text, newCursorPosition).also { refreshScratch() }

        override fun finishComposingText(): Boolean = super.finishComposingText().also { refreshScratch() }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
            super.deleteSurroundingText(beforeLength, afterLength).also { refreshScratch() }

        override fun setSelection(start: Int, end: Int): Boolean =
            super.setSelection(start, end).also { refreshScratch() }

        override fun getExtractedText(request: android.view.inputmethod.ExtractedTextRequest?, flags: Int) =
            android.view.inputmethod.ExtractedText().apply {
                text = scratchBuffer.toString()
                startOffset = 0
                selectionStart = android.text.Selection.getSelectionStart(scratchBuffer).coerceAtLeast(0)
                selectionEnd = android.text.Selection.getSelectionEnd(scratchBuffer).coerceAtLeast(0)
            }

        override fun performContextMenuAction(id: Int): Boolean {
            when (id) {
                android.R.id.selectAll -> android.text.Selection.selectAll(scratchBuffer)
                android.R.id.copy -> getSelectedText(0)?.let {
                    clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("scratch", it))
                }
                android.R.id.paste -> ClipboardHistory.readText(clipboardManager)?.let { commitText(it, 1) }
                android.R.id.cut -> getSelectedText(0)?.let {
                    clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("scratch", it))
                    commitText("", 1)
                }
            }
            refreshScratch()
            return true
        }

        override fun sendKeyEvent(event: android.view.KeyEvent): Boolean {
            if (event.action != android.view.KeyEvent.ACTION_DOWN) return true
            val start = android.text.Selection.getSelectionStart(scratchBuffer).coerceAtLeast(0)
            val end = android.text.Selection.getSelectionEnd(scratchBuffer).coerceAtLeast(0)
            val shift = event.isShiftPressed
            val anchor = if (shift) start else -1
            fun move(to: Int) {
                val p = to.coerceIn(0, scratchBuffer.length)
                if (anchor >= 0) android.text.Selection.setSelection(scratchBuffer, anchor, p)
                else android.text.Selection.setSelection(scratchBuffer, p)
            }
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_DEL -> deleteSurroundingText(if (start == end) 1 else 0, 0)
                    .also { if (start != end) commitText("", 1) }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> move(end - 1)
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> move(end + 1)
                android.view.KeyEvent.KEYCODE_MOVE_HOME, android.view.KeyEvent.KEYCODE_DPAD_UP -> move(0)
                android.view.KeyEvent.KEYCODE_MOVE_END, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> move(scratchBuffer.length)
                android.view.KeyEvent.KEYCODE_ENTER -> commitText("\n", 1)
                else -> event.unicodeChar.takeIf { it > 0 }?.let { commitText(it.toChar().toString(), 1) }
            }
            refreshScratch()
            return true
        }
    }

    /** 下書きの表示を今の中身に合わせる。カーソルの場所に縦線を入れる。 */
    private fun refreshScratch() {
        val tv = scratchText ?: return
        val caret = android.text.Selection.getSelectionEnd(scratchBuffer).let {
            if (it < 0) scratchBuffer.length else it
        }
        val shown = android.text.SpannableStringBuilder(scratchBuffer)
        shown.insert(caret.coerceIn(0, shown.length), "▏")
        if (scratchBuffer.isEmpty()) shown.append(" ここに書いて、入力欄へ入れたりコピーしたりできます")
        tv.text = shown
        (tv.parent as? android.widget.ScrollView)?.post { (tv.parent as? android.widget.ScrollView)?.fullScroll(View.FOCUS_DOWN) }
        settings.scratchText = scratchBuffer.toString()
    }

    private fun buildScratchView(): View {
        val density = resources.displayMetrics.density
        val color = theme.labelColor
        val text = android.widget.TextView(this).apply {
            setTextColor(color)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
        }
        scratchText = text
        val box = android.widget.ScrollView(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 8 * density
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 0x14))
                setStroke((1 * density).toInt(), androidx.core.graphics.ColorUtils.setAlphaComponent(color, 0x55))
            }
            addView(text)
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(label: String, accent: Boolean = false, action: () -> Unit) {
            buttons.addView(android.widget.TextView(this).apply {
                this.text = label
                gravity = android.view.Gravity.CENTER
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(if (accent) theme.onAccent else color)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 8 * density
                    setColor(if (accent) theme.flickGuideColor else androidx.core.graphics.ColorUtils.setAlphaComponent(color, 0x1F))
                }
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                val m = (2 * density).toInt(); setMargins(m, m, m, m)
            })
        }
        btn("入力欄へ", accent = true) { flushScratch(insert = true) }
        btn("コピー") {
            if (isComposing) render(session.submit())
            clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("scratch", scratchBuffer.toString()))
            toast("下書きをコピーしました")
        }
        btn("メモへ") {
            if (isComposing) render(session.submit())
            val t = scratchBuffer.toString().trim()
            if (t.isNotEmpty()) {
                settings.memos = listOf(t to false) + settings.memos
                toast("タスクメモに追加しました")
            }
        }
        btn("クリア") {
            if (isComposing) render(session.submit())
            scratchBuffer.clear()
            refreshScratch()
        }
        btn("閉じる") { flushScratch(insert = false) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val m = (3 * density).toInt()
            setPadding(m, m, m, m)
            addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(buttons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (34 * density).toInt()))
        }
    }

    private fun toggleScratch() {
        if (scratchActive) {
            flushScratch(insert = false)
            return
        }
        val view = scratchView ?: return
        if (isComposing) render(session.submit())
        closeToolPanel()
        if (scratchBuffer.isEmpty()) {
            scratchBuffer.append(settings.scratchText)
            android.text.Selection.setSelection(scratchBuffer, scratchBuffer.length)
        }
        scratchConnection = ScratchConnection(view)
        scratchActive = true
        // 下書きを開いている間も、サブキーボード（記号・英数など）はそのまま使えるようにする
        stripBox?.visibility = View.VISIBLE
        view.visibility = View.VISIBLE
        refreshScratch()
    }

    /** 下書きを閉じる。[insert] なら中身を本物の入力欄に入れて、下書きは空にする。 */
    private fun flushScratch(insert: Boolean) {
        if (!scratchActive) return
        if (isComposing) render(session.submit())
        scratchActive = false
        scratchView?.visibility = View.GONE
        stationeryBar?.visibility = if (settings.stationeryBarVisible) View.VISIBLE else View.GONE
        stripBox?.visibility = View.VISIBLE
        applyBarLayout()
        if (insert) {
            val text = scratchBuffer.toString()
            if (text.isNotEmpty()) currentInputConnection?.commitText(text, 1)
            scratchBuffer.clear()
        }
        settings.scratchText = scratchBuffer.toString()
        showIdleActions()
    }

    private fun openSettings() {
        if (isComposing) render(session.submit())
        requestHideSelf(0)
        startActivity(
            android.content.Intent(this, io.github.soichi11208.zinna.settings.SettingsActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun closeToolPanel() {
        val panel = toolPanel ?: return
        if (panel.visibility != View.VISIBLE) return
        panel.visibility = View.GONE
        keyboardView?.visibility = View.VISIBLE
        stationeryBar?.visibility = if (settings.stationeryBarVisible) View.VISIBLE else View.GONE
        stripBox?.visibility = View.VISIBLE
        applyBarLayout()
    }

    private val toolListener = object : ToolPanelView.Listener {
        override fun onToolText(text: String, cursorBack: Int, close: Boolean) {
            if (isComposing) render(session.submit())
            val ic = currentInputConnection ?: return
            ic.commitText(text, 1)
            repeat(cursorBack) { sendKey(ic, android.view.KeyEvent.KEYCODE_DPAD_LEFT, 0) }
            if (close) closeToolPanel()
        }

        override fun onToolEdit(command: ToolPanelView.EditCommand, selecting: Boolean) {
            if (command == ToolPanelView.EditCommand.BACKSPACE) {
                handleBackspace()
                return
            }
            if (isComposing) render(session.submit())
            val ic = currentInputConnection ?: return
            val shift = if (selecting) {
                android.view.KeyEvent.META_SHIFT_ON or android.view.KeyEvent.META_SHIFT_LEFT_ON
            } else 0
            when (command) {
                ToolPanelView.EditCommand.LEFT -> sendKey(ic, android.view.KeyEvent.KEYCODE_DPAD_LEFT, shift)
                ToolPanelView.EditCommand.RIGHT -> sendKey(ic, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, shift)
                ToolPanelView.EditCommand.UP -> sendKey(ic, android.view.KeyEvent.KEYCODE_DPAD_UP, shift)
                ToolPanelView.EditCommand.DOWN -> sendKey(ic, android.view.KeyEvent.KEYCODE_DPAD_DOWN, shift)
                ToolPanelView.EditCommand.LINE_START -> sendKey(ic, android.view.KeyEvent.KEYCODE_MOVE_HOME, shift)
                ToolPanelView.EditCommand.LINE_END -> sendKey(ic, android.view.KeyEvent.KEYCODE_MOVE_END, shift)
                ToolPanelView.EditCommand.SELECT_ALL -> ic.performContextMenuAction(android.R.id.selectAll)
                ToolPanelView.EditCommand.COPY -> {
                    ic.performContextMenuAction(android.R.id.copy)
                    collapseSelection(ic)
                }
                ToolPanelView.EditCommand.CUT -> ic.performContextMenuAction(android.R.id.cut)
                ToolPanelView.EditCommand.PASTE -> ic.performContextMenuAction(android.R.id.paste)
                ToolPanelView.EditCommand.BACKSPACE -> Unit
            }
        }

        override fun onToolClose() = closeToolPanel()

        override fun onClipPin(text: String, pin: Boolean) {
            val current = settings.pinnedClips.toMutableList()
            current.remove(text)
            if (pin) current.add(0, text)
            settings.pinnedClips = current
        }

        override fun onClipClearHistory() = clipboard.clear()

        override fun onClipDelete(text: String, pinned: Boolean) {
            if (pinned) settings.pinnedClips = settings.pinnedClips - text else clipboard.remove(text)
        }

        override fun onRunTool(id: String) {
            // 文字の操作だけの道具は、パネルを開いたまま続けて押せる
            val stay = setOf("copy", "paste", "linestart", "lineend", "home", "end", "copyall", "undo")
            if (id !in stay) closeToolPanel()
            runTool(id)
        }

        override fun onPanelChange(items: List<String>) {
            activeProfile = activeProfile.copy(panel = items)
            settings.updateProfile(activeProfile)
        }

        override fun onProfilePick(id: String) {
            val pkg = currentPackage ?: return
            settings.appProfiles = if (id == io.github.soichi11208.zinna.settings.Profile.COMMON) {
                settings.appProfiles - pkg
            } else {
                settings.appProfiles + (pkg to (id to appLabel(pkg)))
            }
            // 押した処理が終わってから、新しいセットでキーボードを作りなおす
            clipboardUiHandler.post {
                if (isInputViewShown) onStartInputView(currentInputEditorInfo, true)
            }
        }

        override fun onNumberSelection() {
            if (isComposing) render(session.submit())
            val ic = currentInputConnection ?: return
            val selected = ic.getSelectedText(0)?.toString()
            if (selected.isNullOrBlank()) {
                android.widget.Toast.makeText(this@ZinnaImeService, "先に、番号を付けたい行を選んでください", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            ic.commitText(io.github.soichi11208.zinna.keyboard.Numbering.numberLines(settings.numberFormat, selected), 1)
            closeToolPanel()
        }

        override fun onPhrasePin(line: String, pin: Boolean) {
            val current = settings.pinnedPhrases.toMutableList()
            current.remove(line)
            if (pin) current.add(line)
            settings.pinnedPhrases = current
        }

        override fun onEmojiFavorite(emoji: String, add: Boolean) {
            val current = settings.favoriteEmojis.toMutableList()
            current.remove(emoji)
            if (add) current.add(emoji)
            settings.favoriteEmojis = current
        }

        override fun onDateFormatChanged(index: Int) {
            settings.dateFormat = index
        }

        override fun onMemoAdd(fromClipboard: Boolean): Boolean {
            val text = if (fromClipboard) {
                ClipboardHistory.readText(clipboardManager)
            } else {
                if (isComposing) render(session.submit())
                val ic = currentInputConnection
                ic?.getSelectedText(0)?.toString()?.takeIf { it.isNotBlank() }
                    ?: ic?.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
            }?.trim()
            if (text.isNullOrEmpty()) {
                android.widget.Toast.makeText(this@ZinnaImeService,
                    if (fromClipboard) "コピーした文がありません" else "入力欄が空です",
                    android.widget.Toast.LENGTH_SHORT).show()
                return false
            }
            settings.memos = listOf(text to false) + settings.memos
            return true
        }

        override fun onCalcSave(entry: String) {
            settings.calcHistory = (listOf(entry) + settings.calcHistory).distinct().take(30)
        }

        override fun onCalcClear() {
            settings.calcHistory = emptyList()
        }

        override fun onMemoToggle(index: Int) {
            settings.memos = settings.memos.mapIndexed { i, m -> if (i == index) m.first to !m.second else m }
        }

        override fun onMemoDelete(index: Int) {
            settings.memos = settings.memos.filterIndexed { i, _ -> i != index }
        }

        override fun onOpenApp(url: String) {
            if (isComposing) render(session.submit())
            closeToolPanel()
            requestHideSelf(0)
            val uri = android.net.Uri.parse(url)
            val view = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            // 作ったアプリは Chrome で使っているので、Chrome があれば Chrome で開く
            val chrome = android.content.Intent(view).setPackage("com.android.chrome")
            runCatching { startActivity(chrome) }.recoverCatching { startActivity(view) }
                .onFailure { Log.w(TAG, "could not open $url", it) }
        }
    }

    /** コピーのあとは選択を解いて、カーソルを選択の終わりに置く。 */
    private fun collapseSelection(ic: InputConnection) {
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val end = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
        ic.setSelection(end, end)
    }

    private fun sendKey(ic: InputConnection, code: Int, meta: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0, meta))
    }

    companion object {
        private const val TAG = "ZinnaImeService"

        /** '*' in mozc's flick/12-key tables. See data/preedit/flick-hiragana.tsv upstream. */
        private const val CYCLE_MODIFIER_KEY = "*"

        /** U+3000 IDEOGRAPHIC SPACE, what a Japanese input mode types for the space key. */
        private const val FULL_WIDTH_SPACE = "　"

        private const val CLIPBOARD_LABEL = "クリップボード"
        private const val UNDO_LABEL = "元に戻す"
        private const val BACK_LABEL = "✕"
        private const val STATIONERY_LABEL = "✎"
        private const val EDIT_LABEL = "⇔"
        private const val SETTINGS_LABEL = "⚙"
        private const val APPS_LABEL = "▦"
        private const val TOOLBAR_HEIGHT_DP = 42f

        /** How much of a clipping fits on a chip before it stops being readable. */
        private const val CLIP_LABEL_LIMIT = 24

        /**
         * How much text to the left mozc is given. It only takes the last connective token out of
         * this, so a short window is enough and keeps the round trip small.
         */
        private const val PRECEDING_TEXT_CHARS = 64
    }
}
