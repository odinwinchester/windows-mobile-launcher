package com.odinwinchester.windowshome

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.os.UserManager

internal const val LIMIAR_UPDATES_KEY = "limiar:updates"
internal const val LIMIAR_UPDATES_TITLE = "Atualizações"

data class InstalledApp(val key: String, val label: String, val component: ComponentName,
    val user: UserHandle, val icon: Drawable?)

class AppDrawer(private val context: Context, private val changed: () -> Unit) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = changed()
        override fun onPackageAdded(packageName: String, user: UserHandle) = changed()
        override fun onPackageChanged(packageName: String, user: UserHandle) = changed()
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed()
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed()
    }

    fun start() { launcher?.registerCallback(callback) }
    fun stop() { launcher?.unregisterCallback(callback) }

    fun read(): List<InstalledApp> {
        fun key(component: ComponentName, user: UserHandle) =
            "${users?.getSerialNumberForUser(user) ?: 0}|${component.flattenToShortString()}"
        val profiles = launcher?.profiles.orEmpty()
        val entries = profiles.flatMap { user ->
            runCatching { launcher?.getActivityList(null, user).orEmpty() }.getOrDefault(emptyList()).map {
                InstalledApp(key(it.componentName, user), it.label.toString(), it.componentName,
                    user, runCatching { it.getBadgedIcon(0) }.getOrNull())
            }
        }.toMutableList()
        val user = Process.myUserHandle()
        @Suppress("DEPRECATION")
        val local = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val known = entries.mapTo(mutableSetOf(), InstalledApp::key)
        for (info in local) {
            val component = ComponentName(info.activityInfo.packageName, info.activityInfo.name)
            val id = key(component, user)
            if (known.add(id)) entries.add(InstalledApp(id, info.loadLabel(context.packageManager).toString(),
                component, user, runCatching { info.loadIcon(context.packageManager) }.getOrNull()))
        }
        val updates = InstalledApp(LIMIAR_UPDATES_KEY, LIMIAR_UPDATES_TITLE,
            ComponentName(context, LauncherActivity::class.java), user, null)
        return AppSearch.filter(entries.filterNot { it.component.packageName == context.packageName } + updates,
            "", InstalledApp::label)
    }

    fun open(entry: InstalledApp): Boolean = runCatching {
        if (entry.user == Process.myUserHandle()) context.startActivity(Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER).setComponent(entry.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else launcher?.startMainActivity(entry.component, entry.user, null, null) ?: error("Perfil indisponível")
    }.isSuccess
}
