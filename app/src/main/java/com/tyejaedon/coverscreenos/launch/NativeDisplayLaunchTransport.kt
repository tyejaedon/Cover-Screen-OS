package com.tyejaedon.coverscreenos.launch

import android.content.Context
import com.tyejaedon.coverscreenos.ui.controllers.CoverAppLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tier 3 zero-setup transport delegating to [CoverAppLauncher]'s BAL-exempt AccessibilityService
 * dispatcher (`ActivityOptions.launchDisplayId` + `FLAG_ACTIVITY_MULTIPLE_TASK` retry).
 */
class NativeDisplayLaunchTransport : CoverLaunchTransport {

    override val tier: LaunchTransportTier = LaunchTransportTier.NATIVE_ACCESSIBILITY

    override fun isReady(context: Context): Boolean = true

    override suspend fun launch(context: Context, request: CoverLaunchRequest): CoverLaunchOutcome =
        withContext(Dispatchers.Main.immediate) {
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
                    reason = "Native launch failed or restricted on display ${request.targetDisplayId}",
                    attemptedTier = tier
                )
            }
        }
}
