package com.noapp.container.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The star (AppConfig.mainSlot) follows its item through a reorder; no star means the first row. */
class MainIndexTest {
    private val wiki = ShortcutSlot(id = 0, type = SlotType.URL, label = "Wiki", param = "https://wikipedia.org")
    private val camera = ShortcutSlot(id = 1, type = SlotType.APP, label = "Camera", param = "com.android.camera2")

    @Test
    fun `no star is the first row`() {
        assertEquals(0, listOf(wiki, camera).mainIndex(""))
    }

    @Test
    fun `the star stays on its item wherever it is`() {
        assertEquals(1, listOf(wiki, camera).mainIndex(camera.targetKey!!))
        assertEquals(0, listOf(camera, wiki).mainIndex(camera.targetKey!!))
    }

    @Test
    fun `a star on an item that is gone falls back to the first row`() {
        assertEquals(0, listOf(wiki).mainIndex(camera.targetKey!!))
    }
}
