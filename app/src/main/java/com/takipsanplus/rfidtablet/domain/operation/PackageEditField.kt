package com.takipsanplus.rfidtablet.domain.operation

enum class PackageEditField(val label: String, val endpoint: SupportEndpoint) {
    SIZE("Beden", SupportEndpoint.EDIT_PACKAGE_SIZE),
    MODEL("Model", SupportEndpoint.EDIT_PACKAGE_MODEL),
    COLOR("Renk", SupportEndpoint.EDIT_PACKAGE_COLOR),
    SHU("SHU", SupportEndpoint.EDIT_PACKAGE_SHU),
    SSCC("SSCC / Barkod", SupportEndpoint.EDIT_PACKAGE_SSCC),
    TYPE("Koli tipi", SupportEndpoint.EDIT_PACKAGE_TYPE)
}
