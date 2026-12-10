package com.closecode.ai

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app gives OpenCode its own grounded configuration file. It must exist after a first
 * server start, must keep a V2 file as it is, and must not depend on anything outside the
 * app's own storage.
 */
class OpenCodeConfigTest {

    private val configHome = Files.createTempDirectory("opencode-config").toFile()

    @Test
    fun theFileLivesWhereTheAppGroundsOpenCode() {
        assertEquals(File(configHome, "opencode/opencode.json"), OpenCodeConfig.file(configHome))
    }

    @Test
    fun theDefaultFileNamesTheSchemaAndOpensTheProject() {
        val json = OpenCodeAiConfig.read(OpenCodeConfig.file(configHome).apply {
            parentFile?.mkdirs()
            writeText(OpenCodeConfig.defaultJson())
        })!!

        assertEquals("https://opencode.ai/config.json", json.get("\u0024schema").asString)
        assertEquals("disable", json.get("update").asString)
        assertTrue(OpenCodeAiConfig.hasWildcardAllow(json))
        assertEquals(
            OpenCodeAiConfig.ASK,
            OpenCodeAiConfig.permission(json, "external_directory"),
        )
        assertFalse(OpenCodeConfig.defaultJson().contains("OPENCODE_ENABLE"))
        assertTrue(
            OpenCodeConfig.defaultJson().contains(
                "\"action\":\"shell\",\"resource\":\"rm *\",\"effect\":\"ask\"",
            ),
        )
    }

    @Test
    fun aFirstStartWritesTheFile() {
        assertNull(OpenCodeConfig.file(configHome).takeIf { it.isFile })

        val written = OpenCodeConfig.installOnce(configHome)

        assertNotNull(written)
        assertTrue(OpenCodeConfig.file(configHome).isFile)
        assertEquals(OpenCodeConfig.defaultJson(), written?.readText())
    }

    @Test
    fun aSecondStartNeverRewritesAV2File() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        val edited = OpenCodeConfig.defaultJson().replace("\"update\":\"disable\"", "\"update\":\"notify\"")
        file.writeText(edited)

        val written = OpenCodeConfig.installOnce(configHome)

