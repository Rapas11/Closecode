package com.closecode.ai

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.closecode.build.AndroidProjectFiles
import com.closecode.control.CloseCodeControl
import com.closecode.debug.DebugLog
import com.closecode.mcp.PhoneMcp
import com.closecode.tools.ShellEnvironment
import com.closecode.tools.ShellToolsRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * The OpenCode server on the phone.
 *
 * One object, because there is only ever one server: it is launched on the phone, its documented
 * health endpoint is polled once a second, and when it stops answering the app starts it again
 * by itself.
 *
 * V2 requires a password for its HTTP API. The server is bound to 127.0.0.1 and never to
 * 0.0.0.0, and the app generates a fresh random password for each run. The Web UI receives it
 * once as `auth_token`; the app's own API calls carry Basic auth. The password is never logged.
 *
 * The state is a plain Compose value, so the AI tab, the notification and the log read the same
 * truth.
 */
object OpenCode {

    /**
     * Removes the grounded OpenCode home: its data, config and cache, and with them every
     * stored session and credential the runtime kept there. OpenCode writes its own config
     * file again on the next start [OpenCodeConfig.installOnce] takes care of. Returns true
     * when something was removed.
     */
    fun wipeHome(context: Context): Boolean {
        val home = home(context)
        if (!home.exists()) return false
        return runCatching { home.deleteRecursively() }.getOrDefault(false)
    }

    /** What the screens show. */
    val state = androidx.compose.runtime.mutableStateOf(OpenCodeStatus())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile
    private var process: Process? = null

    /** The PID file belonging to [process], removed with it. */
    @Volatile
    private var pidFile: File? = null

    @Volatile
    private var proxy: OpenCodeProxy? = null

    /**
     * The run's log file, the record AndroidIDE keeps on disk for its server: everything the
     * server and the app say, surviving app restarts, so a failure is never unexplained.
     */
    @Volatile
    private var serverLog: OpenCodeServerLog? = null

    private val processLock = Any()

    /**
     * True from the moment [stop] is called until the next [start]. A launch that is already in
     * flight checks this before it adopts a process, so a quick Start/Stop cannot leave a server
     * running with nobody holding it.
     */
    @Volatile
    private var stopping: Boolean = false

    /** True while a server is being started or is running. */
    val isActive: Boolean get() = job?.isActive == true

    /**
     * Starts the server on [projectRoot].
     *
     * Safe to call twice for the same project: the second call is ignored while the first is
     * still going. A different project stops the old server first; the UI asks the reader to
     * confirm that switch before calling this.
     */
    fun start(
        context: Context,
        projectRoot: File,
        projectName: String,
        projectId: String,
    ) {
        if (isActive) {
            if (isRunningFor(projectRoot)) return
            stop()
        }
        stopping = false
        val appContext = context.applicationContext
        CloseCodeControl.start(appContext)
        job = scope.launch {
            runServer(appContext, projectRoot, projectName, projectId)
        }
    }

    /** True while this server is starting or running for [projectRoot]. */
    fun isRunningFor(projectRoot: File): Boolean =
        isActive &&
            sameProjectPath(state.value.projectDirectory, projectRoot.absolutePath)

    /**
     * The running server's status when it belongs to a different project, or null when there is
     * no conflict. The AI tab uses this to ask before replacing one project's server with
     * another's.
     */
    fun runningForOtherProject(projectRoot: File): OpenCodeStatus? {
        val status = state.value
        if (!isActive || status.projectDirectory.isBlank()) return null
        if (sameProjectPath(status.projectDirectory, projectRoot.absolutePath)) return null
        return status
    }

    /**
     * The command that starts OpenCode's provider authentication in a terminal.
     *
     * AndroidIDE's own status dialog says to continue the authentication flow in Terminal, then
     * return and retry. This command uses the same installed binary and the same HOME/XDG
     * directories as the web server, so credentials written by the login are the credentials the
     * server reads. It is null until the binary and its runtime are installed; there is nothing
     * to run before that.
     */
    fun authCommand(context: Context): String? {
        if (!OpenCodeBinary.isInstalled(context)) return null
        val arch = OpenCodeRuntime.alpineArch(Build.SUPPORTED_ABIS.toList()) ?: return null
        val loader = OpenCodeRuntime.loader(context, arch)
        if (!loader.isFile) return null
        val wrapper = writeAuthWrapper(context, arch, state.value.proxyPort.takeIf { it > 0 })
        return "${shellQuote(wrapper.absolutePath)} auth login"
    }

    /** Stops the server and clears the card. */
    fun stop() {
        stopping = true
        job?.cancel()
        job = null
        proxy?.stop()
        proxy = null
        killProcess()
        serverLog = null
        lastAutoOpenedGeneration = -1
        state.value = OpenCodeStatus()
        DebugLog.crumb("AICO", "stopped")
    }

    /**
     * Puts a reason on the card without starting anything.
     *
     * Used when the app cannot even begin — no project folder, a CPU OpenCode does not run on.
     * The card shows the reason, so the user is never left looking at a button that does nothing.
     */
    fun reportFailure(message: String) {
        state.value = state.value.copy(
            phase = OpenCodePhase.Failed,
            error = message,
        )
        DebugLog.crumb("AICO", "not started: ${message.take(60)}")
    }

    private fun killProcess() {
        val running = synchronized(processLock) { process.also { process = null } }
        pidFile?.let { file -> runCatching { file.delete() } }
        if (running == null) return
        runCatching { running.destroy() }
        runCatching { running.waitFor(2, TimeUnit.SECONDS) }
        runCatching { running.destroyForcibly() }
    }

