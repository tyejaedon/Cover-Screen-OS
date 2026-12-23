package com.tyejaedon.coverscreenos.datastore

import com.tyejaedon.coverscreenos.overlay.input.CoverKeyboardMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * Versioned JSON serializer and strict validator for exporting and importing [LauncherSettings].
 *
 * Uses Android's built-in `org.json` ([JSONObject] and [JSONArray]) to avoid external serialization
 * dependencies and enforces range/uniqueness/enum invariants during [decode] before settings are
 * persisted back to DataStore.
 */
internal object LauncherSettingsJson {
    /**
     * Serializes [settings] into a human-readable, 2-space-indented v1 JSON document.
     *
     * Enum fields are encoded by `.name` and a `null` [LauncherSettings.wallpaperUri] is written
     * explicitly as [JSONObject.NULL] so [decode] can verify the field's presence.
     */
    fun encode(settings: LauncherSettings): String = JSONObject().apply {
        put("version", 1)
        put("dockPackages", JSONArray(settings.dockPackages))
        put("wallpaperUri", settings.wallpaperUri ?: JSONObject.NULL)
        put("wallpaperScaleMode", settings.wallpaperScaleMode.name)
        put("wallpaperDimAmount", settings.wallpaperDimAmount)
        put("wallpaperBlurRadiusDp", settings.wallpaperBlurRadiusDp)
        put("wallpaperCropX", settings.wallpaperCropX)
        put("wallpaperCropY", settings.wallpaperCropY)
        put("wallpaperZoom", settings.wallpaperZoom)
        put("wallpaperRotation", settings.wallpaperRotation)
        put("isDockVisible", settings.isDockVisible)
        put("themePreference", settings.themePreference.name)
        put("accentColor", settings.accentColor.name)
        put("panelCornerRadiusDp", settings.panelCornerRadiusDp)
        put("notificationGlassmorphismEnabled", settings.notificationGlassmorphismEnabled)
        put("hideOngoingNotifications", settings.hideOngoingNotifications)
        put("dockSlotFourAllApps", settings.dockSlotFourAllApps)
        put("keyboardStrategy", settings.keyboardStrategy.name)
        put("keyboardModeByPackage", JSONObject(settings.keyboardModeByPackage.mapValues { it.value.name }))
        put("defaultCoverAppKeyboardStrategy", settings.defaultCoverAppKeyboardStrategy.name)
        put(
            "coverKeyboardStrategyByPackage",
            JSONObject(settings.coverKeyboardStrategyByPackage.mapValues { it.value.name })
        )
        put("hapticStrength", settings.hapticStrength.name)
        put("keyPressSoundEnabled", settings.keyPressSoundEnabled)
        put("suggestionStripVisible", settings.suggestionStripVisible)
        put("autocorrectEnabled", settings.autocorrectEnabled)
        put("popupKeyPreviewEnabled", settings.popupKeyPreviewEnabled)
        put("keyboardExtraHeightDp", settings.keyboardExtraHeightDp)
        put("keyboardOneHandedEnabled", settings.keyboardOneHandedEnabled)
        put("keyboardOneHandedAnchor", settings.keyboardOneHandedAnchor.name)
        put("widgetIds", JSONArray(settings.widgetIds))
        put("preferredLaunchTransport", settings.preferredLaunchTransport.name)
        put("appFolders", org.json.JSONArray(LauncherSettingsStore.encodeCoverAppFolders(settings.appFolders)))
        put("hiddenPackages", org.json.JSONArray(LauncherSettingsStore.encodeHiddenPackages(settings.hiddenPackages)))
        put(
            "perAppCoverProfiles",
            JSONObject().apply {
                settings.perAppCoverProfiles.forEach { (pkg, profile) ->
                    put(
                        pkg,
                        JSONObject().apply {
                            profile.customDpi?.let { put("customDpi", it) }
                            put("useMultipleTask", profile.useMultipleTask)
                        }
                    )
                }
            }
        )
        put("dynamicColorEnabled", settings.dynamicColorEnabled)
        put("clockStyle", settings.clockStyle.name)
        put("clockFormat", settings.clockFormat.name)
        put("appGridDensity", settings.appGridDensity.name)
        put("showAppLabels", settings.showAppLabels)
        put("redactNotificationsOnLockscreen", settings.redactNotificationsOnLockscreen)
        put("recentsMode", settings.recentsMode.name)
        put("bottomBarHeightPreset", settings.bottomBarHeightPreset.name)
        put("bottomBarPillVisible", settings.bottomBarPillVisible)
        put("bottomBarSwipeLeftAction", settings.bottomBarSwipeLeftAction.name)
        put("bottomBarSwipeRightAction", settings.bottomBarSwipeRightAction.name)
        put("systemHapticsEnabled", settings.systemHapticsEnabled)
    }.toString(2)

