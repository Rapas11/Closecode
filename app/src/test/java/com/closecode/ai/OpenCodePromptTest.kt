package com.closecode.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared prompt is the one place the general charter, the phone rules and the command
 * catalogue are written. These tests keep the portable engineering rules present and stop the
 * two generated files from teaching different command lists.
 */
class OpenCodePromptTest {

    @Test
    fun theCharterCarriesThePortableEngineeringRules() {
        val text = OpenCodePrompt.globalCharter()

        for (rule in listOf(
            "Read the relevant files before editing",
            "Make the smallest change",
            "Add a dependency only when the task needs it",
            "Run `closecode check` after edits",
            "Never print, commit, copy or paste secrets",
            "Never commit, amend, push, force-push",
            "file_path:line_number",
            "Report what changed, what was verified and what remains",
        )) {
            assertTrue("charter should contain [$rule]", text.contains(rule))
        }
    }

    @Test
    fun thePhoneRulesKeepTheInstallTestChoice() {
        val text = OpenCodePrompt.phoneRules()

        assertTrue(text.contains("Should I install and test this build"))
        assertTrue(text.contains("I will test and report"))
        assertTrue(text.contains("If the user denies a test or install command"))
        assertTrue(text.contains("`todowrite`"))
        assertTrue(text.contains("`./gradlew.closecode` also works"))
    }

    @Test
    fun theCatalogueIsComplete() {
        val text = OpenCodePrompt.commandCatalogue()

        for (command in listOf(
            "`closecode describe`",
            "`closecode check`",
            "`closecode build`",
            "`closecode run`",
            "`closecode ui dump|tap|longpress",
            "`closecode screenshot`",
            "`closecode gradle`",
            "`closecode exec",
            "`closecode files",
            "`closecode secrets",
            "`closecode deploy",
            "`closecode github",
            "`closecode consent status|request|revoke",
        )) {
            assertTrue("catalogue should contain [$command]", text.contains(command))
        }
    }

    @Test
    fun creatingPreviewingAndSpeedingUpNeedNoExtraGrants() {
        val rules = OpenCodePrompt.phoneRules()
        val catalogue = OpenCodePrompt.commandCatalogue()

        assertTrue(rules.contains("never needs `shell` or"))
        assertTrue(rules.contains("`shell` is only for"))
        assertTrue(rules.contains("`ui-automation` is only for"))
        assertTrue(rules.contains("no separate browser or \"globe\" step"))
        assertTrue(catalogue.contains("`closecode init"))
        assertTrue(catalogue.contains("`closecode speed"))
        assertTrue(catalogue.contains("`closecode preview"))
    }

    @Test
    fun theCatalogueTeachesRequestNotGrantForConsent() {
        val text = OpenCodePrompt.commandCatalogue()

        assertTrue(text.contains("`closecode consent status|request|revoke"))
        assertFalse(text.contains("`closecode consent status|grant|revoke"))
    }

    @Test
    fun theCatalogueHasNoExactDuplicateBullets() {
        val bullets = OpenCodePrompt.commandCatalogue()
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("- ") }
            .toList()

        val duplicates = bullets.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertTrue("duplicate catalogue bullets: $duplicates", duplicates.isEmpty())
    }

    @Test
    fun bothGeneratedFilesUseTheSameCatalogue() {
        val catalogue = OpenCodePrompt.commandCatalogue()

        assertTrue(OpenCodeAgentMd.section().contains(catalogue))
        assertTrue(OpenCodeSkill.script().contains(catalogue))
    }
}