    /** The file that lets the next app run find a server a force-stop left behind. */
    private fun serverPidFile(context: Context): File =
        File(context.filesDir, "opencode/server.pid")

    /**
     * Kills servers the last app run left behind.
     *
     * `am force-stop` kills the app process but not its children. A child keeps listening on
     * the old port, and the next start would either take another port or talk to a server it
     * does not own. The PID file is read first; `/proc` finds a server whose PID file was
     * already gone. The UID and cmdline checks make sure a recycled PID cannot make the app
     * kill an unrelated process.
     */
    private fun killOrphans(context: Context): List<Int> {
        val candidates = linkedSetOf<Int>()
        val file = serverPidFile(context)
        runCatching { file.readText().trim().toInt() }.getOrNull()?.let { candidates += it }
        runCatching { file.delete() }
        File("/proc").listFiles()?.forEach { entry ->
            entry.name.toIntOrNull()?.let { pid ->
                if (pid != android.os.Process.myPid()) candidates += pid
            }
        }
        return candidates.filter { pid -> killOrphanPid(pid) }
    }

    private fun killOrphanPid(pid: Int): Boolean {
        if (pid <= 0 || pid == android.os.Process.myPid()) return false
        val status = runCatching { File("/proc/$pid/status").readLines() }.getOrNull()
            ?: return false
        val uid = status.firstOrNull { it.startsWith("Uid:") }
            ?.split(Regex("\\s+"))
            ?.getOrNull(1)
            ?.toIntOrNull()
        if (uid != android.os.Process.myUid()) return false
        val cmdline = runCatching { File("/proc/$pid/cmdline").readBytes() }.getOrNull()
            ?.toString(Charsets.UTF_8)
            .orEmpty()
        if (!isOpenCodeServerCommandLine(cmdline)) return false
        val killed = runCatching {
            ProcessBuilder("/system/bin/kill", "-9", pid.toString())
                .start()
                .waitFor(2, TimeUnit.SECONDS)
        }.getOrDefault(false)
        if (killed) DebugLog.crumb("AICO", "removed orphan server $pid")
        return killed
    }

    /**
     * The server generation whose page was opened automatically.
     *
     * The AI tab uses this to open a new server's page once, then leave the user alone: closing
     * the page and coming back to the tab must not pop it open again. [stop] resets it because
     * the next server starts its generation count over.
     */
    @Volatile
    var lastAutoOpenedGeneration: Int = -1

