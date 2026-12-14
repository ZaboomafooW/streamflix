package com.streamflixreborn.streamflix.extractors

import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FileContractTest {
    @Test fun pcloudFolderAndErrors() {
        assertEquals("a+b" to 42L, pcloudIdentity("https://u.pcloud.link/publink/show?code=a%2Bb&fileid=42"))
        val response = Gson().fromJson("""{"result":0,"hosts":["a.test","a.test","b.test"],"path":"/a%20b.mp4"}""",
            PcloudLink::class.java)
        assertEquals("https://a.test/a%20b.mp4", response.video().source)
        assertEquals("https://b.test/a%20b.mp4", response.video().alternateSources.single().source)
        assertThrows(SecurityException::class.java) { response.copy(result = 1000).video() }
        assertThrows(IllegalArgumentException::class.java) { response.copy(result = null).video() }
        assertThrows(IllegalArgumentException::class.java) { response.copy(hosts = emptyList()).video() }
    }

    @Test fun driveChecksOwnershipAndPermission() {
        val id = driveFileId("https://drive.google.com/file/d/fixture/view")
        val item = DriveFile(id, "video/mp4", DriveFile.Capabilities(true), "https://drive.google.com/uc?id=fixture")
        assertNull(item.video(id).headers)
        assertThrows(SecurityException::class.java) { item.copy(capabilities = null).video(id) }
        assertThrows(IllegalArgumentException::class.java) { item.video("other") }
        assertThrows(IllegalArgumentException::class.java) { item.copy(mimeType = "text/html").video(id) }
    }

    @Test fun opaqueFilesAreNotAssumedMp4() = runBlocking {
        val adapter = PDrainExtractor()
        val video = adapter.extract("https://pixeldrain.com/u/fixture?embed#ignored")
        assertEquals("https://pixeldrain.com/api/file/fixture", video.source)
        assertNull(video.type)
        assertTrue(runCatching { adapter.extract("https://pixeldrain.com/l/fixture") }.isFailure)
    }
}
