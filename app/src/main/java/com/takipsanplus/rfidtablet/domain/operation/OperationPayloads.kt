package com.takipsanplus.rfidtablet.domain.operation

import com.google.gson.JsonArray
import com.google.gson.JsonObject

data class NewConsignmentInput(
    val consigneeId: Int,
    val deliveryDate: String,
    val itemCount: Int,
    val orderName: String,
    val countryCode: String = "",
    val ssccCode: String = "",
    val importedRows: JsonArray = JsonArray()
)

data class NewPackageInput(
    val consignmentId: Int,
    val orderId: Int,
    val deviceId: Int,
    val packageNo: Int,
    val epcs: List<String>,
    val barcode: String,
    val weight: String = "0",
    val eanByEpc: Map<String, String> = emptyMap(),
    val extraAlarmEpcs: List<String> = emptyList()
)

/** JSON shape varies by profile; this is the only place that creates brand payloads. */
object OperationPayloads {
    fun consignment(profile: OperationProfile, input: NewConsignmentInput): JsonObject {
        require(profile != OperationProfile.UNKNOWN)
        val data = JsonObject().apply {
            if (profile == OperationProfile.MS_UPC || profile == OperationProfile.MS_UPC_ALT) {
                addProperty("consignee", input.consigneeId.toString())
            } else {
                addProperty("consignee", input.consigneeId)
            }
            addProperty("delivery_date", input.deliveryDate)
            addProperty("item_count", input.itemCount.toString())
        }
        when (profile) {
            OperationProfile.INDITEX, OperationProfile.ZARA -> {
                data.addProperty("consignee_id", input.consigneeId)
                data.addProperty("po_number", input.orderName)
            }
            OperationProfile.MS_UPC, OperationProfile.MS_UPC_ALT -> data.addProperty("po_number", input.orderName)
            OperationProfile.DECATHLON -> {
                data.addProperty("country_code", input.countryCode)
                data.addProperty("order_number", input.orderName)
            }
            OperationProfile.HM, OperationProfile.HB, OperationProfile.TARGET,
            OperationProfile.LEVIS, OperationProfile.SCOTCH_SODA -> {
                data.addProperty("country_code", input.countryCode)
                data.add("db_list", input.importedRows)
                when (profile) {
                    OperationProfile.HM -> {
                        data.addProperty("po_no", input.orderName)
                        data.addProperty("sscc_code", input.ssccCode)
                    }
                    OperationProfile.HB -> data.addProperty("po_number", input.orderName)
                    OperationProfile.TARGET, OperationProfile.SCOTCH_SODA -> {
                        data.addProperty("po_no", input.orderName)
                        data.addProperty("order_name", input.orderName)
                    }
                    OperationProfile.LEVIS -> {
                        data.addProperty("name", input.orderName)
                        data.addProperty("po_no", input.orderName)
                        data.addProperty("order_name", input.orderName)
                    }
                    else -> Unit
                }
            }
            OperationProfile.UNKNOWN -> error("Unknown profile")
        }
        return JsonObject().apply { add("dataList", data) }
    }

    fun packageBody(profile: OperationProfile, input: NewPackageInput): JsonObject {
        require(profile != OperationProfile.UNKNOWN)
        require(input.epcs.isNotEmpty())
        val data = JsonObject()
        if (profile == OperationProfile.DECATHLON) {
            require(input.epcs.all { !input.eanByEpc[it].isNullOrBlank() }) { "EAN eşlemesi eksik" }
            data.addProperty("consignmentId", input.consignmentId)
            data.addProperty("device_id", input.deviceId)
            data.addProperty("package", input.packageNo)
            val groups = JsonArray()
            input.epcs.groupBy { input.eanByEpc.getValue(it) }.forEach { (ean, epcs) ->
                groups.add(JsonObject().apply {
                    addProperty("ean", ean)
                    add("epcList", JsonArray().also { arr -> epcs.forEach { epc -> arr.add(epcItem(epc)) } })
                })
            }
            data.add("data", groups)
        } else {
            val ms = profile == OperationProfile.MS_UPC || profile == OperationProfile.MS_UPC_ALT
            data.addProperty("box_type_id", 1)
            if (ms) data.addProperty("consignmentId", input.consignmentId.toString())
            else data.addProperty("consignmentId", input.consignmentId)
            data.addProperty("device_id", input.deviceId)
            if (ms) data.addProperty("load_type", 1) else data.addProperty("load_type", "RFID")
            data.addProperty("model", "-")
            if (ms) {
                data.addProperty("orderId", input.orderId.toString())
                data.addProperty("package", input.packageNo.toString())
            } else {
                data.addProperty("orderId", input.orderId)
                data.addProperty("package", input.packageNo)
            }
            data.addProperty("size", "-")
            data.add("data", JsonArray().also { arr -> input.epcs.forEach { arr.add(epcItem(it)) } })
            if (!ms) {
                data.addProperty("barcode", input.barcode)
                data.addProperty("weight", input.weight)
            }
            if (profile == OperationProfile.INDITEX || profile == OperationProfile.ZARA) {
                data.addProperty("color", "-")
            }
            if (profile == OperationProfile.INDITEX) {
                data.add("extraAlarmList", JsonArray().also { arr -> input.extraAlarmEpcs.forEach { arr.add(JsonObject().apply { addProperty("epc", it) }) } })
            }
        }
        return JsonObject().apply { add("dataList", data) }
    }

    private fun epcItem(epc: String) = JsonObject().apply {
        addProperty("epc", epc)
        addProperty("notExpected", 0)
        addProperty("size", "UND")
    }
}
