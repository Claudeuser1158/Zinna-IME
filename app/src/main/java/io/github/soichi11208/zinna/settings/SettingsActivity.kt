package io.github.soichi11208.zinna.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.KeyboardStyle
import io.github.soichi11208.zinna.keyboard.LayoutRepository
import io.github.soichi11208.zinna.mozc.MozcEngine
import io.github.soichi11208.zinna.mozc.ProfileBackup
import io.github.soichi11208.zinna.mozc.UserDictionary
import io.github.soichi11208.zinna.theme.ZinnaTheme
import kotlin.system.exitProcess

/**
 * Setup and status screen.
 *
 * Deliberately thin for now: enabling the IME and confirming the native engine actually loaded are
 * the two things a user needs on first run, and the second one is the difference between "the
 * keyboard is broken" and "libmozc.so is missing for this ABI".
 */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ZinnaTheme {
                Scaffold { padding ->
                    SettingsScreen(Modifier.padding(padding))
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val repository = remember { LayoutRepository(context) }
    var engineStatus by remember { mutableStateOf(describeEngine(context)) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences(ImeSettings.NAME, Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "zenzai_plus_enabled" || key == "zenzai_mozc_enabled") engineStatus = describeEngine(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val layouts = remember { repository.availableLayoutIds() }
    val themes = remember { repository.availableThemeIds() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("zinna-IME", style = MaterialTheme.typography.headlineMedium)

        CrashCard()
        ChangesCard()
        LookCard()
        ToolbarCard()
        ProfileCard()
        NumberCard()

        InfoCard(title = "変換エンジン", body = engineStatus)
        ZenzaiCard()
        InfoCard(title = "追加辞書", body = describeDictionaries(context))
        InfoCard(title = "配列", body = layouts.joinToString(", ").ifEmpty { "(なし)" })
        InfoCard(title = "テーマ", body = themes.joinToString(", ").ifEmpty { "(なし)" })

        UserDictionaryCard()

        BackupCard()

        KeyboardCard()

        StationeryCard()

        AppearanceCard()

        CandidateCard()

        AppLinksCard()

        TestInputField()

        Button(
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("キーボードを有効化") }

        Button(
            onClick = {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("キーボードを選択") }
    }
}

@Composable
private fun ZenzaiCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    val bundled = remember { io.github.soichi11208.zinna.ime.ZenzaiEngine.isBundled(context) }
    var enabled by remember { mutableStateOf(settings.zenzaiPlusEnabled) }
    var mozcEnabled by remember { mutableStateOf(settings.zenzaiMozcEnabled) }
    val prefs = remember { context.getSharedPreferences(ImeSettings.NAME, Context.MODE_PRIVATE) }
    var updates by remember { mutableStateOf(prefs.getLong("zenzai_ttt_updates", 0)) }
    var words by remember { mutableStateOf(prefs.getInt("zenzai_dictionary_trained", 0)) }
    var requested by remember { mutableStateOf(false) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            updates = prefs.getLong("zenzai_ttt_updates", 0)
            words = prefs.getInt("zenzai_dictionary_trained", 0)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("zenzai-plus（実験的）", modifier = Modifier.weight(1f))
                Switch(
                    checked = enabled,
                    enabled = bundled || enabled,
                    onCheckedChange = { enabled = it; settings.zenzaiPlusEnabled = it },
                )
            }
            Text(
                if (bundled) "zenzai-plusの候補を常に先頭に表示します。確定した入力と登録した辞書の単語をTTTで学習します。初回は読み込みに時間がかかります。"
                else "このビルドにはzenzai-plusモデルが含まれていません。",
                style = MaterialTheme.typography.bodySmall,
            )
            if (bundled) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Mozc候補を併用", modifier = Modifier.weight(1f))
                    Switch(
                        checked = mozcEnabled,
                        enabled = enabled,
                        onCheckedChange = { mozcEnabled = it; settings.zenzaiMozcEnabled = it },
                    )
                }
                Text("TTT学習: $updates 件 / 辞書学習: $words 語", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = enabled, onClick = {
                    prefs.edit().putInt(UserDictionary.REVISION_KEY, prefs.getInt(UserDictionary.REVISION_KEY, 0) + 1).apply()
                    requested = true
                }) { Text(if (requested) "辞書学習を予約しました" else "ユーザー辞書を学習") }
            }
        }
    }
}

@Composable
private fun UserDictionaryCard() {
    val context = LocalContext.current
    // Recomputed on every composition rather than remembered: returning from the editor
    // recomposes this screen, and a cached count would show the pre-edit number.
    val count = UserDictionary(context).entries().size

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ユーザー辞書", style = MaterialTheme.typography.titleMedium)
            Text(
                if (count == 0) "登録された単語はありません" else "$count 語を登録済み",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                onClick = {
                    context.startActivity(Intent(context, UserDictionaryActivity::class.java))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("単語を編集") }
        }
    }
}

