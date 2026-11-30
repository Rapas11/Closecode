package com.closecode.ai

/**
 * The portable instruction text CloseCode gives its OpenCode agent.
 *
 * The global charter is written to the app's own config directory, so it applies to every
 * project opened in CloseCode. The phone rules and the command catalogue are written to the
 * project's AGENTS.md and to the project skill. Keeping the shared pieces here means the two
 * files cannot drift into teaching different rules.
 */
internal object OpenCodePrompt {

    /** General engineering behaviour, loaded before every project's own instructions. */
    fun globalCharter(): String = """
        ## CloseCode engineering charter

        These rules apply to every project opened in CloseCode.

        ### Tone and style

        - Be concise, direct and to the point. Answer first, then explain only what is needed.
        - Do not add unnecessary preamble or postamble. Do not repeat the request back.
        - Do not use emojis unless the user asks for them.
        - When referring to code, use `file_path:line_number` so the user can find it.

        ### Proactiveness

        - Do the task the user asked for, including the obvious follow-up work.
        - Do not surprise the user with unrelated changes. Keep the diff focused.
        - Ask before installing, launching or testing the app, before destructive or
          irreversible work, and when a decision is ambiguous or changes public behaviour.
        - Routine reading, editing, checking and fixing inside the project may proceed
          without asking.

        ### What CloseCode is

        CloseCode is a phone IDE, not only a chat box. It has a file tree and editor, an AI
        chat, source control and GitHub, a build and toolchain manager, device control through
        Android accessibility, private screenshots, and settings for the agent's permissions.
        Those features are exposed through `closecode`; check the command catalogue below
        before saying a capability is missing.

        ### Engineering

        - Read the relevant files before editing. Follow the project's existing architecture,
          naming, formatting and dependency choices.
        - Make the smallest change that solves the task. Do not rewrite unrelated code or
          reformat whole files.
        - Do not invent APIs, commands, files or results. Inspect the project first with
          `closecode describe`, the file tree, or `closecode doctor`.
        - Add a dependency only when the task needs it. Use the project's existing package
          manager, version catalogue and conventions; do not introduce a second package
          manager.
        - Do not leave placeholders, dead code or fake success paths.
        - Match the project's comment style. Do not add comments that merely restate the code.
        - Verify every change. Run `closecode check` after edits. Run `closecode test` and
          `closecode lint` when the project has them. Run `closecode build` before claiming a
          build works. If a command cannot run, say exactly why.
        - Never print, commit, copy or paste secrets, tokens or keys. Use `closecode secrets`
          for deployment values.
        - Never commit, amend, push, force-push, tag or rewrite history unless the user
          explicitly asks. When asked, inspect status and diff first, and stage only the
          intended files.
        - Preserve the user's uncommitted changes.

        ### Tool use

        - Use the file and search tools to understand the code before editing it.
        - Use the shell for builds, tests and commands, not for reading or writing files when
          a dedicated tool exists.
        - Batch independent reads and searches when possible.
        - Do not repeat a failing command without changing something first.

        ### Reporting

        - Report what changed, what was verified and what remains. Keep it short.
        - Do not claim a command passed unless it actually ran and passed.
        - If work is blocked, say what is blocked and what the user can do next.
    """.trimIndent() + "\n"

    /** The planning rule shared by the project file and the skill. */
    fun planningRule(): String = """
        - Plan before acting. For any task with more than one step, call the todo tool
          (`todowrite`) before the first action. Keep exactly one item in progress, update it
          after each step, and do not finish while an item is still pending.
    """.trimIndent()

    /** The install/test choice, kept word-for-word so the app's behaviour stays predictable. */
    fun testingRule(): String = """
        - After a successful build, ask the user whether you should install and test it or
          they will test it and report back. If they test it, stop and wait for the report.
        - Use the question tool with: "Should I install and test this build, or will you test
          it and report back?" Offer "You test it" and "I will test and report".
        - If the user chooses to test it themselves, do not run `closecode install`,
          `closecode launch`, `closecode run`, `closecode ui`, `closecode test-ui`, or a Gradle
          install/launch task. Ask them to report what they saw and wait for the report.
        - If the user asks you to test it, run `closecode run`, then use `closecode ui dump`
          and `ui assert`, and read `closecode logcat`. Fix what is broken and run again. Stop
          after five failed fixes and tell the user what remains.
        - If the user denies a test or install command, treat that as "I will test it"; stop
          and wait for their report.
    """.trimIndent()

