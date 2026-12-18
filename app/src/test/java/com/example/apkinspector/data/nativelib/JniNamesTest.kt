package com.example.apkinspector.data.nativelib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JniNamesTest {

    @Test fun shortName() {
        val t = JniNames.decode("Java_androidx_datastore_core_NativeSharedCounter_nativeGetCounterValue")!!
        assertEquals("Landroidx/datastore/core/NativeSharedCounter;", t.classDescriptor)
        assertEquals("androidx.datastore.core.NativeSharedCounter", t.javaClassName)
        assertEquals("nativeGetCounterValue", t.methodName)
        assertNull(t.parameterDescriptors)
    }

    @Test fun escapedUnderscoreAndInnerClass() {
        // '_1' is a literal underscore; '$' is written as _00024
        val t = JniNames.decode("Java_com_my_1app_Outer_00024Inner_do_1work")!!
        assertEquals("Lcom/my_app/Outer\$Inner;", t.classDescriptor)
        assertEquals("do_work", t.methodName)
    }

    @Test fun overloadedNameCarriesSignature() {
        val t = JniNames.decode("Java_com_example_Foo_bar__ILjava_lang_String_2_3B")!!
        assertEquals("Lcom/example/Foo;", t.classDescriptor)
        assertEquals("bar", t.methodName)
        assertEquals("ILjava/lang/String;[B", t.parameterDescriptors)
    }

    @Test fun nonJniSymbolsAreIgnored() {
        assertNull(JniNames.decode("JNI_OnLoad"))
        assertNull(JniNames.decode("_ZN7android6Parcel5writeEPKvm"))
    }
}
