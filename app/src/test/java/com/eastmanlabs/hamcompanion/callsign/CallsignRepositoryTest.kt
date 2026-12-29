package com.eastmanlabs.hamcompanion.callsign

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class CallsignRepositoryTest {
    private val dir = ApplicationProvider.getApplicationContext<android.content.Context>().filesDir
    private val repo = CallsignRepository(dir)
    private fun fixture() = javaClass.classLoader!!.getResourceAsStream("callsigns-test.sqlite")!!
    private fun imported() = repo.apply { importFrom { fixture() } }

    @Test fun noDatabaseYet() { assertNull(repo.lookup("N0CALL")); assertNull(repo.asOf()) }
    @Test fun lookupTrimsAndUppercases() {
        val r = imported().lookup("n0call ")!!
        assertEquals("G", r.licenseClass); assertEquals("HAM", r.service); assertEquals("San Pedro", r.city)
        assertEquals(LocalDate.of(2036, 12, 16), r.expiryDate)
    }
    @Test fun ssidStripped() = assertEquals("W8HHF", imported().lookup("W8HHF-10")!!.call)
    @Test fun gmrs() = assertEquals("GMRS", imported().lookup("wspq698")!!.service)
    @Test fun unknown() = assertNull(imported().lookup("ZZ9ZZZ"))
    @Test fun asOf() = assertEquals(LocalDate.of(2026, 12, 20), imported().asOf())
    @Test fun badFileRejectedAndOldKept() {
        imported()
        val result = runCatching { repo.importFrom { ByteArrayInputStream("not a database".toByteArray()) } }
        assertTrue(result.isFailure)
        assertEquals("G", repo.lookup("N0CALL")!!.licenseClass)
        assertTrue(File(dir, "callsigns.sqlite.tmp").exists().not())
    }
    @Test fun reimportReplaces() { imported(); imported(); assertEquals("W8HHF", repo.lookup("W8HHF")!!.call) }

    // Fixture as_of is 2026-12-20.
    @Test fun bundledInstallsWhenNoneInstalled() {
        assertTrue(repo.installBundled(LocalDate.of(2026, 12, 20)) { fixture() })
        assertEquals("G", repo.lookup("N0CALL")!!.licenseClass)
    }
    @Test fun bundledSkippedWhenInstalledIsSameOrNewer() {
        imported()
        assertFalse(repo.installBundled(LocalDate.of(2026, 12, 20)) { error("must not copy") })
        assertFalse(repo.installBundled(LocalDate.of(2026, 12, 1)) { error("must not copy") })
    }
    @Test fun bundledReplacesOlderInstall() {
        imported()
        assertTrue(repo.installBundled(LocalDate.of(2027, 1, 3)) { fixture() })
    }
    @Test fun noBundleDoesNothing() = assertFalse(repo.installBundled(null) { error("must not copy") })
}
