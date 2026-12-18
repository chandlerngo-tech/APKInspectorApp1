package com.example.apkinspector.data.dex

import com.android.tools.smali.baksmali.Adaptors.ClassDefinition
import com.android.tools.smali.baksmali.BaksmaliOptions
import com.android.tools.smali.baksmali.formatter.BaksmaliWriter
import com.android.tools.smali.dexlib2.iface.ClassDef
import java.io.StringWriter

/** Produces the smali (Dalvik assembly) text of one class using baksmali. */
object SmaliRenderer {
    fun render(classDef: ClassDef): String {
        val options = BaksmaliOptions().apply {
            apiLevel = android.os.Build.VERSION.SDK_INT
            accessorComments = false
            debugInfo = true
            codeOffsets = true
        }
        val out = StringWriter()
        ClassDefinition(options, classDef).writeTo(BaksmaliWriter(out, classDef.type))
        return out.toString()
    }
}
