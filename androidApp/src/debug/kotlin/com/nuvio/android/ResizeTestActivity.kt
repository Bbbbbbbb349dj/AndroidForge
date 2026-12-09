package com.nuvio.android

import com.nuvio.app.MainActivity

/** Uses production initialization/config-change handling, but never replaces test-owned content with Home. */
class ResizeTestActivity : MainActivity() {
    override fun showContent() { contentReady = true }
}
