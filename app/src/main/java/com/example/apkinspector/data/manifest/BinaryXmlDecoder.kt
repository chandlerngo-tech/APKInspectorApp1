package com.example.apkinspector.data.manifest

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes Android's compiled binary XML (AXML), the format AndroidManifest.xml
 * is stored in inside an APK, back into readable XML text.
 *
 * File layout: a sequence of chunks, each starting with
 *   u16 type, u16 headerSize, u32 chunkSize
 * Chunks used here: string pool, resource-id map, namespace start, element start/end, CDATA.
 */
class BinaryXmlDecoder {

    fun decode(bytes: ByteArray): String {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buf.remaining() >= 8 && buf.getShort(0).toInt() == RES_XML_TYPE) {
            "Not a binary XML file"
        }

        var strings: List<String> = emptyList()
        var resourceIds = IntArray(0)
        val namespaces = mutableListOf<Pair<String, String>>() // prefix to uri, pending for next element
        val prefixByUri = HashMap<String, String>()
        val out = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        var depth = 0

        var pos = buf.getShort(2).toInt() and 0xFFFF // skip the file header
        while (pos + 8 <= bytes.size) {
            val type = buf.getShort(pos).toInt() and 0xFFFF
            val headerSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize <= 0 || pos + chunkSize > bytes.size) break

