package com.takipsanplus.rfidtablet.domain.operation

/** Server-owned view IDs. Unknown IDs must never silently use the Zara write API. */
enum class OperationProfile(
    val viewId: Int,
    val packageListPath: String?,
    val packageStorePath: String?,
    val consignmentStorePath: String?
) {
    ZARA(0, "read/packages", "read/packageZaraTestStore", "read/consigmentZaraStore"),
    INDITEX(1, "read/packages", "read/packageZaraTestStore", "read/consigmentZaraStore"),
    HM(2, "read/packagesHm", "read/packageHmStore", "read/consignmentHmStore"),
    MS_UPC(3, "read/packagesMsUpc", "read/packageMsUpcStore", "read/consignmentMsUpcStore"),
    DECATHLON(4, "read/packagesDc", "read/packageDcStore", "read/consignmentDcStore"),
    HB(5, "read/packages", "read/packageHbStore", "read/consignmentHbStore"),
    TARGET(6, "read/packages", "read/packageTargetStore", "read/consignmentTargetStore"),
    LEVIS(7, "read/packages", "read/packageLevisStore", "read/consignmentLevisStore"),
    SCOTCH_SODA(8, "read/packages", "read/packageScotchsodaStore", "read/consignmentScotchsodaStore"),
    MS_UPC_ALT(15, "read/packagesMsUpc", "read/packageMsUpcStore", "read/consignmentMsUpcStore"),
    UNKNOWN(-1, null, null, null);

    val needsCountry: Boolean get() = this in setOf(HM, DECATHLON, HB, TARGET, LEVIS, SCOTCH_SODA)
    val needsImport: Boolean get() = this in setOf(HM, HB, TARGET, LEVIS, SCOTCH_SODA)

    companion object {
        fun fromViewId(viewId: Int): OperationProfile = entries.firstOrNull { it.viewId == viewId } ?: UNKNOWN
    }
}
