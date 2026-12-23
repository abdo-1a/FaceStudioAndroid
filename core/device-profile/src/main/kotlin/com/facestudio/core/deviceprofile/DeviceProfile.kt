package com.facestudio.core.deviceprofile

/** Provenance level for a device fact. Unknown values are represented without a value. */
enum class EvidenceStatus {
    VERIFIED_OFFICIAL,
    OBSERVED_SAMPLE,
    COMMUNITY_REPORT,
    UNKNOWN,
}

data class Evidence<T>(
    val value: T?,
    val status: EvidenceStatus,
    /** URL or repository-relative sample/document reference. */
    val sourceReference: String? = null,
    val note: String? = null,
) {
    init {
        if (status == EvidenceStatus.UNKNOWN) {
            require(value == null) { "UNKNOWN evidence must not carry an asserted value" }
        } else {
            require(value != null) { "$status evidence must carry a value" }
            require(!sourceReference.isNullOrBlank()) { "$status evidence must cite its source" }
        }
    }

    companion object {
        fun <T> unknown(note: String? = null): Evidence<T> =
            Evidence(value = null, status = EvidenceStatus.UNKNOWN, note = note)

        fun <T> official(value: T, source: String, note: String? = null): Evidence<T> =
            Evidence(value, EvidenceStatus.VERIFIED_OFFICIAL, source, note)

        fun <T> observed(value: T, source: String, note: String? = null): Evidence<T> =
            Evidence(value, EvidenceStatus.OBSERVED_SAMPLE, source, note)

        fun <T> community(value: T, source: String, note: String? = null): Evidence<T> =
            Evidence(value, EvidenceStatus.COMMUNITY_REPORT, source, note)
    }
}

data class PixelSize(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "Pixel dimensions must be positive" }
    }
}

data class SafeInsetsPx(
    val top: Int,
    val right: Int,
    val bottom: Int,
    val left: Int,
) {
    init {
        require(listOf(top, right, bottom, left).all { it >= 0 }) { "Safe insets cannot be negative" }
    }
}

data class RefreshRateRangeHz(val minimum: Int, val maximum: Int) {
    init {
        require(minimum > 0 && maximum >= minimum) { "Invalid refresh-rate range" }
    }
}

data class DisplayProfile(
    /** Resolution as listed by the manufacturer, preserving its axis order. */
    val manufacturerResolution: Evidence<PixelSize>,
    /** Raster size found in watch-face samples; may use a different orientation convention. */
    val watchfaceCanvas: Evidence<PixelSize>,
    val diagonalInches: Evidence<Double>,
    val pixelDensityPpi: Evidence<Int>,
    val technology: Evidence<String>,
    val refreshRateHz: Evidence<RefreshRateRangeHz>,
    val safeInsetsPx: Evidence<SafeInsetsPx>,
)

data class DeviceCapabilities(
    /** Manufacturer-level AOD availability, not proof of a particular HWT AOD encoding. */
    val alwaysOnDisplay: Evidence<Boolean>,
    val maximumHwtPackageBytes: Evidence<Long>,
    val maximumLayerCount: Evidence<Int>,
    val supportedFonts: Evidence<List<String>>,
    val maximumAodOprPercent: Evidence<Double>,
) {
    init {
        maximumHwtPackageBytes.value?.let { require(it > 0L) }
        maximumLayerCount.value?.let { require(it > 0) }
        maximumAodOprPercent.value?.let { require(it in 0.0..100.0) }
    }
}

data class DeviceProfile(
    val id: String,
    val displayName: String,
    val deviceCode: Evidence<String>,
    val operatingSystem: Evidence<String>,
    val display: DisplayProfile,
    val capabilities: DeviceCapabilities,
) {
    init {
        require(id.isNotBlank()) { "Device profile id must not be blank" }
        require(displayName.isNotBlank()) { "Device profile displayName must not be blank" }
    }
}

/** Immutable registry; adding a profile does not require changing consumers or core engines. */
class DeviceProfileCatalog(profiles: Iterable<DeviceProfile>) {
    private val byId: Map<String, DeviceProfile>

    init {
        val entries = profiles.toList()
        val duplicateIds = entries.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(duplicateIds.isEmpty()) { "Duplicate device profile ids: ${duplicateIds.sorted()}" }
        byId = entries.associateBy { it.id }
    }

    val profiles: List<DeviceProfile>
        get() = byId.values.toList()

    fun get(profileId: String): DeviceProfile? = byId[profileId]

    fun plus(profile: DeviceProfile): DeviceProfileCatalog =
        DeviceProfileCatalog(profiles + profile)

    companion object {
        fun builtIn(): DeviceProfileCatalog = DeviceProfileCatalog(listOf(DeviceProfiles.watchFit5Pro))
    }
}

object DeviceProfiles {
    private const val HUAWEI_SPECS =
        "https://consumer.huawei.com/en/wearables/watch-fit5-pro/specs/"
    private const val HUAWEI_FEATURES =
        "https://consumer.huawei.com/en/wearables/watch-fit5-pro/"
    private const val SAMPLE_SPEC = "docs/hwt-spec/HWHD13_HWT_v2_Spec.md (OMA1911, OMA1927)"

    val watchFit5Pro = DeviceProfile(
        id = "huawei_watch_fit_5_pro",
        displayName = "Huawei Watch Fit 5 Pro",
        deviceCode = Evidence.observed(
            value = "HWHD13",
            source = SAMPLE_SPEC,
            note = "Screen code found in both analyzed HWT samples; not listed on the cited public product specification page.",
        ),
        operatingSystem = Evidence.unknown(
            note = "HarmonyOS version required for watch-face installation has not been established from the cited manufacturer specification.",
        ),
        display = DisplayProfile(
            manufacturerResolution = Evidence.official(
                PixelSize(width = 480, height = 408),
                HUAWEI_SPECS,
                note = "Huawei lists resolution as 480 × 408; stored in the same order as the source.",
            ),
            watchfaceCanvas = Evidence.observed(
                PixelSize(width = 408, height = 480),
                SAMPLE_SPEC,
                note = "Both analyzed HWT samples use a 408 × 480 raster canvas. Orientation convention differs from the manufacturer listing.",
            ),
            diagonalInches = Evidence.official(1.92, HUAWEI_SPECS),
            pixelDensityPpi = Evidence.official(328, HUAWEI_SPECS),
            technology = Evidence.official("AMOLED", HUAWEI_SPECS),
            refreshRateHz = Evidence.official(
                RefreshRateRangeHz(minimum = 1, maximum = 60),
                HUAWEI_FEATURES,
                note = "Huawei describes an adaptive 1–60 Hz LTPO refresh rate.",
            ),
            safeInsetsPx = Evidence.unknown(
                note = "No safe-area measurement is published in the cited sources or recorded in the HWT samples.",
            ),
        ),
        capabilities = DeviceCapabilities(
            alwaysOnDisplay = Evidence.official(
                true,
                HUAWEI_SPECS,
                note = "Huawei publishes battery-life figures with AOD enabled; HWT face-format constraints remain unknown.",
            ),
            maximumHwtPackageBytes = Evidence.unknown("No official HWT package-size limit recorded."),
            maximumLayerCount = Evidence.unknown("No official layer-count limit recorded."),
            supportedFonts = Evidence.unknown("No official watch-face font catalog recorded."),
            maximumAodOprPercent = Evidence.unknown("No verified OPR limit recorded for this device."),
        ),
    )
}
