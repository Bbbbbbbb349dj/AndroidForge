package com.lagradost.cloudstream3

import com.lagradost.cloudstream3.utils.Event

/** Event-only host facade; navigation remains owned by Nuvio. */
class MainActivity {
    companion object {
        val afterPluginsLoadedEvent = Event<Boolean>()
        val mainPluginsLoadedEvent = Event<Boolean>()
        val afterRepositoryLoadedEvent = Event<Boolean>()
        val bookmarksUpdatedEvent = Event<Boolean>()
        val reloadHomeEvent = Event<Boolean>()
        val reloadLibraryEvent = Event<Boolean>()
        val reloadAccountEvent = Event<Boolean>()

        internal fun removePluginObservers(loader: ClassLoader?) {
            listOf(afterPluginsLoadedEvent, mainPluginsLoadedEvent, afterRepositoryLoadedEvent,
                bookmarksUpdatedEvent, reloadHomeEvent, reloadLibraryEvent, reloadAccountEvent)
                .forEach { it.removeObserversFrom(loader) }
        }
    }
}
