package com.closecode.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File

/**
 * The default OpenCode V2 configuration the app writes for the phone.
 *
 * OpenCode reads its configuration from `$XDG_CONFIG_HOME/opencode/opencode.json`, and the app
 * grounds that directory itself, so the file lives where the app can write and nothing on the
 * phone's storage is touched. The file is written once, only when it is missing: anything the
 * user or the AI settings page wrote before stays untouched.
 *
 * V2 uses a `permissions` ruleset instead of V1's `permission` map. The wildcard lets the agent
 * work without a permission dialog on a phone; folders outside the app and environment files are
 * still asked about. The V1 file is backed up beside it before it is rewritten.
 *
 * Web search is not in the file. The server is started with the hosted providers' environment
 * flag instead, which turns the `websearch`/`webfetch` tools on without an API key.
 */
object OpenCodeConfig {

    /** Turns OpenCode's hosted `websearch`/`webfetch` tools on for the server. */
    const val WEB_SEARCH_FLAG = "OPENCODE_ENABLE_EXA"

    /** The second hosted provider, kept as the app's own fallback for web search. */
    const val WEB_SEARCH_FALLBACK_FLAG = "OPENCODE_ENABLE_PARALLEL"

    fun directory(configHome: File): File = File(configHome, "opencode")

    fun file(configHome: File): File = File(directory(configHome), "opencode.json")

    /** Files that usually hold credentials, so reading or editing them asks first. */
    private val SECRET_PATTERNS = listOf(
        "**/*.pem",
        "**/*.key",
        "**/*.jks",
        "**/*.keystore",
        "**/*.p12",
        "**/id_rsa",
        "**/id_ed25519",
        "**/.ssh/*",
        "**/.gnupg/*",
        "**/credentials*",
        "**/secrets*",
    )

    /**
     * Shell commands that stay hands-free: routine project work and read-only inspection.
     *
     * Keep this list small. Anything not named here falls through to the broad shell ask, so
     * an unknown command is a prompt rather than a silent grant.
     */
    private val SAFE_SHELL = listOf(
        "closecode describe*",
        "closecode check*",
        "closecode build*",
        "closecode test*",
        "closecode lint*",
        "closecode format*",
        "closecode package*",
        "closecode release*",
        "closecode app",
        "closecode apps list*",
        "closecode apps info*",
        "closecode logcat*",
        "closecode doctor*",
        "closecode downloads*",
        "closecode jobs list*",
        "closecode jobs logs*",
        "closecode toolchain status*",
        "closecode tools status*",
        "closecode config show*",
        "closecode signing status*",
        "closecode github status*",
        "closecode consent status*",
        "closecode audit tail*",
        "closecode gradle assemble*",
        "closecode gradle test*",
        "closecode gradle lint*",
        "closecode gradle check*",
        "closecode gradle tasks*",
        "git status*",
        "git diff*",
        "git log*",
        "git show*",
        "git branch*",
        "git remote -v",
        "./gradlew --version",
        "./gradlew tasks*",
        "./gradlew assemble*",
        "./gradlew test*",
        "./gradlew lint*",
        "./gradlew check*",
    )

    /**
     * Installing, launching or driving the app is the point where the user decides who
     * tests the build. These rules come after the safe list, so they win.
     */
    private val TEST_APP_ASKS = listOf(
        "closecode install*",
        "closecode launch*",
        "closecode run*",
        "closecode restart*",
        "closecode ui*",
        "closecode input*",
        "closecode screenshot*",
        "closecode test-ui*",
        "closecode apps install*",
        "closecode apps uninstall*",
        "closecode apps launch*",
        "closecode apps clear*",
        "closecode gradle install*",
        "closecode gradle launch*",
        "./gradlew install*",
        "./gradlew uninstall*",
        "./gradlew launch*",
    )

    /**
     * MCP actions that install, launch or drive the app. OpenCode names a server tool
     * `<server>_<tool>`, so these match the `closecode` server's tool names.
     */
    private val MCP_TEST_APP_ASKS = listOf(
        "closecode_run",
        "closecode_install",
        "closecode_launch",
        "closecode_ui_dump",
        "closecode_ui_assert",
        "closecode_ui_tap",
        "closecode_ui_back",
        "closecode_ui_swipe",
        "closecode_ui_type",
        "closecode_ui_scroll",
        "closecode_ui_wait",
        "closecode_screenshot",
        "closecode_apps_launch",
    )

