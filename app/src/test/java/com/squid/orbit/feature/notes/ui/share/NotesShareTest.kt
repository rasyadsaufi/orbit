package com.squid.orbit.feature.notes.ui.share

import org.junit.Assert.assertEquals
import org.junit.Test

class NotesShareTest {
    @Test
    fun formatsListsWithoutStorageMarkers() {
        val body = """
            Trip prep
            - Check weather
            1. Print tickets
            - [x] Book hotel
            - [ ] Pack bag
            :::bring Day bag
            - [x] Wallet
            - [ ] Charger
            :::
        """.trimIndent()
        val expected = """
            Trip prep
            • Check weather
            1. Print tickets
            [x] Book hotel
            [ ] Pack bag
            Day bag
            [x] Wallet
            [ ] Charger
        """.trimIndent()
        assertEquals(expected, noteShareText(body))
    }

    @Test
    fun isolatesFilenameAndKeepsExtension() {
        assertEquals("trip.pdf", exportName("../private/..trip.pdf"))
        assertEquals("attachment", exportName(".."))
        assertEquals("a".repeat(66) + ".pdf", exportName("a".repeat(300) + ".pdf"))
    }
}
