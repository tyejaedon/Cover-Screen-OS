package com.tyejaedon.coverscreenos.ui.customize.dock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.datastore.COVER_DOCK_SLOT_COUNT
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsStore
import com.tyejaedon.coverscreenos.models.AppModel
import com.tyejaedon.coverscreenos.repository.PackageManagerAppScannerRepository
import com.tyejaedon.coverscreenos.ui.customize.appearance.OneUISettingSwitchRow
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUICardGroup
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUIInternalDivider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Samsung One UI 8 Dock customization category screen.
 */
@Composable
internal fun DockScreen(
    store: LauncherSettingsStore,
    settings: LauncherSettings,
    onAction: (String?, suspend () -> Unit) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { PackageManagerAppScannerRepository(context) }
    val scan by produceState<Result<List<AppModel>>?>(initialValue = null, key1 = repository) {
        value = withContext(Dispatchers.Default) { runCatching { repository.scanInstalledApplications() } }
    }
    val apps = scan?.getOrNull().orEmpty()
    val appsByPackage = remember(apps) { apps.associateBy { it.packageName } }
    val stored = remember(settings.dockPackages) { normalizeDockPackageSlots(settings.dockPackages) }
    val defaults = remember(apps) {
        normalizeDockPackageSlots(List(COVER_DOCK_SLOT_COUNT) { apps.getOrNull(it)?.packageName })
    }
    val hasStoredSelection = stored.any { it != null }
    var preview by remember { mutableStateOf(if (hasStoredSelection) stored else defaults) }
    var hasLocalEdit by remember { mutableStateOf(false) }

    // Sync from DataStore or initial scan defaults without clobbering an in-progress user edit.
    LaunchedEffect(stored, defaults, hasStoredSelection) {
        if (hasStoredSelection) {
            preview = stored
            hasLocalEdit = false
        } else if (!hasLocalEdit && preview.all { it == null } && defaults.any { it != null }) {
            preview = defaults
        }
    }

    var activeSlot by rememberSaveable { mutableStateOf<Int?>(null) }

    OneUICardGroup(header = "Cover Dock") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (scan?.isFailure == true || (scan?.isSuccess == true && apps.isEmpty())) {
                Text(
                    text = "Installed apps are unavailable. Existing dock slots can still be reordered or cleared.",
                    style = OneUITheme.typography.bodyMedium,
                    color = OneUITheme.colors.textSecondary
                )
            }
            OneUISettingSwitchRow(
                title = "Show dock on cover screen",
                subtitle = "Display the frosted 4-slot quick-launch dock pill on the cover home page",
                checked = settings.isDockVisible,
                onCheckedChange = { visible -> onAction(null) { store.setDockVisible(visible) } }
            )
            OneUIInternalDivider(indent = 0.dp)
            OneUISettingSwitchRow(
                title = "Slot 4: All apps button",
                subtitle = if (settings.dockSlotFourAllApps) {
                    "Slot 4 opens the app grid. Your pinned app is saved and returns when turned off."
                } else {
                    "Replace the 4th dock icon with a 1-tap shortcut to the cover app grid"
                },
                checked = settings.dockSlotFourAllApps,
                onCheckedChange = { enabled -> onAction(null) { store.setDockSlotFourAllApps(enabled) } }
            )
        }
    }

    val dockContext = LocalContext.current
    DockCustomizationCard(
        dockPackages = preview,
        resolveLabel = { name -> name?.let { appsByPackage[it]?.name ?: it } ?: "Empty" },
        resolveIcon = { pkg ->
            appsByPackage[pkg]?.iconDrawable ?: runCatching {
                dockContext.packageManager.getApplicationIcon(pkg)
            }.getOrNull()
        },
        longPressToClear = true,
        onPreviewReorder = {
            hasLocalEdit = true
            preview = it
        },
        onReorderCommitted = { reordered ->
            hasLocalEdit = true
            onAction(null) { store.setDockPackages(reordered) }
        },
        onPickSlot = { activeSlot = it },
        onClearSlot = { index ->
            hasLocalEdit = true
            val updated = normalizeDockPackageSlots(preview.toMutableList().also { it[index] = null })
            preview = updated
            onAction(null) { store.setDockPackages(updated) }
        }
    )
    if (activeSlot != null) {
        DockAppPickerDialog(
            apps = apps,
            onDismiss = { activeSlot = null },
            onAppSelected = { app ->
                val index = activeSlot
                if (index != null) {
                    hasLocalEdit = true
                    val updated = updateDockSlotSelection(preview, index, app.packageName)
                    preview = updated
                    onAction(null) { store.setDockPackages(updated) }
                }
                activeSlot = null
            }
        )
    }
}
