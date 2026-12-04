package com.takipsanplus.rfidtablet.domain.operation

/** Remaining documented API operations. Paths are fixed here, not accepted from UI input. */
enum class SupportEndpoint(val path: String, val method: Method) {
    VIEWS("read/views", Method.GET),
    LANGUAGE("read/lang", Method.GET),
    COUNTRY_CODES("read/countryCodeList", Method.GET),
    BOX_TYPES("read/boxTypes", Method.GET),
    ITEMS("read/items", Method.GET),
    DC_PACKAGE_DETAIL("read/packagesDcByPackageId", Method.GET),
    NOTIFICATIONS("read/getNotifications", Method.GET),
    MARK_NOTIFICATION_READ("read/changeNotificationStatus", Method.GET),
    DEVICE_SETTINGS("read/getSettings", Method.GET),
    SAVE_DEVICE_SETTINGS("read/setSettings", Method.GET),
    EDIT_PACKAGE_SIZE("read/packageSizeEdit", Method.GET),
    EDIT_PACKAGE_MODEL("read/packageModelEdit", Method.GET),
    EDIT_PACKAGE_COLOR("read/packageColorEdit", Method.GET),
    EDIT_PACKAGE_TYPE("read/packageTypeEdit", Method.GET),
    EDIT_PACKAGE_SHU("read/packageShuEdit", Method.POST),
    EDIT_PACKAGE_SSCC("read/packageSsCcEdit", Method.POST),
    CHECK_DC_EAN("read/itemDcEanControl", Method.POST),
    MATCH_DC_BARCODE("read/dcBarcodeMatch", Method.POST),
    SAVE_DC_BARCODE_MATCH("read/dcBarcodeMatchStore", Method.POST),
    SAVE_ALARM_TAG("read/saveAlarmTag", Method.POST);

    enum class Method { GET, POST }
}
