package com.nuvio.app.features.player

/** Match the extractor's cause, never the formatted UI error or an unrelated network inflater. */
internal fun isMatroskaInflateFailure(cause: Throwable?): Boolean =
    generateSequence(cause) { it.cause }.take(8).any {
        it.message?.contains("Failed to inflate zlib-compressed Matroska sample", ignoreCase = true) == true
    }
