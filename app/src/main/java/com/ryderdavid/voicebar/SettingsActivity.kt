package com.ryderdavid.voicebar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.ryderdavid.voicebar.voice.Secrets
import com.ryderdavid.voicebar.voice.LiveSpeech
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The app's settings: a home page of categories, each opening its own short page. */
class SettingsActivity : ComponentActivity() {

    /** Whether the keyboard is turned on and chosen, and the microphone allowed; re-read whenever we come back. */
    data class Setup(val enabled: Boolean = false, val current: Boolean = false, val mic: Boolean = false, val gboard: Boolean = false, val gboardBubble: Boolean = false,
                     /** Exempt from battery optimization (Samsung: "Unrestricted"): Android won't stop it in the background. */
                     val unrestricted: Boolean = false,
                     /** The old app (Bubble Keyboard's app ID, before 1.0) is still installed: offer to move its settings over. */
                     val oldApp: Boolean = false)

    private var setup by mutableStateOf(Setup())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        Prefs.retireSettings(this)
        refreshSetup()
        val start = intent.getStringExtra(EXTRA_PAGE)?.let(Page::named) ?: Page.HOME
        // first launch: the setup wizard, unless everything it does is done already (an update)
        val prefs = Prefs.get(this)
        val readyAlready = setup.enabled && setup.current && setup.mic && Secrets.has(this, LiveSpeech.selected(this)?.keyName ?: Secrets.ELEVENLABS)
        if (readyAlready && !prefs.getBoolean(Prefs.SETUP_DONE, false)) prefs.edit().putBoolean(Prefs.SETUP_DONE, true).apply()
        // moving from the old app: the home page's moving card comes first (an import usually finishes setup too)
        val wizardFirst = intent.getStringExtra(EXTRA_PAGE) == null && !prefs.getBoolean(Prefs.SETUP_DONE, false) && !setup.oldApp
        setContent { VoicebarTheme { SettingsApp(setup, ::refreshSetup, start, wizardFirst) } }
        // the welcome video, once, before anything else (the wizard waits behind it)
        if (savedInstanceState == null && !WelcomeActivity.seen(this)) WelcomeActivity.open(this)
    }

    override fun onResume() {
        super.onResume()
        refreshSetup()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshSetup() // the keyboard picker is a dialog, so onResume doesn't run after it
    }

    private fun refreshSetup() {
        val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val gboard = Prefs.gboardImeId(this) != null
        val oldApp = runCatching { packageManager.getPackageInfo(Migration.OLD_PACKAGE, 0); true }.getOrDefault(false)
        setup = Setup(enabled, current, mic, gboard, GboardButtonService.isEnabled(this), Background.unrestricted(this), oldApp)
    }

    companion object {
        /** Opens on a page other than home (a [Page] name). */
        const val EXTRA_PAGE = "page"
    }
}

enum class Page {
    HOME, BAR, TYPING, GBOARD, VOICE, EXPERIMENTS, CLEANUP, KEYS, DICTIONARY, HELP, TRY, VOICEPRINT, LOGS, NOTICES, COST_TRACKING, EXTENSIONS, EXTENSION, TUNING;

    /** Where back goes: the page this one is opened from. */
    val parent: Page get() = when (this) {
        HOME -> HOME
        VOICEPRINT -> VOICE
        EXTENSION -> EXTENSIONS
        TRY, LOGS, NOTICES -> HELP
        else -> HOME
    }

    companion object {
        /** A page by name, including the names pages had before the settings were split (voicebar-cjht). */
        fun named(name: String): Page? = when (name) {
            "LOOK" -> BAR
            "LANGUAGE" -> TYPING
            else -> entries.firstOrNull { it.name == name }
        }
    }
}

@Composable
fun SettingsApp(setup: SettingsActivity.Setup, refresh: () -> Unit, start: Page = Page.HOME, wizardFirst: Boolean = false) {
    var page by rememberSaveable { mutableStateOf(start) }
    var wizard by rememberSaveable { mutableStateOf(wizardFirst) }
    if (wizard) {
        SetupWizardHost(setup, refresh) { tryIt -> wizard = false; page = if (tryIt) Page.TRY else Page.HOME }
        return
    }
    var extensionId by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = page != Page.HOME) { page = page.parent }
    val spatial = ExpressiveMotion.spatial<androidx.compose.ui.unit.IntOffset>()
    val effects = ExpressiveMotion.effects<Float>()
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            // deeper is forward; back to a page's parent is backward
            val forward = initialState.parent != targetState
            // Expressive motion: the slide rides a spatial spring, the fade an effects spring
            (slideInHorizontally(spatial) { w -> if (forward) w / 5 else -w / 5 } + fadeIn(effects)) togetherWith
                (slideOutHorizontally(spatial) { w -> if (forward) -w / 5 else w / 5 } + fadeOut(effects))
        },
        label = "page",
    ) { p ->
        val back = { page = p.parent }
        when (p) {
            Page.HOME -> HomePage(setup) { page = it }
            Page.BAR -> BarPage(back)
            Page.TYPING -> TypingPage(back)
            Page.GBOARD -> GboardPage(setup, back)
            Page.VOICE -> VoicePage(setup, refresh, back, openKeys = { page = Page.KEYS }) { page = Page.VOICEPRINT }
            Page.EXPERIMENTS -> ExperimentsPage(back)
            Page.TUNING -> TuningPage(back)
            Page.VOICEPRINT -> VoiceprintPage { page = Page.VOICE }
            Page.CLEANUP -> CleanupPage(back, openKeys = { page = Page.KEYS }) { page = Page.LOGS }
            Page.KEYS -> KeysPage(back)
            Page.COST_TRACKING -> CostTrackingPage(back)
            Page.LOGS -> LogsPage(back)
            Page.NOTICES -> NoticesPage(back)
            Page.DICTIONARY -> DictionaryPage(back)
            Page.HELP -> HelpPage(back, open = { page = it }) { wizard = true }
            Page.TRY -> TryPage(back)
            Page.EXTENSIONS -> ExtensionsPage(back) { extensionId = it; page = Page.EXTENSION }
            Page.EXTENSION -> extensionId?.let { ExtensionPage(it) { page = Page.EXTENSIONS } }
                ?: ExtensionsPage(back) { extensionId = it; page = Page.EXTENSION }
        }
    }
}

/* ---------------------------------------------------------------- prefs */

@Composable
private fun rememberPrefs() = LocalContext.current.let { remember { Prefs.get(it) } }

@Composable
private fun intPref(key: String, default: Int, range: IntRange): Pair<Int, (Int) -> Unit> {
    val prefs = rememberPrefs()
    var v by remember { mutableIntStateOf(prefs.getInt(key, default).coerceIn(range)) }
    return v to { n: Int -> v = n; prefs.edit { putInt(key, n) } }
}

@Composable
private fun boolPref(key: String, default: Boolean): Pair<Boolean, (Boolean) -> Unit> {
    val prefs = rememberPrefs()
    var v by remember { mutableStateOf(prefs.getBoolean(key, default)) }
    return v to { b: Boolean -> v = b; prefs.edit { putBoolean(key, b) } }
}

/* ---------------------------------------------------------------- home */

