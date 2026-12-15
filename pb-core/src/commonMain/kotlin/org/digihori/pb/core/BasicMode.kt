package org.digihori.pb.core

enum class BasicMode(val preferenceValue: String, val japaneseLabel: String, val englishLabel: String) {
    Extended("extended", "V1＋V2拡張（既定）", "V1 + V2 extensions (default)"),
    V1("v1", "V1準拠（PB-100）", "Strict V1 (PB-100)"),
    V2("v2", "V2準拠（PB-110）", "Strict V2 (PB-110)");

    val cassetteModel: PbCassetteModel
        get() = if (this == V1) PbCassetteModel.PB100 else PbCassetteModel.PB110

    companion object {
        const val PREFERENCE_KEY = "basicMode"

        fun fromPreference(value: String?): BasicMode =
            entries.firstOrNull { it.preferenceValue == value } ?: Extended
    }
}
