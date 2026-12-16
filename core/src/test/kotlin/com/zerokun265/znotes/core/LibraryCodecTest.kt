package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LibraryCodecTest {
    @Test
    fun roundTripPreservesEverything() {
        val lib = Library()
        val tag = lib.createTag("Exam", "#FFFF0000")
        val folder = lib.createFolder("Uni", tagIds = listOf(tag.id))
        lib.createNote("Physics", folderId = folder.id, tagIds = listOf(tag.id))

        val out = ByteArrayOutputStream()
        LibraryCodec.write(lib, out)
        val back = LibraryCodec.read(ByteArrayInputStream(out.toByteArray()))

        assertEquals(lib.folders, back.folders)
        assertEquals(lib.notes, back.notes)
        assertEquals(lib.tags, back.tags)
    }

    @Test
    fun jsonContainsVersionAndFields() {
        val lib = Library()
        val folder = lib.createFolder("Uni")
        lib.createNote("Physics", folderId = folder.id)
        val text = ByteArrayOutputStream().also { LibraryCodec.write(lib, it) }.toString("UTF-8")
        assertTrue(text.contains("\"version\""), text)
        assertTrue(text.contains("\"folders\""), text)
        assertTrue(text.contains("Physics"))
    }

    @Test
    fun newerVersionRejected() {
        val tooNew = """{"version":2,"folders":[],"notes":[],"tags":[]}"""
        assertFailsWith<IllegalArgumentException> {
            LibraryCodec.read(ByteArrayInputStream(tooNew.toByteArray()))
        }
    }

    @Test
    fun missingVersionDefaultsToReadable() {
        // A library without a version field should still read (forward compatible).
        val noVersion = """{"folders":[],"notes":[],"tags":[]}"""
        val lib = LibraryCodec.read(ByteArrayInputStream(noVersion.toByteArray()))
        assertEquals(emptyList<Folder>(), lib.folders)
    }
}
