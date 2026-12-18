package com.example.apkinspector.data.nativelib

/** A Java native method that a Java_* symbol implements. */
data class JniTarget(
    val classDescriptor: String,   // Lcom/example/Foo;
    val methodName: String,
    /** Parameter descriptors if the symbol is the overloaded form (…__ILjava_lang_String_2) */
    val parameterDescriptors: String?
) {
    val javaClassName: String get() = classDescriptor.removePrefix("L").removeSuffix(";").replace('/', '.')
}

/**
 * Decodes JNI symbol names (JNI spec, "Resolving Native Method Names"):
 *   Java_<mangled class>_<mangled method>[__<mangled signature>]
 *   _1 = '_'   _2 = ';'   _3 = '['   _0xxxx = unicode char   '_' = '/'
 */
object JniNames {

    fun decode(symbol: String): JniTarget? {
        if (!symbol.startsWith("Java_")) return null
        val body = symbol.removePrefix("Java_")

        val sigSplit = body.indexOf("__")
        val namePart = if (sigSplit >= 0) body.substring(0, sigSplit) else body
        val sigPart = if (sigSplit >= 0) body.substring(sigSplit + 2) else null

        val path = unmangle(namePart)
        val lastSlash = path.lastIndexOf('/')
        if (lastSlash <= 0) return null

        return JniTarget(
            classDescriptor = "L" + path.substring(0, lastSlash) + ";",
            methodName = path.substring(lastSlash + 1),
            parameterDescriptors = sigPart?.let { unmangle(it) }
        )
    }

    private fun unmangle(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '_' && i + 1 < s.length && s[i + 1] in '0'..'3') {
                when (s[i + 1]) {
                    '1' -> out.append('_')
                    '2' -> out.append(';')
                    '3' -> out.append('[')
                    '0' -> {
                        val hex = s.substring(i + 2, minOf(i + 6, s.length))
                        out.append(hex.toIntOrNull(16)?.toChar() ?: '?')
                        i += 4
                    }
                }
                i += 2
            } else {
                out.append(if (c == '_') '/' else c)
                i++
            }
        }
        return out.toString()
    }
}
