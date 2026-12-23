package com.tyejaedon.coverscreenos.launch

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.os.IInterface
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method

/**
 * Tier 1 transport using Shizuku's privileged Binder bridge (`UID 2000` / shell).
 *
 * Attempts direct `IActivityTaskManager.startActivityAsUser(...)` Binder IPC (~10–25 ms, zero
 * process spawn), gracefully falling back to `Shizuku.newProcess("cmd activity start-activity ...")`
 * if an OEM alters hidden ATMS method signatures.
 */
class ShizukuLaunchTransport : CoverLaunchTransport, PrivilegedCoverCapabilities {

    override val tier: LaunchTransportTier = LaunchTransportTier.SHIZUKU

    private val _state = MutableStateFlow(ShizukuState())
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    @Volatile
    private var listenersRegistered = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshState()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refreshState()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            _state.value = _state.value.copy(
                authorized = grantResult == PackageManager.PERMISSION_GRANTED
            )
            refreshState()
        }
    }

    data class ShizukuState(
        val installed: Boolean = false,
        val binderAlive: Boolean = false,
        val authorized: Boolean = false
    ) {
        val isReady: Boolean get() = binderAlive && authorized
    }

    fun registerLifecycleListeners(context: Context) {
        if (!listenersRegistered) {
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
                listenersRegistered = true
            }
        }
        refreshState(context)
    }

    fun unregisterLifecycleListeners() {
        if (!listenersRegistered) return
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        }
        listenersRegistered = false
    }

    fun refreshState(context: Context? = null): ShizukuState {
        val installed = context?.let { isShizukuAppInstalled(it) } ?: _state.value.installed
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val authorized = if (alive) {
            runCatching {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else {
            false
        }
        val next = ShizukuState(installed = installed, binderAlive = alive, authorized = authorized)
        _state.value = next
        return next
    }

    fun requestPermission(): Boolean {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return false
        return runCatching {
            if (Shizuku.isPreV11()) return false
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshState()
                true
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            }
        }.getOrDefault(false)
    }

    override fun isReady(context: Context): Boolean {
        val current = refreshState(context)
        return current.isReady
    }

    override suspend fun launch(context: Context, request: CoverLaunchRequest): CoverLaunchOutcome =
        withContext(Dispatchers.IO) {
            if (!isReady(context)) {
                return@withContext CoverLaunchOutcome.TransportUnavailable(
                    tier = tier,
                    reason = "Shizuku binder unavailable or unauthorized"
                )
            }

            val resolvedComponent = request.componentName
                ?: resolveLaunchComponent(context, request.packageName)

            val launchIntent = (request.explicitIntent?.let { Intent(it) } ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                if (resolvedComponent != null) {
                    component = resolvedComponent
                } else {
                    setPackage(request.packageName)
                }
            }).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (request.useMultipleTask) {
                    addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                } else {
                    addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                }
            }

            // Fast path: direct Binder IPC to IActivityTaskManager (~10-25ms)
            val binderResult = startViaActivityTaskManagerBinder(
                intent = launchIntent,
                displayId = request.targetDisplayId,
                userId = request.userId
            )
            if (binderResult.isSuccess) {
                val code = binderResult.getOrDefault(-1)
                if (isStartResultSuccessful(code)) {
                    return@withContext CoverLaunchOutcome.LaunchedOnCover(
                        transport = tier,
                        displayId = request.targetDisplayId,
                        component = resolvedComponent ?: launchIntent.component,
                        userId = request.userId
                    )
                }
            }

            // Secondary path: Shizuku shell `cmd activity start-activity`
            val cmd = buildStartActivityShellCommand(request, resolvedComponent)
            val shellResult = executeCommand(cmd)
            if (shellResult != null && shellResult.first == 0 && !shellResult.second.contains("Error:", ignoreCase = true)) {
                return@withContext CoverLaunchOutcome.LaunchedOnCover(
                    transport = tier,
                    displayId = request.targetDisplayId,
                    component = resolvedComponent ?: launchIntent.component,
                    userId = request.userId
                )
            }

            val failureReason = binderResult.exceptionOrNull()?.message
                ?: shellResult?.second?.take(160)
                ?: "Shizuku launch failed"
            CoverLaunchOutcome.BlockedByOemPolicy(
                reason = failureReason,
                attemptedTier = tier,
                error = binderResult.exceptionOrNull()
            )
        }

    override suspend fun executeCommand(command: String): Pair<Int, String>? = withContext(Dispatchers.IO) {
        if (!runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)) {
            return@withContext null
        }
        var process: Process? = null
        runCatching {
            val proc = newShizukuProcess(arrayOf("sh", "-c", command))
            process = proc
            var errText = ""
            val stderrReader = Thread {
                errText = runCatching {
                    BufferedReader(InputStreamReader(proc.errorStream)).use { it.readText() }
                }.getOrDefault("")
            }.apply {
                isDaemon = true
                name = "shizuku-stderr-drain"
                start()
            }
            val output = BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                reader.readText()
            }
            val finished = proc.waitFor(COMMAND_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                proc.destroy()
                stderrReader.join(250)
                error("Shizuku command timed out after ${COMMAND_TIMEOUT_SECONDS}s")
            }
            stderrReader.join(500)
            val exitCode = proc.exitValue()
            val combined = if (errText.isBlank()) output else "$output\n$errText".trim()
            exitCode to combined
        }.onFailure { error ->
            runCatching { process?.destroy() }
            Log.w(LOG_TAG, "Shizuku command failed: ${error.message}")
        }.getOrNull()
    }

    @Suppress("PrivateApi", "DEPRECATION")
    private fun startViaActivityTaskManagerBinder(
        intent: Intent,
        displayId: Int,
        userId: Int
    ): Result<Int> = runCatching {
        HiddenApiCompat.ensureExemptions()
        val rawBinder = SystemServiceHelper.getSystemService("activity_task")
            ?: error("activity_task service binder unavailable")
        val wrappedBinder: IBinder = ShizukuBinderWrapper(rawBinder)
        val stubClass = Class.forName("android.app.IActivityTaskManager\$Stub")
        val asInterface: Method = stubClass.getMethod("asInterface", IBinder::class.java)
        val atm: Any = asInterface.invoke(null, wrappedBinder)
            ?: error("IActivityTaskManager.asInterface returned null")

        val optionsBundle: Bundle = ActivityOptions.makeBasic().apply {
            launchDisplayId = displayId
        }.toBundle()

        val iAppThreadClass = Class.forName("android.app.IApplicationThread")
        val profilerClass = Class.forName("android.app.ProfilerInfo")
        val methods = atm.javaClass.methods.filter { it.name == "startActivityAsUser" }

        // Match Android 11–16+ ATMS signatures (12 params with callingFeatureId, or 11 params without it).
        val method12 = methods.firstOrNull { m ->
            val p = m.parameterTypes
            p.size == 12 &&
                iAppThreadClass.isAssignableFrom(p[0]) &&
                p[1] == String::class.java &&
                p[3] == Intent::class.java &&
                p[9] == profilerClass &&
                p[10] == Bundle::class.java &&
                p[11] == Int::class.javaPrimitiveType
        }
        val res = if (method12 != null) {
            method12.invoke(
                atm,
                null,          // caller: IApplicationThread
                SHELL_PACKAGE, // callingPackage
                null,          // callingFeatureId
                intent,        // intent
                null,          // resolvedType
                null,          // resultTo
                null,          // resultWho
                0,             // requestCode
                0,             // startFlags
                null,          // profilerInfo
                optionsBundle, // bOptions
                userId         // userId
            )
        } else {
            val method11 = methods.firstOrNull { m ->
                val p = m.parameterTypes
                p.size == 11 &&
                    iAppThreadClass.isAssignableFrom(p[0]) &&
                    p[1] == String::class.java &&
                    p[2] == Intent::class.java &&
                    p[8] == profilerClass &&
                    p[9] == Bundle::class.java &&
                    p[10] == Int::class.javaPrimitiveType
            } ?: error("Compatible startActivityAsUser overload not found")
            method11.invoke(
                atm,
                null,          // caller: IApplicationThread
                SHELL_PACKAGE, // callingPackage
                intent,        // intent
                null,          // resolvedType
                null,          // resultTo
                null,          // resultWho
                0,             // requestCode
                0,             // startFlags
                null,          // profilerInfo
                optionsBundle, // bOptions
                userId         // userId
            )
        }
        (res as? Int) ?: -1
    }

    private fun newShizukuProcess(cmd: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        return method.invoke(null, cmd, null, null) as Process
    }

    private fun resolveLaunchComponent(context: Context, packageName: String) =
        runCatching {
            context.packageManager.getLaunchIntentForPackage(packageName)?.component
        }.getOrNull()

    private fun isShizukuAppInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_MANAGER_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    companion object {
        private const val LOG_TAG = "ShizukuLaunchTransport"
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 7401
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val COMMAND_TIMEOUT_SECONDS = 5L
        const val SHIZUKU_MANAGER_PACKAGE = "moe.shizuku.privileged.api"

        /** AOSP ActivityManager.isStartResultSuccessful(): 0..99 succeed, 100+ (e.g. START_ABORTED) fail. */
        internal fun isStartResultSuccessful(code: Int): Boolean = code in 0..99

        internal fun buildStartActivityShellCommand(
            request: CoverLaunchRequest,
            component: android.content.ComponentName?
        ): String {
            val targetArg = if (component != null) {
                "-n ${shellQuote(component.flattenToShortString())}"
            } else {
                "-p ${shellQuote(request.packageName)}"
            }
            val flags = if (request.useMultipleTask) "--activity-multiple-task" else "--activity-reset-task-if-needed"
            return "cmd activity start-activity --user ${request.userId} --display ${request.targetDisplayId} " +
                "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER $targetArg --activity-new-task $flags"
        }

        private fun shellQuote(raw: String): String {
            return "'" + raw.replace("'", "'\\''") + "'"
        }
    }
}
