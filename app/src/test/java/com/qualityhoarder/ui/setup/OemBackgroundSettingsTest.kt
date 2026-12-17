package com.qualityhoarder.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OemBackgroundSettingsTest {
    @Test fun xiaomiNeedsAutostart() {
        assertTrue(OemBackgroundSettings.needsHelp("Xiaomi"))
        assertEquals(
            SettingsScreenTarget("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            OemBackgroundSettings.targets("xiaomi").first(),
        )
    }

    @Test fun pixelNeedsNothing() = assertFalse(OemBackgroundSettings.needsHelp("Google"))

    @Test fun coversMajorMakers() = listOf("OPPO", "realme", "vivo", "OnePlus", "HUAWEI", "samsung", "Redmi", "POCO")
        .forEach { assertTrue(it, OemBackgroundSettings.needsHelp(it)) }

    @Test fun unknownMakerHasNoTargets() {
        assertEquals(emptyList<SettingsScreenTarget>(), OemBackgroundSettings.targets("Google"))
        assertEquals(emptyList<SettingsScreenTarget>(), OemBackgroundSettings.targets(""))
    }

    @Test fun redmiAndPocoUseTheMiuiScreen() {
        val miui = SettingsScreenTarget("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        assertEquals(listOf(miui), OemBackgroundSettings.targets("Redmi"))
        assertEquals(listOf(miui), OemBackgroundSettings.targets("POCO"))
    }

    @Test fun oppoAndRealmeTryBothColorOsScreensInOrder() {
        val expected = listOf(
            SettingsScreenTarget("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            SettingsScreenTarget("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        )
        assertEquals(expected, OemBackgroundSettings.targets("OPPO"))
        assertEquals(expected, OemBackgroundSettings.targets("realme"))
    }

    @Test fun otherMakersExpandRelativeClassNames() {
        assertEquals(
            listOf(SettingsScreenTarget("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            OemBackgroundSettings.targets("vivo"),
        )
        assertEquals(
            listOf(SettingsScreenTarget("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")),
            OemBackgroundSettings.targets("OnePlus"),
        )
        val huawei = listOf(
            SettingsScreenTarget("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        )
        assertEquals(huawei, OemBackgroundSettings.targets("HUAWEI"))
        assertEquals(huawei, OemBackgroundSettings.targets("HONOR"))
        assertEquals(
            listOf(SettingsScreenTarget("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")),
            OemBackgroundSettings.targets("samsung"),
        )
    }

    @Test fun makerIsTrimmed() = assertTrue(OemBackgroundSettings.needsHelp(" Xiaomi "))
}
