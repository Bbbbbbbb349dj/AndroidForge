package com.nuvio.app.features.player

import androidx.media3.common.util.UriUtil
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** Rewrites addressing only; segment timelines, templates and ContentProtection stay engine-owned. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object NativeDashManifestRewriter {
    fun rewrite(bytes: ByteArray, manifestUrl: String, route: (String) -> String): ByteArray {
        // Android's DOM implementations expose different security-feature sets. Refuse DTD
        // declarations before parsing (including UTF-16/32 NUL padding) and deny resolution.
        val declarationScan = bytes.toString(Charsets.ISO_8859_1).replace("\u0000", "")
        if (Regex("""(?i)<!\s*(DOCTYPE|ENTITY)""").containsMatchIn(declarationScan)) throw IOException("DASH DTD/entity declarations are not allowed")
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw org.xml.sax.SAXException("External DASH entities are forbidden") }
        val document = builder.parse(ByteArrayInputStream(bytes))
        val root = document.documentElement
        if ((root.localName ?: root.tagName) != "MPD") throw IOException("Invalid DASH manifest root")
        fun children(parent: Element): List<Element> = buildList {
            val nodes = parent.childNodes
            for (index in 0 until nodes.length) (nodes.item(index) as? Element)?.let(::add)
        }
        fun absolute(value: String): Boolean = value.startsWith("http://", true) || value.startsWith("https://", true) || value.startsWith('/')
        fun routed(base: String, value: String): String {
            val resolved = UriUtil.resolve(base, value)
            return if (resolved.startsWith("http://", true) || resolved.startsWith("https://", true)) route(resolved) else value
        }
        fun walk(element: Element, base: String, depth: Int) {
            if (depth > 64) throw IOException("DASH manifest nesting exceeds safety limit")
            val elements = children(element)
            val bases = elements.filter { (it.localName ?: it.tagName) == "BaseURL" }
            // Relative descendants are resolved by the native DASH parser. Keep *all* BaseURL
            // alternatives, with inherited context for absolute URLs at deeper levels.
            val childBase = bases.firstOrNull()?.textContent?.trim()?.let { UriUtil.resolve(base, it) } ?: base
            bases.forEach {
                val value = it.textContent.trim()
                if (element === root || absolute(value)) it.textContent = routed(base, value)
            }
            val name = element.localName ?: element.tagName
            val addressingAttributes = when (name) {
                "SegmentTemplate" -> listOf("media", "initialization", "index", "bitstreamSwitching")
                "SegmentURL" -> listOf("media", "index")
                "Initialization", "RepresentationIndex", "BitstreamSwitching" -> listOf("sourceURL")
                else -> emptyList()
            }
            addressingAttributes.forEach { attribute ->
                val value = element.getAttribute(attribute)
                if (absolute(value)) element.setAttribute(attribute, routed(base, value))
            }
            // HTTP time synchronization and MPD relocation are also cancellable shared requests.
            if (name == "UTCTiming" && element.getAttribute("schemeIdUri").contains(":http-")) {
                val value = element.getAttribute("value")
                if (value.isNotBlank()) element.setAttribute("value", routed(base, value))
            }
            if (name in setOf("Location", "PatchLocation")) element.textContent = routed(base, element.textContent.trim())
            val xlink = "http://www.w3.org/1999/xlink"
            if (element.hasAttributeNS(xlink, "href")) {
                val href = element.getAttributeNS(xlink, "href")
                if (!href.startsWith("urn:")) element.setAttributeNS(xlink, "xlink:href", routed(base, href))
            }
            elements.filter { (it.localName ?: it.tagName) != "BaseURL" }.forEach { walk(it, childBase, depth + 1) }
        }
        walk(root, manifestUrl, 0)
        // An explicit root base is necessary when the MPD has no BaseURL at all. The route
        // preserves the remote directory, so $Number$/$Time$/format specifiers remain literal.
        if (children(root).none { (it.localName ?: it.tagName) == "BaseURL" }) {
            val base = document.createElementNS(root.namespaceURI, "BaseURL")
            base.textContent = route(UriUtil.resolve(manifestUrl, "."))
            root.insertBefore(base, root.firstChild)
        }
        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
        }
        // Enforce the expanded bound while serializing, not after allocating an unlimited buffer.
        val output = object : ByteArrayOutputStream() {
            override fun write(b: Int) { if (size() >= LIMIT) throw IOException("Expanded DASH manifest exceeds safety limit"); super.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) { if (len > LIMIT - size()) throw IOException("Expanded DASH manifest exceeds safety limit"); super.write(b, off, len) }
        }
        transformer.transform(DOMSource(document), StreamResult(output))
        return output.toByteArray()
    }
    private const val LIMIT = 8 * 1024 * 1024
}