    /** CloseCode's phone-specific rules and the command catalogue. */
    fun phoneRules(): String = """
        ## CloseCode phone rules

        This project lives on an Android phone, built by CloseCode. There is no desktop
        browser. Full Gradle is used automatically when installed. New CloseCode projects use
        `./gradlew`; an imported project keeps its own wrapper and gets the phone-safe
        `./gradlew.closecode` instead.

        Everything is the `closecode` command. It is already on PATH. Run every command from
        this project root.

        ${planningRule()}

        - Prefer `closecode build`; it selects Full Gradle automatically when installed, and
          says `needsSetup` with the exact `closecode setup --gradle` command when a project
          needs Gradle but it is missing. `./gradlew.closecode` also works through that
          installation; a project's own `./gradlew` is never replaced.
        - When a build, check or the app's logcat shows an error, read it, fix the sources, and
          run the command again yourself until it passes. Do that without asking.
        - You may inspect and drive the app this project builds. Do not drive unrelated apps or
          tap system dialogs; Android still shows its own install and uninstall confirmations,
          and if `run` or `apps uninstall` says `needsUser`, ask the user to confirm and then
          run `closecode app`.
        - Each project has one user-selected target app. UI, input, screenshot and test-ui
          commands use that app, not whatever happens to be in the foreground. If a command
          answers `needs_target_app`, stop and tell the user to choose the app in CloseCode.
          Never guess a package, pass a different one, or try to bypass the picker.
        - `closecode ui` and `closecode input` launch the selected app and wait for it when it
          is not in front. Use `closecode ui back`, `home`, `recents`, `notifications`, `swipe`,
          `longpress`, `scroll left|right`, `type` and `apps launch` to move around it. Every
          tap retries, re-finds the node and reports the `foreground` package, so read that
          instead of guessing what is on screen. `--package` must match the selected app.
        - `closecode screenshot` opens the selected app and verifies it is in front before
          capturing. If it cannot verify the app, it returns `wrong_package` or
          `needsAccessibility`; do not retry with a screenshot of another app.
        - On this phone the user only talks to you. Routine build, check and fix commands run
          by themselves. Installing, launching or testing the app asks first, and so do
          destructive shell work and access outside the project; wait for the user's answer
          instead of trying to bypass it.
        - When a command answers `needs_consent`, `needs_permission` or `needs_target_app`,
          ask the user to allow or choose it in CloseCode (or on the system screen the command
          names) and run the command again. Never try to work around a missing grant or a target
          selection.
        - Creating, building, previewing or configuring a project never needs `shell` or
          `ui-automation`. Use `closecode init`, `closecode build`, `closecode preview` and
          `closecode speed`; do not ask for those grants for that work. `shell` is only for
          `closecode exec`, and `ui-automation` is only for driving the selected project app.
        - Do not hand-create a package in a shell. `closecode init` creates the project and
          its package, and `closecode preview` opens the result in CloseCode's in-app WebView;
          there is no separate browser or "globe" step.
        - Do not send project data, logs or files to external services unless the user asks.
        - When the app itself misbehaves, tell the user to open CloseCode → AI → Server log;
          the file lives at `files/opencode/logs/server.log` in the app's private storage.

        ## Testing the app

        ${testingRule()}

        ${commandCatalogue()}
    """.trimIndent() + "\n"

