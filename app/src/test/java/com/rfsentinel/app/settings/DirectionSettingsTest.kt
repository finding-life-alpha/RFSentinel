package com.rfsentinel.app.settings

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.switchmaterial.SwitchMaterial
import com.rfsentinel.app.detect.Direction
import com.rfsentinel.app.util.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › USB WiFi: the direction switches are built in code; they must sit under lock-on, each on a row of its own, and work. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DirectionSettingsTest {
    @After fun reset() { Direction.enabled = true; Direction.frontRear = false; Direction.reset() }

    private fun switches(v: View): List<SwitchMaterial> =
        if (v is SwitchMaterial) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { switches(v.getChildAt(it)) } else emptyList()

    @Test fun underLockOnAndLive() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).create().get()
        val all = switches(activity.window.decorView); val names = all.map { it.text?.toString().orEmpty() }
        val lock = names.indexOf("USB WiFi: lock on to police hits")
        assertTrue(lock >= 0)
        assertEquals("Police hits: ahead, behind or with you", names[lock + 1])
        assertEquals("USB WiFi: antennas point front and rear", names[lock + 2])
        // Rows of one section, not switches squeezed into one row.
        val rows = (0..2).map { all[lock + it].parent as ViewGroup }
        assertEquals(3, rows.distinct().size)
        assertEquals(1, rows.map { it.parent }.distinct().size)
        rows.forEach { r -> assertTrue((0 until r.childCount).any { i -> r.getChildAt(i).let { c -> c is TextView && c !is SwitchMaterial || c is android.widget.ImageView } }) }

        val context = ApplicationProvider.getApplicationContext<Application>()
        val direction = all[lock + 1]; val frontRear = all[lock + 2]
        assertTrue(direction.isChecked); assertFalse(frontRear.isChecked); assertTrue(frontRear.isEnabled)
        direction.isChecked = false
        assertFalse(Prefs.hitDirection(context)); assertFalse(Direction.enabled); assertFalse(frontRear.isEnabled)
        direction.isChecked = true
        assertTrue(Prefs.hitDirection(context)); assertTrue(Direction.enabled)
        frontRear.isChecked = true
        assertTrue(Prefs.usbFrontRear(context)); assertTrue(Direction.frontRear)
    }
}