/**
 * Export and import of everything the user cannot recreate. See [ProfileBackup].
 *
 * The passphrase is asked for before the file picker opens, so a mistyped one is caught while the
 * user still remembers what they meant to type rather than after a file has been written.
 */
@Composable
private fun BackupCard() {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<Pending?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var restorePending by remember { mutableStateOf(ProfileBackup.hasStagedRestore(context)) }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME)
    ) { uri ->
        val phrase = passphrase.toCharArray()
        passphrase = ""
        if (uri == null) return@rememberLauncherForActivityResult
        val archive = ProfileBackup.export(context, phrase, BACKUP_EXTRAS)
        message = if (archive == null) {
            "書き出せませんでした。キーボードを一度使ってから試してください"
        } else {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(archive) }
                    ?: error("no stream")
                "書き出しました"
            }.getOrElse { "保存できませんでした: ${it.message}" }
        }
    }

    val load = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val phrase = passphrase.toCharArray()
        passphrase = ""
        if (uri == null) return@rememberLauncherForActivityResult
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        message = if (bytes == null) {
            "ファイルを読めませんでした"
        } else {
            when (val result = ProfileBackup.stageRestore(context, bytes, phrase)) {
                ProfileBackup.Result.Ok -> {
                    restorePending = true
                    "読み込みました。反映するにはアプリを終了して開き直してください"
                }
                ProfileBackup.Result.NotABackup -> "このファイルはバックアップではありません"
                ProfileBackup.Result.WrongPassphrase ->
                    "パスフレーズが違うか、ファイルが壊れています"
                is ProfileBackup.Result.TooNew ->
                    "新しいバージョンのアプリで作られたバックアップです (形式 ${result.format})"
                is ProfileBackup.Result.Failed -> result.message
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("バックアップ", style = MaterialTheme.typography.titleMedium)
            Text(
                "ユーザー辞書・変換の学習内容・キーボードの設定を1つのファイルにまとめます。" +
                    "打った内容そのものを含むので、パスフレーズで暗号化します。忘れると復元できません",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { pending = Pending.EXPORT },
                    modifier = Modifier.weight(1f),
                ) { Text("書き出す") }
                OutlinedButton(
                    onClick = { pending = Pending.IMPORT },
                    modifier = Modifier.weight(1f),
                ) { Text("読み込む") }
            }
            if (restorePending) {
                Text(
                    "復元待ちです。学習内容はキーボードが動いている間ずっと書き戻されるので、" +
                        "一度終了させないと上書きされてしまいます",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        // Ends this process, keyboard included. Android starts the input method
                        // again the next time a text field is focused, and that start is what
                        // unpacks the restore.
                        onClick = { exitProcess(0) },
                        modifier = Modifier.weight(1f),
                    ) { Text("終了して反映") }
                    OutlinedButton(
                        onClick = {
                            ProfileBackup.discardStagedRestore(context)
                            restorePending = false
                            message = "復元を取り消しました"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("取り消す") }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }

    pending?.let { what ->
        // Twice for an export, because a typo in a passphrase nobody has typed before is only
        // discovered when the backup is needed — by which time it is too late to matter.
        var confirmation by remember(what) { mutableStateOf("") }
        val exporting = what == Pending.EXPORT
        val ready = passphrase.length >= MIN_PASSPHRASE &&
            (!exporting || confirmation == passphrase)

        AlertDialog(
            onDismissRequest = { pending = null; passphrase = "" },
            title = { Text(if (exporting) "バックアップを書き出す" else "バックアップを読み込む") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("パスフレーズ") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (exporting) {
                        OutlinedTextField(
                            value = confirmation,
                            onValueChange = { confirmation = it },
                            label = { Text("もう一度") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "$MIN_PASSPHRASE 文字以上。このパスフレーズなしでは誰も — 私たちも — " +
                                "中身を読めません",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = ready,
                    onClick = {
                        pending = null
                        message = null
                        if (exporting) save.launch(ProfileBackup.suggestedFileName())
                        else load.launch(arrayOf("*/*"))
                    },
                ) { Text("続ける") }
            },
            dismissButton = {
                OutlinedButton(onClick = { pending = null; passphrase = "" }) { Text("やめる") }
            },
        )
    }
}

private enum class Pending { EXPORT, IMPORT }

private const val BACKUP_MIME = "application/octet-stream"

/**
 * Everything outside mozc's own profile that the user chose rather than typed: the settings, the
 * background image they picked, and any layout or theme they dropped in by hand.
 */
private val BACKUP_EXTRAS = ProfileBackup.Extras(
    preferences = listOf(ImeSettings.NAME),
    directories = listOf(
        ImeSettings.BACKGROUND_DIR,
        LayoutRepository.LAYOUTS_DIR,
        LayoutRepository.THEMES_DIR,
    ),
)

/** Short enough not to be a chore, long enough that PBKDF2 has something to work with. */
private const val MIN_PASSPHRASE = 8

/**
 * How the keyboard is laid out and how big it is — choices about the input surface rather than
 * about how it looks, which is why they are not in [AppearanceCard].
 */
@Composable
private fun KeyboardCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }

    var style by remember { mutableStateOf(settings.keyboardStyle) }
    var guide by remember { mutableStateOf(settings.flickGuideStyle) }
    var symbolAllDirections by remember { mutableStateOf(settings.showAllDirectionsOnSymbolPlane) }
    var heightScale by remember { mutableStateOf(settings.keyHeightScale) }
    var barScale by remember { mutableStateOf(settings.barScale) }
    var floating by remember { mutableStateOf(settings.floatingAlnum) }
    var stripScale by remember { mutableStateOf(settings.stripScale) }
    var floatArea by remember { mutableStateOf(settings.floatAreaDp) }
    var haptics by remember { mutableStateOf(settings.keyHaptics) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("キーボード", style = MaterialTheme.typography.titleMedium)

            Text("入力方式", style = MaterialTheme.typography.bodyLarge)
            Text(
                "かなと英字それぞれの配列。キーボード上のキーで面を切り替えたときも、この選択に従います",
                style = MaterialTheme.typography.bodySmall,
            )
            for ((option, label) in listOf(
                KeyboardStyle.FLICK to "フリック",
                KeyboardStyle.QWERTY to "QWERTY",
                KeyboardStyle.MIXED to "かなフリック + 英字QWERTY",
            )) {
                val onSelect = {
                    style = option
                    settings.keyboardStyle = option
                }
                if (style == option) {
                    Button(onClick = onSelect, modifier = Modifier.fillMaxWidth()) { Text(label) }
                } else {
                    OutlinedButton(
                        onClick = onSelect,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(label) }
                }
            }

            HorizontalDivider()

            Text("フリック中の表示", style = MaterialTheme.typography.bodyLarge)
            Text(
                "キーを押している間に何を出すか。フリック配列のときだけ効きます",
                style = MaterialTheme.typography.bodySmall,
            )
            for ((option, label) in listOf(
                FlickGuideStyle.PREVIEW to "離したら入る文字だけ",
                FlickGuideStyle.DIRECTIONS to "4方向すべて",
            )) {
                val onSelect = {
                    guide = option
                    settings.flickGuideStyle = option
                }
                if (guide == option) {
                    Button(onClick = onSelect, modifier = Modifier.fillMaxWidth()) { Text(label) }
                } else {
                    OutlinedButton(
                        onClick = onSelect,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(label) }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("記号面は常に4方向", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "記号はどの方向に何があるか覚えにくいので、上の選択に関わらず記号面だけ" +
                            "4方向すべてを出します",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = symbolAllDirections,
                    onCheckedChange = {
                        symbolAllDirections = it
                        settings.showAllDirectionsOnSymbolPlane = it
                    },
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("タップ時の振動", style = MaterialTheme.typography.bodyLarge)
                    Text("キーを押したときにブルッと震えます", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = haptics,
                    onCheckedChange = {
                        haptics = it
                        settings.keyHaptics = it
                    },
                )
            }

            HorizontalDivider()

            Text(
                "キーボードの高さ  ${(heightScale * 100).toInt()}%",
                style = MaterialTheme.typography.bodyLarge,
            )
            Slider(
                value = heightScale,
                onValueChange = { heightScale = it },
                onValueChangeFinished = { settings.keyHeightScale = heightScale },
                valueRange = ImeSettings.MIN_KEY_HEIGHT_SCALE..ImeSettings.MAX_KEY_HEIGHT_SCALE,
            )
            SwitchRow(
                "英数をフローティングで出す",
                "「英数」を押すと、かなキーボードの上に英数パネルが浮かびます（QWERTY・テンキー・フリック）。" +
                    "オフにすると、英数はサブキーボードの段に出ます",
                floating,
            ) {
                floating = it
                settings.floatingAlnum = it
            }
            Text(
                "サブキーボードの大きさ  ${(barScale * 100).toInt()}%（高さと文字）",
                style = MaterialTheme.typography.bodyLarge,
            )
            Slider(
                value = barScale,
                onValueChange = { barScale = it },
                onValueChangeFinished = { settings.barScale = barScale },
                valueRange = 0.5f..1.2f,
            )
            Text(
                "変換候補・ツールの段の高さ  ${(stripScale * 100).toInt()}%",
                style = MaterialTheme.typography.bodyLarge,
            )
            Slider(
                value = stripScale,
                onValueChange = { stripScale = it },
                onValueChangeFinished = { settings.stripScale = stripScale },
                valueRange = 0.6f..1.2f,
            )
            Text(
                "英数パネルが動ける高さ  ${floatArea.toInt()}dp",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text("かなキーボードの上の、英数パネルを置ける場所の高さ。大きくすると画面の上のほうまで動かせます",
                style = MaterialTheme.typography.bodySmall)
            Slider(
                value = floatArea,
                onValueChange = { floatArea = it },
                onValueChangeFinished = { settings.floatAreaDp = floatArea },
                valueRange = 200f..600f,
            )
        }
    }
}

/** キーボードが止まったときの記録。あれば一番上に出して、コピーして送れるようにする。 */
@Composable
private fun CrashCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var crash by remember { mutableStateOf(settings.lastCrash) }
    val text = crash ?: return
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("キーボードが止まったときの記録", style = MaterialTheme.typography.titleMedium)
            Text("「コピー」してClaudeに貼ると、原因を調べられます", style = MaterialTheme.typography.bodySmall)
            Text(text.take(600), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", text))
                }) { Text("コピー") }
                OutlinedButton(onClick = {
                    settings.lastCrash = null
                    crash = null
                }) { Text("消す") }
            }
        }
    }
}

