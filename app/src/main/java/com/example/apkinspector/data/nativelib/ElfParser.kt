package com.example.apkinspector.data.nativelib

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ElfSection(
    val name: String,
    val typeName: String,
    val address: Long,
    val offset: Long,
    val size: Long,
    val flags: String
)

data class ElfSegment(val type: Int, val offset: Long, val vaddr: Long, val fileSize: Long, val memSize: Long, val flags: Int)

data class ElfSymbol(
    val name: String,
    val value: Long,
    val size: Long,
    val type: String,   // FUNC, OBJECT, …
    val bind: String,   // GLOBAL, WEAK, LOCAL
    val isDefined: Boolean,
    val fromDynamic: Boolean
) {
    val isFunction: Boolean get() = type == "FUNC" || type == "IFUNC"
}

/** A parsed ELF shared library (.so) from lib/<abi>/ in the APK. */
class ElfFile(
    val path: String,
    val is64Bit: Boolean,
    val isLittleEndian: Boolean,
    val machine: Int,
    val elfType: String,
    val entry: Long,
    val sections: List<ElfSection>,
    val segments: List<ElfSegment>,
    val symbols: List<ElfSymbol>,
    val neededLibraries: List<String>,
    val soname: String?,
    val bytes: ByteArray
) {
    val machineName: String = when (machine) {
        0x03 -> "x86"
        0x28 -> "ARM (32-bit)"
        0x3E -> "x86-64"
        0xB7 -> "AArch64 (ARM64)"
        0xF3 -> "RISC-V"
        else -> "machine 0x%x".format(machine)
    }
    val isArm64: Boolean get() = machine == 0xB7

    /** Functions other code can call (what the library offers). */
    val exportedFunctions: List<ElfSymbol> =
        symbols.filter { it.fromDynamic && it.isDefined && it.isFunction && it.bind != "LOCAL" }
            .distinctBy { it.name }.sortedBy { it.name }

    /** Symbols the library needs from other libraries (libc, liblog, …). */
    val importedSymbols: List<ElfSymbol> =
        symbols.filter { it.fromDynamic && !it.isDefined && it.name.isNotEmpty() }
            .distinctBy { it.name }.sortedBy { it.name }

    /** All defined functions with a name, including non-exported ones when .symtab survives. */
    val definedFunctions: List<ElfSymbol> =
        symbols.filter { it.isDefined && it.isFunction && it.name.isNotEmpty() && it.value != 0L }
            .distinctBy { it.name }.sortedBy { it.value }

    /** JNI entry points: statically registered Java_* functions and JNI_OnLoad. */
    val jniFunctions: List<ElfSymbol> =
        exportedFunctions.filter { it.name.startsWith("Java_") || it.name.startsWith("JNI_On") }

    /** Converts a virtual address to an offset in the file, using the PT_LOAD segments. */
    fun vaddrToOffset(vaddr: Long): Long? = segments
        .firstOrNull { it.type == PT_LOAD && vaddr >= it.vaddr && vaddr < it.vaddr + it.fileSize }
        ?.let { it.offset + (vaddr - it.vaddr) }

    fun symbolAt(vaddr: Long): ElfSymbol? = definedFunctions.firstOrNull { it.value == vaddr }

    companion object {
        const val PT_LOAD = 1
    }
}

/** Parses ELF32/ELF64 headers, sections, segments, symbol tables and DT_NEEDED entries. */
class ElfParser {

    fun parse(path: String, bytes: ByteArray): ElfFile {
        require(bytes.size >= 52 && bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()) { "Not an ELF file" }

        val is64 = bytes[4].toInt() == 2
        val little = bytes[5].toInt() != 2
        val buf = ByteBuffer.wrap(bytes).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)

        fun word(at: Long) = buf.getInt(at.toInt()).toLong() and 0xFFFFFFFFL
        fun half(at: Long) = buf.getShort(at.toInt()).toInt() and 0xFFFF
        fun addr(at: Long) = if (is64) buf.getLong(at.toInt()) else word(at)

        val type = half(16)
        val machine = half(18)
        val entry = addr(24)
        val phoff = if (is64) buf.getLong(32) else word(28)
        val shoff = if (is64) buf.getLong(40) else word(32)
        val phentsize = half(if (is64) 54 else 42)
        val phnum = half(if (is64) 56 else 44)
        val shentsize = half(if (is64) 58 else 46)
        val shnum = half(if (is64) 60 else 48)
        val shstrndx = half(if (is64) 62 else 50)

        fun inBounds(offset: Long, size: Long) = offset >= 0 && size >= 0 && offset + size <= bytes.size

        val segments = (0 until phnum).mapNotNull { i ->
            val p = phoff + i.toLong() * phentsize
            if (!inBounds(p, phentsize.toLong())) return@mapNotNull null
            if (is64) ElfSegment(buf.getInt(p.toInt()), buf.getLong((p + 8).toInt()), buf.getLong((p + 16).toInt()),
                buf.getLong((p + 32).toInt()), buf.getLong((p + 40).toInt()), buf.getInt((p + 4).toInt()))
            else ElfSegment(buf.getInt(p.toInt()), word(p + 4), word(p + 8), word(p + 16), word(p + 20), buf.getInt((p + 24).toInt()))
        }

        class RawSection(val nameOff: Int, val type: Int, val flags: Long, val addr: Long,
                         val offset: Long, val size: Long, val link: Int, val entsize: Long)

