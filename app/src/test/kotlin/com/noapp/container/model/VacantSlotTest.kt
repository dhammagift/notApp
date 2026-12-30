package com.noapp.container.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "+" and Fill take only a vacant row: a named one keeps its name even before it has a target. */
class VacantSlotTest {
    @Test
    fun `an empty row is vacant`() {
        assertTrue(ShortcutSlot(id = 0).isVacant)
        assertTrue(ShortcutSlot(id = 0, type = SlotType.URL).isVacant)
    }

    @Test
    fun `a named row without a target is not vacant`() {
        assertFalse(ShortcutSlot(id = 0, label = "Wiki").isVacant)
        assertFalse(ShortcutSlot(id = 0, type = SlotType.URL, label = "Wiki").isVacant)
    }

    @Test
    fun `a configured row is not vacant, named or not`() {
        assertFalse(ShortcutSlot(id = 0, type = SlotType.URL, param = "https://wikipedia.org").isVacant)
    }
}