        assertEquals(file, written)
        assertEquals(edited, file.readText())
    }

    @Test
    fun theBuild112StepCapsAndTitleSwitchAreRemoved() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        val stamp = File(
            OpenCodeConfig.directory(configHome),
            ".closecode-usage-policy-1",
        ).apply { writeText("") }
        file.writeText(
            """
            {
              "agents": {
                "build": { "steps": 20, "model": "x/y" },
                "plan": { "steps": 12 },
                "title": { "disabled": true },
                "other": { "steps": 3 }
              }
            }
            """.trimIndent(),
        )

        assertTrue(OpenCodeConfig.removeStepCaps(configHome))

        val agents = OpenCodeAiConfig.read(file)!!.getAsJsonObject("agents")
        assertFalse(agents.getAsJsonObject("build").has("steps"))
        assertEquals("x/y", agents.getAsJsonObject("build").get("model").asString)
        assertFalse(agents.getAsJsonObject("plan").has("steps"))
        assertFalse(agents.has("title"))
        assertTrue(agents.getAsJsonObject("other").has("steps"))
        assertFalse(stamp.isFile)
    }

    @Test
    fun theStepCapCleanupRunsOnceSoLaterSettingsStay() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        file.writeText("""{"agents":{"build":{"steps":20}}}""")
        assertTrue(OpenCodeConfig.removeStepCaps(configHome))

        file.writeText("""{"agents":{"build":{"steps":8}}}""")
        assertTrue(OpenCodeConfig.removeStepCaps(configHome))

        assertEquals(
            8,
            OpenCodeAiConfig.read(file)!!
                .getAsJsonObject("agents")
                .getAsJsonObject("build")
                .get("steps").asInt,
        )
    }

    @Test
    fun aTitleWithOtherSettingsKeepsThemWhenTheSwitchIsRemoved() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        file.writeText(
            """{"agents":{"title":{"disabled":true,"model":"x/y"}}}""",
        )

        assertTrue(OpenCodeConfig.removeStepCaps(configHome))

        val title = OpenCodeAiConfig.read(file)!!
            .getAsJsonObject("agents")
            .getAsJsonObject("title")
        assertFalse(title.has("disabled"))
        assertEquals("x/y", title.get("model").asString)
    }

    @Test
    fun aBlockedDirectoryWritesNothing() {
        val blockedHome = Files.createTempDirectory("opencode-blocked").toFile()
        val config = File(blockedHome, "config").apply {
            // A file where a directory must be: mkdirs() fails, and nothing is written.
            createNewFile()
        }

        val written = OpenCodeConfig.installOnce(config)

        assertNull(written)
        assertFalse(OpenCodeConfig.file(config).isFile)
    }

    @Test
    fun theDefaultShellPolicyAsksBeforeTestingTheApp() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        val json = OpenCodeAiConfig.read(file)!!

        assertTrue(OpenCodeAiConfig.hasRule(json, "shell", "*", OpenCodeAiConfig.ASK))
        assertTrue(
            OpenCodeAiConfig.hasRule(json, "shell", "./gradlew assemble*", OpenCodeAiConfig.ALLOW),
        )
        assertTrue(
            OpenCodeAiConfig.hasRule(json, "shell", "gradle assemble*", OpenCodeAiConfig.ALLOW),
        )
        for (command in listOf(
            "./gradlew install*",
            "./gradlew launch*",
            "./gradlew.phone install*",
            "./gradlew.phone launch*",
        )) {
            assertTrue(
                "should ask before [$command]",
                OpenCodeAiConfig.hasRule(json, "shell", command, OpenCodeAiConfig.ASK),
            )
        }
        assertTrue(
            OpenCodeAiConfig.hasRule(json, "shell", "gradle tasks*", OpenCodeAiConfig.ALLOW),
        )
        assertFalse(
            OpenCodeAiConfig.hasRule(json, "shell", "./gradlew install*", OpenCodeAiConfig.ALLOW),
        )
        assertTrue(OpenCodeAiConfig.hasRule(json, "shell", "sudo *", OpenCodeAiConfig.DENY))
    }

    @Test
    fun theShellMigrationReplacesTheOldOpenPolicy() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        file.writeText(
            """
            {
              "permissions": [
                {"action":"*","resource":"*","effect":"allow"},
                {"action":"external_directory","resource":"*","effect":"ask"},
                {"action":"shell","resource":"closecode build*","effect":"allow"},
                {"action":"shell","resource":"rm *","effect":"ask"},
                {"action":"shell","resource":"*","effect":"allow"}
              ]
            }
            """.trimIndent(),
        )

        assertTrue(OpenCodeConfig.ensureShellPolicy(configHome))
        assertTrue(OpenCodeConfig.shellPolicyStamp(configHome).isFile)

        val json = OpenCodeAiConfig.read(file)!!
        assertTrue(OpenCodeAiConfig.hasRule(json, "shell", "*", OpenCodeAiConfig.ASK))
        assertTrue(
            OpenCodeAiConfig.hasRule(json, "shell", "./gradlew assemble*", OpenCodeAiConfig.ALLOW),
        )
        assertTrue(
            OpenCodeAiConfig.hasRule(json, "shell", "./gradlew install*", OpenCodeAiConfig.ASK),
        )
        assertTrue(OpenCodeAiConfig.hasRule(json, "shell", "rm *", OpenCodeAiConfig.ASK))
        assertFalse(
            OpenCodeAiConfig.hasRule(json, "shell", "*", OpenCodeAiConfig.ALLOW),
        )
        assertFalse(
            OpenCodeAiConfig.hasRule(json, "shell", "closecode build*", OpenCodeAiConfig.ALLOW),
        )
        assertTrue(
            File(OpenCodeConfig.directory(configHome), "opencode.before-shell-policy.json").isFile,
        )
    }

    @Test
    fun theShellMigrationKeepsAUserDenyAfterTheNewBlock() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        file.writeText(
            """
            {
              "permissions": [
                {"action":"*","resource":"*","effect":"allow"},
                {"action":"shell","resource":"*","effect":"deny"}
              ]
            }
            """.trimIndent(),
        )

        assertTrue(OpenCodeConfig.ensureShellPolicy(configHome))

        val json = OpenCodeAiConfig.read(file)!!
        assertTrue(OpenCodeAiConfig.hasRule(json, "shell", "*", OpenCodeAiConfig.DENY))
        assertTrue(
            OpenCodeAiConfig.hasRule(json, "shell", "./gradlew assemble*", OpenCodeAiConfig.ALLOW),
        )
        val rules = json.getAsJsonArray("permissions")
        val deny = (0 until rules.size()).first {
            val rule = rules.get(it).asJsonObject
            rule.get("action").asString == "shell" &&
                rule.get("resource").asString == "*" &&
                rule.get("effect").asString == "deny"
        }
        val build = (0 until rules.size()).first {
            val rule = rules.get(it).asJsonObject
            rule.get("action").asString == "shell" &&
                rule.get("resource").asString == "./gradlew assemble*"
        }
        assertTrue("the user's deny must still win", deny > build)
    }

    @Test
    fun theShellMigrationRunsOnceAndLeavesLaterEdits() {
        OpenCodeConfig.installOnce(configHome)
        assertTrue(OpenCodeConfig.ensureShellPolicy(configHome))
        assertTrue(OpenCodeConfig.shellPolicyStamp(configHome).isFile)

        OpenCodeConfig.file(configHome).writeText("{ \"model\": \"x/y\" }")
        assertTrue(OpenCodeConfig.ensureShellPolicy(configHome))
        assertEquals("{ \"model\": \"x/y\" }", OpenCodeConfig.file(configHome).readText())
    }

    @Test
    fun aBrokenConfigIsNotStampedByTheShellPolicy() {
        OpenCodeConfig.installOnce(configHome)
        OpenCodeConfig.file(configHome).writeText("{ no json here")

        assertFalse(OpenCodeConfig.ensureShellPolicy(configHome))
        assertFalse(OpenCodeConfig.shellPolicyStamp(configHome).isFile)
    }

    @Test
    fun noConfigFileMeansNothingToDoForTheShellPolicy() {
        assertTrue(OpenCodeConfig.ensureShellPolicy(configHome))
        assertFalse(OpenCodeConfig.shellPolicyStamp(configHome).isFile)
    }

    @Test
    fun theDefaultFileAsksBeforeTheMcpTestTools() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        val json = OpenCodeAiConfig.read(file)!!

        for (action in listOf(
            "phone_install",
            "phone_launch",
            "phone_ui_dump",
            "phone_ui_assert",
            "phone_ui_tap",
            "phone_ui_longpress",
            "phone_ui_key",
            "phone_ui_swipe",
            "phone_ui_type",
            "phone_ui_scroll",
            "phone_ui_wait",
            "phone_screenshot",
        )) {
            assertTrue(
                "should ask before [$action]",
                OpenCodeAiConfig.hasRule(json, action, "*", OpenCodeAiConfig.ASK),
            )
        }
    }

    @Test
    fun theMcpRegistrationKeepsOtherServersAndUsesLoopback() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        val json = OpenCodeAiConfig.read(file)!!
        json.add("mcp", com.google.gson.JsonObject().apply {
            add("servers", com.google.gson.JsonObject().apply {
                add("other", com.google.gson.JsonObject().apply {
                    addProperty("type", "remote")
                    addProperty("url", "https://example.test/mcp")
                })
            })
        })
        assertTrue(OpenCodeAiConfig.save(file, json))

        assertTrue(OpenCodeConfig.installPhoneMcp(configHome, 4567, "secret"))

        val written = OpenCodeAiConfig.read(file)!!
        val servers = written.getAsJsonObject("mcp")
            .getAsJsonObject("servers")
        assertFalse(servers.has("closecode"))
        val server = servers.getAsJsonObject("phone")
        assertEquals("remote", server.get("type").asString)
        assertEquals("http://127.0.0.1:4567/mcp", server.get("url").asString)
        assertFalse(server.get("oauth").asBoolean)
        assertFalse(server.get("codemode").asBoolean)
        assertEquals(
            "Bearer secret",
            server.getAsJsonObject("headers").get("Authorization").asString,
        )
        assertTrue(
            written.getAsJsonObject("mcp")
                .getAsJsonObject("servers")
                .has("other"),
        )
    }

    @Test
    fun theMcpPolicyAddsAsksOnceAndKeepsUserRules() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        val json = OpenCodeAiConfig.read(file)!!
        val rules = json.getAsJsonArray("permissions")
        for (index in rules.size() - 1 downTo 0) {
            if (rules.get(index).asJsonObject.get("action").asString.startsWith("phone_")) {
                rules.remove(index)
            }
        }
        rules.add(com.google.gson.JsonObject().apply {
            addProperty("action", "phone_install")
            addProperty("resource", "*")
            addProperty("effect", "deny")
        })
        rules.add(com.google.gson.JsonObject().apply {
            addProperty("action", "closecode_run")
            addProperty("resource", "*")
            addProperty("effect", "allow")
        })
        assertTrue(OpenCodeAiConfig.save(file, json))

        assertTrue(OpenCodeConfig.ensureMcpPolicy(configHome))
        assertTrue(OpenCodeConfig.mcpPolicyStamp(configHome).isFile)

        val migrated = OpenCodeAiConfig.read(file)!!
        assertTrue(
            OpenCodeAiConfig.hasRule(migrated, "phone_install", "*", OpenCodeAiConfig.DENY),
        )
        assertTrue(
            OpenCodeAiConfig.hasRule(migrated, "phone_launch", "*", OpenCodeAiConfig.ASK),
        )
        assertFalse(
            OpenCodeAiConfig.hasRule(migrated, "closecode_run", "*", OpenCodeAiConfig.ALLOW),
        )
        val before = file.readText()
        assertTrue(OpenCodeConfig.ensureMcpPolicy(configHome))
        assertEquals(before, file.readText())
    }

    @Test
    fun aBrokenConfigIsNotStampedByTheMcpPolicy() {
        OpenCodeConfig.installOnce(configHome)
        OpenCodeConfig.file(configHome).writeText("{ no json here")

        assertFalse(OpenCodeConfig.ensureMcpPolicy(configHome))
        assertFalse(OpenCodeConfig.mcpPolicyStamp(configHome).isFile)
    }

    @Test
    fun theWebSearchFlagsAreNamedForTheHostedProviders() {
        assertEquals("OPENCODE_ENABLE_EXA", OpenCodeConfig.WEB_SEARCH_FLAG)
        assertEquals("OPENCODE_ENABLE_PARALLEL", OpenCodeConfig.WEB_SEARCH_FALLBACK_FLAG)
    }

    @Test
    fun aConfigFromV1IsBackedUpAndGainsTheV2Rules() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        file.writeText(
            "{\n" +
                "  \"${'$'}schema\": \"https://opencode.ai/config.json\",\n" +
                "  \"model\": \"x/y\",\n" +
                "  \"permission\": { \"bash\": \"ask\" }\n" +
                "}\n",
        )

        assertTrue(OpenCodeConfig.installOnce(configHome)!!.isFile)

        val json = OpenCodeAiConfig.read(file)!!
        assertTrue(OpenCodeAiConfig.hasWildcardAllow(json))
        assertEquals("x/y", json.get("model").asString)
        assertFalse(json.has("permission"))
        assertEquals("ask", OpenCodeAiConfig.permission(json, "shell"))
        val backup = File(OpenCodeConfig.directory(configHome), "opencode.v1-backup.json")
        assertTrue(backup.isFile)
        assertTrue(backup.readText().contains("\"permission\""))
    }

    @Test
    fun aV1DenyIsCarriedIntoV2InsteadOfBeingOpened() {
        val file = OpenCodeConfig.installOnce(configHome)!!
        file.writeText(
            "{\n" +
                "  \"\${'$'}schema\": \"https://opencode.ai/config.json\",\n" +
                "  \"permission\": { \"edit\": \"deny\", \"bash\": \"ask\" }\n" +
                "}\n",
        )

        OpenCodeConfig.installOnce(configHome)

        val json = OpenCodeAiConfig.read(file)!!
        assertEquals(OpenCodeAiConfig.DENY, OpenCodeAiConfig.permission(json, "edit"))
        assertEquals(OpenCodeAiConfig.ASK, OpenCodeAiConfig.permission(json, "shell"))
        assertTrue(OpenCodeAiConfig.hasWildcardAllow(json))
    }

    @Test
    fun thePermissionUpgradeRunsOnlyOnce() {
        OpenCodeConfig.installOnce(configHome)
        assertTrue(OpenCodeConfig.ensureOpenToTheAgent(configHome))
        assertTrue(OpenCodeConfig.stamp(configHome).isFile)

        // A hand edit after the stamp is never overwritten by a later start.
        OpenCodeConfig.file(configHome).writeText("{ \"model\": \"x/y\" }")
        assertTrue(OpenCodeConfig.ensureOpenToTheAgent(configHome))
        assertEquals("{ \"model\": \"x/y\" }", OpenCodeConfig.file(configHome).readText())
    }

    @Test
    fun aV2FileWithoutAStampIsNotRewritten() {
        OpenCodeConfig.installOnce(configHome)
        val file = OpenCodeConfig.file(configHome)
        val original = file.readText()

        assertTrue(OpenCodeConfig.ensureOpenToTheAgent(configHome))

        assertEquals(original, file.readText())
        assertTrue(OpenCodeConfig.stamp(configHome).isFile)
    }

    @Test
    fun noConfigFileMeansNothingToDo() {
        assertTrue(OpenCodeConfig.ensureOpenToTheAgent(configHome))
        assertFalse(OpenCodeConfig.stamp(configHome).isFile)
    }

    @Test
    fun aBrokenConfigFileIsLeftAlone() {
        OpenCodeConfig.installOnce(configHome)
        val stampBefore = OpenCodeConfig.stamp(configHome)
        OpenCodeConfig.file(configHome).writeText("{ no json here")

        assertFalse(OpenCodeConfig.ensureOpenToTheAgent(configHome))
        assertFalse(stampBefore.isFile)
    }
}
