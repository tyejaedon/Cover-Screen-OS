package com.tyejaedon.coverscreenos.launch

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import com.tyejaedon.coverscreenos.ui.controllers.CoverAppLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tier 3 zero-setup transport delegating to [LauncherApps.startMainActivity] for multi-profile
 * (Work Profile / Private Space / Dual Messenger) launches and [CoverAppLauncher]'s BAL-exempt
 * AccessibilityService dispatcher for explicit intents or single-profile fallback.
 */
class NativeDisplayLaunchTransport : CoverLaunchTransport {

    override val tier: LaunchTransportTier = LaunchTransportTier.NATIVE_ACCESSIBILITY

    override fun isReady(context: Context): Boolean = true

    override suspend fun launch(context: Context, request: CoverLaunchRequest): CoverLaunchOutcome =
        withContext(Dispatchers.Main.immediate) {
            if (request.targetDisplayId <= 0) {
                return@withContext CoverLaunchOutcome.BlockedByOemPolicy(
                    reason = "Refusing Tier 3 cover launch onto non-cover display ${request.targetDisplayId}",
                    attemptedTier = tier
                )
            }

            if (request.explicitIntent != null) {
                val ok = CoverAppLauncher.launchIntentOnDisplay(
                    context = context,
                    intent = request.explicitIntent,
                    displayId = request.targetDisplayId,
                    suppressOverlayViaService = request.suppressOverlayViaService
                )
                return@withContext if (ok) {
                    CoverLaunchOutcome.LaunchedOnCover(
                        transport = tier,
                        displayId = request.targetDisplayId,
                        component = request.componentName ?: request.explicitIntent.component,
                        userId = request.userId
                    )
                } else {
                    CoverLaunchOutcome.BlockedByOemPolicy(
                        reason = "Native intent launch blocked or unavailable",
                        attemptedTier = tier
                    )
                }
            }

            // Use LauncherApps when a non-primary profile or explicit component is requested.
            val currentUserId = Process.myUserHandle().hashCode()
            if (request.userId != 0 || request.componentName != null) {
                val profileLaunchOk = tryLaunchViaLauncherApps(context, request)
                if (profileLaunchOk) {
                    return@withContext CoverLaunchOutcome.LaunchedOnCover(
                        transport = tier,
                        displayId = request.targetDisplayId,
                        component = request.componentName,
                        userId = request.userId
                    )
                }
            }

            val ok = CoverAppLauncher.launchPackageOnDisplay(
                context = context,
                packageName = request.packageName,
                displayId = request.targetDisplayId,
                suppressOverlayViaService = request.suppressOverlayViaService
            )
            if (ok) {
                CoverLaunchOutcome.LaunchedOnCover(
                    transport = tier,
                    displayId = request.targetDisplayId,
                    component = request.componentName,
                    userId = request.userId
                )
            } else {
                CoverLaunchOutcome.BlockedByOemPolicy(
                    reason = "Native launch failed or restricted on display ${request.targetDisplayId} (user=$currentUserId)",
                    attemptedTier = tier
                )
            }
        }

    private fun tryLaunchViaLauncherApps(context: Context, request: CoverLaunchRequest): Boolean {
        return runCatching {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                ?: return false
            val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
                ?: return false
            val targetHandle: UserHandle = userManager.userProfiles.firstOrNull { handle ->
                extractUserId(handle) == request.userId
            } ?: return false
            val component = request.componentName
                ?: launcherApps.getActivityList(request.packageName, targetHandle).firstOrNull()?.componentName
                ?: return false
            val options = android.app.ActivityOptions.makeBasic().apply {
                launchDisplayId = request.targetDisplayId
            }.toBundle()
            launcherApps.startMainActivity(component, targetHandle, null, options)
            true
        }.getOrDefault(false)
    }

    private fun extractUserId(handle: UserHandle): Int {
        return runCatching {
            val method = UserHandle::class.java.getMethod("getIdentifier")
            (method.invoke(handle) as? Int) ?: 0
        }.getOrDefault(handle.hashCode())
    }
}