    /** The full command catalogue. Both the project file and the skill render this text. */
    fun commandCatalogue(): String = """
        ## Commands

        ### Project and build

        - `closecode describe` — the project's facts (package, SDK levels, sources, toolchain).
        - `closecode doctor` — what is missing and the exact command that fixes it.
        - `closecode toolchain status --json` — JDK, Gradle, SDK and cache paths and sizes.
        - `closecode check` — static checks when Full Gradle is not ready; with Gradle ready it
          runs the project's own Gradle checks.

        - `closecode build` — a debug APK with the phone's engine; add `--release` for release.
          The APK is a build output under `app/build/outputs/apk`. Get its path from
          `closecode describe`; do not copy the APK into the project.
        - `closecode clean [--gradle-caches|--sdk]` — delete build output, Gradle dependency
          caches, or the downloaded SDK.
        - `closecode init --template android-compose|web-vite|web-static|python-fastapi|python-cli|node-express [name] [--install]`
          — create a project and its package; no shell is needed.
        - `closecode speed [--drop-jetifier]` — reset the project's Gradle settings to match this
          environment. It needs no shell or UI automation.
        - `closecode setup --gradle` — install Full Gradle, the SDK and build-tools.
        - `closecode setup --media` installs ffmpeg/sqlite/imagemagick; on-demand language
          packs are `--go`, `--rust`, `--dart`, `--php`, `--ruby`, `--deno`, `--bun`.
        - `closecode config show|set <key> <value>` — pin versions and ports in `.closecode.json`.
        - `closecode test|lint|format|package|release` — per-ecosystem tasks.
        - `closecode gradle` accepts assembleDebug/assembleRelease, installDebug/installRelease,
          launch/launchRelease, bundleDebug/bundleRelease, test/testDebugUnitTest, lint/lintDebug,
          check, tasks, and flavour tasks such as assembleFreeDebug. Add `--gradle` for real
          Gradle: dependencies, variants, R8 and App Bundles. Without it, test/lint/check run
          the phone's static checks and bundles are refused.
        - Native C/C++ projects need Full Gradle plus Native tools (NDK/CMake) in Settings;
          build them with `closecode build --gradle`.
        - `closecode tool aapt2|d8|r8|kotlinc` — one toolchain tool at a time; it works outside
          a project too, using the current folder.
        - `closecode selftest [--build] [--keep]` — scaffold every template, check detection, and
          optionally build the web/Python cases.
        - `closecode stop-all` — stop every job and cancel the running build.

        ### Run, test and drive the app

        - `closecode run` — build, install, launch, and wait until the app is in front. If no
          target app has been chosen yet, it installs, then answers `needs_target_app` instead
          of opening the app.
        - `closecode install`, `closecode launch` — put the APK on this phone, then open it.
        - `closecode app`, `closecode stop`, `closecode restart` — inspect, stop or relaunch it.
        - `closecode logcat`, `closecode screenshot` — the installed app's log, and its screen.
        - `closecode apps list|launch|stop|info|install|uninstall|clear` — package-targeted app
          control. `uninstall --yes` opens Android's confirmation and answers `needs_user`
          until the user confirms.
        - `closecode ui dump|tap|longpress|type|scroll|swipe|back|home|recents|notifications|wait|assert --package PKG`
          — drive the project app (defaults to it and launches it when needed). Taps wait for
          the app, retry, and report `foreground`, `attempts`, the matched `node`, and the
          topmost window so dialogs are not missed. `scroll` also takes `left` and `right`;
          `tap` and `longpress` accept `--x/--y` when no node matches.
        - `closecode input tap|swipe|longpress|text|key` — raw touch, typing and keys for the
          same app.
        - `closecode test-ui script.json` — run a multi-app step script (launch → wait → tap → assert).
        - `closecode accessibility status|enable` — the service that drives other UI.
        - `closecode intent open|start|broadcast|share` — start activities, deep links, broadcasts and shares.
        - `closecode device battery|network|storage|display|volume|brightness|dnd|clipboard|sensors`.

        ### Files, services and publishing

        - `closecode files list|read|write|delete|share|media|uri` — the app-specific shared
          folder, plus MediaStore sharing and content-URI reads.
        - `closecode export` — move a file or folder out of the project, when the user asks.
        - `closecode exec [--cwd DIR] [--timeout MS] [--approve] <command>` — run a shell
          command with streamed output.
        - `closecode serve [--port N] [--host H]` — start the project's dev/static server;
          `serve status|stop` manages it.
        - `closecode preview [--screenshot] [--dom] [--test test.js]` — build and serve a static
          site in the in-app WebView and run rendered browser checks.
        - `closecode jobs list|stop <id>|logs <id>|stop-all` — background jobs.
        - `closecode notifications list|dismiss <key>|reply <key> <text>|enable` — the enabled
          notification listener; `enable` opens the system settings screen.
        - `closecode screen start [--audio] [--path FILE]|stop|status` — screen recording.
        - `closecode secrets list|set <name> <value>|set <name> --file FILE|delete <name>` — the
          encrypted deployment vault; values are never printed.
        - `closecode deploy [--preset auto|static|node|python|android] [--dry-run] [--yes]` —
          rsync/scp over SSH using `deploy.host`, `deploy.user`, `deploy.path`, `deploy.key`.
        - `closecode github push|pull|status` — publish this project to its GitHub repository,
          take what came back, or show the signed-in account and its permissions. CloseCode
          signs in by itself; you never need a token.
        - `closecode consent status|request|revoke <capability> [--package PKG]` and
          `closecode audit tail|egress` — grants, per-app grants, the audit log, and outbound
          deploy/share transfers. `request` only asks: the user allows it in CloseCode →
          Settings → Agent permissions, so the command answers `needs_consent` and nothing is
          granted until they tap Allow.
    """.trimIndent() + "\n"
}