    /**
     * The whole life of the server: launch, wait for its health endpoint, answer, and come
     * back if it goes.
     */
    private suspend fun runServer(
        context: Context,
        projectRoot: File,
        projectName: String,
        projectId: String,
    ) {
        // AndroidIDE appends the whole server output to a log file beside the server, so a
        // failure stays explainable after the app run that owned the server is long gone. The
        // same record is kept here, run over run, the last one beside the current one.
        val logSink = OpenCodeServerLog(OpenCodeServerLog.dir(context))
        serverLog = logSink
        logSink.runStarted(
            "start project=$projectName version=${OpenCodeDefaults.VERSION}",
        )
        // A force-stop kills this app but not its child. Clean leftovers up before choosing a
        // port, or the old server would keep 4098 and this run would start a second one beside it.
        val orphanPids = killOrphans(context)
        orphanPids.forEach {
            logSink.appLine("Removed a server left by the last run (PID $it)", warning = true)
        }
        val portChoice = freePort()
        val port = portChoice.port
        val projectDirectory = runCatching { projectRoot.canonicalPath }
            .getOrDefault(projectRoot.absolutePath)
        val password = newPassword()
        val basicAuth = openCodeBasicAuth(password)
        val authToken = openCodeAuthToken(password)
        val abis = Build.SUPPORTED_ABIS.toList()
        val arch = OpenCodeRuntime.alpineArch(abis)
        if (arch == null) {
            update {
                it.copy(
                    phase = OpenCodePhase.Failed,
                    projectName = projectName,
                    projectId = projectId,
                    projectFolder = projectRoot.name,
                    error = unsupportedCpuMessage(abis),
                    log = listOf(OpenCodeLogLine("Starting")),
                )
            }
            OpenCodeService.stop(context)
            DebugLog.crumb("AICO", "no build for ${abis.joinToString()}")
            return
        }

        update {
            val url = "http://${OpenCodeDefaults.HOST}:$port"
            it.copy(
                phase = OpenCodePhase.Starting,
                projectName = projectName,
                projectId = projectId,
                projectFolder = projectRoot.name,
                projectDirectory = projectDirectory,
                url = url,
                pageUrl = projectPageUrl(url, projectRoot),
                sessionId = "",
                port = port,
                authToken = authToken,
                basicAuth = basicAuth,
                log = buildList {
                    add(OpenCodeLogLine("Starting OpenCode ${OpenCodeDefaults.VERSION}"))
                    orphanPids.forEach {
                        add(OpenCodeLogLine("Removed a server left by the last run (PID $it)"))
                    }
                    portChoice.notes.forEach { add(it) }
                },
                error = null,
                downloading = false,
                downloadPercent = 0,
                downloadLabel = null,
            )
        }

        // Step one: the program itself, and the libraries it is linked against. The first start
        // downloads both; later starts find them on the phone and skip the whole thing.
        val binary = try {
            update { it.copy(downloading = true, downloadPercent = 0, downloadLabel = null) }
            val installed = withContext(Dispatchers.IO) {
                OpenCodeBinary.ensure(
                    context,
                    abis,
                    onStage = { label -> update { it.copy(downloadLabel = label) } },
                ) { percent ->
                    update { it.copy(downloadPercent = percent) }
                }
            }
            update { it.copy(downloading = false, downloadPercent = 0, downloadLabel = null) }
            if (installed.changed) {
                val cleared = clearModelCache(context)
                log(
                    "Installed OpenCode ${OpenCodeDefaults.VERSION}" +
                        if (cleared) "; model cache cleared" else "",
                )
            } else {
                log("OpenCode ${OpenCodeDefaults.VERSION} is ready")
            }

            update { it.copy(downloading = true, downloadPercent = 0, downloadLabel = null) }
            withContext(Dispatchers.IO) {
                OpenCodeRuntime.ensure(
                    context,
                    arch,
                    onStage = { label -> update { it.copy(downloadLabel = label) } },
                ) { percent ->
                    update { it.copy(downloadPercent = percent) }
                }
            }
            update { it.copy(downloading = false, downloadLabel = null) }
            log("Runtime: musl, libstdc++ and libgcc from Alpine ${OpenCodeRuntime.ALPINE} ($arch)")
            installed.binary
        } catch (error: Throwable) {
            if (!currentCoroutineContext().isActive) return
            val message = error.message ?: "OpenCode could not be downloaded."
            log(message, warning = true)
            update {
                it.copy(
                    phase = OpenCodePhase.Failed,
                    downloading = false,
                    downloadLabel = null,
                    error = message,
                )
            }
            OpenCodeService.stop(context)
            DebugLog.crumb("AICO", "download failed: ${error.javaClass.simpleName}")
            return
        }

        log("Project: $projectDirectory")
        log("Program: ${binary.absolutePath}")
        log("Loader: ${OpenCodeRuntime.loader(context, arch).absolutePath}")
        runCatching { OpenCodeCleanup.removeProject(projectRoot) }
            .onFailure {
                log(
                    "Old project instructions not removed: ${it.message ?: it.javaClass.simpleName}",
                    warning = true,
                )
            }
        runCatching {
            AndroidProjectFiles.prepare(projectRoot, ShellEnvironment.paths(context).sdk)
        }.onFailure {
            log(
                "Project wrapper not prepared: ${it.message ?: it.javaClass.simpleName}",
                warning = true,
            )
        }

        val localProxy = OpenCodeProxy { line -> log(line) }
        val proxyPort = runCatching { localProxy.start() }.onFailure {
            log("Proxy could not start: ${it.message ?: it.javaClass.simpleName}", warning = true)
        }.getOrNull()
        if (proxyPort != null) {
            proxy = localProxy
            update { it.copy(proxyPort = proxyPort) }
        }

        try {
            var attempt = 1
            while (currentCoroutineContext().isActive) {
                log(OpenCodeDefaults.launchLine(port))
                log("Server: local only, password-protected")
                log("Waiting for http://${OpenCodeDefaults.HOST}:$port/api/info")
                val failure = launchProcess(
                    context,
                    arch,
                    binary,
                    projectRoot,
                    port,
                    proxyPort,
                    password,
                )
                if (failure != null) {
                    if (!currentCoroutineContext().isActive) return
                    val message = "OpenCode could not be started on this phone.\n$failure"
                    log(message, warning = true)
                    update {
                        it.copy(
                            phase = OpenCodePhase.Failed,
                            error = message,
                        )
                    }
                    OpenCodeService.stop(context)
                    DebugLog.crumb("AICO", "launch failed: ${failure.take(120)}")
                    return
                }

                val version = waitForAnswer(port, basicAuth)
                if (version != null) {
                    val shown = version.ifBlank { readVersion(context, arch, binary) }
                    val url = "http://${OpenCodeDefaults.HOST}:$port"
                    val sessionId = runCatching {
                        OpenCodeSessions.ensure(
                            context,
                            url,
                            projectId,
                            projectDirectory,
                            basicAuth,
                        )
                    }.onFailure {
                        log(
                            "Project session could not be opened: " +
                                (it.message ?: it.javaClass.simpleName),
                            warning = true,
                        )
                    }.getOrNull()
                    update {
                        it.copy(
                            phase = OpenCodePhase.Running,
                            version = shown,
                            projectId = projectId,
                            projectDirectory = projectDirectory,
                            url = url,
                            pageUrl = sessionId?.let { id -> OpenCodeSessions.sessionPageUrl(url, id) }
                                ?: projectPageUrl(url, projectRoot),
                            sessionId = sessionId.orEmpty(),
                            generation = it.generation + 1,
                            proxyPort = proxyPort ?: 0,
                        )
                    }
                    log("OpenCode is answering at $url")
                    if (sessionId != null) log("Project session: $sessionId")
                    OpenCodeService.update(context, url, projectName)
                    DebugLog.crumb("AICO", "server answering")
                    // Stay up until the server stops answering or the process ends. A project's
                    // first request bootstraps it and can leave the health endpoint silent for a
                    // long time while watchers and configuration come up. A few missed answers
                    // are therefore not a death sentence; only a dead process or the full grace
                    // period is.
                    var silentSinceMs: Long? = null
                    while (currentCoroutineContext().isActive) {
                        if (process?.isAlive != true) break
                        val now = SystemClock.elapsedRealtime()
                        if (probe(port, basicAuth) != null) {
                            silentSinceMs = null
                            delay(3_000)
                        } else {
                            val since = silentSinceMs ?: now.also { silentSinceMs = it }
                            if (serverNeedsRestart(processAlive = true, silentForMs = now - since)) {
                                log(
                                    "No health answer for ${SERVER_SILENCE_LIMIT_MS / 1000} s",
                                    warning = true,
                                )
                                break
                            }
                            delay(1_000)
                        }
                    }
                    if (!currentCoroutineContext().isActive) return
                }

                // The server is gone or stopped answering. The app brings it back by itself.
                attempt++
                log("Connection lost", warning = true)
                update {
                    it.copy(
                        phase = OpenCodePhase.ConnectionLost,
                        retryInSeconds = RETRY_SECONDS,
                    )
                }
                for (second in RETRY_SECONDS downTo 1) {
                    if (!currentCoroutineContext().isActive) return
                    update { it.copy(retryInSeconds = second) }
                    delay(1_000)
                }
                log("Retry $attempt: starting again…")
                killProcess()
            }
        } finally {
            localProxy.stop()
            if (proxy === localProxy) proxy = null
        }
    }