/** 今回の版で変わったところ。1つずつチェックしながら試せるようにする。 */
private val CHANGES = listOf(
    "ツールは1段だけに。左から 英数・絵記号・定型・編集・コピー・貼付・クリップ、連番と日付はいちばん後ろ",
    "設定「ツールの並び」：見本を見ながら、スイッチで出す・出さない、▲▼で順番",
    "サブキーボードの段から、記号と英数を外した（メインキーボードのキーから開けるため）",
    "英数パネルは、開くといつもパソコンと同じ並び（QWERTY）から",
    "マイパネル（ツールの「マイ」）：ツール・定型文・絵文字・記号を好きに集められる。「✎ 編集」で足す・並べかえ・外す",
    "アプリごとの切り替え（ツールの「切替」）：LINEは「日常」のように選ぶと、次から自動で切り替わる。色・並び・マイパネルがセットごとに変わる",
)

@Composable
private fun ChangesCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(ImeSettings.NAME, Context.MODE_PRIVATE) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("今回の変更（試したらチェック）", style = MaterialTheme.typography.titleMedium)
            CHANGES.forEach { item ->
                val key = "checked_" + item.hashCode()
                var checked by remember { mutableStateOf(prefs.getBoolean(key, false)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(
                        checked = checked,
                        onCheckedChange = {
                            checked = it
                            prefs.edit().putBoolean(key, it).apply()
                        },
                    )
                    Text(item, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** スイッチ1行ぶん。 */
@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** 選ばれているものだけ塗りつぶしたボタンを、[perRow] 個ずつ並べる。 */
@Composable
private fun ChoiceRows(choices: List<Pair<String, String>>, selected: String, perRow: Int, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { (id, label) ->
                    if (id == selected) {
                        Button(onClick = { onSelect(id) }, modifier = Modifier.weight(1f)) { Text(label) }
                    } else {
                        OutlinedButton(onClick = { onSelect(id) }, modifier = Modifier.weight(1f)) { Text(label) }
                    }
                }
                repeat(perRow - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** ツールの段の見本。実際の色とアイコンで、上から見える順に並べる。 */
@Composable
private fun ToolbarPreview(tools: List<String>, theme: String?) {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    val look = io.github.soichi11208.zinna.theme.ThemeResolver.resolve(
        context, LayoutRepository(context), settings, theme ?: settings.colorPreset)
    val ink = androidx.compose.ui.graphics.Color(look.labelColor)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tileWidth = if (tools.size > 8) maxWidth / 7.5f else maxWidth / tools.size.coerceAtLeast(1)
        Row(
            Modifier
                .fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color(look.backgroundColor), androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .horizontalScroll(androidx.compose.foundation.rememberScrollState()),
        ) {
            for (id in tools) {
                val tile = ToolbarTools.tile(id) ?: continue
                Column(
                    Modifier.width(tileWidth).padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(tile.first), null,
                        modifier = Modifier.width(20.dp).height(20.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ink),
                    )
                    Text(tile.second, color = ink, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/** ツールの段に出すものと順番。セット（仕事・AI など）ごとに別の並びにもできる。 */
@Composable
private fun ToolbarCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var target by remember { mutableStateOf(io.github.soichi11208.zinna.settings.Profile.COMMON) }
    var profiles by remember { mutableStateOf(settings.profiles) }
    var common by remember { mutableStateOf(settings.toolbarRows.flatten()) }
    val profile = profiles.firstOrNull { it.id == target } ?: profiles[0]
    val isCommon = profile.id == io.github.soichi11208.zinna.settings.Profile.COMMON
    val placed = if (isCommon) common else profile.tools ?: common
    fun save(next: List<String>?) {
        if (isCommon) {
            common = next ?: common
            settings.toolbarRows = listOf(common)
        } else {
            settings.updateProfile((settings.profiles.firstOrNull { it.id == target } ?: profile).copy(tools = next))
            profiles = settings.profiles
        }
    }
    val noPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("ツールの並び", style = MaterialTheme.typography.titleMedium)
            Text("上にあるものほど左に出ます。入りきらない分は、横にすべらせると出ます", style = MaterialTheme.typography.bodySmall)
            ToolbarPreview(placed, profile.theme)
            ChoiceRows(profiles.map { it.id to it.name }, target, perRow = 3) { target = it }
            if (!isCommon && profile.tools == null) {
                Text("今は「共通」と同じ並びです", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { save(common) }) { Text("「${profile.name}」だけの並びを作る") }
                return@Column
            }
            val unused = ToolbarTools.all.map { it.id }.filter { it !in placed && it != "symbol" }
            for (id in placed + unused) {
                val tool = ToolbarTools.find(id) ?: continue
                val idx = placed.indexOf(id)
                fun move(d: Int) {
                    if (idx + d in placed.indices) save(placed.toMutableList().apply { add(idx + d, removeAt(idx)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Switch(checked = idx >= 0, onCheckedChange = { on -> save(if (on) placed + id else placed - id) })
                    Text(tool.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    if (idx >= 0) {
                        OutlinedButton(onClick = { move(-1) }, modifier = Modifier.width(48.dp), contentPadding = noPadding) { Text("▲") }
                        OutlinedButton(onClick = { move(1) }, modifier = Modifier.width(48.dp), contentPadding = noPadding) { Text("▼") }
                    }
                }
            }
            OutlinedButton(onClick = {
                save(if (isCommon) ToolbarTools.V2_DEFAULT.replace("|", " ").split(' ').filter { it.isNotBlank() } else null)
            }) { Text(if (isCommon) "最初の並びに戻す" else "「共通」と同じに戻す") }
        }
    }
}

/** セットの名前・色・最初の定型文タブと、割り当てたアプリ。 */
@Composable
private fun ProfileCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var profiles by remember { mutableStateOf(settings.profiles) }
    var apps by remember { mutableStateOf(settings.appProfiles) }
    var target by remember { mutableStateOf(profiles.getOrNull(1)?.id.orEmpty()) }
    var query by remember { mutableStateOf("") }
    val installed = remember {
        val pm = context.packageManager
        val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        runCatching {
            pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }.sortedBy { it.second }
        }.getOrDefault(emptyList())
    }
    fun save(next: io.github.soichi11208.zinna.settings.Profile) {
        settings.updateProfile(next)
        profiles = settings.profiles
    }
    fun saveApps(next: Map<String, Pair<String, String>>) {
        settings.appProfiles = next
        apps = next
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("アプリごとの切り替え", style = MaterialTheme.typography.titleMedium)
            Text("アプリを開くと、割り当てたセットに自動で切り替わります。キーボードの「切替」ボタンからも割り当てられます",
                style = MaterialTheme.typography.bodySmall)
            ChoiceRows(profiles.drop(1).map { it.id to it.name }, target, perRow = 2) { target = it }
            val p = profiles.firstOrNull { it.id == target } ?: return@Column
            OutlinedTextField(value = p.name, onValueChange = { save(p.copy(name = it)) }, singleLine = true,
                label = { Text("セットの名前（5文字くらいまで）") }, modifier = Modifier.fillMaxWidth())
            Text("色", style = MaterialTheme.typography.bodyLarge)
            ChoiceRows(
                listOf("" to "共通と同じ") + io.github.soichi11208.zinna.theme.ColorPreset.all.map { it.id to it.label },
                p.theme.orEmpty(), perRow = 3,
            ) { save(p.copy(theme = it.ifEmpty { null })) }
            val tabs = settings.phraseGroups.map { it.first }
            if (tabs.size > 1) {
                Text("最初に開く定型文のタブ", style = MaterialTheme.typography.bodyLarge)
                ChoiceRows(listOf("" to "いつもどおり") + tabs.map { it to it }, p.phraseTab.orEmpty(), perRow = 3) {
                    save(p.copy(phraseTab = it.ifEmpty { null }))
                }
            }
            HorizontalDivider()
            Text("「${p.name}」を使うアプリ", style = MaterialTheme.typography.bodyLarge)
            for ((pkg, v) in apps.filterValues { it.first == p.id }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(v.second, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { saveApps(apps - pkg) }) { Text("外す") }
                }
            }
            OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("アプリの名前で探して足す") }, modifier = Modifier.fillMaxWidth())
            if (query.isNotBlank()) {
                val hits = installed.filter { it.second.contains(query.trim(), ignoreCase = true) }.take(8)
                if (hits.isEmpty()) Text("見つかりません", style = MaterialTheme.typography.bodySmall)
                for ((pkg, name) in hits) {
                    OutlinedButton(onClick = {
                        saveApps(apps + (pkg to (p.id to name)))
                        query = ""
                    }, modifier = Modifier.fillMaxWidth()) { Text("＋ $name") }
                }
            }
        }
    }
}

/** 背景画像の選択と、濃さ・明るさ。 */
@Composable
private fun BackgroundImageSection(onChange: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var opacity by remember { mutableStateOf(settings.backgroundOpacity) }
    var hasImage by remember { mutableStateOf(settings.backgroundImage != null) }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Read it out now rather than holding the URI: the IME runs in a process that never got
        // this grant, and the picked file can be deleted or its volume unmounted later.
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes != null) {
            settings.setBackgroundImage(bytes)
            hasImage = true
            onChange()
        }
    }
    var brightness by remember { mutableStateOf(settings.backgroundBrightness) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("キーボードの背景画像", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { pickImage.launch(arrayOf("image/*")) },
                    modifier = Modifier.weight(1f),
                ) { Text(if (hasImage) "変更" else "選択") }
                OutlinedButton(
                    onClick = {
                        settings.clearBackgroundImage()
                        onChange()
                        hasImage = false
                    },
                    enabled = hasImage,
                    modifier = Modifier.weight(1f),
                ) { Text("解除") }
            }

            if (hasImage) {
                Text(
                    "画像の濃さ  ${(opacity * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = opacity,
                    onValueChange = { opacity = it },
                    onValueChangeFinished = { settings.backgroundOpacity = opacity; onChange() },
                    valueRange = 0f..1f,
                )
                Text("写真の明るさ  ${(brightness * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = brightness,
                    onValueChange = { brightness = it },
                    onValueChangeFinished = { settings.backgroundBrightness = brightness; onChange() },
                    valueRange = 0.2f..1.5f,
                )
            }
    }
}

/** 今の設定で作った、本物と同じ見た目のキーボード。 */
@Composable
private fun KeyboardPreview(version: Int) {
    androidx.compose.runtime.key(version) {
        androidx.compose.ui.viewinterop.AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { ctx ->
                val settings = ImeSettings(ctx)
                val repository = LayoutRepository(ctx)
                val look = io.github.soichi11208.zinna.theme.ThemeResolver.resolve(ctx, repository, settings)
                io.github.soichi11208.zinna.keyboard.KeyboardPanelView(ctx).apply {
                    background = io.github.soichi11208.zinna.theme.ThemeResolver.background(look)
                    setBackgroundImage(settings.backgroundImage, settings.backgroundOpacity, settings.backgroundBrightness)
                    addView(io.github.soichi11208.zinna.keyboard.FlickKeyboardView(ctx).apply {
                        theme = look
                        layout = repository.loadLayout(LayoutRepository.DEFAULT_LAYOUT_ID)
                    }, android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    ))
                }
            },
        )
    }
}

