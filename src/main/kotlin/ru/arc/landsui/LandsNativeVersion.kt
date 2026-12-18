package ru.arc.landsui

/**
 * Version-specific public entry points missing from LandsAPI. Audited JAR hashes are in docs/lands-ui.md.
 * Names can be reused for unrelated operations in another build. Never probe a nearby release or
 * fall back to another row when a signature fails.
 */
internal enum class LandsNativeVersion(
    val version: String,
    val frameworkInstance: String,
    val playerIndex: String,
    val roleConfigType: String,
    val roleConfigGetter: String,
    val eventDispatcher: String,
    val autoMode: String,
    val fullHeight: String,
    val claimCalculator: String,
) {
    V8_9_6(
        "8.9.6", "BdHcv", "wGFda", "pdjAO.Dgduf.pdjAO", "SknVT",
        "framework.MNeU.wybtH", "nEN", "cKfg", "Vjrip.RLHXh.RLHXh",
    ),
    V9_4_0(
        "9.4.0", "DFkJL", "ePuVM", "pdjAO.UhzX.pdjAO", "JHesM",
        "framework.wioZV.wybtH", "GmGh", "rndpt", "ygtt.RLHXh.RLHXh",
    );

    companion object {
        fun find(version: String?): LandsNativeVersion? = entries.firstOrNull { it.version == version }

        fun requireKnown(version: String): LandsNativeVersion =
            requireNotNull(find(version)) { "Unsupported Lands version: $version" }
    }
}