    /** Destructive or privileged shell work asks first. */
    private val DESTRUCTIVE_SHELL_ASKS = listOf(
        "rm *",
        "rmdir *",
        "shred *",
        "truncate *",
        "git clean *",
        "git reset *",
        "git push *",
        "find * -delete*",
        "chmod *",
        "chown *",
        "dd *",
        "mkfs*",
        "kill *",
        "pkill *",
        "killall *",
    )

    /** Privileged commands are refused, not asked. */
    private val SHELL_DENIES = listOf(
        "sudo *",
        "su *",
        "reboot *",
        "shutdown *",
    )

    /** The V2 default permissions, in the order the host POC accepted. */
    fun defaultPermissions(): JsonArray = JsonArray().apply {
        add(rule("*", "*", "allow"))
        add(rule("external_directory", "*", "ask"))
        add(rule("read", "*.env", "ask"))
        add(rule("read", "*.env.*", "ask"))
        add(rule("read", "**/.env", "ask"))
        add(rule("read", "**/.env.*", "ask"))
        add(rule("read", "**/.env.example", "allow"))
        for (pattern in SECRET_PATTERNS) {
            add(rule("read", pattern, "ask"))
            add(rule("edit", pattern, "ask"))
        }
        addShellPolicy()
        for (action in MCP_TEST_APP_ASKS) add(rule(action, "*", "ask"))
    }

    /** The default file as OpenCode V2 accepts it. */
    fun defaultJson(): String = JsonObject().apply {
        addProperty("\$schema", "https://opencode.ai/config.json")
        addProperty("update", "disable")
        add("permissions", defaultPermissions())
    }.toString() + "\n"

    /**
     * Registers the app's own MCP endpoint. The port and bearer token change on every app
     * start, so this is written before each OpenCode launch; every other MCP server is kept.
     */
    fun installMcp(configHome: File, port: Int, token: String): Boolean {
        val file = file(configHome)
        val json = OpenCodeAiConfig.read(file) ?: return false
        val mcp = json.get("mcp") as? JsonObject ?: JsonObject().also { json.add("mcp", it) }
        // V1 kept server names directly under mcp; do not leave a second closecode entry.
        mcp.remove("closecode")
        val servers = mcp.get("servers") as? JsonObject ?: JsonObject().also {
            mcp.add("servers", it)
        }
        servers.add("closecode", JsonObject().apply {
            addProperty("type", "remote")
            addProperty("url", "http://127.0.0.1:$port/mcp")
            addProperty("oauth", false)
            addProperty("codemode", false)
            add("headers", JsonObject().apply {
                addProperty("Authorization", "Bearer $token")
            })
        })
        return OpenCodeAiConfig.save(file, json)
    }

    /** The shell block, in matching order: broad ask, safe allow, app-test ask, deny. */
    private fun JsonArray.addShellPolicy() {
        add(rule("shell", "*", "ask"))
        for (resource in SAFE_SHELL) add(rule("shell", resource, "allow"))
        for (resource in TEST_APP_ASKS) add(rule("shell", resource, "ask"))
        for (resource in DESTRUCTIVE_SHELL_ASKS) add(rule("shell", resource, "ask"))
        for (resource in SHELL_DENIES) add(rule("shell", resource, "deny"))
    }

    /** Every rule the shell policy owns, so a migration can replace its own old rules. */
    private fun shellPolicyKeys(): Set<Triple<String, String, String>> = buildSet {
        add(Triple("shell", "*", "ask"))
        SAFE_SHELL.forEach { add(Triple("shell", it, "allow")) }
        TEST_APP_ASKS.forEach { add(Triple("shell", it, "ask")) }
        DESTRUCTIVE_SHELL_ASKS.forEach { add(Triple("shell", it, "ask")) }
        SHELL_DENIES.forEach { add(Triple("shell", it, "deny")) }
    }

    /**
     * Writes the default file when it is missing, and upgrades a V1 file in place.
     *
     * A V1 file is copied to `opencode.v1-backup.json` first. Its model and every key the app
     * does not own are kept; only the V1 `permission` map is replaced with V2 `permissions`.
     */
    fun installOnce(configHome: File): File? {
        val file = file(configHome)
        if (file.isFile) {
            migrateV1(configHome, file)
            return file
        }
        if (!ensureDirectory(directory(configHome))) return null
        return runCatching {
            file.writeText(defaultJson())
            file
        }.getOrNull()
    }