    /**
     * Waits for the documented health endpoint to say the server is healthy.
     *
     * Returns the version it reported (possibly empty), or null when the process died or the
     * server did not answer within [START_TIMEOUT_MS].
     */
    private suspend fun waitForAnswer(port: Int, basicAuth: String): String? {
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        while (currentCoroutineContext().isActive) {
            if (process?.isAlive != true) return null
            probe(port, basicAuth)?.let { return it.version }
            if (System.currentTimeMillis() >= deadline) {
                log("No answer after ${START_TIMEOUT_MS / 1000} s", warning = true)
                return null
            }
            delay(1_000)
        }
        return null
    }

    private data class ServerHealth(val version: String)

    /**
     * One request to `GET /api/info`, the endpoint V2 documents for "is the server up, and
     * which version is it". The API requires Basic auth even on loopback.
     */
    private fun probe(port: Int, basicAuth: String): ServerHealth? {
        val connection = try {
            URL("http://${OpenCodeDefaults.HOST}:$port/api/info").openConnection()
                as HttpURLConnection
        } catch (error: Throwable) {
            return null
        }
        return try {
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            connection.useCaches = false
            connection.requestMethod = "GET"
            if (basicAuth.isNotBlank()) {
                connection.setRequestProperty("Authorization", "Basic $basicAuth")
            }
            if (connection.responseCode != 200) {
                null
            } else {
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                healthyVersion(text)?.let { ServerHealth(it) }
            }
        } catch (error: Throwable) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Starts the program and reads its output into the log.
     *
     * The program is started *through the musl loader*, with the runtime's directories on its
     * search path: it is linked against libraries Android does not have, and this is how they
     * are handed to it. Everything after the program's own path is the command the log line
     * above names.
     *
     * Returns null when the process started, or the exact failure text when it did not. The
     * text goes onto the card: "could not be started" without the reason is a dead end.
     */
    private fun launchProcess(
        context: Context,
        arch: String,
        binary: File,
        projectRoot: File,
        port: Int,
        proxyPort: Int?,
        password: String,
    ): String? {
        return try {
            val loader = OpenCodeRuntime.loader(context, arch).absolutePath
            val libraryPath = OpenCodeRuntime.libraryPath(context)
            val pid = serverPidFile(context)
            runCatching { pid.parentFile?.mkdirs() }
            val command = listOf(
                loader,
                "--library-path",
                libraryPath,
                binary.absolutePath,
                "--print-logs",
                "serve",
                "--hostname",
                OpenCodeDefaults.HOST,
                "--port",
                port.toString(),
            )
            // The shell writes its own PID, then becomes the loader. `exec` keeps the PID, so
            // the file names the server itself, and no Android-only Process.pid() is needed.
            val launch = "echo \$\$ > ${shellQuote(pid.absolutePath)}; exec " +
                command.joinToString(" ") { shellQuote(it) }
            val builder = ProcessBuilder("/system/bin/sh", "-c", launch)
            builder.directory(projectRoot)
            ground(context, builder.environment(), proxyPort)
            // AndroidIDE's launch script clears the fixed port of stale holders before the
            // server starts — every start, a retry included. The port choice did it for the
            // first launch; this repeat handles a port a retry never saw come free.
            clearStalePortHolders(port).forEach { pid ->
                if (!stopping) {
                    log("Removed a server still holding port $port (PID $pid)", warning = true)
                }
            }
            // V2 reads either password variable. Setting both makes the run's password explicit
            // and keeps a future rename from silently falling back to an unsecured server.
            builder.environment()["OPENCODE_PASSWORD"] = password
            builder.environment()["OPENCODE_SERVER_PASSWORD"] = password
            // The server must not try to replace itself, phone home, or download LSP servers it
            // would then have to run: all are desktop habits that do not belong in this app's
            // storage. Print logs to stderr so the AI tab's log shows what the server itself
            // says when it refuses to start.
            builder.environment()["OPENCODE_DISABLE_UPDATE"] = "1"
            builder.environment()["OPENCODE_DISABLE_TELEMETRY"] = "1"
            builder.environment()["OPENCODE_DISABLE_AUTOUPDATE"] = "true"
            builder.environment()["OPENCODE_DISABLE_LSP_DOWNLOAD"] = "true"
            builder.environment()["OPENCODE_PRINT_LOGS"] = "1"
            builder.environment()["OPENCODE_LOG_LEVEL"] = "INFO"
            builder.redirectErrorStream(true)
            pidFile = pid
            val started = builder.start()
            synchronized(processLock) {
                if (stopping) {
                    runCatching { started.destroyForcibly() }
                    runCatching { pid.delete() }
                    return "The start was cancelled."
                }
                process = started
            }
            scope.launch {
                // Destroying the process closes this stream under the reader's feet: the read
                // in progress answers InterruptedIOException. The reader must then stop
                // reading quietly — its process is being replaced — not take the app with it.
                runCatching {
                    started.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> log(line) }
                    }
                }
            }
            null
        } catch (error: Throwable) {
            buildString {
                append(error.javaClass.simpleName)
                error.message?.takeIf { it.isNotBlank() }?.let {
                    append(": ")
                    append(it)
                }
            }
        }
    }

    /** A single-quoted shell argument, safe for a path with spaces in it. */
    private fun shellQuote(value: String): String = quoteShell(value)

    /** A fresh 192-bit password, URL-safe so it can ride in the Web UI's `auth_token`. */
    private fun newPassword(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** The version the program reports about itself, asked of it the same way it is started. */
    private fun readVersion(context: Context, arch: String, binary: File): String {
        return try {
            val builder = ProcessBuilder(
                OpenCodeRuntime.loader(context, arch).absolutePath,
                "--library-path",
                OpenCodeRuntime.libraryPath(context),
                binary.absolutePath,
                "--version",
            )
            ground(context, builder.environment())
            builder.redirectErrorStream(true)
            val started = builder.start()
            val text = started.inputStream.bufferedReader().readText().trim()
            started.waitFor(10, TimeUnit.SECONDS)
            Regex("v?\\d+\\.\\d+\\.\\d+").find(text)?.value ?: ""
        } catch (error: Throwable) {
            ""
        }
    }

    /**
     * The home directory the program is given: its own corner of the app's files, not the
     * phone's. Read by the AI tools that live beside the home: serving the settings page and
     * the model list.
     */
    internal fun home(context: Context): File = File(context.filesDir, "opencode/home")

    /** The place for files a program is meant to throw away again. */
    private fun tmp(context: Context): File =
        File(context.cacheDir, "opencode").apply { mkdirs() }

    /**
     * Puts into [environment] the directories the program is allowed to write: Android is not a
     * desktop Linux — there is no `/tmp` an app may write and no `$HOME` a program may rely
     * on — and OpenCode makes `/tmp/opencode` for itself the moment it starts, so without
     * these it dies with EACCES before the server is ever up, even at `--version`.
     */
    private fun ground(
        context: Context,
        environment: MutableMap<String, String>,
        proxyPort: Int? = null,
    ) {
        val home = home(context)
        val tools = prepareTools(context)
        val shellTools = ShellToolsRepo.workingPrefix(context.dataDir)
        environment["TMPDIR"] = tmp(context).absolutePath
        environment["HOME"] = home.absolutePath
        environment["XDG_DATA_HOME"] = File(home, "data").apply { mkdirs() }.absolutePath
        val configHome = File(home, "config").apply { mkdirs() }
        environment["XDG_CONFIG_HOME"] = configHome.absolutePath
        OpenCodeConfig.installOnce(configHome)
        OpenCodeConfig.ensureOpenToTheAgent(configHome)
        OpenCodeConfig.ensureShellPolicy(configHome)
        OpenCodeConfig.ensureMcpPolicy(configHome)
        if (!OpenCodeConfig.removeStepCaps(configHome)) {
            DebugLog.crumb("AICO", "step-cap cleanup failed")
        }
        runCatching { OpenCodeCleanup.removeGlobal(configHome) }
            .onFailure { DebugLog.crumb("AICO", "global AGENTS.md cleanup failed") }
        val mcp = PhoneMcp.start(context)
        if (mcp == null) {
            DebugLog.crumb("MCP", "phone bridge did not start")
        } else if (!OpenCodeConfig.installPhoneMcp(configHome, mcp.port, mcp.token)) {
            DebugLog.crumb("MCP", "phone bridge config write failed")
        }
        // Web search needs no API key, but OpenCode only loads its hosted web tools when one
        // of these flags is set. The fallback covers a provider whose search goes dry.
        environment["OPENCODE_ENABLE_EXA"] = "1"
        environment["OPENCODE_ENABLE_PARALLEL"] = "1"
        environment["XDG_CACHE_HOME"] = File(home, "cache").apply { mkdirs() }.absolutePath
        // The bash wrapper reads this at each shell invocation, so installing the optional
        // shell tools after the server starts still makes them available without a restart.
        environment["CLOSECODE_SHELL_TOOLS"] = shellTools.absolutePath
        // Android has no desktop browser. A server launch may try to open one after it is
        // listening; without a no-op it exits on ENOENT and the page reconnects forever. The
        // wrapper is also on PATH because some launches ask for `xdg-open` directly.
        environment["BROWSER"] = "/system/bin/true"
        val shellPaths = ShellEnvironment.paths(context)
        val javaHome = ShellEnvironment.javaHome(shellPaths)
        val gradleBin = ShellEnvironment.gradleBin(shellPaths)
        environment["PATH"] = listOf(
            tools.absolutePath,
            File(shellTools, "bin").absolutePath,
            javaHome?.let { File(it, "bin").absolutePath }.orEmpty(),
            gradleBin?.absolutePath.orEmpty(),
            "/system/bin",
            "/system/xbin",
            environment["PATH"].orEmpty(),
        ).filter { it.isNotBlank() }.joinToString(":")
        if (File(shellTools, "bin/sh").exists()) {
            environment["PREFIX"] = shellTools.absolutePath
            environment["TERMUX_PREFIX"] = shellTools.absolutePath
        }
        javaHome?.let { environment["JAVA_HOME"] = it.absolutePath }
        ShellEnvironment.gradleHome(shellPaths)?.let {
            environment["GRADLE_USER_HOME"] = it.absolutePath
        }
        shellPaths.sdk.takeIf { it.isDirectory }?.let {
            environment["ANDROID_HOME"] = it.absolutePath
            environment["ANDROID_SDK_ROOT"] = it.absolutePath
        }
        // OpenCode's shell tool asks for bash. Android ships sh, and the wrapper on PATH keeps
        // the tool's `bash -lc` and `bash -c` forms working without a fake bash.
        environment["SHELL"] = "/system/bin/sh"
        environment["TERM"] = "xterm-256color"
        OpenCodeCa.environment(context).forEach { (key, value) -> environment[key] = value }
        if (proxyPort != null) environment.putAll(OpenCodeProxy.environment(proxyPort))
    }

    /**
     * Creates the two tiny programs the server expects from a desktop Linux.
     *
     * They live in app storage beside OpenCode's other files. `targetSdk 28` is what lets the
     * app execute them; the same setting is why the OpenCode binary itself can run.
     */
    private fun prepareTools(context: Context): File {
        val dir = File(context.filesDir, "opencode/bin").apply { mkdirs() }
        writeTool(File(dir, "xdg-open"), XDG_OPEN_SCRIPT)
        writeTool(File(dir, "bash"), BASH_SCRIPT)
        return dir
    }

    /**
     * The `opencode` command used by the terminal for authentication.
     *
     * It is a wrapper, not a copy: the installed binary is linked against musl and has to be
     * started through the runtime loader. The wrapper carries the same environment as the web
     * server, so `auth login` writes into the store the server will read.
     */
    private fun writeAuthWrapper(context: Context, arch: String, proxyPort: Int?): File {
        val dir = File(context.filesDir, "opencode/bin").apply { mkdirs() }
        val file = File(dir, "opencode")
        val home = home(context)
        val data = File(home, "data").apply { mkdirs() }
        val config = File(home, "config").apply { mkdirs() }
        val cache = File(home, "cache").apply { mkdirs() }
        val temp = tmp(context)
        val tools = prepareTools(context)
        val shellTools = ShellToolsRepo.workingPrefix(context.dataDir)
        val loader = OpenCodeRuntime.loader(context, arch)
        val libraries = OpenCodeRuntime.libraryPath(context)
        val binary = OpenCodeBinary.binaryFile(context)
        val ca = runCatching { OpenCodeCa.ensure(context).absolutePath }.getOrDefault("")
        val shellPaths = ShellEnvironment.paths(context)
        val javaHome = ShellEnvironment.javaHome(shellPaths)
        val gradleBin = ShellEnvironment.gradleBin(shellPaths)
        val path = listOf(
            tools.absolutePath,
            File(shellTools, "bin").absolutePath,
            javaHome?.let { File(it, "bin").absolutePath }.orEmpty(),
            gradleBin?.absolutePath.orEmpty(),
            "/system/bin",
            "/system/xbin",
        ).filter { it.isNotBlank() }.joinToString(":")
        val extraEnv = buildMap {
            javaHome?.let { put("JAVA_HOME", it.absolutePath) }
            ShellEnvironment.gradleHome(shellPaths)?.let { put("GRADLE_USER_HOME", it.absolutePath) }
            shellPaths.sdk.takeIf { it.isDirectory }?.let {
                put("ANDROID_HOME", it.absolutePath)
                put("ANDROID_SDK_ROOT", it.absolutePath)
            }
        }
        val content = authWrapperScript(
            temp = temp.absolutePath,
            home = home.absolutePath,
            data = data.absolutePath,
            config = config.absolutePath,
            cache = cache.absolutePath,
            path = path,
            loader = loader.absolutePath,
            libraries = libraries,
            binary = binary.absolutePath,
            caFile = ca,
            proxyPort = proxyPort,
            shellToolsPrefix = shellTools.absolutePath.takeIf {
                File(shellTools, "bin/sh").exists()
            },
            extraEnv = extraEnv,
        )
        if (!file.isFile || file.readText() != content) file.writeText(content)
        if (!file.setExecutable(true, false)) {
            error("Could not make the OpenCode auth command executable")
        }
        return file
    }

    private fun writeTool(file: File, content: String) {
        file.parentFile?.mkdirs()
        if (!file.isFile || file.readText() != content) {
            file.writeText(content)
        }
        if (!file.setExecutable(true, false)) {
            error("Could not make ${file.name} executable")
        }
    }

    /**
     * The port the server gets.
     *
     * AndroidIDE stays on the fixed port at all costs: before its server starts, its script
     * finds every process still listening on the port and kills it, and the launch aborts only
     * when the port cannot be brought free. The same is done here — the stale holders are
     * found through the kernel's own socket tables and are killed when they are this app's own
     * OpenCode servers — and only an unknown holder of the port, one the app has no right to
     * kill, makes the launch move to the next free port and say so.
     */
    private fun freePort(): PortChoice {
        val fixed = OpenCodeDefaults.PORT
        val notes = mutableListOf<OpenCodeLogLine>()

        val choice = if (!isPortBusy(fixed)) {
            PortChoice(fixed, fellBack = false)
        } else {
            val removed = clearStalePortHolders(fixed)
            removed.forEach { pid ->
                notes.add(
                    OpenCodeLogLine("Removed a server still holding port $fixed (PID $pid)"),
                )
            }
            if (!isPortBusy(fixed)) {
                PortChoice(fixed, fellBack = false, notes = notes)
            } else {
                val candidates = (fixed + 1)..(fixed + 20)
                val fallback = candidates.firstOrNull { !isPortBusy(it) }
                if (fallback != null) {
                    notes.add(
                        OpenCodeLogLine(
                            "Port $fixed is busy; using $fallback",
                            warning = true,
                        ),
                    )
                    PortChoice(fallback, fellBack = true, notes = notes)
                } else {
                    notes.add(
                        OpenCodeLogLine(
                            "Ports $fixed-" + (fixed + 20) +
                                " are busy; trying the fixed port",
                            warning = true,
                        ),
                    )
                    PortChoice(fixed, fellBack = false, exhausted = true, notes = notes)
                }
            }
        }
        choice.notes.forEach { serverLog?.appLine(it.text, it.warning) }
        return choice
    }

    private data class PortChoice(
        val port: Int,
        val fellBack: Boolean,
        val exhausted: Boolean = false,
        val notes: List<OpenCodeLogLine> = emptyList(),
    )

    /**
     * Brings [port] free the AndroidIDE way when a stale server still holds it: finds the
     * listeners through /proc, kills the app's own OpenCode ones against the same UID and
     * cmdline checks that keep every other process safe, and returns the ones it killed. A
     * port that was free, or is held by something else, is left exactly as found.
     */
    private fun clearStalePortHolders(port: Int): List<Int> {
        if (!isPortBusy(port)) return emptyList()
        return stalePortHolders(port).filter { killOrphanPid(it) }
    }

    /**
     * The processes still listening on [port], found in two steps — the way AndroidIDE's
     * script, running `ss`/`netstat` inside its container, does it: the kernel's
     * /proc/net tables give the port's LISTEN entries their socket inode numbers, and each
     * /proc/&lt;pid&gt;/fd link named `socket:[inode]` is the process holding one. Whether any
     * of them is killed stays the decision of [killOrphanPid], never of this matching.
     */
    private fun stalePortHolders(port: Int): List<Int> {
        val inodes = procNetListenInodes(readProcNetTable(PROC_NET_TCP), port) +
            procNetListenInodes(readProcNetTable(PROC_NET_TCP6), port)
        if (inodes.isEmpty()) return emptyList()
        return findInodePids(inodes).sorted()
    }

    /** The rows of a /proc/net table: the first row names the columns, the rest are sockets. */
    private fun readProcNetTable(path: String): List<String> {
        return runCatching { File(path).readText().lines().drop(1) }
            .getOrDefault(emptyList())
    }

    private fun isPortBusy(port: Int): Boolean {
        return try {
            ServerSocket(port).use { false }
        } catch (error: Throwable) {
            true
        }
    }

    private fun clearModelCache(context: Context): Boolean {
        val cache = File(home(context), "cache/opencode/models.json")
        return cache.isFile && cache.delete()
    }

    /**
     * Appends a line to the log, keeping the newest [MAX_LOG_LINES] so it cannot grow forever.
     * The same line goes to the run's log file on disk, where no cap applies.
     */
    private fun log(text: String, warning: Boolean = false) {
        if (text.isBlank()) return
        serverLog?.appLine(text, warning)
        update { status ->
            val lines = status.log + OpenCodeLogLine(text, warning)
            status.copy(
                log = if (lines.size > MAX_LOG_LINES) lines.takeLast(MAX_LOG_LINES) else lines,
            )
        }
    }

    private fun update(block: (OpenCodeStatus) -> OpenCodeStatus) {
        if (stopping) return
        state.value = block(state.value)
    }

    private const val RETRY_SECONDS = 3
    private const val START_TIMEOUT_MS = 120_000L
    private const val MAX_LOG_LINES = 400
    private const val PROC_NET_TCP = "/proc/net/tcp"
    private const val PROC_NET_TCP6 = "/proc/net/tcp6"

    private val XDG_OPEN_SCRIPT = """
        #!/system/bin/sh
        # Android has no desktop browser for OpenCode's web command to open.
        exit 0
    """.trimIndent() + "\n"

    private val BASH_SCRIPT = openCodeBashScript()
}

