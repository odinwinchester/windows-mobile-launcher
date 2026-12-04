package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPhotoSequenceCodecTest {
    @Test
    fun preservesPhotoOrderAndRemovesDuplicateOrBlankEntries() {
        val photos = listOf("content://photo/2", "content://photo/1", "content://photo/2", " ")

        val restored = SharedPhotoSequenceCodec.decode(SharedPhotoSequenceCodec.encode(photos))

        assertEquals(listOf("content://photo/2", "content://photo/1"), restored)
    }

    @Test
    fun rejectsMalformedOrNonStringSequencesForBackupValidation() {
        assertFalse(SharedPhotoSequenceCodec.isValid("not-json"))
        assertFalse(SharedPhotoSequenceCodec.isValid("""[1, "content://photo/1"]"""))
        assertTrue(SharedPhotoSequenceCodec.isValid("""["content://photo/1"]"""))
    }
}
