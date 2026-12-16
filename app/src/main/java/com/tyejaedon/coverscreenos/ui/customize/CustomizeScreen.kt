package com.tyejaedon.coverscreenos.ui.customize

import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import com.tyejaedon.coverscreenos.BuildConfig
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsStore
import com.tyejaedon.coverscreenos.ui.appshell.CustomizeCategory
import com.tyejaedon.coverscreenos.ui.dashboard.DashboardPermissions
import com.tyejaedon.coverscreenos.ui.permissions.FeatureDegradedNotice
import com.tyejaedon.coverscreenos.ui.customize.appearance.AppearanceScreen
import com.tyejaedon.coverscreenos.ui.customize.dock.DockScreen
import com.tyejaedon.coverscreenos.ui.customize.input.InputScreen
import com.tyejaedon.coverscreenos.ui.customize.wallpaper.WallpaperScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException

// Logcat tag for reporting customization, file picker, or IME launch failures.
private const val LOG_TAG = "CustomizeScreen"
// Guardrail against loading oversized backup files into memory during debug JSON import.
private const val MAX_SETTINGS_JSON_BYTES = 1024 * 1024

/** Maps each customization tab/rail item to its Material vector icon. */
private val CustomizeCategory.icon: ImageVector
    get() = when (this) {
        CustomizeCategory.WALLPAPER -> Icons.Filled.Wallpaper
        CustomizeCategory.DOCK -> Icons.Filled.GridView
        CustomizeCategory.APPEARANCE -> Icons.Filled.Brush
        CustomizeCategory.INPUT -> Icons.Filled.Keyboard
    }

