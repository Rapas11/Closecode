package com.closecode.ui.settings

/**
 * One full-screen page that can sit on top of the Settings category.
 *
 * These used to be a dozen booleans with an early return each, which meant the shared Back
 * handler was never composed while a page was open and Back fell through to the editor. They
 * are a typed stack now: opening a page is a push, Back is a pop.
 */
internal sealed interface SettingsDestination {
    data object Developer : SettingsDestination
    data object SdkManager : SettingsDestination
    data object SigningKeys : SettingsDestination
    data object Credentials : SettingsDestination
    data object AgentPermissions : SettingsDestination
    data object OpenCodeAi : SettingsDestination
    data object StorageProjects : SettingsDestination
    data object SavedCommands : SettingsDestination
    data object ProviderKey : SettingsDestination
    data object BuildToolsSetup : SettingsDestination
    data object ShellTools : SettingsDestination
    data object OptionalPacks : SettingsDestination
    data object GradleTools : SettingsDestination
    data object NativeTools : SettingsDestination
    data object GitHubSignIn : SettingsDestination
    data object SavedSignIns : SettingsDestination

    /** One of the read-only text pages, keyed by the id the rows already use. */
    data class Info(val page: String) : SettingsDestination
}
