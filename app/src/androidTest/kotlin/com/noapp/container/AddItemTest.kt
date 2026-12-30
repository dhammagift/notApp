package com.noapp.container

import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.noapp.container.data.ConfigStore
import com.noapp.container.model.AppConfig
import com.noapp.container.model.AppMode
import com.noapp.container.model.ShortcutSlot
import com.noapp.container.model.SlotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * "+" and Fill in the real app: a new item says so in the title, and a row that has only a name keeps it.
 * Runs on the CI emulator and, on request, in Firebase Test Lab (build-release.yml, "testLab").
 * Screenshots: Android/data/gift.dhamma.noapp/files/shots.
 */
@RunWith(AndroidJUnit4::class)
class AddItemTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dev = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private val named = ShortcutSlot(id = 0, label = "Keep me")
    private val wiki = ShortcutSlot(id = 1, type = SlotType.URL, label = "Wiki", param = "https://wikipedia.org")

    @Before
    fun portrait() = dev.setOrientationNatural()

    @Test
    fun plusSaysNewItemAndLeavesANamedRowAlone() {
        open(named, wiki)
        find(By.desc(ctx.getString(R.string.config_add_item_desc))).click()
        find(By.desc(ctx.getString(R.string.slot_type_url))).click()

        val title = if (ctx.resources.configuration.locales[0].language == "ru") "Новый пункт" else "New item"
        find(By.text(title))
        shot("new-item")

        find(By.clazz("android.widget.EditText")).text = NEW_URL
        scrollTo(By.text(ctx.getString(R.string.common_save))).click()
        gone(By.text(title))
        find(By.text(named.label))
        shot("after-plus")

        val slots = ConfigStore.load(ctx).slots
        assertEquals(listOf("", wiki.param, NEW_URL), slots.map { it.param })
        assertEquals(named.label, slots[0].label)
    }

    @Test
    fun fillTakesTheEmptyRowNotTheNamedOne() {
        open(named, ShortcutSlot(id = 1), wiki.copy(id = 2))
        find(By.text(ctx.getString(R.string.config_fill))).click()
        // The first app of the picker, in the picker's own order (AppPickerDialog).
        val pm = ctx.packageManager
        val app = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }
            .minBy { it.loadLabel(pm).toString().lowercase() }
        find(By.text(app.activityInfo.packageName)).click()
        find(By.text(ctx.resources.getQuantityString(R.plurals.app_picker_fill_slots, 1, 1))).click()
        gone(By.text(ctx.getString(R.string.app_picker_title_fill)))
        find(By.text(named.label))
        shot("after-fill")

        val slots = ConfigStore.load(ctx).slots
        assertEquals(listOf("", app.activityInfo.packageName, wiki.param), slots.map { it.param })
        assertEquals(named.label, slots[0].label)
    }

    private fun open(vararg slots: ShortcutSlot) {
        dev.pressHome()
        ConfigStore.save(ctx, AppConfig(mode = AppMode.LIST, slots = slots.toList()))
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java)
                .putExtra("extra_open_config", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        find(By.text(named.label))
    }

    private fun find(what: BySelector): UiObject2 {
        val found = dev.wait(Until.findObject(what), 20_000)
        if (found == null) shot("not-found")
        assertNotNull("not on screen: $what", found)
        dev.waitForIdle()
        return dev.findObject(what) ?: found
    }

    private fun gone(what: BySelector) = assertTrue("still on screen: $what", dev.wait(Until.gone(what), 10_000))

    /** A small screen hides the bottom of the editor. */
    private fun scrollTo(what: BySelector): UiObject2 {
        repeat(4) {
            if (dev.hasObject(what)) return find(what)
            dev.swipe(dev.displayWidth / 2, dev.displayHeight * 3 / 5, dev.displayWidth / 2, dev.displayHeight / 5, 40)
        }
        return find(what)
    }

    private fun shot(name: String) {
        dev.waitForIdle()
        dev.takeScreenshot(File(File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }, "$name.png"))
    }

    private companion object {
        const val NEW_URL = "https://dhamma.gift"
    }
}
