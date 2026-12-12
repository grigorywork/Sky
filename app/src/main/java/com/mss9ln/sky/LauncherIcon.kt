package com.mss9ln.sky

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.DrawableRes

internal enum class LauncherIcon(
    private val alias: String,
    val title: String,
    @DrawableRes val preview: Int,
) {
    EAGLE("LauncherEagle", "Орёл", R.mipmap.ic_launcher_eagle),
    BOOK("LauncherBook", "Горизонт", R.mipmap.ic_launcher_book);

    fun applyTo(context: Context) {
        val manager = context.packageManager
        val chosen = component(context)
        val other = (if (this == EAGLE) BOOK else EAGLE).component(context)
        val keepApp = PackageManager.DONT_KILL_APP
        val enable = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disable = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.setComponentEnabledSettings(
                listOf(
                    PackageManager.ComponentEnabledSetting(chosen, enable, keepApp),
                    PackageManager.ComponentEnabledSetting(other, disable, keepApp),
                ),
            )
        } else {
            val previous = manager.getComponentEnabledSetting(chosen)
            manager.setComponentEnabledSetting(chosen, enable, keepApp)
            try {
                manager.setComponentEnabledSetting(other, disable, keepApp)
            } catch (error: RuntimeException) {
                manager.setComponentEnabledSetting(chosen, previous, keepApp)
                throw error
            }
        }
    }

    private fun component(context: Context) = ComponentName(context, context.packageName + "." + alias)

    companion object {
        fun current(context: Context): LauncherIcon =
            if (context.packageManager.getComponentEnabledSetting(BOOK.component(context)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            ) BOOK else EAGLE
    }
}
