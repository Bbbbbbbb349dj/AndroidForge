package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.diagnostics.Observability

/** Report only bounded, host-package ABI symbols, never raw provider exception
 * messages (which can contain playback URLs, tokens or JSON episode payloads). */
internal object CloudStreamHostLinkage {
    private val descriptor = Regex("""L(com/lagradost/cloudstream3/[A-Za-z0-9_$/]+);""")
    private val qualified = Regex("""\bcom\.lagradost\.cloudstream3(?:\.[A-Za-z0-9_$]+)+""")
    private val slash = Regex("""\bcom/lagradost/cloudstream3(?:/[A-Za-z0-9_$]+)+""")

    data class Failure(val kind: String, val hostClass: String?) {
        val reason: String get() = if (hostClass == null) kind else "$kind.$hostClass"
    }

    fun classify(error: Throwable): Failure? {
        var current: Throwable? = error
        repeat(8) {
            val cause = current ?: return null
            val kind = when (cause) {
                is NoClassDefFoundError, is ClassNotFoundException -> "missing-host-class"
                is NoSuchMethodError -> "missing-host-method"
                is NoSuchFieldError -> "missing-host-field"
                is AbstractMethodError -> "missing-host-implementation"
                is IncompatibleClassChangeError -> "incompatible-host-class"
                is VerifyError -> "native-verification-error"
                else -> null
            }
            if (kind != null) {
                val message = cause.message.orEmpty().take(2048)
                val symbol = descriptor.find(message)?.groupValues?.get(1)?.replace('/', '.')
                    ?: qualified.find(message)?.value ?: slash.find(message)?.value?.replace('/', '.')
                // Diagnostic code accepts alphanumeric, underscore, dot and hyphen.
                val safeSymbol = symbol?.replace('$', '.')?.takeIf { it.length + kind.length < 100 }
                return Failure(if (symbol == null) kind.replace("-host-", "-native-") else kind, safeSymbol)
            }
            current = cause.cause?.takeUnless { it === cause }
        }
        return null
    }

    fun report(stage: String, error: Throwable) {
        classify(error)?.let { failure ->
            Observability.event("cloudstream", "native-abi-$stage", "WARN", code = failure.reason)
        }
    }
}
