package com.example.apkinspector.data.nativelib

/** One decoded instruction. */
data class DisasmLine(
    val address: Long,
    val raw: Int,
    val mnemonic: String,
    val operands: String,
    /** Absolute target for branches / ADR / ADRP / literal loads. */
    val target: Long? = null
) {
    val isKnown: Boolean get() = mnemonic != ".inst"
    val isBranch: Boolean get() = mnemonic in BRANCHES || mnemonic.startsWith("b.")

    companion object {
        private val BRANCHES = setOf("b", "bl", "br", "blr", "ret", "cbz", "cbnz", "tbz", "tbnz")
    }
}

/**
 * A teaching-sized AArch64 (ARM64) disassembler.
 *
 * It decodes the instruction classes that make up most compiled C/C++ code:
 * branches, ADR/ADRP, add/sub, logical, move-wide, bitfield shifts, multiply/divide,
 * conditional select, and loads/stores (single, pair, literal), plus the usual aliases
 * (mov, cmp, tst, lsl, ret, …). Anything else (SIMD/FP arithmetic, atomics, system
 * instructions) is printed as ".inst 0x…" rather than guessed.
 */
object Arm64Disassembler {

    fun disassemble(code: ByteArray, startAddress: Long, maxInstructions: Int = 2000): List<DisasmLine> {
        val count = minOf(code.size / 4, maxInstructions)
        return List(count) { i ->
            val b = i * 4
            val insn = (code[b].toInt() and 0xFF) or
                ((code[b + 1].toInt() and 0xFF) shl 8) or
                ((code[b + 2].toInt() and 0xFF) shl 16) or
                ((code[b + 3].toInt() and 0xFF) shl 24)
            decode(insn, startAddress + b)
        }
    }