            when (type) {
                RES_STRING_POOL_TYPE -> strings = readStringPool(buf, pos)

                RES_XML_RESOURCE_MAP_TYPE -> {
                    val count = (chunkSize - headerSize) / 4
                    resourceIds = IntArray(count) { buf.getInt(pos + headerSize + it * 4) }
                }

                RES_XML_START_NAMESPACE_TYPE -> {
                    val prefix = strings.getOrElse(buf.getInt(pos + 16)) { "" }
                    val uri = strings.getOrElse(buf.getInt(pos + 20)) { "" }
                    namespaces += prefix to uri
                    prefixByUri[uri] = prefix
                }

                RES_XML_START_ELEMENT_TYPE -> {
                    val ext = pos + headerSize
                    val name = strings.getOrElse(buf.getInt(ext + 4)) { "?" }
                    val attrStart = buf.getShort(ext + 8).toInt() and 0xFFFF
                    val attrSize = buf.getShort(ext + 10).toInt() and 0xFFFF
                    val attrCount = buf.getShort(ext + 12).toInt() and 0xFFFF

                    out.append("  ".repeat(depth)).append('<').append(name)
                    for ((prefix, uri) in namespaces) {
                        out.append(" xmlns:").append(prefix).append("=\"").append(uri).append('"')
                    }
                    namespaces.clear()

                    for (i in 0 until attrCount) {
                        val a = ext + attrStart + i * attrSize
                        val nsIndex = buf.getInt(a)
                        val nameIndex = buf.getInt(a + 4)
                        val rawIndex = buf.getInt(a + 8)
                        val dataType = buf.get(a + 15).toInt() and 0xFF
                        val data = buf.getInt(a + 16)

                        var attrName = strings.getOrElse(nameIndex) { "" }
                        if (attrName.isEmpty() && nameIndex in resourceIds.indices) {
                            // Obfuscated/stripped names: fall back to the android attribute id.
                            attrName = KNOWN_ATTRS[resourceIds[nameIndex]]
                                ?: "attr_0x%08x".format(resourceIds[nameIndex])
                        }
                        val prefix = if (nsIndex >= 0) {
                            prefixByUri[strings.getOrElse(nsIndex) { "" }]?.let { "$it:" } ?: ""
                        } else ""

                        val value = if (rawIndex >= 0) strings.getOrElse(rawIndex) { "" }
                        else formatValue(dataType, data, strings)

                        out.append("\n").append("  ".repeat(depth + 2))
                            .append(prefix).append(attrName).append("=\"")
                            .append(escape(value)).append('"')
                    }
                    out.append(">\n")
                    depth++
                }

                RES_XML_END_ELEMENT_TYPE -> {
                    depth = (depth - 1).coerceAtLeast(0)
                    val name = strings.getOrElse(buf.getInt(pos + headerSize + 4)) { "?" }
                    out.append("  ".repeat(depth)).append("</").append(name).append(">\n")
                }

                RES_XML_CDATA_TYPE -> {
                    val text = strings.getOrElse(buf.getInt(pos + headerSize)) { "" }
                    out.append("  ".repeat(depth)).append(escape(text)).append('\n')
                }
            }
            pos += chunkSize
        }
        return out.toString()
    }

    private fun readStringPool(buf: ByteBuffer, start: Int): List<String> {
        val headerSize = buf.getShort(start + 2).toInt() and 0xFFFF
        val count = buf.getInt(start + 8)
        val flags = buf.getInt(start + 16)
        val stringsStart = buf.getInt(start + 20)
        val utf8 = flags and UTF8_FLAG != 0

        return List(count) { i ->
            val offset = buf.getInt(start + headerSize + i * 4)
            val at = start + stringsStart + offset
            if (utf8) readUtf8(buf, at) else readUtf16(buf, at)
        }
    }

    private fun readUtf8(buf: ByteBuffer, at: Int): String {
        var p = at
        // UTF-16 length then UTF-8 byte length; each 1 byte, or 2 if the high bit is set.
        p += if (buf.get(p).toInt() and 0x80 != 0) 2 else 1
        var len = buf.get(p).toInt() and 0xFF
        if (len and 0x80 != 0) {
            len = ((len and 0x7F) shl 8) or (buf.get(p + 1).toInt() and 0xFF)
            p += 2
        } else p += 1
        val bytes = ByteArray(len) { buf.get(p + it) }
        return String(bytes, Charsets.UTF_8)
    }

    private fun readUtf16(buf: ByteBuffer, at: Int): String {
        var p = at
        var len = buf.getShort(p).toInt() and 0xFFFF
        if (len and 0x8000 != 0) {
            len = ((len and 0x7FFF) shl 16) or (buf.getShort(p + 2).toInt() and 0xFFFF)
            p += 4
        } else p += 2
        val chars = CharArray(len) { buf.getChar(p + it * 2) }
        return String(chars)
    }

    private fun formatValue(type: Int, data: Int, strings: List<String>): String = when (type) {
        TYPE_NULL -> ""
        TYPE_REFERENCE -> "@0x%08x".format(data)
        TYPE_ATTRIBUTE -> "?0x%08x".format(data)
        TYPE_STRING -> strings.getOrElse(data) { "" }
        TYPE_FLOAT -> java.lang.Float.intBitsToFloat(data).toString()
        TYPE_DIMENSION -> complexToString(data, DIMENSION_UNITS)
        TYPE_FRACTION -> complexToString(data, listOf("%", "%p"))
        TYPE_INT_HEX -> "0x%08x".format(data)
        TYPE_INT_BOOLEAN -> if (data != 0) "true" else "false"
        in TYPE_FIRST_COLOR..TYPE_LAST_COLOR -> "#%08x".format(data)
        else -> data.toString()
    }

    private fun complexToString(data: Int, units: List<String>): String {
        val mantissa = data shr 8
        val radixShift = intArrayOf(0, 7, 15, 23)[(data shr 4) and 0x3]
        val value = mantissa.toFloat() / (1 shl radixShift)
        return value.toString() + units.getOrElse(data and 0xF) { "" }
    }

    private fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    companion object {
        private const val RES_XML_TYPE = 0x0003
        private const val RES_STRING_POOL_TYPE = 0x0001
        private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
        private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
        private const val RES_XML_START_ELEMENT_TYPE = 0x0102
        private const val RES_XML_END_ELEMENT_TYPE = 0x0103
        private const val RES_XML_CDATA_TYPE = 0x0104
        private const val UTF8_FLAG = 0x100

        private const val TYPE_NULL = 0x00
        private const val TYPE_REFERENCE = 0x01
        private const val TYPE_ATTRIBUTE = 0x02
        private const val TYPE_STRING = 0x03
        private const val TYPE_FLOAT = 0x04
        private const val TYPE_DIMENSION = 0x05
        private const val TYPE_FRACTION = 0x06
        private const val TYPE_INT_HEX = 0x11
        private const val TYPE_INT_BOOLEAN = 0x12
        private const val TYPE_FIRST_COLOR = 0x1c
        private const val TYPE_LAST_COLOR = 0x1f
        private val DIMENSION_UNITS = listOf("px", "dp", "sp", "pt", "in", "mm")

        /** android.R.attr ids for names that shrinkers sometimes strip from the string pool. */
        private val KNOWN_ATTRS = mapOf(
            0x01010001 to "label", 0x01010002 to "icon", 0x01010003 to "name",
            0x01010006 to "permission", 0x01010010 to "exported", 0x01010018 to "authorities",
            0x01010024 to "value", 0x01010025 to "resource", 0x0101000f to "debuggable",
            0x01010280 to "allowBackup", 0x0101020c to "minSdkVersion",
            0x01010270 to "targetSdkVersion", 0x0101021b to "versionCode",
            0x0101021c to "versionName", 0x01010572 to "compileSdkVersion",
            0x01010573 to "compileSdkVersionCodename", 0x0101000e to "enabled",
            0x01010011 to "process", 0x0101001d to "theme", 0x0101022b to "required",
            0x010104ec to "usesCleartextTraffic", 0x01010527 to "networkSecurityConfig"
        )
    }
}
