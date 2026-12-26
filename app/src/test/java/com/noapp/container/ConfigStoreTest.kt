package com.noapp.container

import com.noapp.container.data.ConfigStore
import com.noapp.container.model.AppConfig
import com.noapp.container.model.AppMode
import com.noapp.container.model.EdgeStrip
import com.noapp.container.model.ShortcutSlot
import com.noapp.container.model.SlotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConfigStoreTest {

    @Test
    fun `round trip preserves configured and empty slots, and mode`() {
        val config = AppConfig(
            mode = AppMode.DIRECT,
            slots = listOf(
                ShortcutSlot(id = 0, type = SlotType.APP, label = "Camera", color = "#1A73E8", param = "com.android.camera2"),
                ShortcutSlot(id = 1, type = SlotType.URL, label = "Wiki", color = "#188038", param = "https://wikipedia.org/wiki/{{word}}"),
                ShortcutSlot(id = 2, type = SlotType.INTENT, label = "Dial", color = "#D93025", param = "intent://call#Intent;end"),
                ShortcutSlot(id = 3, type = SlotType.URL, label = "Rocket", color = "#F9AB00", param = "https://example.com", customIcon = "🚀"),
                ShortcutSlot(id = 4) // unconfigured
            )
        )

        val restored = ConfigStore.fromJson(ConfigStore.toJson(config))

        assertEquals(config, restored)
    }

    @Test
    fun `slot list is not capped at 5`() {
        val config = AppConfig(
            mode = AppMode.LIST,
            slots = (0 until 12).map { i -> ShortcutSlot(id = i, type = SlotType.URL, label = "App $i", param = "https://example.com/$i") }
        )

        val restored = ConfigStore.fromJson(ConfigStore.toJson(config))

        assertEquals(12, restored.slots.size)
        assertEquals(config, restored)
    }

    @Test
    fun `edge strip round trips, and an out-of-range one is clamped`() {
        val config = AppConfig(edgeStrip = EdgeStrip(on = true, side = 0, length = 0.4f, thickness = 12f, alpha = 0f))
        assertEquals(config, ConfigStore.fromJson(ConfigStore.toJson(config)))

        val wild = ConfigStore.fromJson("""{"slots":[],"stripOn":true,"stripSide":7,"stripLength":9,"stripThickness":-1,"stripAlpha":3}""")
        assertEquals(EdgeStrip(on = true, side = 1, length = ConfigStore.STRIP_LENGTH_MAX, thickness = ConfigStore.STRIP_THICKNESS_MIN, alpha = 1f), wild.edgeStrip)
    }

    @Test
    fun `malformed json falls back to default config`() {
        val restored = ConfigStore.fromJson("not json")
        assertEquals(AppConfig(), restored)
    }

    @Test
    fun `the shade tile's assigned slot survives a round trip`() {
        // The assignment is what a row's rocket marker shows and what NotAppTileService reads back,
        // and it names a slot by its target rather than its position — so it has to survive both the
        // JSON and the reordering the list invites.
        val config = AppConfig(
            slots = listOf(
                ShortcutSlot(id = 0, type = SlotType.URL, label = "Wiki", param = "https://wikipedia.org"),
                ShortcutSlot(id = 1, type = SlotType.APP, label = "Camera", param = "com.android.camera2")
            ),
            tileSlot = "APP:com.android.camera2"
        )

        val restored = ConfigStore.fromJson(ConfigStore.toJson(config))

        assertEquals("APP:com.android.camera2", restored.tileSlot)
        assertEquals(restored.tileSlot, restored.slots[1].targetKey)
        assertEquals(config, restored)
    }

    @Test
    fun `an unconfigured slot has no target to point the tile at`() {
        assertEquals(null, ShortcutSlot(id = 0).targetKey)
    }

    @Test
    fun `an import that is not a Not App config is refused, not read as an empty list`() {
        for (json in listOf("not json", "[1,2]", "{\"foo\":1}", "{\"mode\":\"DIRECT\"}", "{\"slots\":\"x\"}")) {
            assertThrows(json, Exception::class.java) { ConfigStore.parse(json) }
        }
        val config = AppConfig(slots = listOf(ShortcutSlot(id = 0, type = SlotType.URL, label = "Wiki", param = "https://wikipedia.org")))
        assertEquals(config, ConfigStore.parse(ConfigStore.toJson(config)))
    }

    @Test
    fun `a colour that would not draw comes back as the default`() {
        for (bad in listOf("\"#12\"", "\"#GGGGGG\"", "\"null\"", "null", "\"\"")) {
            val restored = ConfigStore.parse("{\"slots\":[{\"type\":\"URL\",\"label\":\"x\",\"color\":$bad,\"param\":\"https://a\"}]}")
            assertEquals(bad, ShortcutSlot.DEFAULT_COLOR, restored.slots[0].color)
        }
        val kept = ConfigStore.parse("{\"slots\":[{\"type\":\"URL\",\"color\":\"#C0574C\",\"param\":\"https://a\"}]}")
        assertEquals("#C0574C", kept.slots[0].color)
    }
}