/** 自分で足す連番の形。 */
@Composable
private fun NumberCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var samples by remember { mutableStateOf(settings.numberSamples) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("連番の形を足す", style = MaterialTheme.typography.titleMedium)
            Text("1番目の書き方を、1行に1つ書きます（例：第1話、STEP1、①：）。連番パネルに並びます",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = samples,
                onValueChange = { samples = it; settings.numberSamples = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
            )
        }
    }
}

/** 色のテーマとキーの形。 */
@Composable
private fun LookCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var preset by remember { mutableStateOf(settings.colorPreset) }
    var shape by remember { mutableStateOf(settings.keyShape) }
    var version by remember { mutableStateOf(0) }
    var alpha by remember { mutableStateOf(settings.keyAlpha(settings.keyShape)) }
    var custom by remember { mutableStateOf(settings.customColors) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("着せ替え", style = MaterialTheme.typography.titleMedium)
            KeyboardPreview(version)
            Text("色のテーマ", style = MaterialTheme.typography.bodyLarge)
            ChoiceRows(
                listOf(io.github.soichi11208.zinna.theme.ColorPreset.AUTO to "おまかせ") +
                    io.github.soichi11208.zinna.theme.ColorPreset.all.map { it.id to it.label } +
                    listOf(io.github.soichi11208.zinna.theme.ColorPreset.CUSTOM to "じぶんで"),
                preset, perRow = 3,
            ) {
                preset = it
                settings.colorPreset = it
                version++
            }
            Text("「おまかせ」はスマホの壁紙に合わせた色です",
                style = MaterialTheme.typography.bodySmall)
            if (preset == io.github.soichi11208.zinna.theme.ColorPreset.CUSTOM) {
                listOf("背景", "キー", "文字", "アクセント（選んだタブなど）").forEachIndexed { i, name ->
                    ColorPickRow(name, custom[i]) { picked ->
                        custom = custom.toMutableList().also { it[i] = picked }
                        settings.customColors = custom
                        version++
                    }
                }
            }
            HorizontalDivider()
            Text("キーの形", style = MaterialTheme.typography.bodyLarge)
            ChoiceRows(
                listOf("glass" to "ガラス", "card" to "カード", "filled" to "ボタン", "outline" to "枠線", "flat" to "文字だけ"),
                shape, perRow = 3,
            ) {
                shape = it
                settings.keyShape = it
                alpha = settings.keyAlpha(it)
                version++
            }
            if (shape == "glass" || shape == "card" || shape == "filled") {
                Text("キーの濃さ  ${(alpha * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = alpha,
                    onValueChange = { alpha = it },
                    onValueChangeFinished = { settings.setKeyAlpha(shape, alpha); version++ },
                    valueRange = 0f..1f,
                )
            }
            HorizontalDivider()
            BackgroundImageSection { version++ }
        }
    }
}

