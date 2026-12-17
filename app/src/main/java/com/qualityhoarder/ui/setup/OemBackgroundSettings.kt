package com.qualityhoarder.ui.setup

/** An activity in another app's package, opened with an explicit component. */
data class SettingsScreenTarget(val pkg: String, val cls: String)

/**
 * Pure: which settings screens let the owner allow background running on phones whose makers
 * add their own background killer. The maker is `Build.MANUFACTURER`, matched in lowercase.
 */
object OemBackgroundSettings {
    private val miui = listOf(
        SettingsScreenTarget("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    )
    private val colorOs = listOf(
        SettingsScreenTarget("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        relative("com.coloros.safecenter", ".startupapp.StartupAppListActivity"),
    )
    private val vivo = listOf(relative("com.vivo.permissionmanager", ".activity.BgStartUpManagerActivity"))
    private val oneplus = listOf(relative("com.oneplus.security", ".chainlaunch.view.ChainLaunchAppListActivity"))
    private val huawei = listOf(relative("com.huawei.systemmanager", ".startupmgr.ui.StartupNormalAppListActivity"))
    private val samsung = listOf(
        SettingsScreenTarget("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
    )

    private val byMaker: Map<String, List<SettingsScreenTarget>> = mapOf(
        "xiaomi" to miui, "redmi" to miui, "poco" to miui,
        "oppo" to colorOs, "realme" to colorOs,
        "vivo" to vivo,
        "oneplus" to oneplus,
        "huawei" to huawei, "honor" to huawei,
        "samsung" to samsung,
    )

    fun needsHelp(manufacturer: String): Boolean = targets(manufacturer).isNotEmpty()

    /** The screens to try, in order. Empty when the maker adds no background killer we know of. */
    fun targets(manufacturer: String): List<SettingsScreenTarget> =
        byMaker[manufacturer.trim().lowercase()].orEmpty()

    private fun relative(pkg: String, cls: String) = SettingsScreenTarget(pkg, pkg + cls)
}