    /**
     * Parses and validates a JSON settings export produced by [encode].
     *
     * Enforces schema version `1`, exact [COVER_DOCK_SLOT_COUNT] dock entries with unique, trimmed,
     * non-blank package names, finite/in-range numeric wallpaper and corner-radius fields, valid
     * enum names, and backward-compatible defaults for newer optional v1 fields.
     *
     * @throws org.json.JSONException if the payload is malformed or missing required keys.
     * @throws IllegalArgumentException if any field fails domain validation.
     */
    fun decode(raw: String): LauncherSettings {
        // Root parsed JSON backup object.
        val json = JSONObject(raw)
        require(json.getInt("version") == 1) { "Unsupported settings version" }
        require(json.has("wallpaperUri")) { "Missing wallpaper URI field" }
        // Raw JSON array holding the 4 quick-launch dock slots.
        val slots = json.getJSONArray("dockPackages")
        require(slots.length() == COVER_DOCK_SLOT_COUNT) { "Expected four dock slots" }
        // Normalized 4-element dock list (null = empty slot; whitespace/duplicates rejected).
        val dock = List(COVER_DOCK_SLOT_COUNT) { index ->
            if (slots.isNull(index)) null else slots.getString(index).also {
                require(it.isNotBlank() && it == it.trim()) { "Invalid dock package" }
            }
        }
        require(dock.filterNotNull().distinct().size == dock.count { it != null }) {
            "Duplicate dock package"
        }
        // Wallpaper scrim opacity and blur radius validated against safe display limits.
        val dim = json.getDouble("wallpaperDimAmount").toFloat()
        val blur = json.getDouble("wallpaperBlurRadiusDp").toFloat()
        require(dim.isFinite() && dim in MIN_WALLPAPER_DIM_AMOUNT..MAX_WALLPAPER_DIM_AMOUNT) {
            "Invalid wallpaper dim"
        }
        require(blur.isFinite() && blur in MIN_WALLPAPER_BLUR_RADIUS_DP..MAX_WALLPAPER_BLUR_RADIUS_DP) {
            "Invalid wallpaper blur"
        }
        // Older v1 backups may omit crop/zoom/rotation, corner radius, accent, slot-4, or widgetIds.
        val cropX = if (json.has("wallpaperCropX")) json.getDouble("wallpaperCropX").toFloat()
            else DEFAULT_WALLPAPER_CROP_OFFSET
        val cropY = if (json.has("wallpaperCropY")) json.getDouble("wallpaperCropY").toFloat()
            else DEFAULT_WALLPAPER_CROP_OFFSET
        val zoom = if (json.has("wallpaperZoom")) json.getDouble("wallpaperZoom").toFloat()
            else DEFAULT_WALLPAPER_ZOOM
        val rotation = if (json.has("wallpaperRotation")) json.getInt("wallpaperRotation")
            else DEFAULT_WALLPAPER_ROTATION
        require(cropX.isFinite() && cropX in MIN_WALLPAPER_CROP_OFFSET..MAX_WALLPAPER_CROP_OFFSET) {
            "Invalid wallpaper crop X"
        }
        require(cropY.isFinite() && cropY in MIN_WALLPAPER_CROP_OFFSET..MAX_WALLPAPER_CROP_OFFSET) {
            "Invalid wallpaper crop Y"
        }
        require(zoom.isFinite() && zoom in MIN_WALLPAPER_ZOOM..MAX_WALLPAPER_ZOOM) {
            "Invalid wallpaper zoom"
        }
        require(rotation in 0..270 && rotation % 90 == 0) { "Invalid wallpaper rotation" }
        // Corner rounding (dp) for cover UI cards/panels, falling back to default if missing.
        val radius = if (json.has("panelCornerRadiusDp")) json.getDouble("panelCornerRadiusDp").toFloat()
            else DEFAULT_PANEL_CORNER_RADIUS_DP
        require(radius.isFinite() && radius in MIN_PANEL_CORNER_RADIUS_DP..MAX_PANEL_CORNER_RADIUS_DP) {
            "Invalid panel corner radius"
        }
        // Per-app remembered keyboard mode map (e.g. T9 vs QWERTY per package name).
        val modes = json.getJSONObject("keyboardModeByPackage")
        val savedModes = modes.keys().asSequence().associateWith { packageName ->
            require(packageName.isNotBlank()) { "Empty keyboard package" }
            enumValue<CoverKeyboardMode>(modes.getString(packageName))
        }
        val defaultCoverAppStrategy = if (json.has("defaultCoverAppKeyboardStrategy")) {
            enumValue<CoverAppKeyboardStrategy>(json.getString("defaultCoverAppKeyboardStrategy"))
        } else {
            CoverAppKeyboardStrategy.COVER_KEYBOARD
        }
        val savedCoverStrategies = if (json.has("coverKeyboardStrategyByPackage")) {
            val strategies = json.getJSONObject("coverKeyboardStrategyByPackage")
            strategies.keys().asSequence().associateWith { packageName ->
                require(packageName.isNotBlank()) { "Empty cover keyboard strategy package" }
                enumValue<CoverAppKeyboardStrategy>(strategies.getString(packageName))
            }
        } else {
            emptyMap()
        }
        // Ordered AppWidget IDs restored onto the cover widget page (empty on older backups).
        val decodedWidgetIds = if (json.has("widgetIds")) {
            val arr = json.getJSONArray("widgetIds")
            List(arr.length()) { arr.getInt(it) }
        } else emptyList()
        val decodedProfiles = if (json.has("perAppCoverProfiles")) {
            val obj = json.getJSONObject("perAppCoverProfiles")
            obj.keys().asSequence().mapNotNull { pkg ->
                require(pkg.isNotBlank()) { "Empty cover profile package" }
                val entry = obj.optJSONObject(pkg) ?: return@mapNotNull null
                val dpi = if (entry.has("customDpi") && !entry.isNull("customDpi")) {
                    entry.getInt("customDpi").also { require(it in 160..640) { "Invalid custom DPI" } }
                } else {
                    null
                }
                pkg to CoverAppProfile(
                    customDpi = dpi,
                    useMultipleTask = entry.optBoolean("useMultipleTask", false)
                )
            }.toMap()
        } else emptyMap()
        return LauncherSettings(
            dockPackages = dock,
            wallpaperUri = if (json.isNull("wallpaperUri")) null else json.getString("wallpaperUri"),
            wallpaperScaleMode = enumValue(json.getString("wallpaperScaleMode")),
            wallpaperDimAmount = dim,
            wallpaperBlurRadiusDp = blur,
            wallpaperCropX = cropX,
            wallpaperCropY = cropY,
            wallpaperZoom = zoom,
            wallpaperRotation = rotation,
            isDockVisible = json.getBoolean("isDockVisible"),
            themePreference = enumValue(json.getString("themePreference")),
            accentColor = if (json.has("accentColor")) enumValue(json.getString("accentColor")) else AccentColor.DEFAULT,
            panelCornerRadiusDp = radius,
            notificationGlassmorphismEnabled = if (json.has("notificationGlassmorphismEnabled")) {
                json.getBoolean("notificationGlassmorphismEnabled")
            } else {
                false
            },
            hideOngoingNotifications = if (json.has("hideOngoingNotifications")) {
                json.getBoolean("hideOngoingNotifications")
            } else {
                true
            },
            dockSlotFourAllApps = if (json.has("dockSlotFourAllApps")) json.getBoolean("dockSlotFourAllApps") else false,
            keyboardStrategy = enumValue(json.getString("keyboardStrategy")),
            keyboardModeByPackage = savedModes,
            defaultCoverAppKeyboardStrategy = defaultCoverAppStrategy,
            coverKeyboardStrategyByPackage = savedCoverStrategies,
            hapticStrength = if (json.has("hapticStrength")) enumValue(json.getString("hapticStrength")) else HapticStrength.Standard,
            keyPressSoundEnabled = if (json.has("keyPressSoundEnabled")) json.getBoolean("keyPressSoundEnabled") else false,
            suggestionStripVisible = if (json.has("suggestionStripVisible")) json.getBoolean("suggestionStripVisible") else true,
            autocorrectEnabled = if (json.has("autocorrectEnabled")) json.getBoolean("autocorrectEnabled") else true,
            popupKeyPreviewEnabled = if (json.has("popupKeyPreviewEnabled")) json.getBoolean("popupKeyPreviewEnabled") else true,
            keyboardExtraHeightDp = if (json.has("keyboardExtraHeightDp")) json.getDouble("keyboardExtraHeightDp").toFloat() else COMPACT_EXTRA_KEY_HEIGHT_DP,
            keyboardOneHandedEnabled = if (json.has("keyboardOneHandedEnabled")) json.getBoolean("keyboardOneHandedEnabled") else false,
            keyboardOneHandedAnchor = if (json.has("keyboardOneHandedAnchor")) enumValue(json.getString("keyboardOneHandedAnchor")) else KeyboardAnchor.Left,
            widgetIds = decodedWidgetIds,
            preferredLaunchTransport = if (json.has("preferredLaunchTransport")) {
                enumValue(json.getString("preferredLaunchTransport"))
            } else {
                PreferredLaunchTransport.AUTO
            },
            perAppCoverProfiles = decodedProfiles,
            appFolders = if (json.has("appFolders")) {
                LauncherSettingsStore.decodeCoverAppFolders(json.getJSONArray("appFolders").toString())
            } else {
                emptyList()
            },
            hiddenPackages = if (json.has("hiddenPackages")) {
                LauncherSettingsStore.decodeHiddenPackages(json.getJSONArray("hiddenPackages").toString())
            } else {
                emptySet()
            },
            dynamicColorEnabled = if (json.has("dynamicColorEnabled")) json.getBoolean("dynamicColorEnabled") else false,
            clockStyle = if (json.has("clockStyle")) enumValue(json.getString("clockStyle")) else CoverClockStyle.COMPACT_LEFT,
            clockFormat = if (json.has("clockFormat")) enumValue(json.getString("clockFormat")) else CoverClockFormat.SYSTEM,
            appGridDensity = if (json.has("appGridDensity")) enumValue(json.getString("appGridDensity")) else CoverGridDensity.GRID_4X3,
            showAppLabels = if (json.has("showAppLabels")) json.getBoolean("showAppLabels") else true,
            redactNotificationsOnLockscreen = if (json.has("redactNotificationsOnLockscreen")) {
                json.getBoolean("redactNotificationsOnLockscreen")
            } else {
                false
            },
            recentsMode = if (json.has("recentsMode")) enumValue(json.getString("recentsMode")) else CoverRecentsMode.AUTO_FALLBACK,
            bottomBarHeightPreset = if (json.has("bottomBarHeightPreset")) {
                enumValue(json.getString("bottomBarHeightPreset"))
            } else {
                BottomBarHeightPreset.STANDARD
            },
            bottomBarPillVisible = if (json.has("bottomBarPillVisible")) json.getBoolean("bottomBarPillVisible") else true,
            bottomBarSwipeLeftAction = if (json.has("bottomBarSwipeLeftAction")) {
                enumValue(json.getString("bottomBarSwipeLeftAction"))
            } else {
                BottomBarSwipeAction.BACK
            },
            bottomBarSwipeRightAction = if (json.has("bottomBarSwipeRightAction")) {
                enumValue(json.getString("bottomBarSwipeRightAction"))
            } else {
                BottomBarSwipeAction.RECENTS
            },
            systemHapticsEnabled = if (json.has("systemHapticsEnabled")) json.getBoolean("systemHapticsEnabled") else true
        )
    }

    /** Resolves an enum constant strictly by [Enum.name], failing loudly on unknown values. */
    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        enumValues<T>().firstOrNull { it.name == value }
            ?: throw IllegalArgumentException("Unknown ${T::class.java.simpleName}: $value")
}
