package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoAlbumSearchTest {
    @Test fun albumAddsAndRemovesWithoutDuplicates() {
        val album = PhotoAlbum(name = "Trip")
        assertFalse(album.contains("content://photo/1"))
        val added = album.add("content://photo/1").add("content://photo/1")
        assertEquals(1, added.photoUris.size)
        assertTrue(added.contains("content://photo/1"))
        assertTrue(added.remove("content://photo/1").photoUris.isEmpty())
    }

    @Test fun albumFolderAndCoverFollowMembership() {
        val album = PhotoAlbum(name = "Trip").withFolder(" 2026 ")
        assertEquals("2026", album.folder)
        val added = album.add("content://photo/1")
        assertEquals("content://photo/1", added.withCover("content://photo/1").coverUri)
        assertFalse(added.withCover("content://photo/2").coverUri != null)
        assertFalse(added.remove("content://photo/1").coverUri != null)
    }

    @Test(expected = IllegalArgumentException::class)
    fun albumRejectsBlankName() {
        PhotoAlbum(name = " ")
    }

    @Test fun searchFiltersByKindAndNameAndKeepsNewestFirst() {
        val entries = listOf(
            EditorProjectEntry("1", "photo", "Sunset", 10L),
            EditorProjectEntry("2", "film", "Sunset clip", 20L),
            EditorProjectEntry("3", "photo", "Portrait", 30L),
            EditorProjectEntry("4", "photo", "sunset warm", 40L)
        )
        val result = PhotoLibrarySearch.filter(entries, "SUN")
        assertEquals(listOf("4", "1"), result.map { it.id })
        assertEquals(3, PhotoLibrarySearch.filter(entries, "").size)
        assertEquals(0, PhotoLibrarySearch.filter(entries, "missing").size)
        assertEquals(listOf("1", "3", "4"), PhotoLibrarySearch.filter(entries, "", "photo", PhotoLibrarySearch.Sort.Oldest).map { it.id })
        assertEquals(listOf("3", "1", "4"), PhotoLibrarySearch.filter(entries, "", "photo", PhotoLibrarySearch.Sort.Name).map { it.id })
        assertEquals(4, PhotoLibrarySearch.filter(entries, "", null).size)
    }

    @Test fun detailedSearchScopesKnownFieldsAndPreservesLiteralQueries() {
        val items = listOf(
            PhotoLibrarySearchItem(EditorProjectEntry("1", "photo", "Trip: morning", 10L),
                metadata = PhotoMetadata(title = "Harbor", locationName = "North Shore", keywords = listOf("Blue Sea"))),
            PhotoLibrarySearchItem(EditorProjectEntry("2", "photo", "North Shore", 20L),
                metadata = PhotoMetadata(title = "Blue Sea", locationName = "South Shore")),
        )
        fun ids(query: String) = PhotoLibrarySearch.filterDetailed(items, query).map { it.entry.id }
        assertEquals(listOf("1"), ids("地名:North Shore"))
        assertEquals(listOf("1"), ids("KEYWORD:BLUE SEA"))
        assertEquals(listOf("2"), ids("title:blue sea"))
        assertEquals(listOf("1"), ids("Trip: morning"))
        assertEquals(listOf("2", "1"), ids("North Shore"))
        assertEquals(listOf("location:North Shore"), PhotoLibrarySearch.suggestions(items, "location:Nor"))
        assertEquals(emptyList<String>(), PhotoLibrarySearch.suggestions(items, "location:North Shore"))
    }
}