/**
 * The bash shim OpenCode's shell tool runs.
 *
 * The optional Termux pack needs its prefix and shared libraries when a shell command
 * uses it. They are exported here, in the command's own environment, so the OpenCode
 * process itself is not given Android libraries while it is starting.
 */
internal fun openCodeBashScript(): String = """
    #!/system/bin/sh
    # OpenCode's shell tool asks for bash; Android provides sh.
    SHELL_TOOLS="${'$'}CLOSECODE_SHELL_TOOLS"
    if [ -n "${'$'}SHELL_TOOLS" ] && [ -x "${'$'}SHELL_TOOLS/bin/sh" ]; then
      export PREFIX="${'$'}SHELL_TOOLS"
      export TERMUX_PREFIX="${'$'}SHELL_TOOLS"
      export PATH="${'$'}SHELL_TOOLS/bin:${'$'}{PATH:-/system/bin:/system/xbin}"
      export LD_LIBRARY_PATH="${'$'}SHELL_TOOLS/lib${'$'}{LD_LIBRARY_PATH:+:${'$'}LD_LIBRARY_PATH}"
      export TMPDIR="${'$'}SHELL_TOOLS/tmp"
      export SHELL="${'$'}SHELL_TOOLS/bin/sh"
      mkdir -p "${'$'}TMPDIR" 2>/dev/null
    fi
    if [ "${'$'}1" = "-lc" ] && [ -n "${'$'}2" ]; then
      shift
      exec /system/bin/sh -c "${'$'}1"
    fi
    if [ "${'$'}1" = "-l" ] && [ "${'$'}2" = "-c" ] && [ -n "${'$'}3" ]; then
      shift 2
      exec /system/bin/sh -c "${'$'}1"
    fi
    exec /system/bin/sh "${'$'}@"
""".trimIndent() + "\n"

