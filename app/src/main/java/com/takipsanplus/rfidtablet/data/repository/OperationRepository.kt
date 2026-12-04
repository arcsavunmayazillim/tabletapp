package com.takipsanplus.rfidtablet.data.repository

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.takipsanplus.rfidtablet.data.model.ShipmentPackageUi
import com.takipsanplus.rfidtablet.data.remote.OperationApiService
import com.takipsanplus.rfidtablet.domain.operation.NewConsignmentInput
import com.takipsanplus.rfidtablet.domain.operation.NewPackageInput
import com.takipsanplus.rfidtablet.domain.operation.OperationPayloads
import com.takipsanplus.rfidtablet.domain.operation.OperationProfile
import retrofit2.Response

interface OperationRepository {
    suspend fun eanCodes(token: String, companyId: Int): Result<Set<String>>
    suspend fun packages(token: String, profile: OperationProfile, consignmentId: Int, shipmentKey: String): Result<List<ShipmentPackageUi>>
    suspend fun createConsignment(token: String, companyId: Int, profile: OperationProfile, input: NewConsignmentInput): Result<Unit>
    suspend fun createPackage(token: String, companyId: Int, profile: OperationProfile, input: NewPackageInput): Result<String?>
    suspend fun deleteDcPackages(token: String, companyId: Int, consignmentId: Int, packageIds: List<String>): Result<Unit>
}

class OperationRepositoryImpl(private val api: OperationApiService) : OperationRepository {
    override suspend fun eanCodes(token: String, companyId: Int) = runCatching {
        checked(api.eanList(token.trim(), companyId)).getAsJsonArray("data")
            ?.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject?.text("ean_code")?.takeIf(String::isNotBlank) }
            ?.toSet().orEmpty()
    }
    override suspend fun packages(token: String, profile: OperationProfile, consignmentId: Int, shipmentKey: String) = runCatching {
        val path = requireNotNull(profile.packageListPath) { "Profil tanımsız" }
        var response = api.listPackages(path, token.trim(), consignmentId)
        if (profile == OperationProfile.HM && response.code() >= 500) {
            // The HM endpoint can fail after a successful write; the general list still exposes that package.
            response = api.listPackages("read/packages", token.trim(), consignmentId)
        }
        val raw = response.body()
        if (response.isSuccessful && raw?.text("errorMessage")?.contains("paket bulunamadı", true) == true) {
            return@runCatching emptyList<ShipmentPackageUi>()
        }
        val root = checked(response)
        val rows = root.getAsJsonArray("data") ?: JsonArray()
        rows.map { row -> row.asJsonObject.toPackageUi(profile, shipmentKey) }
    }

    override suspend fun createConsignment(token: String, companyId: Int, profile: OperationProfile, input: NewConsignmentInput) = runCatching {
        val path = requireNotNull(profile.consignmentStorePath) { "Profil tanımsız" }
        checked(api.storeConsignment(path, token.trim(), companyId, OperationPayloads.consignment(profile, input)))
        Unit
    }

    override suspend fun createPackage(token: String, companyId: Int, profile: OperationProfile, input: NewPackageInput) = runCatching {
        val path = requireNotNull(profile.packageStorePath) { "Profil tanımsız" }
        val root = checked(api.storePackage(path, token.trim(), companyId, OperationPayloads.packageBody(profile, input)))
        root.text("errorMessage").takeIf { it.isNotBlank() }
    }

    override suspend fun deleteDcPackages(token: String, companyId: Int, consignmentId: Int, packageIds: List<String>) = runCatching {
        val body = JsonObject().apply {
            add("dataList", JsonObject().apply {
                addProperty("consignmentId", consignmentId)
                addProperty("readType", "db")
                add("data", JsonArray().also { arr -> packageIds.forEach { id -> arr.add(JsonObject().apply { addProperty("id", id) }) } })
            })
        }
        checked(api.deleteDcPackages(token.trim(), companyId, body))
        Unit
    }

    private fun checked(response: Response<JsonObject>): JsonObject {
        if (!response.isSuccessful) error("HTTP ${response.code()}: ${response.message()}")
        val body = response.body() ?: error("Boş API yanıtı")
        if (!body.text("status").equals("success", true)) {
            error(body.text("errorMessage").ifBlank { "API işlemi başarısız" })
        }
        return body
    }
}

private fun JsonObject.text(key: String): String = get(key)?.takeUnless { it.isJsonNull }?.let {
    if (it.isJsonPrimitive) it.asString else ""
}.orEmpty()

private fun JsonObject.number(key: String): Int = text(key).toIntOrNull() ?: 0

private fun JsonObject.array(key: String): List<JsonElement> = get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()

private fun JsonObject.toPackageUi(profile: OperationProfile, shipmentKey: String): ShipmentPackageUi {
    val ms = profile == OperationProfile.MS_UPC || profile == OperationProfile.MS_UPC_ALT
    val dc = profile == OperationProfile.DECATHLON
    val items = when {
        ms -> array("epcs").mapNotNull { it.takeUnless { value -> value.isJsonNull }?.asString }
        dc -> array("items_dc").mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject?.text("epc")?.takeIf(String::isNotBlank) }
        else -> array("items").mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject?.text("epc")?.takeIf(String::isNotBlank) }
    }
    val id = if (ms) number("package_id") else number("id")
    val packageNo = if (dc) number("packageNo").takeIf { it > 0 } ?: id else number("package_no")
    val upcTotal = number("upcTotal")
    val extras = buildMap {
        if (ms) {
            put("epcTotal", number("epcTotal").toString())
            put("upcTotal", upcTotal.toString())
            array("upcs").forEachIndexed { index, element ->
                if (element.isJsonObject) put("UPC ${index + 1}", "${element.asJsonObject.text("upc")} (${element.asJsonObject.text("epcCount")})")
            }
        }
        if (dc) {
            put("expected", number("expected_items_dc_count").toString())
            put("pcb", text("pcb"))
            put("matchBarcode", text("matchBarcode"))
        }
    }
    return ShipmentPackageUi(
        id = id.toString(), shipmentId = shipmentKey, packageNo = packageNo.toString(),
        model = text("model").ifBlank { null }, size = text("size").ifBlank { null },
        barcode = text("barcode").ifBlank { null }, quality = null,
        color = text("color").ifBlank { null },
        readCount = if (ms) number("epcTotal") else if (dc) number("items_dc_count") else items.size,
        wrongFormatCount = number("wrong_format_count"),
        extraAlarmCount = array("extra_alarm_list").size,
        inditexQrFlag = text("inditex_qr_flag").equals("true", true),
        epcs = items, extraFields = extras
    )
}
