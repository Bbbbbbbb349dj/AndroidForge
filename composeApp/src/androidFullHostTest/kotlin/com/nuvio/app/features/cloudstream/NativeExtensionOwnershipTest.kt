package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NativeExtensionOwnershipTest {
    @Test fun retirementCancelsTrackedHostJobAndRejectsLateCallbacks() {
        val loader = object : ClassLoader() {}
        NativeExtensionOwnership.register(loader, false)
        val job = Job()
        assertTrue(NativeExtensionOwnership.track(loader, job))
        assertTrue(NativeExtensionOwnership.acceptsCallbacks(loader))
        NativeExtensionOwnership.retire(loader)
        assertTrue(job.isCancelled)
        assertTrue(NativeExtensionOwnership.isRetired(loader))
        assertFalse(NativeExtensionOwnership.acceptsCallbacks(loader))
        val late = Job()
        assertFalse(NativeExtensionOwnership.track(loader, late))
        assertTrue(late.isCancelled)
    }
    @Test fun settingsOnlyCannotRegisterGlobalCallbacks() {
        val loader = object : ClassLoader() {}
        NativeExtensionOwnership.register(loader, true)
        assertFalse(NativeExtensionOwnership.acceptsCallbacks(loader))
        NativeExtensionOwnership.retire(loader)
    }
}
