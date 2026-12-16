package org.dogcentral.droidport

import android.os.IBinder
import android.util.Log
import kotlin.system.exitProcess

// Runs under Shizuku. No network, input injection, or caller-supplied commands.
class PanelService : IPanel.Stub(), IBinder.DeathRecipient {
    private var owner: IBinder? = null

    // Only the Shizuku app_process user service loads system_server natives.
    // A normal application process targeting SDK 36 cannot use this API.
    @android.annotation.SuppressLint("BlockedPrivateApi")
    private fun loadDisplayLibrary(control: Class<*>) {
        val uid = android.os.Process.myUid()
        check(uid == 2000 || uid == 0)
        Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java).apply {
            isAccessible = true
            invoke(Runtime.getRuntime(), control, "android_servers")
        }
    }

    // Keep DisplayManager's logical display interactive for AccessibilityService.
    // Android 14+ exposes the physical display token through system_server classes.
    private val physical by lazy {
        val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
        val string = String::class.java
        val loader = factory.getDeclaredMethod("createClassLoader", string, string, string,
            ClassLoader::class.java, Integer.TYPE, java.lang.Boolean.TYPE, string)
            .invoke(null, checkNotNull(System.getenv("SYSTEMSERVERCLASSPATH")), null, null,
                ClassLoader.getSystemClassLoader(), 0, true, null) as ClassLoader
        val control = loader.loadClass("com.android.server.display.DisplayControl")
        loadDisplayLibrary(control)
        val ids = control.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
        // Avoid blanking an unrelated external display.
        control.getMethod("getPhysicalDisplayToken", java.lang.Long.TYPE)
            .invoke(null, ids.single()) as IBinder
    }
    private val setPower by lazy {
        Class.forName("android.view.SurfaceControl")
            .getMethod("setDisplayPowerMode", IBinder::class.java, Integer.TYPE)
    }
    internal fun supported() = physical.isBinderAlive && setPower.parameterCount == 2

    private fun display(mode: Int): Boolean = runCatching {
        setPower.invoke(null, physical, mode)
        true
    }.onFailure { Log.e("DroidPortPanel", "Physical display unavailable", it) }.getOrDefault(false)

    @Synchronized override fun blank(owner: IBinder): Boolean {
        if (this.owner != null || !runCatching { supported() }.getOrDefault(false)) return false
        owner.linkToDeath(this, 0)
        this.owner = owner
        if (display(0) && owner.isBinderAlive) return true
        restore()
        return false
    }

    @Synchronized override fun restore(): Boolean {
        val token = owner ?: return true
        if (!display(2)) return false
        this.owner = null
        runCatching { token.unlinkToDeath(this, 0) }
        return true
    }

    override fun binderDied() = destroy()
    override fun destroy() {
        restore()
        exitProcess(0)
    }
}
