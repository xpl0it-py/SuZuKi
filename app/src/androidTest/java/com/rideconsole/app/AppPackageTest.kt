package com.rideconsole.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a phone or emulator. */
@RunWith(AndroidJUnit4::class)
class AppPackageTest {
    @Test
    fun packageName() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.rideconsole.app", context.packageName)
    }
}
