package com.example.apkinspector.data.dex

import com.android.tools.smali.dexlib2.Format
import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.dexbacked.instruction.DexBackedInstruction

/**
 * Cross-references for the whole APK: who calls each method, and which methods use each
 * string constant. Built in one pass over every instruction.
 *
 * Big apps (Gmail: ~480k methods, millions of call sites) don't fit in memory as
 * Map<String, List<String>>, so the index stores only integers:
 *  - inside a DEX file, every call names its target by a method_id *index*;
 *    the raw bytecode holds that index at instructionStart + 2;
 *  - for each DEX, callers are kept in CSR form ("compressed sparse row"): an offsets array
 *    with one slot per method_id, plus one flat IntArray of caller ids;
 *  - a caller id is a (dex, method_id) pair packed into an Int pair; descriptors (Strings)
 *    are only built for the handful of results a screen shows.
 */
class XrefIndex private constructor(
    private val dexFiles: List<DexBackedDexFile>,
    private val callerDex: IntArray,
    private val callerMethod: IntArray,
    private val calls: List<Csr>,
    private val strings: List<Csr>,
    /** Number of call sites into each referenced class, e.g. Landroid/hardware/Camera; -> 3 */
    val callSitesByClass: Map<String, Int>
) {
    val methodCount: Int get() = callerDex.size
    val totalCallSites: Int get() = callSitesByClass.values.sum()

    private fun nameOf(id: Int): String =
        methodDescriptor(dexFiles[callerDex[id]].methodSection[callerMethod[id]])

    private fun names(ids: Sequence<Int>, limit: Int): List<String> =
        ids.distinct().take(limit).map(::nameOf).toList().sorted()

    fun callersOf(methodDescriptor: String, limit: Int = 500): List<String> = names(
        dexFiles.indices.asSequence().flatMap { d ->
            val idx = findMethod(dexFiles[d], methodDescriptor)
            if (idx < 0) emptySequence()
            else calls[d].bucket(idx).asSequence().map { calls[d].values[it] }
        },
        limit
    )

    fun usersOfString(value: String, limit: Int = 500): List<String> = names(
        dexFiles.indices.asSequence().flatMap { d ->
            val idx = findString(dexFiles[d], value)
            if (idx < 0) emptySequence()
            else strings[d].bucket(idx).asSequence().map { strings[d].values[it] }
        },
        limit
    )

    /** Methods that call anything declared in [type] (used as capability evidence). */
    fun callersIntoClass(type: String, limit: Int = 50): List<String> = names(
        dexFiles.indices.asSequence().flatMap { d ->
            methodRange(dexFiles[d], type).asSequence().flatMap { m ->
                calls[d].bucket(m).asSequence().map { calls[d].values[it] }
            }
        },
        limit
    )

    companion object {
        fun build(index: DexIndex): XrefIndex {
            val callerDex = GrowableInts()
            val callerMethod = GrowableInts()
            val calls = ArrayList<Csr>()
            val strings = ArrayList<Csr>()
            val byClass = HashMap<String, Int>()

            index.dexFiles.forEachIndexed { d, named ->
                val dex = named.file
                val buffer = dex.dataBuffer
                val methodIds = dex.methodSection.size
                val stringIds = dex.stringSection.size
                // Edges for this DEX only: references are local to the DEX they appear in.
                val callEdges = EdgeList()
                val stringEdges = EdgeList()

                for (cls in dex.classes) {
                    for (method in cls.methods) {
                        val impl = method.implementation ?: continue
                        val id = callerDex.size
                        callerDex.add(d)
                        callerMethod.add(method.methodIndex)

                        for (insn in impl.instructions) {
                            if (insn !is DexBackedInstruction) continue
                            val op = insn.opcode
                            val at = insn.instructionStart + 2
                            when (op.referenceType) {
                                ReferenceType.METHOD -> when (op.format) {
                                    Format.Format35c, Format.Format3rc, Format.Format45cc, Format.Format4rcc ->
                                        callEdges.add(buffer.readUshort(at), id)
                                    else -> Unit
                                }
                                ReferenceType.STRING -> when (op.format) {
                                    Format.Format21c -> stringEdges.add(buffer.readUshort(at), id)
                                    Format.Format31c -> stringEdges.add(buffer.readSmallUint(at), id)
                                    else -> Unit
                                }
                                else -> Unit
                            }
                        }
                    }
                }

                val callCsr = callEdges.toCsr(methodIds)
                calls += callCsr
                strings += stringEdges.toCsr(stringIds)

                // Call-site counts per referenced class (before de-duplication).
                val section = dex.methodSection
                for (m in 0 until methodIds) {
                    val n = callEdges.rawCount(m)
                    if (n > 0) byClass.merge(section[m].definingClass, n, Int::plus)
                }
            }

            return XrefIndex(
                dexFiles = index.dexFiles.map { it.file },
                callerDex = callerDex.toArray(),
                callerMethod = callerMethod.toArray(),
                calls = calls,
                strings = strings,
                callSitesByClass = byClass
            )
        }

        // ---- lookups in sorted DEX sections (the format requires them to be sorted) ----

        /** method_ids are sorted by defining class, then name, then prototype. */
        private fun methodRange(dex: DexBackedDexFile, type: String): IntRange {
            val section = dex.methodSection
            var lo = 0
            var hi = section.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (section[mid].definingClass < type) lo = mid + 1 else hi = mid
            }
            var end = lo
            while (end < section.size && section[end].definingClass == type) end++
            return lo until end
        }

        private fun findMethod(dex: DexBackedDexFile, descriptor: String): Int {
            val type = descriptor.substringBefore("->")
            return methodRange(dex, type).firstOrNull { methodDescriptor(dex.methodSection[it]) == descriptor } ?: -1
        }

        private fun findString(dex: DexBackedDexFile, value: String): Int {
            val section = dex.stringSection
            var lo = 0
            var hi = section.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val c = section[mid].compareTo(value)
                when {
                    c < 0 -> lo = mid + 1
                    c > 0 -> hi = mid - 1
                    else -> return mid
                }
            }
            // Dex sorts by code point, Kotlin by UTF-16 unit; they only differ for characters
            // outside the BMP, so fall back to a scan in that rare case.
            if (value.any { it.isSurrogate() }) {
                for (i in 0 until section.size) if (section[i] == value) return i
            }
            return -1
        }
    }
}