        val raw = (0 until shnum).mapNotNull { i ->
            val s = shoff + i.toLong() * shentsize
            if (shoff == 0L || !inBounds(s, shentsize.toLong())) return@mapNotNull null
            if (is64) RawSection(buf.getInt(s.toInt()), buf.getInt((s + 4).toInt()), buf.getLong((s + 8).toInt()),
                buf.getLong((s + 16).toInt()), buf.getLong((s + 24).toInt()), buf.getLong((s + 32).toInt()),
                buf.getInt((s + 40).toInt()), buf.getLong((s + 56).toInt()))
            else RawSection(buf.getInt(s.toInt()), buf.getInt((s + 4).toInt()), word(s + 8), word(s + 12),
                word(s + 16), word(s + 20), buf.getInt((s + 24).toInt()), word(s + 36))
        }

        fun cString(tableOffset: Long, tableSize: Long, index: Long): String {
            if (index < 0 || index >= tableSize) return ""
            val start = (tableOffset + index).toInt()
            var end = start
            while (end < bytes.size && end < tableOffset + tableSize && bytes[end] != 0.toByte()) end++
            return String(bytes, start, end - start, Charsets.UTF_8)
        }

        val shstr = raw.getOrNull(shstrndx)
        val sections = raw.map { r ->
            ElfSection(
                name = shstr?.let { cString(it.offset, it.size, r.nameOff.toLong()) } ?: "",
                typeName = SECTION_TYPES[r.type] ?: "0x%x".format(r.type),
                address = r.addr,
                offset = r.offset,
                size = r.size,
                flags = buildString {
                    if (r.flags and 0x1L != 0L) append('W')
                    if (r.flags and 0x2L != 0L) append('A')
                    if (r.flags and 0x4L != 0L) append('X')
                }
            )
        }

        val symbols = mutableListOf<ElfSymbol>()
        raw.filter { it.type == SHT_DYNSYM || it.type == SHT_SYMTAB }.forEach { symtab ->
            val strtab = raw.getOrNull(symtab.link) ?: return@forEach
            val entSize = if (symtab.entsize > 0) symtab.entsize else if (is64) 24L else 16L
            val count = symtab.size / entSize
            for (i in 1 until count) { // entry 0 is always the null symbol
                val e = symtab.offset + i * entSize
                if (!inBounds(e, entSize)) break
                val nameOff = word(e)
                val info: Int; val shndx: Int; val value: Long; val size: Long
                if (is64) {
                    info = bytes[(e + 4).toInt()].toInt() and 0xFF
                    shndx = half(e + 6); value = buf.getLong((e + 8).toInt()); size = buf.getLong((e + 16).toInt())
                } else {
                    value = word(e + 4); size = word(e + 8)
                    info = bytes[(e + 12).toInt()].toInt() and 0xFF; shndx = half(e + 14)
                }
                symbols += ElfSymbol(
                    name = cString(strtab.offset, strtab.size, nameOff),
                    value = value,
                    size = size,
                    type = SYMBOL_TYPES[info and 0xF] ?: "OTHER",
                    bind = SYMBOL_BINDS[info shr 4] ?: "OTHER",
                    isDefined = shndx != 0,
                    fromDynamic = symtab.type == SHT_DYNSYM
                )
            }
        }

        val needed = mutableListOf<String>()
        var soname: String? = null
        raw.firstOrNull { it.type == SHT_DYNAMIC }?.let { dyn ->
            val strtab = raw.getOrNull(dyn.link)
            val entSize = if (is64) 16L else 8L
            for (i in 0 until dyn.size / entSize) {
                val e = dyn.offset + i * entSize
                if (!inBounds(e, entSize)) break
                val tag = if (is64) buf.getLong(e.toInt()) else word(e)
                val value = if (is64) buf.getLong((e + 8).toInt()) else word(e + 4)
                if (tag == 0L) break
                if (strtab != null && (tag == DT_NEEDED || tag == DT_SONAME)) {
                    val s = cString(strtab.offset, strtab.size, value)
                    if (tag == DT_NEEDED) needed += s else soname = s
                }
            }
        }

        return ElfFile(
            path = path,
            is64Bit = is64,
            isLittleEndian = little,
            machine = machine,
            elfType = when (type) { 1 -> "relocatable"; 2 -> "executable"; 3 -> "shared object"; 4 -> "core"; else -> "type $type" },
            entry = entry,
            sections = sections,
            segments = segments,
            symbols = symbols,
            neededLibraries = needed,
            soname = soname,
            bytes = bytes
        )
    }

    companion object {
        private const val SHT_SYMTAB = 2
        private const val SHT_DYNAMIC = 6
        private const val SHT_DYNSYM = 11
        private const val DT_NEEDED = 1L
        private const val DT_SONAME = 14L

        private val SECTION_TYPES = mapOf(
            0 to "NULL", 1 to "PROGBITS", 2 to "SYMTAB", 3 to "STRTAB", 4 to "RELA", 5 to "HASH",
            6 to "DYNAMIC", 7 to "NOTE", 8 to "NOBITS", 9 to "REL", 11 to "DYNSYM",
            14 to "INIT_ARRAY", 15 to "FINI_ARRAY", 0x6ffffff6 to "GNU_HASH",
            0x6fffffff to "VERSYM", 0x6ffffffe to "VERNEED", 0x70000001 to "ARM_EXIDX",
            0x70000003 to "ARM_ATTRIBUTES", 0x60000001 to "ANDROID_REL", 0x60000002 to "ANDROID_RELA"
        )
        private val SYMBOL_TYPES = mapOf(0 to "NOTYPE", 1 to "OBJECT", 2 to "FUNC", 3 to "SECTION", 4 to "FILE", 6 to "TLS", 10 to "IFUNC")
        private val SYMBOL_BINDS = mapOf(0 to "LOCAL", 1 to "GLOBAL", 2 to "WEAK", 10 to "UNIQUE")
    }
}