/**
 * Root host screen for all cover-screen customization categories (Wallpaper, Dock, Appearance, Input).
 *
 * Collects [LauncherSettings] from [LauncherSettingsStore], adapts navigation chrome for compact
 * cover heights and expanded tablet/unfolded widths, and routes asynchronous DataStore/SAF actions
 * through a shared error-handling helper backed by [snackbar].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomizeScreen(
    category: CustomizeCategory,
    expanded: Boolean,
    actionScope: CoroutineScope,
    snackbar: SnackbarHostState,
    initialScrollPosition: Int,
    onScrollPositionChanged: (CustomizeCategory, Int) -> Unit,
    onCategorySelected: (CustomizeCategory) -> Unit,
    permissions: DashboardPermissions,
    onPermissions: () -> Unit,
    onBack: () -> Unit = {}
) {
    val context = LocalContext.current
    // Application-wide context so DataStore, ContentResolver, and system services never retain an Activity.
    val appContext = context.applicationContext
    // Single settings repository instance for reading and saving all cover-screen preferences.
    val store = remember(appContext) { LauncherSettingsStore(appContext) }
    // Live snapshot of saved preferences collected from DataStore; drives every category tab.
    val settings by store.settings.collectAsState(initial = LauncherSettings())
    // Long-lived coroutine scope passed from the shell so saves/exports finish even if UI recomposes.
    val scope = actionScope
    // Tracks whether the top-bar three-dot overflow menu ("Reset", debug "Export"/"Import") is open.
    var menuExpanded by remember { mutableStateOf(false) }
    // Controls visibility of the "Reset <category>?" confirmation popup across screen rotations.
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    // Remembers if the user dismissed the missing-permissions warning banner for this session.
    var noticeDismissed by rememberSaveable { mutableStateOf(false) }
    // Incremented after launching system IME pickers/settings so capability checks re-run on return.
    var keyboardRefreshNonce by rememberSaveable { mutableIntStateOf(0) }
    // Compact-height layout optimizes vertical space when rendered on small/landscape displays.
    val isCompactHeight = LocalConfiguration.current.screenHeightDp <= 480
    // Vertical scroll position for the active category pane, starting from the caller's saved offset.
    val scroll = rememberScrollState(initial = initialScrollPosition)
    // Persist the current scroll offset before leaving or switching categories.
    DisposableEffect(category, scroll) {
        onDispose { onScrollPositionChanged(category, scroll.value) }
    }

    fun reportFailure(error: Exception) {
        Log.w(LOG_TAG, "Customize action failed", error)
        scope.launch { snackbar.showSnackbar(error.message ?: "Unable to update settings") }
    }

    // Executes DataStore mutations and SAF I/O safely, surfacing recoverable failures in the snackbar.
    fun runAction(success: String? = null, action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                if (success != null) snackbar.showSnackbar(success)
            } catch (error: IOException) {
                reportFailure(error)
            } catch (error: SecurityException) {
                reportFailure(error)
            } catch (error: IllegalArgumentException) {
                reportFailure(error)
            } catch (error: JSONException) {
                reportFailure(error)
            }
        }
    }

    // Storage Access Framework (SAF) launchers for debug-only settings backup and restore.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) runAction("Settings exported") {
            val json = store.exportSettingsJson()
            withContext(Dispatchers.IO) {
                val stream = appContext.contentResolver.openOutputStream(uri)
                    ?: throw IOException("Unable to open settings file")
                stream.bufferedWriter().use { it.write(json) }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) runAction("Settings imported") {
            val json = withContext(Dispatchers.IO) {
                val stream = appContext.contentResolver.openInputStream(uri)
                    ?: throw IOException("Unable to open settings file")
                stream.use {
                    // Read one extra byte past the cap to detect oversized files without buffering unbounded data.
                    val bytes = it.readNBytes(MAX_SETTINGS_JSON_BYTES + 1)
                    require(bytes.size <= MAX_SETTINGS_JSON_BYTES) { "Settings file is too large" }
                    bytes.toString(Charsets.UTF_8)
                }
            }
            store.importSettingsJson(json)
        }
    }

    Scaffold(
        topBar = {
            if (isCompactHeight) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = category.title,
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                    )
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Customize options")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Reset to defaults") },
                            leadingIcon = { Icon(Icons.Filled.RestartAlt, contentDescription = null) },
                            onClick = { menuExpanded = false; confirmReset = true }
                        )
                        if (BuildConfig.DEBUG) {
                            DropdownMenuItem(
                                text = { Text("Export settings") },
                                leadingIcon = { Icon(Icons.Filled.Upload, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    runCatching { exportLauncher.launch("coverscreenos-settings.json") }
                                        .onFailure { error ->
                                            Log.w(LOG_TAG, "Unable to open export document", error)
                                            scope.launch { snackbar.showSnackbar("Unable to open file picker") }
                                        }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Import settings") },
                                leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    runCatching { importLauncher.launch(arrayOf("application/json", "text/plain")) }
                                        .onFailure { error ->
                                            Log.w(LOG_TAG, "Unable to open import document", error)
                                            scope.launch { snackbar.showSnackbar("Unable to open file picker") }
                                        }
                                }
                            )
                        }
                    }
                }
            } else {
                TopAppBar(
                    title = { Text(category.title) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Customize options")
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Reset to defaults") },
                                leadingIcon = { Icon(Icons.Filled.RestartAlt, contentDescription = null) },
                                onClick = { menuExpanded = false; confirmReset = true }
                            )
                            if (BuildConfig.DEBUG) {
                                DropdownMenuItem(
                                    text = { Text("Export settings") },
                                    leadingIcon = { Icon(Icons.Filled.Upload, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        runCatching { exportLauncher.launch("coverscreenos-settings.json") }
                                            .onFailure { error ->
                                                Log.w(LOG_TAG, "Unable to open export document", error)
                                                scope.launch { snackbar.showSnackbar("Unable to open file picker") }
                                            }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Import settings") },
                                    leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        runCatching { importLauncher.launch(arrayOf("application/json", "text/plain")) }
                                            .onFailure { error ->
                                                Log.w(LOG_TAG, "Unable to open import document", error)
                                                scope.launch { snackbar.showSnackbar("Unable to open file picker") }
                                            }
                                    }
                                )
                            }
                        }
                    }
                )
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Compact heights use chip tabs instead of a full TopAppBar + TabRow to preserve content height.
            if (!expanded) {
                if (isCompactHeight) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(CustomizeCategory.entries) { tab ->
                            val selected = category == tab
                            FilterChip(
                                selected = selected,
                                onClick = { onCategorySelected(tab) },
                                modifier = Modifier.height(34.dp),
                                label = { Text(tab.title, maxLines = 1) },
                                leadingIcon = {
                                    Icon(
                                        tab.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.accent.copy(alpha = 0.2f),
                                    selectedLabelColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.accent,
                                    selectedLeadingIconColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.accent,
                                    containerColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.cardSurface,
                                    labelColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.textSecondary,
                                    iconColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.textSecondary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.hairlineBorder,
                                    selectedBorderColor = com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme.colors.accent.copy(alpha = 0.5f)
                                )
                            )
                        }
                    }
                } else {
                    PrimaryScrollableTabRow(
                        selectedTabIndex = category.ordinal,
                        edgePadding = 12.dp
                    ) {
                        CustomizeCategory.entries.forEach { tab ->
                            Tab(
                                selected = category == tab,
                                onClick = { onCategorySelected(tab) },
                                text = { Text(tab.title) },
                                icon = { Icon(tab.icon, contentDescription = null) }
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxSize()) {
                // Wide/expanded layouts replace top category tabs with a persistent left navigation rail.
                if (expanded) {
                    Column(
                        modifier = Modifier.width(200.dp).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CustomizeCategory.entries.forEach { item ->
                            NavigationDrawerItem(
                                label = { Text(item.title) },
                                icon = { Icon(item.icon, contentDescription = null) },
                                selected = item == category,
                                onClick = { onCategorySelected(item) }
                            )
                        }
                    }
                    VerticalDivider()
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .verticalScroll(scroll)
                        .padding(if (isCompactHeight) 12.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 10.dp else 12.dp)
                ) {
                    // Surface non-blocking reminders when required overlay or input accessibility services are off.
                    if (permissions.missing.isNotEmpty() && !noticeDismissed) {
                        val missingList = permissions.missing
                        val verb = if (missingList.size == 1) "is" else "are"
                        FeatureDegradedNotice(
                            message = "Changes can be saved, but the cover launcher cannot show them until " +
                                "${missingList.joinToString()} $verb enabled.",
                            onPermissions = onPermissions,
                            onDismiss = { noticeDismissed = true }
                        )
                    }
                    if (category == CustomizeCategory.INPUT && !permissions.inputAccessibility && !noticeDismissed) {
                        FeatureDegradedNotice(
                            message = "Cover keyboard fallback and text injection need the separate input accessibility service.",
                            onPermissions = onPermissions,
                            onDismiss = { noticeDismissed = true }
                        )
                    }
                    when (category) {
                        CustomizeCategory.WALLPAPER -> WallpaperScreen(store, settings, ::runAction)
                        CustomizeCategory.DOCK -> DockScreen(store, settings, ::runAction)
                        CustomizeCategory.APPEARANCE -> AppearanceScreen(store, settings, ::runAction)
                        CustomizeCategory.INPUT -> InputScreen(
                            settings = settings,
                            onStrategy = { preference ->
                                runAction { store.setKeyboardStrategy(preference) }
                            },
                            onDefaultCoverAppStrategy = { strategy ->
                                runAction { store.setDefaultCoverAppKeyboardStrategy(strategy) }
                            },
                            onCoverAppStrategyForPackage = { pkg, strategy ->
                                runAction { store.setCoverKeyboardStrategyForPackage(pkg, strategy) }
                            },
                            onClearCoverAppStrategies = {
                                runAction("Per-app keyboard overrides cleared") {
                                    store.clearSavedCoverKeyboardStrategies()
                                }
                            },
                            onPicker = {
                                // Show the system input-method switcher dialog via InputMethodManager.
                                val manager = appContext.getSystemService<InputMethodManager>()
                                if (manager == null) {
                                    scope.launch { snackbar.showSnackbar("Keyboard picker unavailable on this device") }
                                } else {
                                    runCatching { manager.showInputMethodPicker() }
                                        .onFailure { error ->
                                            Log.w(LOG_TAG, "IME picker unavailable", error)
                                            scope.launch { snackbar.showSnackbar("Keyboard picker unavailable on this device") }
                                        }
                                }
                                keyboardRefreshNonce++
                            },
                            onSettings = {
                                // FLAG_ACTIVITY_NEW_TASK is required when starting Settings from applicationContext.
                                runCatching {
                                    appContext.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    })
                                }.onFailure { error ->
                                    Log.w(LOG_TAG, "IME settings unavailable", error)
                                    scope.launch { snackbar.showSnackbar("Keyboard settings unavailable on this device") }
                                }
                                keyboardRefreshNonce++
                            },
                            onResetModes = { runAction("Saved keyboard preferences reset") { store.clearSavedKeyboardModes() } },
                            onHapticStrength = { strength ->
                                runAction { store.setHapticStrength(strength) }
                            },
                            onKeyPressSoundEnabledChanged = { enabled ->
                                runAction { store.setKeyPressSoundEnabled(enabled) }
                            },
                            onSuggestionStripVisibleChanged = { visible ->
                                runAction { store.setSuggestionStripVisible(visible) }
                            },
                            onAutocorrectEnabledChanged = { enabled ->
                                runAction { store.setAutocorrectEnabled(enabled) }
                            },
                            onPopupKeyPreviewEnabledChanged = { enabled ->
                                runAction { store.setPopupKeyPreviewEnabled(enabled) }
                            },
                            onKeyboardExtraHeightChanged = { extraDp ->
                                runAction { store.setKeyboardExtraHeightDp(extraDp) }
                            },
                            onKeyboardOneHandedEnabledChanged = { enabled ->
                                runAction { store.setKeyboardOneHandedEnabled(enabled) }
                            },
                            onKeyboardOneHandedAnchorChanged = { anchor ->
                                runAction { store.setKeyboardOneHandedAnchor(anchor) }
                            },
                            refreshNonce = keyboardRefreshNonce,
                            onRecentsModeChanged = { mode ->
                                runAction { store.setRecentsMode(mode) }
                            },
                            onBottomBarHeightPresetChanged = { preset ->
                                runAction { store.setBottomBarHeightPreset(preset) }
                            },
                            onBottomBarPillVisibleChanged = { visible ->
                                runAction { store.setBottomBarPillVisible(visible) }
                            },
                            onBottomBarSwipeLeftActionChanged = { action ->
                                runAction { store.setBottomBarSwipeLeftAction(action) }
                            },
                            onBottomBarSwipeRightActionChanged = { action ->
                                runAction { store.setBottomBarSwipeRightAction(action) }
                            },
                            onSystemHapticsEnabledChanged = { enabled ->
                                runAction { store.setSystemHapticsEnabled(enabled) }
                            }
                        )
                    }
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset ${category.title.lowercase()}?") },
            text = { Text("This restores this category's supported settings to their defaults.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    runAction("${category.title} reset") {
                        when (category) {
                            CustomizeCategory.WALLPAPER -> store.resetWallpaperCustomization()
                            CustomizeCategory.DOCK -> store.resetDockCustomization()
                            CustomizeCategory.APPEARANCE -> store.resetAppearanceCustomization()
                            CustomizeCategory.INPUT -> store.resetInputCustomization()
                        }
                    }
                }) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("Cancel") }
            }
        )
    }
}