    fun decode(insn: Int, pc: Long): DisasmLine {
        fun line(m: String, ops: String = "", target: Long? = null) = DisasmLine(pc, insn, m, ops, target)
        val rd = insn and 0x1F
        val rn = (insn ushr 5) and 0x1F
        val rm = (insn ushr 16) and 0x1F
        val sf = (insn ushr 31) and 1 == 1

        // --- System / hints -------------------------------------------------
        if (insn and 0xFFFFF01F.toInt() == 0xD503201F.toInt()) {
            val hint = (insn ushr 5) and 0x7F
            return line(HINTS[hint] ?: "hint", if (HINTS.containsKey(hint)) "" else "#$hint")
        }
        if (insn and 0xFFE0001F.toInt() == 0xD4000001.toInt()) return line("svc", "#0x%x".format((insn ushr 5) and 0xFFFF))
        if (insn and 0xFFE0001F.toInt() == 0xD4200000.toInt()) return line("brk", "#0x%x".format((insn ushr 5) and 0xFFFF))
        if (insn and 0xFFF00000.toInt() == 0xD5300000.toInt()) return line("mrs", "${x(rd)}, ${sysReg(insn)}")
        if (insn and 0xFFF00000.toInt() == 0xD5100000.toInt()) return line("msr", "${sysReg(insn)}, ${x(rd)}")

        // --- Branches -------------------------------------------------------
        if (insn and 0xFFFFFC1F.toInt() == 0xD65F0000.toInt()) return line("ret", if (rn == 30) "" else x(rn))
        if (insn and 0xFFFFFC1F.toInt() == 0xD61F0000.toInt()) return line("br", x(rn))
        if (insn and 0xFFFFFC1F.toInt() == 0xD63F0000.toInt()) return line("blr", x(rn))
        if (insn and 0x7C000000 == 0x14000000) {
            val target = pc + (signExtend(insn and 0x3FFFFFF, 26) shl 2)
            return line(if (insn ushr 31 == 1) "bl" else "b", hex(target), target)
        }
        if (insn and 0xFF000010.toInt() == 0x54000000) {
            val target = pc + (signExtend((insn ushr 5) and 0x7FFFF, 19) shl 2)
            return line("b." + COND[insn and 0xF], hex(target), target)
        }
        if (insn and 0x7E000000 == 0x34000000) {
            val target = pc + (signExtend((insn ushr 5) and 0x7FFFF, 19) shl 2)
            return line(if ((insn ushr 24) and 1 == 1) "cbnz" else "cbz", "${r(rd, sf)}, ${hex(target)}", target)
        }
        if (insn and 0x7E000000 == 0x36000000) {
            val bit = (((insn ushr 31) and 1) shl 5) or ((insn ushr 19) and 0x1F)
            val target = pc + (signExtend((insn ushr 5) and 0x3FFF, 14) shl 2)
            return line(if ((insn ushr 24) and 1 == 1) "tbnz" else "tbz", "${r(rd, bit >= 32)}, #$bit, ${hex(target)}", target)
        }

        // --- PC-relative addressing -----------------------------------------
        if (insn and 0x1F000000 == 0x10000000) {
            val imm = signExtend((((insn ushr 5) and 0x7FFFF) shl 2) or ((insn ushr 29) and 3), 21)
            return if (insn ushr 31 == 1) {
                val target = (pc and 0xFFF.inv().toLong()) + (imm shl 12)
                line("adrp", "${x(rd)}, ${hex(target)}", target)
            } else {
                val target = pc + imm
                line("adr", "${x(rd)}, ${hex(target)}", target)
            }
        }

        // --- Data processing, immediate -------------------------------------
        if (insn and 0x1F800000 == 0x11000000) { // add/sub immediate
            val isSub = (insn ushr 30) and 1 == 1
            val setFlags = (insn ushr 29) and 1 == 1
            val imm = ((insn ushr 10) and 0xFFF).toLong() shl (if ((insn ushr 22) and 1 == 1) 12 else 0)
            val dst = if (setFlags) r(rd, sf) else rsp(rd, sf)
            return when {
                setFlags && rd == 31 -> line(if (isSub) "cmp" else "cmn", "${rsp(rn, sf)}, #${hexImm(imm)}")
                !isSub && !setFlags && imm == 0L && (rd == 31 || rn == 31) -> line("mov", "$dst, ${rsp(rn, sf)}")
                else -> line((if (isSub) "sub" else "add") + if (setFlags) "s" else "", "$dst, ${rsp(rn, sf)}, #${hexImm(imm)}")
            }
        }
        if (insn and 0x1F800000 == 0x12000000) { // logical immediate
            val opc = (insn ushr 29) and 3
            val imm = decodeBitMask((insn ushr 22) and 1, (insn ushr 10) and 0x3F, (insn ushr 16) and 0x3F, if (sf) 64 else 32)
                ?: return line(".inst", raw(insn))
            val immText = "#0x" + java.lang.Long.toHexString(imm)
            return when {
                opc == 1 && rn == 31 -> line("mov", "${rsp(rd, sf)}, $immText")
                opc == 3 && rd == 31 -> line("tst", "${r(rn, sf)}, $immText")
                else -> line(arrayOf("and", "orr", "eor", "ands")[opc],
                    "${if (opc == 3) r(rd, sf) else rsp(rd, sf)}, ${r(rn, sf)}, $immText")
            }
        }
        if (insn and 0x1F800000 == 0x12800000) { // move wide
            val opc = (insn ushr 29) and 3
            val hw = (insn ushr 21) and 3
            val imm16 = ((insn ushr 5) and 0xFFFF).toLong()
            return when (opc) {
                2 -> if (imm16 == 0L && hw != 0) line("movz", "${r(rd, sf)}, #0, lsl #${hw * 16}")
                     else line("mov", "${r(rd, sf)}, #${hexImm(imm16 shl (hw * 16))}")
                0 -> {
                    var v = (imm16 shl (hw * 16)).inv()
                    if (!sf) v = v and 0xFFFFFFFFL
                    line("mov", "${r(rd, sf)}, #${if (sf) v.toString() else v.toInt().toString()}")
                }
                3 -> line("movk", "${r(rd, sf)}, #${hexImm(imm16)}" + if (hw != 0) ", lsl #${hw * 16}" else "")
                else -> line(".inst", raw(insn))
            }
        }
        if (insn and 0x1F800000 == 0x13000000) { // bitfield
            val opc = (insn ushr 29) and 3
            val immr = (insn ushr 16) and 0x3F
            val imms = (insn ushr 10) and 0x3F
            val size = if (sf) 64 else 32
            val d = r(rd, sf); val n = r(rn, sf)
            return when (opc) {
                2 -> when { // UBFM
                    imms == size - 1 -> line("lsr", "$d, $n, #$immr")
                    imms + 1 == immr -> line("lsl", "$d, $n, #${size - 1 - imms}")
                    immr == 0 && imms == 7 -> line("uxtb", "$d, ${r(rn, false)}")
                    immr == 0 && imms == 15 -> line("uxth", "$d, ${r(rn, false)}")
                    imms >= immr -> line("ubfx", "$d, $n, #$immr, #${imms - immr + 1}")
                    else -> line("ubfiz", "$d, $n, #${size - immr}, #${imms + 1}")
                }
                0 -> when { // SBFM
                    imms == size - 1 -> line("asr", "$d, $n, #$immr")
                    immr == 0 && imms == 7 -> line("sxtb", "$d, ${r(rn, false)}")
                    immr == 0 && imms == 15 -> line("sxth", "$d, ${r(rn, false)}")
                    immr == 0 && imms == 31 -> line("sxtw", "$d, ${r(rn, false)}")
                    imms >= immr -> line("sbfx", "$d, $n, #$immr, #${imms - immr + 1}")
                    else -> line("sbfiz", "$d, $n, #${size - immr}, #${imms + 1}")
                }
                1 -> if (imms >= immr) line("bfxil", "$d, $n, #$immr, #${imms - immr + 1}")
                     else line("bfi", "$d, $n, #${size - immr}, #${imms + 1}")
                else -> line(".inst", raw(insn))
            }
        }

        // --- Data processing, register --------------------------------------
        if (insn and 0x1F000000 == 0x0A000000) { // logical shifted register
            val opc = (insn ushr 29) and 3
            val negate = (insn ushr 21) and 1
            val shiftText = shift((insn ushr 22) and 3, (insn ushr 10) and 0x3F)
            val name = LOGICAL[opc * 2 + negate]
            return when {
                name == "orr" && rn == 31 && shiftText.isEmpty() -> line("mov", "${r(rd, sf)}, ${r(rm, sf)}")
                name == "orn" && rn == 31 -> line("mvn", "${r(rd, sf)}, ${r(rm, sf)}$shiftText")
                name == "ands" && rd == 31 -> line("tst", "${r(rn, sf)}, ${r(rm, sf)}$shiftText")
                else -> line(name, "${r(rd, sf)}, ${r(rn, sf)}, ${r(rm, sf)}$shiftText")
            }
        }
        if (insn and 0x1F200000 == 0x0B000000) { // add/sub shifted register
            val isSub = (insn ushr 30) and 1 == 1
            val setFlags = (insn ushr 29) and 1 == 1
            val shiftText = shift((insn ushr 22) and 3, (insn ushr 10) and 0x3F)
            return when {
                setFlags && rd == 31 -> line(if (isSub) "cmp" else "cmn", "${r(rn, sf)}, ${r(rm, sf)}$shiftText")
                isSub && rn == 31 -> line(if (setFlags) "negs" else "neg", "${r(rd, sf)}, ${r(rm, sf)}$shiftText")
                else -> line((if (isSub) "sub" else "add") + if (setFlags) "s" else "",
                    "${r(rd, sf)}, ${r(rn, sf)}, ${r(rm, sf)}$shiftText")
            }
        }
        if (insn and 0x1F200000 == 0x0B200000) { // add/sub extended register
            val isSub = (insn ushr 30) and 1 == 1
            val setFlags = (insn ushr 29) and 1 == 1
            val option = (insn ushr 13) and 7
            val amount = (insn ushr 10) and 7
            val ext = EXTEND[option] + if (amount != 0) " #$amount" else ""
            val mReg = r(rm, sf && (option and 3) == 3)
            val dst = if (setFlags) r(rd, sf) else rsp(rd, sf)
            return line((if (isSub) "sub" else "add") + if (setFlags) "s" else "", "$dst, ${rsp(rn, sf)}, $mReg, $ext")
        }
        if (insn and 0x1F000000 == 0x1B000000) { // multiply
            val op31 = (insn ushr 21) and 7
            val o0 = (insn ushr 15) and 1
            val ra = (insn ushr 10) and 0x1F
            return when (op31) {
                0 -> if (ra == 31) line(if (o0 == 0) "mul" else "mneg", "${r(rd, sf)}, ${r(rn, sf)}, ${r(rm, sf)}")
                     else line(if (o0 == 0) "madd" else "msub", "${r(rd, sf)}, ${r(rn, sf)}, ${r(rm, sf)}, ${r(ra, sf)}")
                1, 5 -> {
                    val u = if (op31 == 5) "u" else "s"
                    if (ra == 31 && o0 == 0) line("${u}mull", "${x(rd)}, ${w(rn)}, ${w(rm)}")
                    else line("${u}m${if (o0 == 0) "addl" else "subl"}", "${x(rd)}, ${w(rn)}, ${w(rm)}, ${x(ra)}")
                }
                2 -> line("smulh", "${x(rd)}, ${x(rn)}, ${x(rm)}")
                6 -> line("umulh", "${x(rd)}, ${x(rn)}, ${x(rm)}")
                else -> line(".inst", raw(insn))
            }
        }
        if (insn and 0x5FE00000 == 0x1AC00000) { // 2-source: div, variable shifts
            val name = when ((insn ushr 10) and 0x3F) {
                2 -> "udiv"; 3 -> "sdiv"; 8 -> "lsl"; 9 -> "lsr"; 10 -> "asr"; 11 -> "ror"; else -> null
            } ?: return line(".inst", raw(insn))
            return line(name, "${r(rd, sf)}, ${r(rn, sf)}, ${r(rm, sf)}")
        }
        if (insn and 0x1FE00000 == 0x1A800000) { // conditional select
            val op = (insn ushr 30) and 1
            val op2 = (insn ushr 10) and 3
            val cond = (insn ushr 12) and 0xF
            val name = arrayOf("csel", "csinc", "csinv", "csneg")[op * 2 + (op2 and 1)]
            return when {
                name == "csinc" && rn == 31 && rm == 31 -> line("cset", "${r(rd, sf)}, ${COND[cond xor 1]}")
                name == "csinv" && rn == 31 && rm == 31 -> line("csetm", "${r(rd, sf)}, ${COND[cond xor 1]}")
                name == "csinc" && rn == rm -> line("cinc", "${r(rd, sf)}, ${r(rn, sf)}, ${COND[cond xor 1]}")
                else -> line(name, "${r(rd, sf)}, ${r(rn, sf)}, ${r(rm, sf)}, ${COND[cond]}")
            }
        }

        // --- Loads and stores -----------------------------------------------
        if (insn and 0x3B000000 == 0x18000000) { // load literal
            val opc = (insn ushr 30) and 3
            val simd = (insn ushr 26) and 1 == 1
            val target = pc + (signExtend((insn ushr 5) and 0x7FFFF, 19) shl 2)
            val reg = if (simd) arrayOf("s", "d", "q", "?")[opc] + rd
                      else if (opc == 0) w(rd) else x(rd)
            return line(if (!simd && opc == 2) "ldrsw" else "ldr", "$reg, ${hex(target)}", target)
        }
        if (insn and 0x3A000000 == 0x28000000) { // load/store pair
            val opc = (insn ushr 30) and 3
            val simd = (insn ushr 26) and 1 == 1
            val mode = (insn ushr 23) and 3
            val load = (insn ushr 22) and 1 == 1
            val rt2 = (insn ushr 10) and 0x1F
            val scale = if (simd) 4 shl opc else if (opc == 2) 8 else 4
            val imm = signExtend((insn ushr 15) and 0x7F, 7) * scale
            fun reg(n: Int) = if (simd) arrayOf("s", "d", "q", "?")[opc] + n else r(n, opc == 2)
            val name = (if (load) "ld" else "st") + (if (mode == 0) "np" else "p") + if (!simd && opc == 1 && load) "sw" else ""
            return line(name, "${reg(rd)}, ${reg(rt2)}, " + address(rn, imm, mode))
        }
        if (insn and 0x3B000000 == 0x39000000 || insn and 0x3B200000 == 0x38000000 || insn and 0x3B200C00 == 0x38200800) {
            val size = (insn ushr 30) and 3
            val simd = (insn ushr 26) and 1 == 1
            val opc = (insn ushr 22) and 3
            val unsignedOffset = insn and 0x3B000000 == 0x39000000
            val registerOffset = insn and 0x3B200C00 == 0x38200800

            val (name, reg) = if (simd) {
                val scaleBits = if (opc and 2 != 0) 4 else size
                (if (opc and 1 == 1) "ldr" else "str") to (arrayOf("b", "h", "s", "d", "q")[scaleBits] + rd)
            } else {
                val suffix = arrayOf("b", "h", "", "")[size]
                when (opc) {
                    0 -> "str$suffix" to r(rd, size == 3)
                    1 -> "ldr$suffix" to r(rd, size == 3)
                    2 -> if (size == 3) "prfm" to "#$rd" else "ldrs$suffix".let { if (size == 2) "ldrsw" else it } to x(rd)
                    else -> "ldrs$suffix" to w(rd)
                }
            }
            val scale = if (simd && opc and 2 != 0) 16 else 1 shl size
            val operand = when {
                unsignedOffset -> address(rn, ((insn ushr 10) and 0xFFF).toLong() * scale, 2)
                registerOffset -> {
                    val option = (insn ushr 13) and 7
                    val s = (insn ushr 12) and 1
                    val index = r(rm, option and 1 == 1)
                    val amount = if (s == 1) Integer.numberOfTrailingZeros(scale) else 0
                    val ext = if (option == 3) (if (amount != 0) ", lsl #$amount" else "") else ", ${EXTEND[option]}" + if (amount != 0) " #$amount" else ""
                    "[${xsp(rn)}, $index$ext]"
                }
                else -> {
                    val imm9 = signExtend((insn ushr 12) and 0x1FF, 9)
                    when ((insn ushr 10) and 3) {
                        1 -> address(rn, imm9, 1)
                        3 -> address(rn, imm9, 3)
                        else -> address(rn, imm9, 2)
                    }
                }
            }
            val finalName = if (!unsignedOffset && !registerOffset && (insn ushr 10) and 3 == 0) {
                name.replaceFirst("ldr", "ldur").replaceFirst("str", "stur")
            } else name
            return line(finalName, "$reg, $operand")
        }

        return line(".inst", raw(insn))
    }

