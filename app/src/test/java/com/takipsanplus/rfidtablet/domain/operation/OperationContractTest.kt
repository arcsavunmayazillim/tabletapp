package com.takipsanplus.rfidtablet.domain.operation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OperationContractTest {
    @Test fun allKnownProfilesHaveDedicatedPaths() {
        OperationProfile.entries.filter { it != OperationProfile.UNKNOWN }.forEach { profile ->
            assertTrue(profile.packageListPath!!.startsWith("read/"))
            assertTrue(profile.packageStorePath!!.startsWith("read/"))
            assertTrue(profile.consignmentStorePath!!.startsWith("read/"))
        }
    }

    @Test fun msPackageKeepsStringIdsAndOmitsBarcode() {
        val body = OperationPayloads.packageBody(
            OperationProfile.MS_UPC,
            NewPackageInput(12, 3, 7, 4, listOf("EPC1"), "SSCC")
        ).getAsJsonObject("dataList")
        assertTrue(body.get("consignmentId").asJsonPrimitive.isString)
        assertTrue(body.get("orderId").asJsonPrimitive.isString)
        assertTrue(body.get("package").asJsonPrimitive.isString)
        assertFalse(body.has("barcode"))
        assertEquals(1, body.getAsJsonArray("data").size())
    }

    @Test fun dcPackageGroupsEpcsUnderEan() {
        val body = OperationPayloads.packageBody(
            OperationProfile.DECATHLON,
            NewPackageInput(12, 3, 7, 4, listOf("A", "B"), "", eanByEpc = mapOf("A" to "EAN1", "B" to "EAN1"))
        ).getAsJsonObject("dataList")
        assertEquals(1, body.getAsJsonArray("data").size())
        assertEquals(2, body.getAsJsonArray("data")[0].asJsonObject.getAsJsonArray("epcList").size())
    }

    @Test fun hmSemicolonFileMapsLegacyColumns() {
        val rows = ImportRowsParser.parseDocument(
            OperationProfile.HM, "products.csv",
            "order;winter;product;variant;GTIN123;article;M;description".toByteArray()
        )
        assertEquals("GTIN123", rows[0].asJsonObject.get("gtin").asString)
        assertEquals("M", rows[0].asJsonObject.get("size").asString)
    }

    @Test fun hbWorkbookUsesLegacyColumnPositions() {
        val bytes = ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write("""<worksheet><sheetData><row r="3"><c r="A3" t="inlineStr"><is><t>SKU-1</t></is></c><c r="I3" t="inlineStr"><is><t>Blue</t></is></c><c r="J3"><v>3</v></c></row></sheetData></worksheet>""".toByteArray())
                zip.closeEntry()
            }
            output.toByteArray()
        }
        val row = ImportRowsParser.parseDocument(OperationProfile.HB, "items.xlsx", bytes)[0].asJsonObject
        assertEquals("SKU-1", row.get("sku").asString)
        assertEquals("Blue", row.get("color").asString)
        assertEquals("3", row.get("count").asString)
    }

    @Test fun inditexSecurityTagIsSeparatedFromInventoryTag() {
        val security = "10000002000000000000018100000001"
        val inventory = "10000082000000000000018100000001"
        assertTrue(InditexTagClassifier.isSecurityTag(security))
        assertFalse(InditexTagClassifier.isSecurityTag(inventory))
        assertFalse(InditexTagClassifier.isSecurityTag("INVALID"))
    }
}
