package com.takipsanplus.rfidtablet.domain.operation

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** CSV headers must match the API model's db_list field names. JSON arrays are also accepted. */
object ImportRowsParser {
    fun parseDocument(profile: OperationProfile, name: String, bytes: ByteArray): JsonArray {
        require(bytes.isNotEmpty() && bytes.size <= 5_000_000) { "Ürün dosyası boş veya 5 MB sınırını aşıyor" }
        if (name.endsWith(".xlsx", true) || bytes.take(2) == listOf(0x50.toByte(), 0x4b.toByte())) {
            return xlsxRows(profile, bytes)
        }
        val content = bytes.toString(Charsets.UTF_8)
        if (profile == OperationProfile.HM && !content.trimStart().startsWith("[")) {
            return hmCsv(content)
        }
        return parse(content)
    }

    private fun hmCsv(content: String): JsonArray = JsonArray().apply {
        content.lineSequence().filter(String::isNotBlank).forEach { line ->
            val columns = line.split(';')
            require(columns.size >= 8) { "H&M CSV satırında 8 sütun bekleniyor" }
            if (columns[4].equals("gtin", true)) return@forEach
            add(JsonObject().apply {
                addProperty("gtin", columns[4].trim())
                addProperty("size", columns[6].trim())
                addProperty("season", columns[1].trim())
            })
        }
    }

    private fun xlsxRows(profile: OperationProfile, bytes: ByteArray): JsonArray {
        val fieldNames = when (profile) {
            OperationProfile.HB -> listOf("sku", "", "", "name", "part", "referans", "season", "size", "color", "count")
            OperationProfile.TARGET -> listOf(
                "po_number", "vendor_id", "department", "class", "item", "item_description",
                "vendor_style", "color", "size", "item_barcode", "vcp_quantity", "ssp_quantity",
                "total_item_qty", "item_unit_cost", "item_unit_retail", "country_origin", "hs_tariff",
                "shipping_documents", "assortment_item", "component_department", "component_class",
                "component_item", "component_item_desciprtion", "component_style", "component_assort_qty",
                "component_item_total_qty", "item_changed_date"
            )
            OperationProfile.SCOTCH_SODA -> listOf(
                "articleGroupNo", "articleGroupDescription", "articleStyle", "articleName", "colorId",
                "colorName", "searchName", "articleStopped", "yearSeason",
                "genderCollectionDescription", "supplierCode", "", "ean", "articleSize"
            )
            else -> emptyList()
        }
        require(fieldNames.isNotEmpty()) { "Bu profil için Excel eşlemesi yok; CSV/JSON kullanın" }
        val startRow = if (profile == OperationProfile.TARGET) 1 else 2
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "xl/sharedStrings.xml" || entry.name == "xl/worksheets/sheet1.xml") {
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= 20_000_000) { "Excel içeriği çok büyük" }
                        output.write(buffer, 0, count)
                    }
                    files[entry.name] = output.toByteArray()
                }
                zip.closeEntry()
            }
        }
        val shared = files["xl/sharedStrings.xml"]?.let { xmlBytes ->
            val document = parseXml(xmlBytes)
            document.getElementsByTagName("si").let { nodes ->
                (0 until nodes.length).map { index ->
                    val item = nodes.item(index) as Element
                    val texts = item.getElementsByTagName("t")
                    (0 until texts.length).joinToString("") { texts.item(it).textContent }
                }
            }
        }.orEmpty()
        val sheet = parseXml(requireNotNull(files["xl/worksheets/sheet1.xml"]) { "Excel ilk sayfası bulunamadı" })
        val rows = sheet.getElementsByTagName("row")
        return JsonArray().apply {
            for (index in 0 until rows.length) {
                val row = rows.item(index) as Element
                val rowNumber = row.getAttribute("r").toIntOrNull() ?: continue
                if (rowNumber <= startRow) continue
                val cells = mutableMapOf<Int, String>()
                val elements = row.getElementsByTagName("c")
                for (cellIndex in 0 until elements.length) {
                    val cell = elements.item(cellIndex) as Element
                    val column = columnIndex(cell.getAttribute("r"))
                    if (column < 0) continue
                    val raw = cell.getElementsByTagName("v").item(0)?.textContent
                        ?: cell.getElementsByTagName("t").item(0)?.textContent.orEmpty()
                    cells[column] = if (cell.getAttribute("t") == "s") shared.getOrNull(raw.toIntOrNull() ?: -1).orEmpty()
                    else raw.removeSuffix(".0")
                }
                if (cells.values.all(String::isBlank)) continue
                add(JsonObject().apply {
                    fieldNames.forEachIndexed { column, key ->
                        if (key.isNotBlank()) addProperty(key, cells[column].orEmpty().trim())
                    }
                })
            }
        }
    }

    private fun parseXml(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        isExpandEntityReferences = false
    }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun columnIndex(address: String): Int {
        val letters = address.takeWhile(Char::isLetter).uppercase()
        if (letters.isEmpty()) return -1
        return letters.fold(0) { value, char -> value * 26 + (char - 'A' + 1) } - 1
    }

    fun parse(text: String): JsonArray {
        val trimmed = text.trim().removePrefix("\uFEFF")
        if (trimmed.startsWith("[")) {
            val parsed = JsonParser.parseString(trimmed)
            require(parsed.isJsonArray) { "Ürün verisi JSON dizisi olmalı" }
            return parsed.asJsonArray
        }
        val rows = csvRows(trimmed)
        require(rows.size > 1) { "CSV dosyasında başlık ve en az bir ürün satırı olmalı" }
        val headers = rows.first().map { it.trim() }
        require(headers.all { it.isNotBlank() } && headers.distinct().size == headers.size) { "CSV başlıkları boş veya tekrar ediyor" }
        return JsonArray().apply {
            rows.drop(1).filter { row -> row.any(String::isNotBlank) }.forEach { values ->
                require(values.size <= headers.size) { "CSV satırında fazla sütun var" }
                add(JsonObject().apply {
                    headers.forEachIndexed { index, header -> addProperty(header, values.getOrElse(index) { "" }) }
                })
            }
        }
    }

    private fun csvRows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val fields = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '"' && quoted && index + 1 < text.length && text[index + 1] == '"' -> {
                    cell.append('"'); index++
                }
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> { fields += cell.toString(); cell.clear() }
                (char == '\n' || char == '\r') && !quoted -> {
                    fields += cell.toString(); cell.clear()
                    rows += fields.toList(); fields.clear()
                    if (char == '\r' && index + 1 < text.length && text[index + 1] == '\n') index++
                }
                else -> cell.append(char)
            }
            index++
        }
        require(!quoted) { "CSV tırnakları kapanmamış" }
        if (cell.isNotEmpty() || fields.isNotEmpty()) {
            fields += cell.toString(); rows += fields.toList()
        }
        return rows
    }
}