private val SWATCHES = listOf(
    "#FFFFFF", "#F5F1EA", "#F3E9DF", "#FBEFF1", "#F8D7DF", "#E8F4EF", "#D9EEF7", "#EFEBF7",
    "#FFF6D6", "#E7E9EC", "#C9CDD3", "#B08463", "#D9839A", "#5FAF92", "#6FA8DC", "#8E7BC0",
    "#E6A23C", "#D9534F", "#5A4636", "#6B3B47", "#2F4F44", "#43385C", "#1E2340", "#1B1C1E",
)

/** 色見本をタップして選ぶか、#RRGGBB を直接書く。 */
@Composable
private fun ColorPickRow(name: String, current: String, onPick: (String) -> Unit) {
    var text by remember(current) { mutableStateOf(current) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    val ok = Regex("#[0-9A-Fa-f]{6}").matches(it.trim())
                    if (ok) onPick(it.trim().uppercase())
                },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        SWATCHES.chunked(8).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { hex ->
                    val color = androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex))
                    val selected = hex.equals(current, ignoreCase = true)
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .background(color, androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                            .border(
                                if (selected) 3.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
                            )
                            .clickable {
                                text = hex
                                onPick(hex)
                            },
                    )
                }
            }
        }
    }
}

/** 変換候補の出し方。 */
@Composable
private fun CandidateCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var twoLines by remember { mutableStateOf(settings.twoLineCandidates) }
    var engineOrder by remember { mutableStateOf(settings.keepEngineOrder) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("変換候補", style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                "候補を2行で出す",
                "右端の▼で全部の候補をひろげます。オフにすると1行で横にスクロールします",
                twoLines,
            ) {
                twoLines = it
                settings.twoLineCandidates = it
            }
            HorizontalDivider()
            SwitchRow(
                "予測と学習を優先して並べる",
                "よく選ぶ言葉や、続きの予測（おつ→お疲れ様です など）を先に出します。" +
                    "オフにすると、打った読みどおりの候補を先に出します",
                engineOrder,
            ) {
                engineOrder = it
                settings.keepEngineOrder = it
            }
        }
    }
}

