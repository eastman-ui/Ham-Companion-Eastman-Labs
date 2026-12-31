package com.eastmanlabs.hamcompanion.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SavedRadiosTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val listen = ListenPrefs(ctx)
    private fun radios() = SavedRadios(ctx) // a new one each time, as after a restart

    @Test fun aNewInstallHasNone() {
        assertEquals(emptyList<SavedRadio>(), radios().all()); assertNull(radios().current)
        assertEquals("UV-Pro", radios().currentName)
    }

    @Test fun radiosFromOlderVersionsAreKept() {
        listen.radioAddress = "38:D2"; listen.rt950Address = "50:F8"; listen.radioModel = RadioModel.Rt950
        assertEquals(listOf("UV-Pro" to "38:D2", "RT-950 Pro" to "50:F8"), radios().all().map { it.name to it.address })
        assertEquals("50:F8", radios().current?.address)
        assertEquals(RadioModel.Rt950, listen.radioModel); assertEquals("50:F8", listen.rt950Address)
    }

    @Test fun aMiniPickedForAprsButNeverReadIsKept() {
        listen.radioModel = RadioModel.Uv5rMini
        assertEquals(RadioModel.Uv5rMini, radios().current?.model); assertNull(radios().current?.address)
    }

    @Test fun twoOfTheSameKindKeepTheirOwnAddress() {
        radios().add(RadioModel.Uv5rMini, "Truck"); radios().found("AA:01")
        radios().add(RadioModel.Uv5rMini, "Go bag")
        assertNull("the new one must not be read as the old one", listen.miniAddress)
        radios().found("AA:02")
        assertEquals("AA:02", listen.miniAddress)
        radios().select(radios().all().first { it.name == "Truck" }.id)
        assertEquals("AA:01", listen.miniAddress); assertEquals("Truck", radios().currentName)
        assertEquals("Go bag", radios().nameOf("AA:02"))
    }

    @Test fun pickingARadioThatIsAlreadySavedUsesThatOne() {
        radios().add(RadioModel.UvPro, "Base"); radios().found("38:D2")
        radios().add(RadioModel.UvPro, "Spare"); radios().found("38:D2")
        assertEquals("Base", radios().currentName); assertEquals("38:D2", listen.radioAddress)
        assertNull(radios().all().first { it.name == "Spare" }.address)
    }

    @Test fun pickingADeviceWithNoRadioSavedAddsOne() {
        radios().found("38:D2")
        assertEquals(listOf("UV-Pro" to "38:D2"), radios().all().map { it.name to it.address }); assertEquals("UV-Pro", radios().currentName)
    }

    @Test fun forgettingTheOneInUseLeavesNoneInUse() {
        radios().add(RadioModel.UvPro, "Base"); radios().found("38:D2")
        val spare = radios().add(RadioModel.Rt950, "Shack"); radios().found("50:F8")
        radios().forget(spare.id)
        assertNull(radios().current); assertNull("APRS must not move to another radio by itself", Radio.aprsAddress(ctx))
        assertEquals(listOf("Base"), radios().all().map { it.name })
    }

    @Test fun forgettingAnotherKeepsTheOneInUse() {
        val base = radios().add(RadioModel.UvPro, "Base"); radios().found("38:D2")
        radios().add(RadioModel.Rt950, "Shack"); radios().found("50:F8")
        radios().forget(base.id)
        assertEquals("Shack", radios().currentName); assertEquals("50:F8", Radio.aprsAddress(ctx))
    }

    @Test fun namesAreSuggestedAndTrimmed() {
        radios().add(RadioModel.UvPro, "UV-Pro")
        assertEquals("UV-Pro 2", radios().freeName("UV-Pro"))
        val r = radios().add(RadioModel.UvPro, "  Ünïque name that is much too long to show ")
        assertEquals(RADIO_NAME_MAX, r.name.length)
        radios().rename(r.id, "  "); assertEquals(r.name, radios().currentName)
        radios().rename(r.id, " Kayak "); assertEquals("Kayak", radios().currentName)
    }

    @Test fun aRadioOnACableHasNoAddressAndLeavesTheOthersAlone() {
        radios().add(RadioModel.Rt950, "Base"); radios().found("50:F8"); radios().add(RadioModel.UvPro, "Go bag"); radios().found("38:D2")
        radios().add(RadioModel.Dm32, "Digital")
        assertEquals(RadioModel.Dm32, listen.radioModel); assertEquals("50:F8", listen.rt950Address); assertEquals("38:D2", listen.radioAddress)
        assertNull("APRS must not fall back to the UV-Pro", Radio.aprsAddress(ctx))
    }
}
