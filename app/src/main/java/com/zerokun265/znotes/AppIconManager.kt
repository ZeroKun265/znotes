package com.zerokun265.znotes

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.zerokun265.znotes.core.AppIconChoice

/**
 * Switches the active launcher icon via Android activity-alias components.
 */
object AppIconManager {

    private val aliases = mapOf(
        AppIconChoice.DEFAULT_BLUE to "com.zerokun265.znotes.LauncherBlue",
        AppIconChoice.MINIMAL_LIGHT to "com.zerokun265.znotes.LauncherLight",
        AppIconChoice.OLED_BLACK to "com.zerokun265.znotes.LauncherOled",
        AppIconChoice.WARM_PAPER to "com.zerokun265.znotes.LauncherAmber",
        AppIconChoice.EMERALD to "com.zerokun265.znotes.LauncherEmerald",
        AppIconChoice.PURPLE to "com.zerokun265.znotes.LauncherPurple",
        AppIconChoice.ROSE to "com.zerokun265.znotes.LauncherRose",
        AppIconChoice.TEAL to "com.zerokun265.znotes.LauncherTeal"
    )

    fun drawableFor(choice: AppIconChoice): Int = when (choice) {
        AppIconChoice.DEFAULT_BLUE -> R.drawable.ic_launcher_blue
        AppIconChoice.MINIMAL_LIGHT -> R.drawable.ic_launcher_light
        AppIconChoice.OLED_BLACK -> R.drawable.ic_launcher_oled
        AppIconChoice.WARM_PAPER -> R.drawable.ic_launcher_amber
        AppIconChoice.EMERALD -> R.drawable.ic_launcher_emerald
        AppIconChoice.PURPLE -> R.drawable.ic_launcher_purple
        AppIconChoice.ROSE -> R.drawable.ic_launcher_rose
        AppIconChoice.TEAL -> R.drawable.ic_launcher_teal
    }

    fun applyIcon(context: Context, chosen: AppIconChoice) {
        val pm = context.packageManager
        val pkg = context.packageName
        // Enable the target alias first so launcher always has an active entry.
        val targetClass = aliases[chosen] ?: aliases.getValue(AppIconChoice.DEFAULT_BLUE)
        pm.setComponentEnabledSetting(
            ComponentName(pkg, targetClass),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        aliases.forEach { (choice, cls) ->
            if (choice != chosen) {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, cls),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }
}