/** 候補の段の「▦」から開くアプリの一覧。 */
@Composable
private fun AppLinksCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var text by remember { mutableStateOf(settings.appLinksText) }
    var saved by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("アプリの呼び出し", style = MaterialTheme.typography.titleMedium)
            Text(
                "候補の段の「▦」から開くアプリです。1行に「名前 URL」の形で書きます（Claudeで作ったアプリのURLなど）",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; saved = false },
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                singleLine = false,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        settings.appLinksText = text
                        saved = true
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(if (saved) "保存しました" else "保存") }
                OutlinedButton(
                    onClick = {
                        text = ImeSettings.DEFAULT_APP_LINKS
                        saved = false
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("最初の状態に戻す") }
            }
        }
    }
}

/**
 * 文具箱（候補バーの「✎ 文具箱」）に出す定型文と記号の編集。
 */
@Composable
private fun StationeryCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var phrases by remember { mutableStateOf(settings.phrasesRaw) }
    val symRows = remember { settings.stationerySymbolRows }
    val emoRows = remember { settings.favoriteEmojiRows }
    var sym1 by remember { mutableStateOf(symRows.getOrElse(0) { emptyList() }.joinToString(" ")) }
    var sym2 by remember { mutableStateOf(symRows.getOrElse(1) { emptyList() }.joinToString(" ")) }
    var emo1 by remember { mutableStateOf(emoRows.getOrElse(0) { emptyList() }.joinToString(" ")) }
    var emo2 by remember { mutableStateOf(emoRows.getOrElse(1) { emptyList() }.joinToString(" ")) }
    var saved by remember { mutableStateOf(false) }
    var barVisible by remember { mutableStateOf(settings.stationeryBarVisible) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("文具箱", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("サブキーボードの段をいつも出す", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "キーボードのすぐ上に、定型文と絵文字の2段を出します。" +
                            "記号と英数は、メインキーボードのキーから開けます",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = barVisible,
                    onCheckedChange = {
                        barVisible = it
                        settings.stationeryBarVisible = it
                    },
                )
            }
            Text("定型文（1行に1つ。「略称|本文」と書くと、ボタンには略称だけが出ます）", style = MaterialTheme.typography.bodyLarge)
            Text("「# AI」「# 仕事」のように # で始まる行を入れると、その下の定型文がそのタブにまとまります",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = phrases,
                onValueChange = { phrases = it; saved = false },
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                singleLine = false,
            )
            Text("記号（スペースで区切る。（）のような2文字のかっこは間にカーソルが入ります。2段目を空にすると半分ずつに分けます）",
                style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(value = sym1, onValueChange = { sym1 = it; saved = false },
                label = { Text("記号の1段目") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = sym2, onValueChange = { sym2 = it; saved = false },
                label = { Text("記号の2段目") }, modifier = Modifier.fillMaxWidth())
            Text("よく使う絵文字（スペースで区切る。絵文字の一覧の「☆登録」からも足せます）",
                style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(value = emo1, onValueChange = { emo1 = it; saved = false },
                label = { Text("絵文字の1段目") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = emo2, onValueChange = { emo2 = it; saved = false },
                label = { Text("絵文字の2段目") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        settings.phrases = phrases.split('\n')
                        fun items(t: String) = t.split(' ', '　', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                        settings.stationerySymbolRows = listOf(items(sym1), items(sym2))
                        settings.favoriteEmojiRows = listOf(items(emo1), items(emo2))
                        saved = true
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(if (saved) "保存しました" else "保存") }
                OutlinedButton(
                    onClick = {
                        phrases = ImeSettings.DEFAULT_PHRASES
                        sym1 = ImeSettings.DEFAULT_SYMBOLS
                        sym2 = ""
                        emo1 = ImeSettings.DEFAULT_EMOJIS
                        emo2 = ""
                        saved = false
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("最初の状態に戻す") }
            }
        }
    }
}

/**
 * Appearance controls that belong to this device rather than to a shareable theme file.
 *
 * The keyboard picks changes up the next time it opens — it lives in another process and only
 * re-reads settings when its input view starts.
 */
@Composable
private fun AppearanceCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }

    var pureBlack by remember { mutableStateOf(settings.pureBlack) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("外観", style = MaterialTheme.typography.titleMedium)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("ピュアブラック", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "有機EL向け。背景を完全な黒にして画素を消灯させます",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = pureBlack,
                    onCheckedChange = {
                        pureBlack = it
                        settings.pureBlack = it
                    },
                )
            }
        }
    }
}

