package com.facestudio.core.deviceprofile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileTest {
    @Test
    fun builtInWatchFitProfileSeparatesOfficialResolutionFromObservedCanvas() {
        val profile = DeviceProfileCatalog.builtIn().get("huawei_watch_fit_5_pro")!!

        assertEquals(PixelSize(480, 408), profile.display.manufacturerResolution.value)
        assertEquals(EvidenceStatus.VERIFIED_OFFICIAL, profile.display.manufacturerResolution.status)
        assertEquals(PixelSize(408, 480), profile.display.watchfaceCanvas.value)
        assertEquals(EvidenceStatus.OBSERVED_SAMPLE, profile.display.watchfaceCanvas.status)
        assertEquals("HWHD13", profile.deviceCode.value)
        assertEquals(EvidenceStatus.OBSERVED_SAMPLE, profile.deviceCode.status)
    }

    @Test
    fun unknownDeviceConstraintsDoNotInventValues() {
        val profile = DeviceProfileCatalog.builtIn().profiles.single()

        assertEquals(EvidenceStatus.UNKNOWN, profile.operatingSystem.status)
        assertNull(profile.operatingSystem.value)
        assertNull(profile.display.safeInsetsPx.value)
        assertNull(profile.capabilities.maximumHwtPackageBytes.value)
        assertNull(profile.capabilities.maximumLayerCount.value)
        assertNull(profile.capabilities.supportedFonts.value)
        assertNull(profile.capabilities.maximumAodOprPercent.value)
    }

    @Test
    fun officialAodAvailabilityIsDistinctFromUnknownHwtConstraints() {
        val profile = DeviceProfileCatalog.builtIn().profiles.single()

        assertEquals(true, profile.capabilities.alwaysOnDisplay.value)
        assertEquals(EvidenceStatus.VERIFIED_OFFICIAL, profile.capabilities.alwaysOnDisplay.status)
        assertEquals(EvidenceStatus.UNKNOWN, profile.capabilities.maximumAodOprPercent.status)
    }

    @Test
    fun catalogCanAddNewDeviceWithoutChangingConsumers() {
        val custom = DeviceProfiles.watchFit5Pro.copy(
            id = "example_custom_watch",
            displayName = "Example Custom Watch",
        )

        val extended = DeviceProfileCatalog.builtIn().plus(custom)

        assertEquals(2, extended.profiles.size)
        assertEquals(custom, extended.get(custom.id))
        assertTrue(DeviceProfileCatalog.builtIn().get(custom.id) == null)
    }

    @Test(expected = IllegalArgumentException::class)
    fun catalogRejectsDuplicateIds() {
        val profile = DeviceProfiles.watchFit5Pro
        DeviceProfileCatalog(listOf(profile, profile))
    }

    @Test(expected = IllegalArgumentException::class)
    fun addingDuplicateIdDoesNotSilentlyReplaceExistingProfile() {
        DeviceProfileCatalog.builtIn().plus(DeviceProfiles.watchFit5Pro)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownEvidenceCannotCarryAnUnverifiedValue() {
        Evidence(value = 42, status = EvidenceStatus.UNKNOWN)
    }

    @Test(expected = IllegalArgumentException::class)
    fun sourcedEvidenceRequiresSourceReference() {
        Evidence(value = 42, status = EvidenceStatus.VERIFIED_OFFICIAL)
    }
}
