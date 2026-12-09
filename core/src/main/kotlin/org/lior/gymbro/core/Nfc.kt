package org.lior.gymbro.core

/**
 * Which station an NFC tag belongs to (the launcher opens it; user, 2026-12-09: "if I tap the NFC, it will be like
 * scanning the barcode").
 *
 * A tag is known by its id (UID): every tag has its own, and it never changes. What the tag holds (its NDEF records,
 * e.g. a link) may be the same on every machine of the gym, so it is used only where it cannot be mistaken:
 *  1. a station with this tag's id (linked on the station's edit page);
 *  2. a tag whose id is new at every tap (see [isRandomNfcId]) or missing: the one station whose linked tag holds the same;
 *  3. the one station whose QR code is exactly what the tag holds, or one of its records (the placard's QR code and NFC
 *     tag often carry the same link, and a QR code is on one station only), so a station with a QR code opens by NFC
 *     without linking the tag.
 * Deleted stations are never matched.
 */
data class NfcMatch(val station: Station, val by: String) {
    companion object {
        const val BY_ID = "id"
        const val BY_CONTENT = "ndef"
        const val BY_QR = "qr"
    }
}

/** An id that is new at every tap (ISO/IEC 14443-3: a 4-byte NFCID1 that starts with 08h), so it cannot tell a tag apart. */
fun isRandomNfcId(id: String?): Boolean = id != null && id.length == 8 && id.startsWith("08")

fun matchNfc(stations: List<Station>, id: String?, ndef: String?): NfcMatch? {
    val live = stations.filter { !it.deleted }
    val stableId = !id.isNullOrEmpty() && !isRandomNfcId(id)
    if (stableId) live.firstOrNull { it.nfcId == id }?.let { return NfcMatch(it, NfcMatch.BY_ID) }
    if (!ndef.isNullOrEmpty()) {
        if (!stableId) live.singleOrNull { it.nfcNdef == ndef }?.let { return NfcMatch(it, NfcMatch.BY_CONTENT) }
        val records = ndef.split('\n')
        live.singleOrNull { it.hasQr && (it.qrValue == ndef || it.qrValue in records) }?.let { return NfcMatch(it, NfcMatch.BY_QR) }
    }
    return null
}