    /**
     * Fills the V2 permission rules into a config that predates them.
     *
     * Config files written before the hands-free build have no permissions at all, and OpenCode
     * would then ask the user to confirm everything — on a phone where the user only talks,
     * those asks are dead ends. This adds the default rules once and stamps it done, keeping
     * every other key; after the stamp, the AI settings page owns the rules and this never
     * touches them again.
     */
    fun ensureOpenToTheAgent(configHome: File): Boolean {
        val file = file(configHome)
        if (!file.isFile) return true
        migrateV1(configHome, file)
        if (stamp(configHome).isFile) return true
        val upgraded = ensurePermissions(file)
        return if (upgraded) {
            runCatching { stamp(configHome).createNewFile() }.isSuccess
        } else {
            false
        }
    }

    /** The one-time marker saying the permission upgrade ran, and owned by the user since. */
    fun stamp(configHome: File): File = File(directory(configHome), ".closecode-permissions")

    /**
     * The one-time marker for the shell policy that makes app testing ask first.
     *
     * The suffix is the policy version: bump it whenever a command is added to [SAFE_SHELL] or
     * [TEST_APP_ASKS], so an existing config gets the new rule even though its old marker
     * exists. The migration replaces only the rules this policy owns, so it is safe to re-run.
     */
    fun shellPolicyStamp(configHome: File): File =
        File(directory(configHome), ".closecode-shell-policy-2")

    /**
     * Replaces the old open shell with the ordered policy: routine build/check work stays
     * hands-free, installing or testing the app asks, destructive commands ask, and privileged
     * commands are denied.
     *
     * The user's own rules survive. Only rules this policy owns are replaced; a stricter
     * `shell * deny` stays after the block and still wins.
     */
    fun ensureShellPolicy(configHome: File): Boolean {
        val file = file(configHome)
        if (!file.isFile) return true
        if (shellPolicyStamp(configHome).isFile) return true
        val json = OpenCodeAiConfig.read(file) ?: return false
        val rules = json.getAsJsonArray("permissions") ?: return false
        val backup = File(directory(configHome), "opencode.before-shell-policy.json")
        if (!backup.isFile) runCatching { file.copyTo(backup, overwrite = false) }
        val managed = shellPolicyKeys()
        val next = JsonArray()
        var inserted = false
        for (index in 0 until rules.size()) {
            val rule = rules.get(index) as? JsonObject ?: continue
            val action = field(rule, "action")
            val resource = field(rule, "resource")
            val effect = field(rule, "effect")
            // The old wildcard shell allow is exactly what this migration removes.
            if (action == "shell" && resource == "*" && effect == "allow") continue
            if (managed.contains(Triple(action, resource, effect))) continue
            if (!inserted && action == "shell") {
                next.addShellPolicy()
                inserted = true
            }
            next.add(rule)
        }
        if (!inserted) next.addShellPolicy()
        json.add("permissions", next)
        val saved = OpenCodeAiConfig.save(file, json)
        return saved && runCatching { shellPolicyStamp(configHome).createNewFile() }.isSuccess
    }

    /**
     * The one-time marker for the MCP test-tool asks. Bump the suffix when [MCP_TEST_APP_ASKS]
     * gains a tool, so existing configs get the new ask instead of the wildcard allow.
     */
    fun mcpPolicyStamp(configHome: File): File =
        File(directory(configHome), ".closecode-mcp-policy-2")

    /**
     * Adds the asks for the MCP tools that install, launch or drive the app. A rule the user
     * already wrote for an action is left alone, even when it is stricter or looser.
     */
    fun ensureMcpPolicy(configHome: File): Boolean {
        val file = file(configHome)
        if (!file.isFile) return true
        if (mcpPolicyStamp(configHome).isFile) return true
        val json = OpenCodeAiConfig.read(file) ?: return false
        val rules = json.getAsJsonArray("permissions") ?: return false
        var changed = false
        for (action in MCP_TEST_APP_ASKS) {
            if (!hasAction(rules, action)) {
                rules.add(rule(action, "*", "ask"))
                changed = true
            }
        }
        if (changed && !OpenCodeAiConfig.save(file, json)) return false
        return runCatching { mcpPolicyStamp(configHome).createNewFile() }.isSuccess
    }