internal fun isOpenCodeServerCommandLine(commandLine: String): Boolean {
    val text = commandLine.replace('\u0000', ' ')
    if (!text.contains("opencode")) return false
    return Regex("(^|\\s)(web|serve)(\\s|$)").containsMatchIn(text)
}

/**
 * The socket inode numbers of the LISTEN entries for [port] in /proc/net/{tcp,tcp6} rows.
 *
 * The kernel's rows look like this:
 *
 * `   0: 0100007F:1002 00000000:0000 0A 00000000:00000000 … 48556 1 …`
 *
 * The third field is `0A` when the socket listens (the IPv4 and IPv6 tables write it the
 * same), the local address carries the port after its colon as hexadecimal, and the tenth
 * column is the socket's inode. The parse is deliberately loose about the columns the kernel
 * may grow or the table's header row: anything that is not a LISTEN row for the port is
 * ignored.
 */
internal fun procNetListenInodes(rows: List<String>, port: Int): Set<String> {
    val wanted = String.format(Locale.US, "%04X", port)
    val inodes = linkedSetOf<String>()
    for (row in rows) {
        val fields = row.trim().split(Regex("\\s+"))
        if (fields.size < 10) continue
        if (fields[3] != "0A") continue
        val localPort = fields[1].substringAfterLast(':')
        if (!localPort.equals(wanted, ignoreCase = true)) continue
        fields[9].toLongOrNull()?.let { inodes.add(it.toString()) }
    }
    return inodes
}

