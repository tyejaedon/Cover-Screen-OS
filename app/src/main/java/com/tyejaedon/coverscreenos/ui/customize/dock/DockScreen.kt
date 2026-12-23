package com.tyejaedon.coverscreenos.ui.customize.dock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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

    var profilePickerOpen by rememberSaveable { mutableStateOf(false) }
    var editingProfilePkg by rememberSaveable { mutableStateOf<String?>(null) }
    val profiles = settings.perAppCoverProfiles

    OneUICardGroup(header = "Per-App Cover Profiles") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Override cover display DPI or multi-task launch behavior for specific apps.",
                style = OneUITheme.typography.bodyMedium,
                color = OneUITheme.colors.textSecondary
            )
            if (profiles.isEmpty()) {
                Text(
                    text = "No per-app overrides configured.",
                    style = OneUITheme.typography.labelMedium,
                    color = OneUITheme.colors.textSecondary
                )
            } else {
                profiles.entries.sortedBy { it.key }.forEach { (pkg, profile) ->
                    val label = appsByPackage[pkg]?.name ?: pkg
                    val dpiLabel = profile.customDpi?.let { "${it} dpi" } ?: "Default DPI"
                    val taskLabel = if (profile.useMultipleTask) "Multi-task" else "Single-task"
                    androidx.compose.foundation.layout.Row(
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Column(modifier = androidx.compose.ui.Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = OneUITheme.typography.bodyLarge,
                                color = OneUITheme.colors.textPrimary
                            )
                            Text(
                                text = "$dpiLabel • $taskLabel",
                                style = OneUITheme.typography.labelMedium,
                                color = OneUITheme.colors.textSecondary
                            )
                        }
                        androidx.compose.material3.TextButton(onClick = { editingProfilePkg = pkg }) {
                            Text("Edit", color = OneUITheme.colors.accent)
                        }
                        androidx.compose.material3.TextButton(
                            onClick = { onAction("Profile removed") { store.setCoverAppProfile(pkg, null) } }
                        ) {
                            Text("Reset", color = OneUITheme.colors.textSecondary)
                        }
                    }
                }
            }
            androidx.compose.material3.TextButton(onClick = { profilePickerOpen = true }) {
                Text("Add or edit app profile", color = OneUITheme.colors.accent)
            }
        }
    }

    if (profilePickerOpen) {
        DockAppPickerDialog(
            apps = apps,
            onDismiss = { profilePickerOpen = false },
            onAppSelected = { app ->
                profilePickerOpen = false
                editingProfilePkg = app.packageName
            }
        )
    }

    val targetPkg = editingProfilePkg
    if (targetPkg != null) {
        val existing = profiles[targetPkg] ?: com.tyejaedon.coverscreenos.datastore.CoverAppProfile()
        var customDpi by remember(targetPkg) { mutableStateOf(existing.customDpi) }
        var multiTask by remember(targetPkg) { mutableStateOf(existing.useMultipleTask) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editingProfilePkg = null },
            title = { Text(appsByPackage[targetPkg]?.name ?: targetPkg) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OneUISettingSwitchRow(
                        title = "Multi-task launch",
                        subtitle = "Allow separate task stack on the cover display",
                        checked = multiTask,
                        onCheckedChange = { multiTask = it }
                    )
                    Text(
                        text = "Custom DPI: ${customDpi?.toString() ?: "System default"}",
                        style = OneUITheme.typography.bodyMedium,
                        color = OneUITheme.colors.textPrimary
                    )
                    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(null to "Default", 240 to "240", 320 to "320", 420 to "420").forEach { (dpi, label) ->
                            androidx.compose.material3.FilterChip(
                                selected = customDpi == dpi,
                                onClick = { customDpi = dpi },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val updated = com.tyejaedon.coverscreenos.datastore.CoverAppProfile(
                            customDpi = customDpi,
                            useMultipleTask = multiTask
                        )
                        editingProfilePkg = null
                        onAction("Cover profile saved") { store.setCoverAppProfile(targetPkg, updated) }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { editingProfilePkg = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