/**
 * Somewhere to actually try the keyboard without leaving the app.
 *
 * A multi-line field on purpose: it is the only way to see what the Enter key does when the editor
 * has no action attached, which is exactly the case that is easy to get wrong.
 */
@Composable
private fun TestInputField() {
    var text by remember { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("試し入力", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp),
                placeholder = { Text("ここで入力を試せます") },
                singleLine = false,
            )
        }
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * The bundled dictionaries import in the background on first run, so this doubles as the way to
 * tell "not imported yet" from "imported and empty" without digging through logcat.
 */
private fun describeDictionaries(context: Context): String =
    // Baked into mozc.data at build time rather than imported at runtime, so there is no state to
    // report — either the engine loaded or it did not.
    if (ImeSettings(context).zenzaiPlusEnabled) "zenzai-plus / ユーザー辞書"
    else if (MozcEngine.get(context) == null) "—"
    else "ニコニコ大百科×ピクシブ百科事典 / カタカナ語→英語 / Wikipedia 見出し"

private fun describeEngine(context: Context): String {
    if (ImeSettings(context).zenzaiPlusEnabled) return if (ImeSettings(context).zenzaiMozcEnabled)
        "zenzai-plus（実験的） / Mozc候補を併用" else "zenzai-plus（実験的） / Mozc無効"
    val engine = MozcEngine.get(context)
        ?: return "読み込み失敗 — この ABI 用の libmozc.so がありません (scripts/build_mozc.sh を実行)"
    val version = engine.dataVersion.ifEmpty { "unknown" }
    return "オフライン動作中 / 辞書バージョン $version"
}