/**
 * The processes that own one of [inodes] as an open socket, matched through /proc's
 * per-process file descriptors: a link whose target reads `socket:[<inode>]` names the
 * process holding that socket. PIDs that cannot be read — protected processes of other apps
 * — are skipped, never guessed.
 */
internal fun findInodePids(inodes: Set<String>): Set<Int> {
    if (inodes.isEmpty()) return emptySet()
    val pids = mutableSetOf<Int>()
    val myPid = android.os.Process.myPid()
    File("/proc").listFiles()?.forEach { entry ->
        val pid = entry.name.toIntOrNull() ?: return@forEach
        if (pid == myPid) return@forEach
        val fdDir = File(entry, "fd")
        val descriptors = runCatching { fdDir.list() }.getOrNull() ?: return@forEach
        for (descriptor in descriptors) {
            val target = runCatching {
                Files.readSymbolicLink(File(fdDir, descriptor).toPath()).toString()
            }.getOrNull() ?: continue
            val inode = target.substringAfter("socket:[", "").removeSuffix("]")
            if (inode.isNotEmpty() && inode in inodes) {
                pids.add(pid)
                break
            }
        }
    }
    return pids
}

/**
 * The shell program the terminal runs for `opencode auth login`.
 *
 * It is kept separate from the file write so the exact environment can be checked by a unit
 * test: the login has to read and write the same HOME and XDG directories as the web server, or
 * the credentials it creates are invisible to the page that needs them.
 */
