package com.example.floodwatch.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResidentImageTest {
    private val host = "https://example.invalid"
    private val root = "$host/storage/v1/object/public/"
    @Test fun resolvesLegacyKeysWithoutPersistingSignedQueries() {
        val path = "user-1/report_123-45_original.jpg"
        assertEquals(path, ResidentImage.path("${root}flood-reports/$path", "flood-reports", host))
        assertEquals("user-1/avatar.png", ResidentImage.path("${root}profile-images/user-1/avatar.png?v=1", "profile-images", host))
    }
    @Test fun rejectsUntrustedObjectReferences() {
        for (path in listOf("../x.jpg","a/../x.jpg","a/%2f.jpg","a/a.jpg#x","a/dir/a.jpg"))
            assertNull(ResidentImage.path("${root}flood-reports/$path","flood-reports",host))
        assertNull(ResidentImage.path("${root}profile-images/a/x.png","flood-reports",host))
        assertNull(ResidentImage.path("${root}flood-reports/a/x.jpg","flood-reports","https://other.invalid"))
    }
}