    // --- helpers -------------------------------------------------------------

    private val COND = arrayOf("eq", "ne", "hs", "lo", "mi", "pl", "vs", "vc", "hi", "ls", "ge", "lt", "gt", "le", "al", "nv")
    private val LOGICAL = arrayOf("and", "bic", "orr", "orn", "eor", "eon", "ands", "bics")
    private val EXTEND = arrayOf("uxtb", "uxth", "uxtw", "uxtx", "sxtb", "sxth", "sxtw", "sxtx")
    private val SHIFTS = arrayOf("lsl", "lsr", "asr", "ror")
    private val HINTS = mapOf(0 to "nop", 1 to "yield", 2 to "wfe", 3 to "wfi", 4 to "sev",
        0x19 to "paciasp", 0x1B to "pacibsp", 0x1D to "autiasp", 0x1F to "autibsp",
        0x20 to "bti", 0x22 to "bti c", 0x24 to "bti j", 0x26 to "bti jc")

    private fun r(n: Int, is64: Boolean) = if (n == 31) (if (is64) "xzr" else "wzr") else (if (is64) "x$n" else "w$n")
    private fun rsp(n: Int, is64: Boolean) = if (n == 31) (if (is64) "sp" else "wsp") else r(n, is64)
    private fun x(n: Int) = r(n, true)
    private fun w(n: Int) = r(n, false)
    private fun xsp(n: Int) = rsp(n, true)

