package jp.essential.app.feature.fastedit

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

internal object PhotoMetadataXmp {
    private const val XMP_KEYWORD = "XML:com.adobe.xmp"
    private const val XMP_LIMIT = 2 * 1024 * 1024
    private const val DC_NAMESPACE = "http://purl.org/dc/elements/1.1/"
    private const val RDF_NAMESPACE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
    private const val EXIF_NAMESPACE = "http://ns.adobe.com/exif/1.0/"
    private const val PHOTOSHOP_NAMESPACE = "http://ns.adobe.com/photoshop/1.0/"
    private val pngSignature = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)

    fun parse(packet: String?): PhotoMetadata? {
        if (packet.isNullOrBlank() || packet.length > XMP_LIMIT) return null
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isXIncludeAware = false }
                runCatching { isExpandEntityReferences = false }
            }
            val builder = factory.newDocumentBuilder().apply {
                setEntityResolver { _, _ -> InputSource(StringReader("")) }
            }
            val document = builder.parse(InputSource(StringReader(packet)))
            fun text(name: String): String = document.getElementsByTagNameNS(DC_NAMESPACE, name).item(0)
                ?.let { property ->
                    val values = (property as? Element)?.getElementsByTagNameNS(RDF_NAMESPACE, "li")
                    if (values != null && values.length > 0) {
                        (0 until values.length).mapNotNull { values.item(it) as? Element }
                            .firstOrNull { it.getAttributeNS(XMLConstants.XML_NS_URI, "lang") == "x-default" }
                            ?.textContent ?: values.item(0).textContent
                    } else property.textContent
                }?.take(2048).orEmpty()
            val keywordProperty = document.getElementsByTagNameNS(DC_NAMESPACE, "subject").item(0)
            val keywordNodes = (keywordProperty as? Element)?.getElementsByTagNameNS(RDF_NAMESPACE, "li")
            val keywords = if (keywordNodes == null) emptyList() else boundedKeywords((0 until keywordNodes.length)
                .mapNotNull { keywordNodes.item(it)?.textContent })
            fun nsText(ns: String, name: String): String =
                document.getElementsByTagNameNS(ns, name).item(0)?.textContent?.trim().orEmpty()
            val lat = nsText(EXIF_NAMESPACE, "GPSLatitude").toDoubleOrNull()?.takeIf { it.isFinite() && it in -90.0..90.0 }
            val lng = nsText(EXIF_NAMESPACE, "GPSLongitude").toDoubleOrNull()?.takeIf { it.isFinite() && it in -180.0..180.0 }
            val city = nsText(PHOTOSHOP_NAMESPACE, "City").take(256)
            PhotoMetadata(
                title = text("title").take(256),
                caption = text("description").take(2048),
                copyright = text("rights").take(256),
                keywords = keywords,
                latitude = lat,
                longitude = lng,
                locationName = city,
            ).takeUnless(PhotoMetadata::isEmpty)
        }.getOrNull()
    }

    fun fromXmpOrFallback(packet: String?, fallback: PhotoMetadata): PhotoMetadata? {
        val parsed = parse(packet) ?: PhotoMetadata()
        val combined = PhotoMetadata(
            title = parsed.title.ifBlank { fallback.title.take(256) },
            caption = parsed.caption.ifBlank { fallback.caption.take(2048) },
            copyright = parsed.copyright.ifBlank { fallback.copyright.take(256) },
            keywords = parsed.keywords.ifEmpty { fallback.keywords },
            latitude = parsed.latitude ?: fallback.latitude,
            longitude = parsed.longitude ?: fallback.longitude,
            locationName = parsed.locationName.ifBlank { fallback.locationName.take(256) },
        )
        return combined.takeUnless(PhotoMetadata::isEmpty)
    }

    fun packet(metadata: PhotoMetadata): String = buildString {
        append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>")
        append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"$RDF_NAMESPACE\">")
        append("<rdf:Description rdf:about=\"\" xmlns:dc=\"$DC_NAMESPACE\" xmlns:exif=\"$EXIF_NAMESPACE\" xmlns:photoshop=\"$PHOTOSHOP_NAMESPACE\">")
        append("<dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(escape(metadata.title)).append("</rdf:li></rdf:Alt></dc:title>")
        append("<dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(escape(metadata.caption)).append("</rdf:li></rdf:Alt></dc:description>")
        append("<dc:rights><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(escape(metadata.copyright)).append("</rdf:li></rdf:Alt></dc:rights>")
        append("<dc:subject><rdf:Bag>")
        metadata.keywords.forEach { append("<rdf:li>").append(escape(it)).append("</rdf:li>") }
        append("</rdf:Bag></dc:subject>")
        metadata.latitude?.let { append("<exif:GPSLatitude>").append(it.toString()).append("</exif:GPSLatitude>") }
        metadata.longitude?.let { append("<exif:GPSLongitude>").append(it.toString()).append("</exif:GPSLongitude>") }
        if (metadata.locationName.isNotBlank()) {
            append("<photoshop:City>").append(escape(metadata.locationName)).append("</photoshop:City>")
        }
        append("</rdf:Description></rdf:RDF></x:xmpmeta>")
        append("<?xpacket end=\"w\"?>")
    }

    fun embedInPng(file: File, metadata: PhotoMetadata) {
        if (metadata.isEmpty()) return
        val parent = requireNotNull(file.parentFile)
        val temporary = File.createTempFile("photo-xmp-", ".png", parent)
        try {
            FileInputStream(file).buffered().use { source ->
                DataInputStream(source).use { input ->
                    FileOutputStream(temporary).buffered().use { destination ->
                        DataOutputStream(destination).use { output ->
                            val signature = ByteArray(pngSignature.size)
                            input.readFully(signature)
                            require(signature.contentEquals(pngSignature)) { "PNGではありません" }
                            output.write(signature)
                            var firstChunk = true
                            var foundData = false
                            var foundEnd = false
                            while (!foundEnd) {
                                val length = input.readInt()
                                require(length >= 0 && length <= 512 * 1024 * 1024) { "PNG chunkのサイズが不正です" }
                                val type = ByteArray(4).also(input::readFully)
                                val typeName = String(type, StandardCharsets.US_ASCII)
                                require(!firstChunk || typeName == "IHDR") { "PNGの先頭chunkが不正です" }
                                firstChunk = false
                                if (typeName == "IDAT") foundData = true
                                require(typeName != "IEND" || length == 0) { "PNGの終端chunkが不正です" }
                                val crc = CRC32().apply { update(type) }
                                output.writeInt(length)
                                output.write(type)
                                val buffer = ByteArray(32 * 1024)
                                var remaining = length
                                while (remaining > 0) {
                                    val count = minOf(buffer.size, remaining)
                                    input.readFully(buffer, 0, count)
                                    crc.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                    remaining -= count
                                }
                                val expectedCrc = input.readInt().toLong() and 0xffffffffL
                                require(crc.value == expectedCrc) { "PNG chunkのCRCが一致しません" }
                                output.writeInt(expectedCrc.toInt())
                                if (typeName == "IHDR") writeXmpChunk(output, packet(metadata))
                                foundEnd = typeName == "IEND"
                            }
                            require(foundData && input.read() == -1) { "PNGのデータまたは終端が不正です" }
                        }
                    }
                }
            }
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    fun readPngPacket(file: File): String? = FileInputStream(file).buffered().use(::readPngPacket)

    fun readPngPacket(inputStream: java.io.InputStream): String? {
        val input = DataInputStream(BufferedInputStream(inputStream))
        val signature = ByteArray(pngSignature.size)
        input.readFully(signature)
        if (!signature.contentEquals(pngSignature)) return null
        while (true) {
            val length = input.readInt()
            if (length < 0 || length > 512 * 1024 * 1024) return null
            val type = ByteArray(4).also(input::readFully)
            if (String(type, StandardCharsets.US_ASCII) == "iTXt" && length <= XMP_LIMIT + 4096) {
                val data = ByteArray(length).also(input::readFully)
                val expectedCrc = input.readInt().toLong() and 0xffffffffL
                val actualCrc = CRC32().apply { update(type); update(data) }.value
                if (actualCrc != expectedCrc) return null
                readInternationalText(data)?.let { return it }
            } else {
                skipFully(input, length.toLong() + 4L)
            }
            if (String(type, StandardCharsets.US_ASCII) == "IEND") return null
        }
    }

    private fun readInternationalText(data: ByteArray): String? {
        var index = data.indexOf(0)
        if (index < 0) return null
        val keyword = String(data, 0, index, StandardCharsets.ISO_8859_1)
        if (keyword != XMP_KEYWORD || data.size < index + 5) return null
        index++
        if (data[index++].toInt() != 0) return null
        index++
        repeat(2) {
            while (index < data.size && data[index].toInt() != 0) index++
            if (index >= data.size) return null
            index++
        }
        return String(data, index, data.size - index, StandardCharsets.UTF_8).takeIf { it.length <= XMP_LIMIT }
    }

    private fun boundedKeywords(values: Iterable<String>): List<String> {
        val result = mutableListOf<String>()
        var remaining = 4096
        values.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().take(64).forEach { value ->
            if (remaining > 0) {
                val keyword = value.take(minOf(128, remaining))
                if (keyword.isNotEmpty()) {
                    result += keyword
                    remaining -= keyword.length
                }
            }
        }
        return result
    }

    private fun writeXmpChunk(output: DataOutputStream, packet: String) {
        val packetBytes = packet.toByteArray(StandardCharsets.UTF_8)
        val data = ByteArrayOutputStream(packetBytes.size + 40).apply {
            write(XMP_KEYWORD.toByteArray(StandardCharsets.ISO_8859_1))
            write(byteArrayOf(0, 0, 0, 0, 0))
            write(packetBytes)
        }.toByteArray()
        val type = "iTXt".toByteArray(StandardCharsets.US_ASCII)
        val crc = CRC32().apply { update(type); update(data) }
        output.writeInt(data.size)
        output.write(type)
        output.write(data)
        output.writeInt(crc.value.toInt())
    }

    private fun skipFully(input: DataInputStream, amount: Long) {
        var remaining = amount
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) remaining -= skipped else {
                if (input.read() == -1) throw java.io.EOFException()
                remaining--
            }
        }
    }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { character ->
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '\"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(character)
            }
        }
    }
}
