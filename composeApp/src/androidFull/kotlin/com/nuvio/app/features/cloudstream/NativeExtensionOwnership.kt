package com.nuvio.app.features.cloudstream

import dalvik.system.PathClassLoader
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlinx.coroutines.Job

/** Track host-owned jobs and callbacks only. Arbitrary third-party threads/global jobs
 * are not controllable; retired loaders cannot re-register events or native actions. */
internal object NativeExtensionOwnership {
    private class State(val restricted: Boolean, var retired: Boolean = false, val jobs: MutableSet<Job> = mutableSetOf())
    private val states = WeakHashMap<ClassLoader, State>()
    @Synchronized fun register(loader: ClassLoader, settingsOnly: Boolean) { states[loader] = State(settingsOnly) }
    @Synchronized fun isRetired(loader: ClassLoader?): Boolean = loader != null && states[loader]?.retired == true
    @Synchronized fun acceptsCallbacks(loader: ClassLoader?): Boolean = loader == null || (states[loader]?.let { !it.retired && !it.restricted } ?: true)
    fun track(loader: ClassLoader?, job: Job): Boolean {
        if (loader == null) return true
        val accepted = synchronized(this) {
            val state = states[loader] ?: return true
            if (state.retired || state.restricted || state.jobs.size >= 64 && job !in state.jobs) false else { state.jobs.add(job); true }
        }
        if (accepted) job.invokeOnCompletion { synchronized(this) { states[loader]?.jobs?.remove(job) } }
        else job.cancel()
        return accepted
    }
    fun retire(loader: ClassLoader?) {
        if (loader == null) return
        val jobs = synchronized(this) {
            val state = states[loader] ?: State(false).also { states[loader] = it }
            state.retired = true
            state.jobs.toList().also { state.jobs.clear() }
        }
        jobs.forEach { it.cancel() }
    }
}

/** Local DEX stays parent-first. Only a dependency explicitly requested by this
 * plugin and verified by the host may supply missing non-host classes. */
internal class NativeExtensionClassLoader(path: String, nativeLibs: String?, parent: ClassLoader) :
    PathClassLoader(path, nativeLibs, parent) {
    private val dependencies = mutableListOf<WeakReference<ClassLoader>>()
    @Synchronized fun addDependency(loader: ClassLoader?) {
        if (loader == null || loader === this || NativeExtensionOwnership.isRetired(loader)) return
        dependencies.removeAll { it.get() == null || NativeExtensionOwnership.isRetired(it.get()) }
        if (dependencies.size < 16 && dependencies.none { it.get() === loader }) dependencies.add(WeakReference(loader))
    }
    override fun findClass(name: String): Class<*> {
        try { return super.findClass(name) } catch (missing: ClassNotFoundException) {
            if (name.startsWith("java.") || name.startsWith("android.") || name.startsWith("androidx.") ||
                name.startsWith("kotlin.") || name.startsWith("com.lagradost.cloudstream3.")) throw missing
            val visiting = resolving.get() ?: mutableSetOf<ClassLoader>().also(resolving::set)
            if (!visiting.add(this)) throw missing
            try {
                val linked = synchronized(this) { dependencies.mapNotNull { it.get() } }
                for (dependency in linked) {
                    if (dependency in visiting || NativeExtensionOwnership.isRetired(dependency)) continue
                    try { return dependency.loadClass(name) } catch (_: ClassNotFoundException) { /* try next explicit dependency */ }
                }
                throw missing
            } finally {
                visiting.remove(this)
                if (visiting.isEmpty()) resolving.remove()
            }
        }
    }
    private companion object { val resolving = ThreadLocal<MutableSet<ClassLoader>>() }
}