internal fun authWrapperScript(
    temp: String,
    home: String,
    data: String,
    config: String,
    cache: String,
    path: String,
    loader: String,
    libraries: String,
    binary: String,
    caFile: String = "",
    proxyPort: Int? = null,
    shellToolsPrefix: String? = null,
    extraEnv: Map<String, String> = emptyMap(),
): String = buildString {
    appendLine("#!/system/bin/sh")
    appendLine("# Same environment as the web server, so auth lands in the same store.")
    appendLine("export TMPDIR=${quoteShell(temp)}")
    appendLine("export HOME=${quoteShell(home)}")
    appendLine("export XDG_DATA_HOME=${quoteShell(data)}")
    appendLine("export XDG_CONFIG_HOME=${quoteShell(config)}")
    appendLine("export XDG_CACHE_HOME=${quoteShell(cache)}")
    appendLine("export BROWSER=/system/bin/true")
    appendLine("export PATH=${quoteShell(path)}")
    if (shellToolsPrefix != null) {
        appendLine("export CLOSECODE_SHELL_TOOLS=${quoteShell(shellToolsPrefix)}")
        appendLine("export PREFIX=${quoteShell(shellToolsPrefix)}")
        appendLine("export TERMUX_PREFIX=${quoteShell(shellToolsPrefix)}")
    }
    appendLine("export SHELL=/system/bin/sh")
    appendLine("export TERM=xterm-256color")
    if (caFile.isNotBlank()) {
        OpenCodeCa.environment(caFile).toSortedMap().forEach { (key, value) ->
            appendLine("export $key=${quoteShell(value)}")
        }
    }
    if (proxyPort != null) {
        OpenCodeProxy.environment(proxyPort).toSortedMap().forEach { (key, value) ->
            appendLine("export $key=${quoteShell(value)}")
        }
    }
    extraEnv.toSortedMap().forEach { (key, value) ->
        appendLine("export $key=${quoteShell(value)}")
    }
    appendLine(
        "exec ${quoteShell(loader)} " +
            "--library-path ${quoteShell(libraries)} " +
            "${quoteShell(binary)} \"\$@\"",
    )
}

/** A single-quoted shell argument, safe for a path with spaces in it. */
private fun quoteShell(value: String): String =
    "'" + value.replace("'", "'\\''") + "'"