    /**
     * Removes the Build 112 experiment: per-request step caps and the disabled title agent.
     *
     * Build 112 wrote `agents.build.steps` and `agents.plan.steps` into the user's config.
     * Reverting the app cannot undo a file that is already on the phone, so every start cleans
     * it up. Only the fields that experiment added are touched; other agent settings stay.
     */
    fun removeStepCaps(configHome: File): Boolean {
        val stamp = File(directory(configHome), ".closecode-step-cap-cleanup-1")
        if (stamp.isFile) return true
        val file = file(configHome)
        if (!file.isFile) return true
        val json = OpenCodeAiConfig.read(file) ?: return false
        val agents = json.get("agents") as? JsonObject
        var changed = false
        if (agents != null) {
            for (id in listOf("build", "plan")) {
                val agent = agents.get(id) as? JsonObject ?: continue
                if (agent.remove("steps") != null) changed = true
            }
            val title = agents.get("title") as? JsonObject
            val titleDisabled = title?.get("disabled")?.let {
                runCatching { it.asBoolean }.getOrNull()
            } == true
            if (title != null && titleDisabled) {
                title.remove("disabled")
                changed = true
                if (title.size() == 0) agents.remove("title")
            }
            if (agents.size() == 0) {
                json.remove("agents")
                changed = true
            }
        }
        if (changed && !OpenCodeAiConfig.save(file, json)) return false
        runCatching {
            File(directory(configHome), ".closecode-usage-policy-1").delete()
        }
        return runCatching { stamp.createNewFile() }.isSuccess
    }

    private fun hasAction(rules: JsonArray, action: String): Boolean {
        for (index in 0 until rules.size()) {
            val rule = rules.get(index) as? JsonObject ?: continue
            if (field(rule, "action") == action) return true
        }
        return false
    }

    private fun field(json: JsonObject, name: String): String =
        runCatching { json.get(name)?.asString }.getOrNull().orEmpty()

    private fun migrateV1(configHome: File, file: File): Boolean {
        val json = OpenCodeAiConfig.read(file) ?: return false
        if (!json.has("permission")) return true
        val backup = File(directory(configHome), "opencode.v1-backup.json")
        if (!backup.isFile) runCatching { file.copyTo(backup, overwrite = false) }
        val v1 = json.get("permission") as? JsonObject
        json.remove("permission")
        val rules = json.getAsJsonArray("permissions") ?: defaultPermissions().also {
            json.add("permissions", it)
        }
        v1?.entrySet()?.forEach { (key, value) ->
            val action = v1Action(key) ?: return@forEach
            val effect = runCatching { value.asString }.getOrNull()
                ?.takeIf { it in OpenCodeAiConfig.ACTIONS }
                ?: return@forEach
            rules.add(rule(action, "*", effect))
        }
        if (!json.has("update")) json.addProperty("update", "disable")
        if (!json.has("\$schema")) json.addProperty("\$schema", "https://opencode.ai/config.json")
        return OpenCodeAiConfig.save(file, json)
    }

    /** V1's tool names mapped onto V2's actions; `doom_loop` has no V2 action. */
    private fun v1Action(key: String): String? = when (key) {
        "bash" -> "shell"
        "task" -> "subagent"
        "patch" -> "edit"
        "read", "edit", "glob", "grep", "shell", "subagent", "skill", "webfetch",
        "websearch", "external_directory" -> key
        else -> null
    }

    private fun ensurePermissions(file: File): Boolean {
        val json = OpenCodeAiConfig.read(file) ?: return false
        if (json.has("permissions")) return true
        json.add("permissions", defaultPermissions())
        if (!json.has("update")) json.addProperty("update", "disable")
        if (!json.has("\$schema")) json.addProperty("\$schema", "https://opencode.ai/config.json")
        return OpenCodeAiConfig.save(file, json)
    }

    private fun rule(action: String, resource: String, effect: String): JsonObject =
        JsonObject().apply {
            addProperty("action", action)
            addProperty("resource", resource)
            addProperty("effect", effect)
        }

    private fun ensureDirectory(directory: File): Boolean =
        directory.isDirectory || directory.mkdirs()
}
