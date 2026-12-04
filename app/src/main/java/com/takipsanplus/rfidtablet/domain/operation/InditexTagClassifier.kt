package com.takipsanplus.rfidtablet.domain.operation

/** Mirrors the legacy mobile reader's 16 byte Inditex tag classification. */
object InditexTagClassifier {
    fun isSecurityTag(epc: String): Boolean {
        if (epc.length != 32) return false
        val bytes = (0 until 16).map { index ->
            epc.substring(index * 2, index * 2 + 2).toIntOrNull(16) ?: return false
        }
        val version = (bytes[0] shr 3) and 0x1F
        if (version != 2) return false
        if (((bytes[3] shr 1) and 0x3F) == 0) return false
        val combined = (bytes[10] shl 8) or bytes[11]
        if (((combined shr 7) and 0x1F) == 0 || (bytes[11] and 0x7F) == 0) return false
        if ((bytes[12] or bytes[13] or bytes[14] or bytes[15]) == 0) return false
        return ((bytes[3] shr 7) and 1) == 0
    }
}