@Composable
private fun HomePage(setup: SettingsActivity.Setup, open: (Page) -> Unit) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val cs = MaterialTheme.colorScheme
    val live = LiveSpeech.selected(context)
    val voiceSummary = when {
        !setup.mic -> stringResource(R.string.home_voice_need_mic)
        live != null -> if (Secrets.has(context, live.keyName)) live.title else stringResource(R.string.live_missing, live.label)
        !Secrets.has(context, Secrets.ELEVENLABS) -> stringResource(R.string.home_voice_need_key)
        else -> stringResource(R.string.home_voice_ready)
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Backup.export(context).toByteArray()) } }.isSuccess
        Toast.makeText(context, if (ok) R.string.backup_exported else R.string.backup_export_failed, Toast.LENGTH_LONG).show()
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val msg = runCatching {
            val text = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            val s = Backup.import(context, text)
            Prefs.get(context).edit().putBoolean(Migration.IMPORTED, true).apply()
            resources.getString(R.string.backup_imported, s.words, resources.getString(if (s.voiceSample) R.string.backup_with_voiceprint else R.string.backup_no_voiceprint))
        }.getOrElse { it.message ?: resources.getString(R.string.backup_import_failed) }
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }
    SettingsPage(stringResource(R.string.app_name), onBack = null) {
        if (setup.oldApp) item {
            MoveCard(onImport = { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
            Spacer(Modifier.height(16.dp))
        }
        item {
            // Gboard and its way back are optional: they're on the Gboard page, not in the way of the hero
            if (!setup.enabled || !setup.current) SetupCard(setup) else HeroCard(onTry = { open(Page.TRY) })
            Spacer(Modifier.height(24.dp))
        }
        group(rows = listOf(
            { NavRow(stringResource(R.string.page_bar), stringResource(R.string.page_bar_summary), FluentIcons.Palette, cs.primaryContainer, cs.onPrimaryContainer) { open(Page.BAR) } },
            { NavRow(stringResource(R.string.page_typing), stringResource(R.string.page_typing_summary), FluentIcons.Keyboard, cs.primaryContainer, cs.onPrimaryContainer) { open(Page.TYPING) } },
            { NavRow(stringResource(R.string.page_gboard), gboardSummary(setup), FluentIcons.SwapHoriz, cs.primaryContainer, cs.onPrimaryContainer) { open(Page.GBOARD) } },
        ))
        group(rows = listOf(
            { NavRow(stringResource(R.string.page_voice), voiceSummary, FluentIcons.Mic, cs.tertiaryContainer, cs.onTertiaryContainer) { open(Page.VOICE) } },
            { NavRow(stringResource(R.string.page_cleanup), cleanupSummary(context), FluentIcons.AutoAwesome, cs.tertiaryContainer, cs.onTertiaryContainer) { open(Page.CLEANUP) } },
            { NavRow(stringResource(R.string.page_tuning), stringResource(R.string.home_tuning_summary), FluentIcons.AutoFixHigh, cs.tertiaryContainer, cs.onTertiaryContainer) { open(Page.TUNING) } },
        ))
        group(rows = listOf(
            { NavRow(stringResource(R.string.page_keys), keysSummary(context), FluentIcons.Key, cs.secondaryContainer, cs.onSecondaryContainer) { open(Page.KEYS) } },
            { NavRow(stringResource(R.string.page_dictionary), stringResource(R.string.page_dictionary_summary, com.ryderdavid.voicebar.voice.Dictionary.of(LocalContext.current).all().size), FluentIcons.Spellcheck, cs.secondaryContainer, cs.onSecondaryContainer) { open(Page.DICTIONARY) } },
            { NavRow(stringResource(R.string.page_extensions), extensionsSummary(context), FluentIcons.Extension, cs.secondaryContainer, cs.onSecondaryContainer) { open(Page.EXTENSIONS) } },
        ))
        group(rows = listOf(
            { NavRow(stringResource(R.string.page_experiments), stringResource(R.string.page_experiments_summary), FluentIcons.Science, cs.surfaceContainerHighest, cs.onSurfaceVariant) { open(Page.EXPERIMENTS) } },
        ))
        if (Handoff.mainInstalled(context)) group(rows = listOf({
            SettingRow(stringResource(R.string.handoff_copy), stringResource(R.string.handoff_copy_summary),
                leading = { RowIcon(FluentIcons.Download, cs.primaryContainer, cs.onPrimaryContainer) },
                onClick = {
                    val msg = if (!Handoff.available(context)) resources.getString(R.string.handoff_copy_old) else runCatching {
                        val c = Handoff.copyFromMain(context)
                        Prefs.get(context).edit().putBoolean(Migration.IMPORTED, true).apply()
                        resources.getString(R.string.handoff_copied, c.settings, c.words, c.keys)
                    }.getOrElse { resources.getString(R.string.handoff_failed, it.message ?: it.javaClass.simpleName) }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                })
        }))
        group(R.string.data_group, listOf(
            {
                SettingRow(stringResource(R.string.backup_export), stringResource(R.string.backup_export_summary),
                    leading = { RowIcon(FluentIcons.Upload, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    onClick = { exportFile.launch(Backup.fileName()) })
            },
            {
                SettingRow(stringResource(R.string.backup_import), stringResource(R.string.backup_import_summary),
                    leading = { RowIcon(FluentIcons.Download, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    onClick = { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
            },
            { NavRow(stringResource(R.string.page_cost_tracking), stringResource(R.string.page_cost_tracking_summary), FluentIcons.Payments, cs.surfaceContainerHighest, cs.onSurfaceVariant) { open(Page.COST_TRACKING) } },
        ))
        group(rows = listOf(
            { NavRow(stringResource(R.string.page_help), stringResource(R.string.page_help_summary), FluentIcons.Lightbulb, cs.surfaceContainerHighest, cs.onSurfaceVariant) { open(Page.HELP) } },
        ))
        item {
            Text(
                stringResource(R.string.version, BuildConfigCompat.versionName(context)),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** One line for the home page: whether typing with Gboard is ready, and what's missing. */
@Composable
private fun gboardSummary(setup: SettingsActivity.Setup): String = stringResource(when {
    !setup.gboard -> R.string.gboard_summary_missing
    !setup.gboardBubble && android.os.Build.VERSION.SDK_INT >= 30 -> R.string.gboard_summary_no_way_back
    else -> R.string.gboard_summary_ready
})

/** Shown until the keyboard is turned on and chosen: two steps, each with its button. */
@Composable
private fun SetupCard(setup: SettingsActivity.Setup) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(28.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.setup_body), style = MaterialTheme.typography.bodyMedium)
            SetupStep(1, stringResource(R.string.setup_enable), setup.enabled, stringResource(R.string.setup_enable_button)) {
                context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
            SetupStep(2, stringResource(R.string.setup_switch), setup.current, stringResource(R.string.setup_switch_button), enabled = setup.enabled) {
                context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showInputMethodPicker()
            }
        }
    }
}

/** Moving from the old app: export there, import here, uninstall it. Shown while the old app is installed. */
@Composable
private fun MoveCard(onImport: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val imported = Prefs.get(context).getBoolean(Migration.IMPORTED, false)
    Surface(shape = RoundedCornerShape(28.dp), color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.move_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.move_body), style = MaterialTheme.typography.bodyMedium)
            SetupStep(1, stringResource(R.string.move_export), imported, stringResource(R.string.move_export_button)) {
                context.packageManager.getLaunchIntentForPackage(Migration.OLD_PACKAGE)?.let { context.startActivity(it) }
            }
            SetupStep(2, stringResource(R.string.move_import), imported, stringResource(R.string.move_import_button), onClick = onImport)
            SetupStep(3, stringResource(R.string.move_uninstall), false, stringResource(R.string.move_uninstall_button)) {
                context.startActivity(Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:" + Migration.OLD_PACKAGE)))
            }
        }
    }
}

@Composable
private fun SetupStep(n: Int, title: String, done: Boolean, action: String, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(32.dp).then(Modifier.padding(0.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(FluentIcons.CheckCircle, null, tint = cs.primary, modifier = Modifier.size(28.dp))
            else Surface(shape = CircleShape, color = cs.primary, contentColor = cs.onPrimary, modifier = Modifier.size(26.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("$n", style = MaterialTheme.typography.labelLarge) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (!done) Button(onClick = onClick, enabled = enabled) { Text(action) }
    }
}

/** Once set up: the bar itself and a way to try it. */
@Composable
private fun HeroCard(onTry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(28.dp), color = rowColor()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.hero_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.hero_body), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx -> DockView(ctx, null).apply { showAsPreview() } },
                    update = { it.showAsPreview() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            FilledTonalButton(onClick = onTry) { Text(stringResource(R.string.page_try)) }
        }
    }
}

/* ---------------------------------------------------------------- bar */

/** The bar itself: docked or floating, its colors, its own keys, the shortcut row, and where it sits on wide screens. */
@Composable
private fun BarPage(onBack: () -> Unit) {
    val prefs = rememberPrefs()
    val context = LocalContext.current
    fun str(key: String, default: String) = prefs.getString(key, default) ?: default
    var barStyle by remember { mutableStateOf(str(Prefs.BAR_STYLE, Prefs.DEFAULT_BAR_STYLE)) }
    var barKey by remember { mutableStateOf(str(Prefs.BAR_KEY, Prefs.DEFAULT_BAR_KEY)) }
    var barKeyRight by remember { mutableStateOf(str(Prefs.BAR_KEY_RIGHT, Prefs.DEFAULT_BAR_KEY_RIGHT)) }
    var barKeyEnter by remember { mutableStateOf(str(Prefs.BAR_KEY_ENTER, Prefs.DEFAULT_BAR_KEY_ENTER)) }
    var barKeyFloat by remember { mutableStateOf(str(Prefs.BAR_KEY_FLOAT, Prefs.DEFAULT_BAR_KEY_FLOAT)) }
    var layout by remember { mutableStateOf(BarLayout.parse(prefs.getString(Prefs.BAR_LAYOUT, null))) }
    var googleFont by remember { mutableStateOf(prefs.getBoolean(Prefs.GOOGLE_FONT, Prefs.DEFAULT_GOOGLE_FONT)) }
    var matchAppColor by remember { mutableStateOf(prefs.getBoolean(Prefs.MATCH_APP_COLOR, Prefs.DEFAULT_MATCH_APP_COLOR)) }
    fun save(key: String, v: String) = prefs.edit { putString(key, v) }
    val quickRows = QuickKeyRows()
    SettingsPage(stringResource(R.string.page_bar), onBack) {
        // docked across the bottom, or floating in a pill that collapses to the record button
        group(R.string.bar_style, listOf(
            { BarStyleOption(stringResource(R.string.bar_style_docked), stringResource(R.string.bar_style_docked_summary), Prefs.BAR_STYLE_DOCKED, barStyle != Prefs.BAR_STYLE_FLOATING) { barStyle = Prefs.BAR_STYLE_DOCKED; save(Prefs.BAR_STYLE, barStyle) } },
            { BarStyleOption(stringResource(R.string.bar_style_floating), stringResource(R.string.bar_style_floating_summary), Prefs.BAR_STYLE_FLOATING, barStyle == Prefs.BAR_STYLE_FLOATING) { barStyle = Prefs.BAR_STYLE_FLOATING; save(Prefs.BAR_STYLE, barStyle) } },
            {
                SwitchRow(stringResource(R.string.google_font), stringResource(R.string.google_font_summary), googleFont) { googleFont = it; prefs.edit { putBoolean(Prefs.GOOGLE_FONT, it) } }
            },
            {
                var texture by remember { mutableStateOf(prefs.getBoolean(Prefs.TOUCH_TEXTURE, Prefs.DEFAULT_TOUCH_TEXTURE)) }
                SwitchRow(stringResource(R.string.touch_texture), stringResource(R.string.touch_texture_summary), texture) { texture = it; prefs.edit { putBoolean(Prefs.TOUCH_TEXTURE, it) } }
            },
            {
                var onKeys by remember { mutableStateOf(prefs.getBoolean(Prefs.TOUCH_TEXTURE_KEYS, Prefs.DEFAULT_TOUCH_TEXTURE_KEYS)) }
                SwitchRow(stringResource(R.string.touch_texture_keys), stringResource(R.string.touch_texture_keys_summary), onKeys) { onKeys = it; prefs.edit { putBoolean(Prefs.TOUCH_TEXTURE_KEYS, it) } }
            },
            {
                // the bar and keyboard in the app's own color (read off the screen by the way-back service)
                val canRead = GboardButtonService.isEnabled(context)
                SwitchRow(stringResource(R.string.match_app_color),
                    stringResource(if (canRead) R.string.match_app_color_summary else R.string.match_app_color_needs_service),
                    matchAppColor) { matchAppColor = it; prefs.edit { putBoolean(Prefs.MATCH_APP_COLOR, it) } }
            },
        ))
        // the bar's four own keys, either side of Cursor · ABC · Voice: each can be anything
        group(R.string.bar_key_group, listOf<@Composable () -> Unit>(
            {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { ctx -> DockView(ctx, null).apply { showAsPreview(key = barKey, rightKey = barKeyRight, enterKey = barKeyEnter, style = barStyle, floatKey = barKeyFloat, layout = layout) } },
                        update = { it.showAsPreview(key = barKey, rightKey = barKeyRight, enterKey = barKeyEnter, style = barStyle, floatKey = barKeyFloat, layout = layout) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            { OwnKeyRow(stringResource(R.string.bar_key_slot_left), Bar.ExtraKey.of(barKey)) { barKey = it; save(Prefs.BAR_KEY, it) } },
            { OwnKeyRow(stringResource(R.string.bar_key_slot_right), Bar.ExtraKey.of(barKeyRight, Bar.ExtraKey.BACKSPACE)) { barKeyRight = it; save(Prefs.BAR_KEY_RIGHT, it) } },
            { OwnKeyRow(stringResource(R.string.bar_key_slot_enter), Bar.ExtraKey.of(barKeyEnter, Bar.ExtraKey.ENTER)) { barKeyEnter = it; save(Prefs.BAR_KEY_ENTER, it) } },
            { OwnKeyRow(stringResource(R.string.bar_key_slot_float), Bar.ExtraKey.of(barKeyFloat, Bar.ExtraKey.BACKSPACE)) { barKeyFloat = it; save(Prefs.BAR_KEY_FLOAT, it) } },
        ), footnote = R.string.bar_key_right_footnote)
        // voicebar-h1rk: the docked row's order, widths, and which own keys it has
        if (barStyle != Prefs.BAR_STYLE_FLOATING) group(R.string.bar_layout_group, listOf<@Composable () -> Unit>({
          Column {
            val ownKey = mapOf(BarLayout.Slot.KEY_A to Bar.ExtraKey.of(barKey), BarLayout.Slot.KEY_B to Bar.ExtraKey.of(barKeyRight, Bar.ExtraKey.BACKSPACE),
                BarLayout.Slot.KEY_C to Bar.ExtraKey.of(barKeyEnter, Bar.ExtraKey.ENTER))
            val labels = OWN_KEY_CHOICES.toMap()
            // the row as it will be, right above the list that lays it out
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx -> DockView(ctx, null).apply { showAsPreview(key = barKey, rightKey = barKeyRight, enterKey = barKeyEnter, style = Prefs.BAR_STYLE_DOCKED, layout = layout) } },
                    update = { it.showAsPreview(key = barKey, rightKey = barKeyRight, enterKey = barKeyEnter, style = Prefs.BAR_STYLE_DOCKED, layout = layout) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BarLayoutEditor(layout,
                name = { s -> when (s) {
                    BarLayout.Slot.MENU -> stringResource(R.string.bar_layout_menu)
                    BarLayout.Slot.CURSOR -> stringResource(R.string.bar_layout_cursor)
                    BarLayout.Slot.ABC -> stringResource(R.string.bar_layout_abc)
                    BarLayout.Slot.VOICE -> stringResource(R.string.bar_layout_voice)
                    else -> stringResource(labels.getValue(ownKey.getValue(s)).first)
                } },
                icon = { s -> when (s) {
                    BarLayout.Slot.MENU -> FluentIcons.MoreVert
                    BarLayout.Slot.CURSOR -> FluentIcons.SwapHoriz
                    BarLayout.Slot.ABC -> FluentIcons.Keyboard
                    BarLayout.Slot.VOICE -> FluentIcons.Mic
                    else -> ownKeyIcon(ownKey.getValue(s))
                } },
            ) { layout = it; prefs.edit { if (BarLayout.isDefault(it)) remove(Prefs.BAR_LAYOUT) else putString(Prefs.BAR_LAYOUT, BarLayout.save(it)) } }
          }
        }), footnote = R.string.bar_layout_footnote)
        group(R.string.quick_group, quickRows, footnote = R.string.quick_footnote)
        group(R.string.bar_side_group, listOf({ BarSideRow() }))
    }
}

/* ---------------------------------------------------------------- typing */

/** Voicebar's own keyboard: ABC, swipe, autocorrect, how corrections happen, the language model, and millennial mode. */
@Composable
private fun TypingPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = rememberPrefs()
    var abcTap by remember { mutableStateOf(prefs.getString(Prefs.ABC_TAP, Prefs.DEFAULT_ABC_TAP) ?: Prefs.DEFAULT_ABC_TAP) }
    val setAbcTap = { v: String -> abcTap = v; prefs.edit { putString(Prefs.ABC_TAP, v) } }
    val (swipe, setSwipe) = boolPref(Prefs.SWIPE_TYPING, Prefs.DEFAULT_SWIPE_TYPING)
    val (numberRow, setNumberRow) = boolPref(Prefs.NUMBER_ROW, Prefs.DEFAULT_NUMBER_ROW)
    val (autocorrect, setAutocorrect) = boolPref(Prefs.AUTOCORRECT, Prefs.DEFAULT_AUTOCORRECT)
    var correction by remember { mutableStateOf(Prefs.correction(prefs)) }
    val setCorrection = { c: Prefs.Correction -> correction = c; Prefs.setCorrection(prefs, c) }
    var m by remember { mutableStateOf(Prefs.millennial(context)) }
    val setM = { v: Prefs.MillennialPlaces -> m = v; Prefs.setMillennial(context, v) }
    val wordModelRows = WordModelRows()
    SettingsPage(stringResource(R.string.page_typing), onBack) {
        // ABC: Voicebar's own pop-up keyboard, or Gboard; a hold gives the other
        group(R.string.abc_group, listOf({
            ChoiceRow(stringResource(R.string.abc_choice_title), listOf(
                stringResource(R.string.abc_choice_keys) to stringResource(R.string.abc_tap_keys_summary),
                stringResource(R.string.abc_choice_gboard) to stringResource(R.string.abc_tap_gboard_summary),
            ), if (abcTap == Prefs.ABC_TAP_GBOARD) 1 else 0) { setAbcTap(if (it == 1) Prefs.ABC_TAP_GBOARD else Prefs.ABC_TAP_KEYS) }
        }))
        group(R.string.typing_group, listOf(
            // FUTO's model license asks for "Powered by FUTO Swipe" where people can see it: here, and in the notices
            { SwitchRow(stringResource(R.string.swipe_typing), stringResource(R.string.swipe_typing_summary), swipe, onChange = setSwipe) },
            // voicebar-abm: Gboard's 1–0 row above the letters
            { SwitchRow(stringResource(R.string.number_row), stringResource(R.string.number_row_summary), numberRow, onChange = setNumberRow) },
            { SwitchRow(stringResource(R.string.autocorrect), stringResource(R.string.autocorrect_summary), autocorrect, onChange = setAutocorrect) },
        ))
        // one choice where there were two switches that turned each other off
        group(R.string.correction_group, listOf(
            { StyleRow(stringResource(R.string.correction_as_you_type), stringResource(R.string.correction_as_you_type_summary), correction == Prefs.Correction.AS_YOU_TYPE) { setCorrection(Prefs.Correction.AS_YOU_TYPE) } },
            { StyleRow(stringResource(R.string.correction_sentence), stringResource(R.string.correction_sentence_summary), correction == Prefs.Correction.SENTENCE) { setCorrection(Prefs.Correction.SENTENCE) } },
            { StyleRow(stringResource(R.string.correction_cloud), stringResource(R.string.correction_cloud_summary), correction == Prefs.Correction.CLOUD) { setCorrection(Prefs.Correction.CLOUD) } },
        ))
        // what autocorrect and swipes weigh the words before with
        group(R.string.word_model_group, wordModelRows, footnote = R.string.word_model_footnote)
        // search boxes and chats each on their own; everywhere covers both (shown on and dimmed underneath it)
        group(R.string.millennial_mode, listOf(
            { SwitchRow(stringResource(R.string.millennial_search), stringResource(R.string.millennial_search_summary), m.search || m.everywhere, enabled = !m.everywhere) { setM(m.copy(search = it)) } },
            { SwitchRow(stringResource(R.string.millennial_chats), stringResource(R.string.millennial_chats_summary), m.chats || m.everywhere, enabled = !m.everywhere) { setM(m.copy(chats = it)) } },
            { SwitchRow(stringResource(R.string.millennial_everywhere), stringResource(R.string.millennial_everywhere_summary), m.everywhere) { setM(m.copy(everywhere = it)) } },
        ), footnote = R.string.millennial_mode_summary)
    }
}

/* ---------------------------------------------------------------- gboard */

/** Typing with Gboard: whether it's ready (one card), and how the way back from it looks. */
@Composable
private fun GboardPage(setup: SettingsActivity.Setup, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = rememberPrefs()
    var gboardReturn by remember { mutableStateOf(prefs.getString(Prefs.GBOARD_RETURN, Prefs.DEFAULT_GBOARD_RETURN) ?: Prefs.DEFAULT_GBOARD_RETURN) }
    val setGboardReturn = { v: String -> gboardReturn = v; prefs.edit { putString(Prefs.GBOARD_RETURN, v) } }
    val old = android.os.Build.VERSION.SDK_INT < 30
    SettingsPage(stringResource(R.string.page_gboard), onBack) {
        item {
            GboardStatusCard(listOf(
                Triple(stringResource(R.string.gboard_row), setup.gboard) { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                Triple(stringResource(if (old) R.string.gboard_bubble_old_android else R.string.gboard_bubble_row), setup.gboardBubble || old) { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                Triple(stringResource(R.string.bg_row), setup.unrestricted) { Background.ask(context) },
            ))
            Spacer(Modifier.height(24.dp))
        }
        val returns = listOf(Prefs.GBOARD_RETURN_BAR, Prefs.GBOARD_RETURN_MIC_KEY, Prefs.GBOARD_RETURN_BUBBLE)
        group(R.string.gboard_return_group, listOf({
            ChoiceRow(null, listOf(
                stringResource(R.string.gboard_return_bar_short) to stringResource(R.string.gboard_return_bar_summary),
                stringResource(R.string.gboard_return_mic_key_short) to stringResource(R.string.gboard_return_mic_key_summary),
                stringResource(R.string.gboard_return_bubble_short) to stringResource(R.string.gboard_return_bubble_summary),
            ), returns.indexOf(gboardReturn).coerceAtLeast(0)) { setGboardReturn(returns[it]) }
        }))
    }
}

/** What typing with Gboard needs, as one card: each part ticked when it's done, with a button when it isn't. */
@Composable
private fun GboardStatusCard(parts: List<Triple<String, Boolean, () -> Unit>>) {
    val cs = MaterialTheme.colorScheme
    val ready = parts.all { it.second }
    Surface(shape = RoundedCornerShape(28.dp), color = if (ready) rowColor() else cs.primaryContainer,
        contentColor = if (ready) cs.onSurface else cs.onPrimaryContainer) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(if (ready) R.string.gboard_status_ready else R.string.gboard_status_todo), style = MaterialTheme.typography.titleMedium)
            parts.forEachIndexed { i, (title, done, fix) -> SetupStep(i + 1, title, done, stringResource(R.string.setup_enable_button), onClick = fix) }
        }
    }
}

/** A bar style, and the real bar drawn in it by the keyboard's own view. */
@Composable
private fun BarStyleOption(title: String, summary: String, style: String, selected: Boolean, onSelect: () -> Unit) {
    Column {
        StyleRow(title, summary, selected, onSelect)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            onClick = onSelect,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        ) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx -> DockView(ctx, null).apply { showAsPreview(style = style) } },
                update = { it.showAsPreview(style = style) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** One of the seven-button bar's own keys: what it is now, and a dropdown of everything it can be. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun OwnKeyRow(slot: String, current: Bar.ExtraKey, onPick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val labels = OWN_KEY_CHOICES.toMap()
    androidx.compose.material3.ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        Box(Modifier.menuAnchor(androidx.compose.material3.ExposedDropdownMenuAnchorType.PrimaryNotEditable)) {
            SettingRow(
                slot, stringResource(labels.getValue(current).first),
                leading = { RowIcon(ownKeyIcon(current), cs.secondaryContainer, cs.onSecondaryContainer) },
                trailing = { androidx.compose.material3.ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            )
        }
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((key, text) in OWN_KEY_CHOICES) {
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = { Icon(ownKeyIcon(key), null, tint = cs.onSurfaceVariant) },
                    text = {
                        Column {
                            Text(stringResource(text.first), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(text.second), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    },
                    trailingIcon = { if (key == current) Icon(FluentIcons.CheckCircle, null, tint = cs.primary) },
                    onClick = { open = false; onPick(key.pref) },
                )
            }
        }
    }
}

private fun ownKeyIcon(key: Bar.ExtraKey) = when (key) {
    Bar.ExtraKey.SPACE -> FluentIcons.SpaceBar
    Bar.ExtraKey.BACKSPACE -> FluentIcons.Backspace
    Bar.ExtraKey.ENTER -> FluentIcons.KeyboardReturn
    Bar.ExtraKey.PUNCTUATION -> FluentIcons.EmojiSymbols
    Bar.ExtraKey.PASTE -> FluentIcons.ContentPaste
    Bar.ExtraKey.UNDO -> FluentIcons.Undo
    Bar.ExtraKey.SELECT_ALL -> FluentIcons.SelectAll
    Bar.ExtraKey.LAST_DICTATION -> FluentIcons.History
    Bar.ExtraKey.FIX_LAST -> FluentIcons.AutoFixHigh
    Bar.ExtraKey.TUNE -> FluentIcons.Tune
}

private val OWN_KEY_CHOICES = listOf(
    Bar.ExtraKey.SPACE to (R.string.bar_key_space to R.string.bar_key_space_summary),
    Bar.ExtraKey.BACKSPACE to (R.string.bar_key_backspace to R.string.bar_key_backspace_summary),
    Bar.ExtraKey.ENTER to (R.string.bar_key_enter to R.string.bar_key_enter_summary),
    Bar.ExtraKey.PUNCTUATION to (R.string.bar_key_punctuation to R.string.bar_key_punctuation_summary),
    Bar.ExtraKey.PASTE to (R.string.bar_key_paste to R.string.bar_key_paste_summary),
    Bar.ExtraKey.UNDO to (R.string.bar_key_undo to R.string.bar_key_undo_summary),
    Bar.ExtraKey.SELECT_ALL to (R.string.bar_key_select_all to R.string.bar_key_select_all_summary),
    Bar.ExtraKey.LAST_DICTATION to (R.string.bar_key_last to R.string.bar_key_last_summary),
    Bar.ExtraKey.FIX_LAST to (R.string.dock_fix_offer to R.string.bar_key_fix_summary),
    Bar.ExtraKey.TUNE to (R.string.quick_tune to R.string.bar_key_tune_summary),
)

@Composable
private fun CheckRow(title: String, summary: String, checked: Boolean, enabled: Boolean = true, onToggle: () -> Unit) =
    SettingRow(
        title, summary,
        enabled = enabled,
        leading = { androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = null, enabled = enabled) },
        onClick = onToggle,
        role = androidx.compose.ui.semantics.Role.Checkbox,
    )

@Composable
private fun StyleRow(title: String, summary: String, selected: Boolean, onSelect: () -> Unit) =
    SettingRow(
        title, summary,
        leading = { androidx.compose.material3.RadioButton(selected = selected, onClick = onSelect) },
        onClick = onSelect,
        role = androidx.compose.ui.semantics.Role.RadioButton,
    )

/** Auto-listen: off, when a text field is tapped, or whenever one gets focus. */
@Composable
private fun InstantListenRow(current: Prefs.InstantListen, onPick: (Prefs.InstantListen) -> Unit) {
    val modes = listOf(Prefs.InstantListen.OFF, Prefs.InstantListen.TAP, Prefs.InstantListen.FOCUS)
    ChoiceRow(stringResource(R.string.instant_listen), listOf(
        stringResource(R.string.instant_listen_off_short) to stringResource(R.string.instant_listen_off_summary),
        stringResource(R.string.instant_listen_tap_short) to stringResource(R.string.instant_listen_tap_summary),
        stringResource(R.string.instant_listen_focus_short) to stringResource(R.string.instant_listen_focus_summary),
    ), modes.indexOf(current).coerceAtLeast(0)) { onPick(modes[it]) }
}

/* ---------------------------------------------------------------- voice */

@Composable
private fun VoicePage(setup: SettingsActivity.Setup, refresh: () -> Unit, onBack: () -> Unit, openKeys: () -> Unit = {}, openVoiceprint: () -> Unit = {}) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val cs = MaterialTheme.colorScheme
    val (live, setLive) = boolPref(Prefs.VOICE_LIVE, Prefs.DEFAULT_VOICE_LIVE)
    val prefs = remember { Prefs.get(context) }
    var instantListen by remember(prefs) { mutableStateOf(Prefs.instantListen(prefs)) }
    val (cleanup, _) = boolPref(Prefs.CLEANUP, Prefs.DEFAULT_CLEANUP)
    var commandsOpen by rememberSaveable { mutableStateOf(false) }
    val (commands, setCommands) = boolPref(Prefs.VOICE_COMMANDS, Prefs.DEFAULT_VOICE_COMMANDS)
    val (silence, setSilence) = intPref(Prefs.SILENCE_TIMEOUT, Prefs.DEFAULT_SILENCE_TIMEOUT, Prefs.SILENCE_TIMEOUT_RANGE)

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh()
        // after a permanent "don't allow" the dialog no longer shows: send the user to the app's page
        if (!granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }

    val engineRows = EngineRows()
    val voiceprintRows = VoiceprintRows(openVoiceprint)

    SettingsPage(stringResource(R.string.page_voice), onBack) {
        group(rows = listOf({
            SettingRow(
                stringResource(R.string.voice_mic_title),
                stringResource(if (setup.mic) R.string.voice_mic_done else R.string.voice_mic_needed),
                leading = { RowIcon(FluentIcons.Mic, cs.tertiaryContainer, cs.onTertiaryContainer) },
                trailing = {
                    if (setup.mic) Icon(FluentIcons.CheckCircle, null, tint = cs.primary)
                    else FilledTonalButton(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }) { Text(stringResource(R.string.voice_mic_allow)) }
                },
            )
        }))
        group(R.string.group_engine, engineRows + listOf<@Composable () -> Unit>(
            { KeysLinkRow(stringResource(R.string.live_keys), openKeys) },
        ))
        group(R.string.group_listening, listOf<@Composable () -> Unit>(
            { InstantListenRow(instantListen) { mode -> Prefs.setInstantListen(prefs, mode); instantListen = mode } },
            { SwitchRow(stringResource(R.string.voice_live), stringResource(R.string.voice_live_summary), live, onChange = setLive) },
            { SliderRow(stringResource(R.string.silence_timeout), stringResource(R.string.silence_timeout_summary), silence, Prefs.SILENCE_TIMEOUT_RANGE, { "$it s" }, onCommit = setSilence) },
        ))
        group(R.string.group_voiceprint, voiceprintRows)
        group(R.string.group_commands, listOf(
            { SwitchRow(stringResource(R.string.voice_commands), stringResource(R.string.voice_commands_summary), commands, onChange = setCommands) },
            {
                // the list folds away: nine lines nobody needs every visit
                SettingRow(
                    stringResource(R.string.voice_commands_list_title),
                    if (commandsOpen) stringResource(R.string.voice_commands_list) else stringResource(R.string.voice_commands_list_folded),
                    enabled = commands,
                    leading = { RowIcon(FluentIcons.RecordVoiceOver, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    trailing = { Icon(if (commandsOpen) FluentIcons.ExpandLess else FluentIcons.ExpandMore, null, tint = cs.onSurfaceVariant) },
                    onClick = { commandsOpen = !commandsOpen },
                )
            },
        ), footnote = R.string.voice_summary)
    }
}

/** voicebar-cjht: the voice isolation experiments, off the Voice page so it stays about everyday dictation. */
@Composable
private fun ExperimentsPage(onBack: () -> Unit) {
    val rows = VoiceExperimentRows()
    SettingsPage(stringResource(R.string.page_experiments), onBack) {
        group(rows = rows, footnote = R.string.experiments_footnote)
    }
}

/** One line for the home page: what cleanup is doing. */
@Composable
private fun cleanupSummary(context: android.content.Context): String {
    val p = Prefs.get(context)
    return when {
        !p.getBoolean(Prefs.CLEANUP, Prefs.DEFAULT_CLEANUP) -> stringResource(R.string.cleanup_summary_off)
        else -> when (com.ryderdavid.voicebar.voice.OfflineCleanup.plan(com.ryderdavid.voicebar.voice.OfflineCleanup.mode(context),
            com.ryderdavid.voicebar.voice.LocalLm.ready(context), CleanupModels.resolve(context) != null, online = true)) {
            com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.NONE -> stringResource(R.string.cleanup_summary_need_key)
            com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.LOCAL -> stringResource(R.string.cleanup_summary_local)
            com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.ONLINE_THEN_LOCAL -> stringResource(R.string.cleanup_summary_with_local, CleanupModels.label(context, CleanupModels.resolve(context)!!.id))
            com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.ONLINE -> CleanupModels.label(context, CleanupModels.resolve(context)!!.id)
        }
    }
}

/** Everything about cleanup in one place: on or off, the model, cleanup on this phone, and what's gone wrong lately. */
@Composable
private fun CleanupPage(onBack: () -> Unit, openKeys: () -> Unit = {}, openLogs: () -> Unit = {}) {
    val context = LocalContext.current
    val prefs = rememberPrefs()
    val cs = MaterialTheme.colorScheme
    val (cleanup, setCleanup) = boolPref(Prefs.CLEANUP, Prefs.DEFAULT_CLEANUP)
    var model by remember { mutableStateOf(CleanupModels.chosen(context)) }
    var slugVersion by remember { mutableIntStateOf(0) }
    var editingSlug by remember { mutableStateOf(false) }
    @Suppress("UNUSED_EXPRESSION") slugVersion
    var problem by remember { mutableStateOf(CleanupProblem.last(context)) }
    val hasModelKey = CleanupModels.IDS.any { CleanupModels.available(context, it) }
    val localRows = LocalCleanupRows(enabled = cleanup)

    SettingsPage(stringResource(R.string.page_cleanup), onBack) {
        group(null, buildList<@Composable () -> Unit> {
            add { SwitchRow(stringResource(R.string.voice_cleanup), stringResource(R.string.voice_cleanup_summary), cleanup, onChange = setCleanup) }
            add { KeysLinkRow(stringResource(if (hasModelKey) R.string.keys_link_cleanup_saved else R.string.keys_link_cleanup_missing), openKeys) }
            add {
                @Suppress("UNUSED_EXPRESSION") slugVersion
                ModelDropdownRow(model, enabled = cleanup) { id ->
                    model = id
                    prefs.edit { putString(Prefs.CLEANUP_MODEL, id) }
                }
            }
            // OpenRouter runs whichever model is named here
            if (model == CleanupModels.OPENROUTER) add {
                @Suppress("UNUSED_EXPRESSION") slugVersion
                SettingRow(
                    stringResource(R.string.openrouter_model_title), CleanupModels.openRouterModel(context), enabled = cleanup,
                    leading = { RowIcon(FluentIcons.AutoAwesome, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    onClick = { editingSlug = true },
                )
            }
        })
        group(R.string.local_cleanup_group, localRows)
        problem?.let { why ->
            group(R.string.cleanup_problem_group, listOf(
                {
                    SettingRow(
                        stringResource(R.string.cleanup_problem_title), why + "\n" + stringResource(R.string.cleanup_problem_see_log),
                        leading = { RowIcon(FluentIcons.Lightbulb, cs.errorContainer, cs.onErrorContainer) },
                        trailing = { TextButton(onClick = { CleanupProblem.clear(context); problem = null }) { Text(stringResource(R.string.crash_clear)) } },
                        onClick = openLogs,
                    )
                },
            ))
        }
    }
    if (editingSlug) {
        OpenRouterModelDialog(
            current = CleanupModels.openRouterModel(context),
            onSave = { v -> prefs.edit { putString(Prefs.OPENROUTER_MODEL, v) }; editingSlug = false; slugVersion++ },
            onDismiss = { editingSlug = false },
        )
    }
}

/** Names the OpenRouter model for cleanup: typed in, or tapped from the suggestions. */
@Composable
private fun OpenRouterModelDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(FluentIcons.AutoAwesome, null) },
        title = { Text(stringResource(R.string.openrouter_model_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.openrouter_model_help), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.openrouter_model_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Text(stringResource(R.string.openrouter_model_suggestions), style = MaterialTheme.typography.labelLarge)
                for (slug in CleanupModels.OPENROUTER_SUGGESTIONS) {
                    val price = com.ryderdavid.voicebar.voice.Pricing.claude(slug)
                    Column(Modifier.fillMaxWidth().clickable { text = slug }.padding(vertical = 4.dp)) {
                        Text(slug, style = MaterialTheme.typography.bodyLarge, color = if (text.trim() == slug) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        if (price != null) Text(stringResource(R.string.openrouter_model_price, price.input, price.output),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text.trim()) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.voice_key_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The cleanup model, a dropdown: Claude Haiku (Claude key), GPT-6 Luna (OpenAI key), Gemini 3.5 Flash-Lite (Gemini key), OpenRouter (OpenRouter key). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ModelDropdownRow(current: String, enabled: Boolean, onPick: (String) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    // what will really run: with only one key, that key's model, whatever was picked
    val running = CleanupModels.resolve(context)?.id ?: current
    androidx.compose.material3.ExposedDropdownMenuBox(expanded = open && enabled, onExpandedChange = { if (enabled) open = it }) {
        Box(Modifier.menuAnchor(androidx.compose.material3.ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled)) {
            SettingRow(
                stringResource(R.string.voice_model), CleanupModels.label(context, running), enabled = enabled,
                leading = { RowIcon(FluentIcons.AutoAwesome, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                trailing = { androidx.compose.material3.ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            )
        }
        ExposedDropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
            for (id in CleanupModels.IDS) {
                val ok = CleanupModels.available(context, id)
                androidx.compose.material3.DropdownMenuItem(
                    enabled = ok,
                    text = {
                        Column {
                            Text(CleanupModels.label(context, id), style = MaterialTheme.typography.bodyLarge)
                            Text(if (ok) CleanupModels.detail(context, id) else stringResource(CleanupModels.needsKey(id)),
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    },
                    trailingIcon = { if (id == running) Icon(FluentIcons.CheckCircle, null, tint = cs.primary) },
                    onClick = { open = false; onPick(id) },
                )
            }
        }
    }
}

/** The API keys the app uses, in one place (voicebar-aat). */
private val KEYS = listOf(Secrets.ANTHROPIC, Secrets.OPENAI, Secrets.GEMINI, Secrets.OPENROUTER, Secrets.ELEVENLABS) + LiveSpeech.entries.map { it.keyName }

/** A saved key as the keys page shows it: hidden but for its last six characters, to tell keys apart. */
internal fun maskedKey(key: String): String {
    val k = key.trim()
    // a real key is far longer; a short one never shows more than a third of itself
    val shown = k.takeLast(minOf(6, k.length / 3))
    return "••••••$shown"
}

/** One line for the home page: how many of the keys are saved. */
@Composable
private fun keysSummary(context: android.content.Context): String =
    stringResource(R.string.page_keys_summary, KEYS.count { Secrets.has(context, it) }, KEYS.size)

/** On another page: where its key went. */
@Composable
private fun KeysLinkRow(summary: String, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    NavRow(stringResource(R.string.page_keys), summary, FluentIcons.Key, cs.surfaceContainerHighest, cs.onSurfaceVariant, open)
}

/**
 * Every API key on one page: each with what uses it and, once saved, its last six characters, so
 * you can tell which key is in use. Tap one to replace or remove it.
 */
@Composable
private fun KeysPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var keysVersion by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<String?>(null) }
    @Suppress("UNUSED_EXPRESSION") keysVersion
    fun title(name: String) = when (name) {
        Secrets.ANTHROPIC -> R.string.keys_anthropic
        Secrets.OPENAI -> R.string.keys_openai
        Secrets.GEMINI -> R.string.keys_gemini
        Secrets.OPENROUTER -> R.string.keys_openrouter
        else -> R.string.keys_elevenlabs
    }
    fun uses(name: String) = when (name) {
        Secrets.ANTHROPIC -> R.string.keys_anthropic_uses
        Secrets.OPENAI -> R.string.keys_openai_uses
        Secrets.GEMINI -> R.string.keys_gemini_uses
        Secrets.OPENROUTER -> R.string.keys_openrouter_uses
        else -> R.string.keys_elevenlabs_uses
    }
    SettingsPage(stringResource(R.string.page_keys), onBack) {
        group(null, KEYS.map { name ->
            @Composable {
                // read here, in the row itself: a read up in the page doesn't redraw the list
                @Suppress("UNUSED_EXPRESSION") keysVersion
                val live = LiveSpeech.entries.find { it.keyName == name }
                val saved = Secrets.get(context, name)?.takeIf { it.isNotBlank() }
                SettingRow(
                    live?.label ?: stringResource(title(name)),
                    // the badge says whether it's set; a saved key also shows its last six characters
                    (saved?.let { maskedKey(it) + "\n" } ?: "") + (live?.title ?: stringResource(uses(name))),
                    leading = { RowIcon(FluentIcons.Key, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    trailing = { KeyBadge(saved != null) },
                    onClick = { editing = name },
                )
            }
        }, footnote = R.string.keys_footnote)
    }
    editing?.let { name ->
        val live = LiveSpeech.entries.find { it.keyName == name }
        KeyDialog(
            live = live,
            title = live?.label ?: stringResource(title(name)),
            help = if (live != null) stringResource(R.string.live_help, live.label) else stringResource(when (name) {
                Secrets.ELEVENLABS -> R.string.voice_elevenlabs_help
                Secrets.OPENAI -> R.string.voice_openai_help
                Secrets.GEMINI -> R.string.voice_gemini_help
                Secrets.OPENROUTER -> R.string.voice_openrouter_help
                else -> R.string.voice_anthropic_help
            }),
            has = Secrets.has(context, name),
            onSave = { v ->
                if (!Secrets.put(context, name, v)) Toast.makeText(context, R.string.voice_key_failed, Toast.LENGTH_LONG).show()
                editing = null; keysVersion++
            },
            onRemove = { Secrets.put(context, name, null); editing = null; keysVersion++ },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun KeyBadge(saved: Boolean) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(8.dp), color = if (saved) cs.secondaryContainer else cs.errorContainer) {
        Text(
            stringResource(if (saved) R.string.voice_key_saved else R.string.voice_key_missing),
            style = MaterialTheme.typography.labelMedium,
            color = if (saved) cs.onSecondaryContainer else cs.onErrorContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Paste a key: it's stored encrypted and never shown again; a saved one can be replaced or removed. */
@Composable
private fun KeyDialog(live: LiveSpeech?, title: String, help: String, has: Boolean, onSave: (String) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(checking) {
        val candidate = checking ?: return@LaunchedEffect
        if (live == null) return@LaunchedEffect
        error = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.ryderdavid.voicebar.voice.KeyChecks.live(live, candidate)
        }
        checking = null
        if (error == null) onSave(candidate)
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(FluentIcons.Key, null) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(help, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    enabled = checking == null,
                    isError = error != null,
                    supportingText = error?.let { message -> @Composable { Text(message) } },
                    label = { Text(stringResource(if (has) R.string.voice_key_replace_hint else R.string.voice_key_hint)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (live == null) onSave(text.trim()) else { error = null; checking = text.trim() }
            }, enabled = text.isNotBlank() && checking == null) {
                Text(stringResource(when {
                    checking != null -> R.string.live_checking
                    live != null -> R.string.live_check
                    else -> R.string.voice_key_save
                }))
            }
        },
        dismissButton = {
            Row {
                if (has) TextButton(onClick = onRemove) { Text(stringResource(R.string.voice_key_remove), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/* ---------------------------------------------------------------- dictionary */

@Composable
private fun DictionaryPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val dict = remember { com.ryderdavid.voicebar.voice.Dictionary.of(context) }
    var version by remember { mutableIntStateOf(0) }
    val entries = remember(version) { dict.all() }
    val swiped = remember(version) { com.ryderdavid.voicebar.swipe.SwipeLearner.of(context).words() }
    var adding by remember { mutableStateOf(false) }
    SettingsPage(stringResource(R.string.page_dictionary), onBack) {
        group(R.string.dict_words, listOf<@Composable () -> Unit>({
            SettingRow(
                stringResource(R.string.dict_add), null,
                leading = { RowIcon(FluentIcons.Add, cs.primaryContainer, cs.onPrimaryContainer) },
                onClick = { adding = true },
            )
        }) + entries.map { e ->
            @Composable {
                val parts = mutableListOf<String>()
                val misheard = e.heard.filter { !it.equals(e.term, ignoreCase = true) }
                if (misheard.isNotEmpty()) parts += stringResource(R.string.dict_heard_as, misheard.joinToString(", ") { "“$it”" })
                if (com.ryderdavid.voicebar.voice.Dictionary.keepsCase(e)) parts += stringResource(R.string.dict_written_so)
                parts += stringResource(if (e.learned) R.string.dict_learned else R.string.dict_added)
                if (e.count > 1) parts += "${e.count}×"
                SettingRow(
                    e.term, parts.joinToString(" · "),
                    leading = { RowIcon(if (e.learned) FluentIcons.AutoAwesome else FluentIcons.Spellcheck, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    trailing = {
                        androidx.compose.material3.IconButton(onClick = { dict.remove(e.term); version++ }) {
                            Icon(FluentIcons.Close, stringResource(R.string.dict_remove), tint = cs.onSurfaceVariant)
                        }
                    },
                )
            }
        }, footnote = R.string.dict_footnote)
        if (swiped.isNotEmpty()) group(R.string.dict_swiped, swiped.sortedBy { it.word.lowercase() }.map { w ->
            @Composable {
                SettingRow(
                    w.word, stringResource(R.string.dict_swiped_row, w.freq ?: 0, 255),
                    leading = { RowIcon(FluentIcons.TouchApp, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    trailing = {
                        androidx.compose.material3.IconButton(onClick = {
                            com.ryderdavid.voicebar.swipe.SwipeLearner.of(context).remove(w.word)
                            com.ryderdavid.voicebar.swipe.SwipeLearner.save(context); version++
                        }) {
                            Icon(FluentIcons.Close, stringResource(R.string.dict_remove), tint = cs.onSurfaceVariant)
                        }
                    },
                )
            }
        }, footnote = R.string.dict_swiped_footnote)
    }
    if (adding) {
        var term by remember { mutableStateOf("") }
        var heard by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            icon = { Icon(FluentIcons.Spellcheck, null) },
            title = { Text(stringResource(R.string.dict_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(value = term, onValueChange = { term = it }, singleLine = true,
                        label = { Text(stringResource(R.string.dict_add_term)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = heard, onValueChange = { heard = it }, singleLine = true,
                        label = { Text(stringResource(R.string.dict_add_heard)) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = term.isNotBlank(), onClick = {
                    dict.add(term, heard.ifBlank { null }, vocabulary = true, learned = false)
                    adding = false; version++
                }) { Text(stringResource(R.string.voice_key_save)) }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/* ---------------------------------------------------------------- help */

@Composable
private fun HelpPage(onBack: () -> Unit, open: (Page) -> Unit = {}, onSetup: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var tipsReset by remember { mutableStateOf(false) }
    var crash by remember { mutableStateOf(CrashLog.last(context)) }
    val installed = remember { com.ryderdavid.voicebar.updates.UpdateNotice.installed(context) }
    var news by remember { mutableStateOf(com.ryderdavid.voicebar.updates.Push.wanted(context)) }
    val askNotices = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
    val entries = listOf(
        Triple(FluentIcons.GraphicEq, R.string.help_talk_title, R.string.help_talk),
        Triple(FluentIcons.TextFields, R.string.help_format_title, R.string.help_format),
        Triple(FluentIcons.Keyboard, R.string.help_type_title, R.string.help_type),
        Triple(FluentIcons.TouchApp, R.string.help_cursor_title, R.string.help_cursor),
        Triple(FluentIcons.Backspace, R.string.help_edit_title, R.string.help_edit),
        Triple(FluentIcons.Apps, R.string.help_menu_title, R.string.help_menu),
    )
    SettingsPage(stringResource(R.string.page_help), onBack) {
        group(rows = entries.map { (icon, title, body) ->
            @Composable {
                SettingRow(stringResource(title), stringResource(body), leading = { RowIcon(icon, cs.secondaryContainer, cs.onSecondaryContainer) })
            }
        })
        group(rows = listOf(
            { NavRow(stringResource(R.string.page_try), stringResource(R.string.page_try_summary), FluentIcons.Keyboard, cs.tertiaryContainer, cs.onTertiaryContainer) { open(Page.TRY) } },
            { NavRow(stringResource(R.string.welcome_row), stringResource(R.string.welcome_row_summary), FluentIcons.PlayCircle, cs.tertiaryContainer, cs.onTertiaryContainer) { WelcomeActivity.open(context) } },
            {
                // one row: showing the tips again turns them back on (they turn themselves off when you're through)
                SettingRow(
                    stringResource(R.string.tips_again), stringResource(if (tipsReset) R.string.tips_again_done else R.string.tips_again_summary),
                    leading = { RowIcon(FluentIcons.Lightbulb, cs.tertiaryContainer, cs.onTertiaryContainer) },
                    onClick = { Tips.reset(context); tipsReset = true },
                )
            },
            { NavRow(stringResource(R.string.wiz_again), stringResource(R.string.wiz_again_summary), FluentIcons.Settings, cs.tertiaryContainer, cs.onTertiaryContainer, onSetup) },
        ))
        group(R.string.report_group, buildList {
            add { NavRow(stringResource(R.string.report_title), stringResource(R.string.report_row_summary), FluentIcons.Bug, cs.secondaryContainer, cs.onSecondaryContainer) {
                context.startActivity(com.ryderdavid.voicebar.report.ReportActivity.intent(context)) } }
            add { NavRow(stringResource(R.string.update_title), stringResource(R.string.update_installed, installed), FluentIcons.Download, cs.secondaryContainer, cs.onSecondaryContainer) {
                context.startActivity(com.ryderdavid.voicebar.updates.UpdateActivity.intent(context)) } }
            if (com.ryderdavid.voicebar.updates.Push.possible(context)) add { SwitchRow(stringResource(R.string.update_news), stringResource(R.string.update_news_summary), news) { on ->
                news = on
                com.ryderdavid.voicebar.updates.Push.set(context, on)
                if (on && android.os.Build.VERSION.SDK_INT >= 33) askNotices.launch(Manifest.permission.POST_NOTIFICATIONS)
            } }
        })
        group(R.string.about_group, listOf(
            { NavRow(stringResource(R.string.page_logs), stringResource(R.string.page_logs_summary), FluentIcons.Article, cs.surfaceContainerHighest, cs.onSurfaceVariant) { open(Page.LOGS) } },
            { NavRow(stringResource(R.string.page_notices), stringResource(R.string.page_notices_summary), FluentIcons.Info, cs.surfaceContainerHighest, cs.onSurfaceVariant) { open(Page.NOTICES) } },
        ))
        crash?.let { report ->
            group(R.string.crash_group, listOf(
                {
                    SettingRow(
                        stringResource(R.string.crash_title),
                        report.lineSequence().drop(1).firstOrNull()?.substringBefore(" · thread") + "\n" +
                            (report.lineSequence().drop(3).firstOrNull()?.take(120) ?: ""),
                        leading = { RowIcon(FluentIcons.Cancel, cs.errorContainer, cs.onErrorContainer) },
                        trailing = { TextButton(onClick = { CrashLog.clear(context); crash = null }) { Text(stringResource(R.string.crash_clear)) } },
                        onClick = {
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("Voicebar crash", report))
                            Toast.makeText(context, R.string.crash_copied, Toast.LENGTH_SHORT).show()
                        },
                    )
                },
            ), footnote = R.string.crash_footnote)
        }
    }
}

/* ---------------------------------------------------------------- logs */

/**
 * The real log: Voicebar's own events and Android's log for the app (logcat, this process), the
 * last five minutes of each, to read here and copy whole into a bug report.
 */
@Composable
private fun LogsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var report by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    // Android's log: warnings and errors unless asked for everything (the rest is window chatter)
    var everything by rememberSaveable { mutableStateOf(false) }
    // the last five minutes, or every Voicebar event saved on the phone (voicebar-m2q)
    var all by rememberSaveable { mutableStateOf(false) }
    val header = "Voicebar ${BuildConfigCompat.versionName(context)} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}"
    androidx.compose.runtime.LaunchedEffect(version, everything, all) {
        report = null
        report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // the last crash too: the events and Android's log only cover the process running now
            AppLog.report(header, everything, all) + (CrashLog.last(context)?.let { "\n\n== Last crash ==\n$it" } ?: "")
        }
    }
    SettingsPage(stringResource(R.string.page_logs), onBack) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                FilledTonalButton(onClick = {
                    val text = report ?: return@FilledTonalButton
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Voicebar log", text))
                    Toast.makeText(context, R.string.log_copied, Toast.LENGTH_SHORT).show()
                }, enabled = report != null) { Text(stringResource(R.string.log_copy)) }
                TextButton(onClick = { version++ }) { Text(stringResource(R.string.log_refresh)) }
                TextButton(onClick = { AppLog.clear(); version++ }) { Text(stringResource(R.string.crash_clear)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                androidx.compose.material3.FilterChip(selected = !everything, onClick = { everything = false },
                    label = { Text(stringResource(R.string.log_level_warnings)) })
                androidx.compose.material3.FilterChip(selected = everything, onClick = { everything = true },
                    label = { Text(stringResource(R.string.log_level_everything)) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                androidx.compose.material3.FilterChip(selected = !all, onClick = { all = false },
                    label = { Text(stringResource(R.string.log_span_recent)) })
                androidx.compose.material3.FilterChip(selected = all, onClick = { all = true },
                    label = { Text(stringResource(R.string.log_span_saved)) })
            }
        }
        item {
            Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        report ?: stringResource(R.string.log_loading),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        color = cs.onSurface,
                        modifier = Modifier.padding(12.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                    )
                }
            }
        }
        item { Footnote(stringResource(R.string.log_footnote)) }
    }
}

/* ---------------------------------------------------------------- open-source notices */

/** What Voicebar is built with that others made: each one's maker and license; tap one for the license's text. */
@Composable
private fun NoticesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var shown by remember { mutableStateOf<Notices.Notice?>(null) }
    SettingsPage(stringResource(R.string.page_notices), onBack) {
        group(rows = Notices.all.map { n ->
            @Composable {
                SettingRow(n.name, "${n.role}\n${n.copyright} · ${n.license}", onClick = { shown = n })
            }
        }, footnote = R.string.notices_footnote)
    }
    shown?.let { n ->
        val text = remember(n) {
            n.licenseAsset?.let { a -> runCatching { context.assets.open("licenses/$a").bufferedReader().readText() }.getOrNull() }
        }
        AlertDialog(
            onDismissRequest = { shown = null },
            title = { Text(n.name) },
            text = {
                androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("${n.copyright}\n${n.license}\n${n.source}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    if (text != null) Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                    else n.licenseUrl?.let { Text(stringResource(R.string.notices_license_at, it), style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    shown = null
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(n.licenseUrl ?: n.source))) }
                }) { Text(stringResource(R.string.notices_open)) }
            },
            dismissButton = { TextButton(onClick = { shown = null }) { Text(stringResource(R.string.notices_close)) } },
        )
    }
}

/* ---------------------------------------------------------------- try */

@Composable
private fun TryPage(onBack: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    SettingsPage(stringResource(R.string.page_try), onBack) {
        item {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.try_hint)) },
                minLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.try_tip), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Normal)
        }
    }
}

/** The app's version name, for the footer. */
private object BuildConfigCompat {
    fun versionName(context: android.content.Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
}