    /** mode: 1 = post-index, 2 = signed offset, 3 = pre-index */
    private fun address(base: Int, imm: Long, mode: Int): String = when (mode) {
        1 -> "[${xsp(base)}], #$imm"
        3 -> "[${xsp(base)}, #$imm]!"
        else -> if (imm == 0L) "[${xsp(base)}]" else "[${xsp(base)}, #$imm]"
    }

    private fun shift(type: Int, amount: Int) = if (amount == 0) "" else ", ${SHIFTS[type]} #$amount"
    private fun hex(v: Long) = "0x" + java.lang.Long.toHexString(v)
    private fun hexImm(v: Long) = if (v < 10) v.toString() else "0x" + java.lang.Long.toHexString(v)
    private fun raw(insn: Int) = "0x%08x".format(insn)

    private fun sysReg(insn: Int): String {
        val enc = (insn ushr 5) and 0x7FFF
        return when (enc) {
            0x5E82 -> "tpidr_el0"
            0x5A10 -> "nzcv"
            0x5A20 -> "fpcr"
            0x5A21 -> "fpsr"
            0x5F02 -> "cntvct_el0"
            else -> "s%d_%d_c%d_c%d_%d".format(2 + ((enc ushr 14) and 1), (enc ushr 11) and 7,
                (enc ushr 7) and 0xF, (enc ushr 3) and 0xF, enc and 7)
        }
    }

    fun signExtend(value: Int, bits: Int): Long {
        val shift = 64 - bits
        return (value.toLong() shl shift) shr shift
    }

    /** ARM ARM "DecodeBitMasks": the repeating bit pattern used by logical immediates. */
    fun decodeBitMask(n: Int, imms: Int, immr: Int, dataSize: Int): Long? {
        val combined = (n shl 6) or (imms.inv() and 0x3F)
        if (combined == 0) return null
        val len = 31 - Integer.numberOfLeadingZeros(combined)
        if (len < 1) return null
        val esize = 1 shl len
        val levels = esize - 1
        val s = imms and levels
        val rot = immr and levels
        if (s == levels) return null
        val welem = if (s + 1 == 64) -1L else (1L shl (s + 1)) - 1
        val emask = if (esize == 64) -1L else (1L shl esize) - 1
        val elem = ((welem ushr rot) or (welem shl (esize - rot))) and emask
        var result = 0L
        var i = 0
        while (i < dataSize) {
            result = result or (elem shl i)
            i += esize
        }
        return if (dataSize == 32) result and 0xFFFFFFFFL else result
    }
}
