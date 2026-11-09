package app.getmirza.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryApiTest {
    @Test fun `libraries are read with the main one marked`() {
        val libs = LibraryApi.parseLibraries("""[{"id":"a","name":"کتابخانهٔ اصلی","is_default":true,"archived":false,"created_at":"x"},{"id":"b","name":"جلسات کاری","is_default":false,"archived":true}]""")
        assertEquals(2, libs.size)
        assertTrue(libs[0].isDefault)
        assertTrue(libs[1].archived)
        assertEquals("جلسات کاری", libs[1].name)
    }

    @Test fun `a broken answer is no libraries`() {
        assertTrue(LibraryApi.parseLibraries("oops").isEmpty())
        assertFalse(LibraryApi.parseLibraries("""[{"name":"no id"}]""").isNotEmpty())
    }

    @Test fun `every state has its own plain word`() {
        assertEquals(FileState.entries.size, FileState.entries.map { it.word }.toSet().size)
        assertEquals("متن آماده", FileState.READY.word)
        assertEquals("فقط روی سرور", FileState.ONLY_SERVER.word)
    }
}