/** An IntArray that grows, so millions of ints don't become boxed Integers. */
internal class GrowableInts(capacity: Int = 1024) {
    private var data = IntArray(capacity)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    operator fun get(i: Int) = data[i]
    fun toArray(): IntArray = data.copyOf(size)
}

/** (key, caller) pairs collected in caller order, turned into a CSR by counting sort. */
internal class EdgeList {
    private val keys = GrowableInts()
    private val callers = GrowableInts()
    private var counts: IntArray? = null

    fun add(key: Int, caller: Int) {
        keys.add(key)
        callers.add(caller)
    }

    /** Edges per key before de-duplication; valid after [toCsr]. */
    fun rawCount(key: Int): Int = counts?.getOrNull(key) ?: 0

    fun toCsr(keyCount: Int): Csr {
        val count = IntArray(keyCount)
        for (i in 0 until keys.size) {
            val k = keys[i]
            if (k in 0 until keyCount) count[k]++
        }
        counts = count
        val offsets = IntArray(keyCount + 1)
        for (k in 0 until keyCount) offsets[k + 1] = offsets[k] + count[k]
        val fill = offsets.copyOf(keyCount)
        val values = IntArray(offsets[keyCount])
        for (i in 0 until keys.size) {
            val k = keys[i]
            if (k in 0 until keyCount) values[fill[k]++] = callers[i]
        }
        // Drop repeated callers (a method calling println 5 times is listed once).
        // Callers were added in increasing order, so duplicates are adjacent within a bucket.
        val compactOffsets = IntArray(keyCount + 1)
        var w = 0
        for (k in 0 until keyCount) {
            compactOffsets[k] = w
            var last = -1
            for (r in offsets[k] until offsets[k + 1]) {
                val v = values[r]
                if (v != last) {
                    values[w++] = v
                    last = v
                }
            }
        }
        compactOffsets[keyCount] = w
        return Csr(compactOffsets, values.copyOf(w))
    }
}

/** Bucket i of a CSR holds values[offsets[i] until offsets[i + 1]]. */
internal class Csr(val offsets: IntArray, val values: IntArray) {
    fun bucket(i: Int): IntRange = offsets[i] until offsets[i + 1]
}
