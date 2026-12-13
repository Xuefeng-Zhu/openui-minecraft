package com.openui.minecraft.conformance

import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.test.Test
import kotlin.test.assertEquals

/** Offline drift check for the inputs and local changes listed in openui-lang/NOTICE. */
internal class VendorSnapshotTest {
    private val root = File("..")
    private val hex = HexFormat.of()

    private fun digest(file: File): ByteArray = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private fun snapshot(directory: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val files = directory.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(directory).invariantSeparatorsPath }
        for ((name, file) in files.toSortedMap()) {
            hash.update(name.toByteArray())
            hash.update(0.toByte())
            hash.update(digest(file))
        }
        return hex.formatHex(hash.digest())
    }

    @Test
    fun vendoredInputsMatchReviewedSnapshots() {
        assertEquals("d7151413522f034838788b9c009afcbf9a265cbf29e2c6e932954d8ef2dd15f6",
            snapshot(root.resolve("openui-lang/src/main/kotlin")), "Kotlin sources including local changes")
        assertEquals("f8e0223a6033fba495682c2752c8ab9d754a0cdd15ed05b35c306be85c7b950a",
            snapshot(root.resolve("conformance/src/test/resources/1.0")), "OpenUI 1.0 fixtures")
        val spec = root.resolve("openui-runtime/src/main/resources/com/openui/minecraft/runtime/openui-library.json")
        assertEquals("d345fb64330e3933e04a93a317d7e82c657bcf30db47baa3717cc4d56775a14b",
            hex.formatHex(digest(spec)), "Bundled LibrarySpec")
    }
}
