package com.takipsanplus.rfidtablet.domain.operation

import com.takipsanplus.rfidtablet.data.model.packages.PackageEpcData
import com.takipsanplus.rfidtablet.data.model.packages.PackageZaraDataList
import com.takipsanplus.rfidtablet.data.model.packages.PackageZaraRequestModel

/** Existing Inditex reading contract, isolated from the shared scan session. */
object ZaraPackageAdapter {
    fun buildRequest(
        consignmentId: Int,
        orderId: Int,
        deviceId: Int,
        packageNo: Int,
        epcs: List<String>,
        barcode: String,
        extraAlarmEpcs: List<String> = emptyList()
    ): PackageZaraRequestModel = PackageZaraRequestModel(
        dataList = PackageZaraDataList(
            box_type_id = 1,
            consignmentId = consignmentId,
            device_id = deviceId,
            load_type = "RFID",
            model = "-",
            orderId = orderId,
            packageId = packageNo,
            size = "-",
            dataList = epcs.map(::PackageEpcData),
            barcode = barcode,
            weight = "0",
            extraAlarmList = extraAlarmEpcs.map(::PackageEpcData)
        )
    )
}
