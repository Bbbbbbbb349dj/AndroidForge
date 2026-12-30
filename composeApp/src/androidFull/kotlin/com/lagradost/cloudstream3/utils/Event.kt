package com.lagradost.cloudstream3.utils

import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.features.cloudstream.NativeExtensionOwnership

/** CloudStream's small observer primitive, retained for plugin binary compatibility. */
class Event<T> {
    private val observers = mutableSetOf<(T) -> Unit>()
    val size: Int get() = synchronized(observers) { observers.size }

    operator fun plusAssign(observer: (T) -> Unit) {
        if (NativeExtensionOwnership.acceptsCallbacks(observer.javaClass.classLoader)) synchronized(observers) { observers.add(observer) }
    }

    operator fun minusAssign(observer: (T) -> Unit) {
        synchronized(observers) { observers.remove(observer) }
    }

    internal fun removeObserversFrom(loader: ClassLoader?) {
        if (loader == null) return
        synchronized(observers) { observers.removeAll { it.javaClass.classLoader === loader } }
    }

    operator fun invoke(value: T) {
        val snapshot = synchronized(observers) { observers.toList() }
        snapshot.forEach { observer ->
            if (!NativeExtensionOwnership.acceptsCallbacks(observer.javaClass.classLoader)) { synchronized(observers) { observers.remove(observer) }; return@forEach }
            try {
                observer(value)
            } catch (failure: Throwable) {
                if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                Observability.event("cloudstream", "native-event-failure", "WARN", code = failure.javaClass.simpleName)
            }
        }
    }
}

class EmptyEvent {
    private val observers = mutableSetOf<Runnable>()
    val size: Int get() = synchronized(observers) { observers.size }

    operator fun plusAssign(observer: Runnable) {
        if (NativeExtensionOwnership.acceptsCallbacks(observer.javaClass.classLoader)) synchronized(observers) { observers.add(observer) }
    }

    operator fun minusAssign(observer: Runnable) {
        synchronized(observers) { observers.remove(observer) }
    }

    operator fun invoke() {
        val snapshot = synchronized(observers) { observers.toList() }
        snapshot.forEach { observer ->
            if (!NativeExtensionOwnership.acceptsCallbacks(observer.javaClass.classLoader)) { synchronized(observers) { observers.remove(observer) }; return@forEach }
            try {
                observer.run()
            } catch (failure: Throwable) {
                if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                Observability.event("cloudstream", "native-event-failure", "WARN", code = failure.javaClass.simpleName)
            }
        }
    }
}
