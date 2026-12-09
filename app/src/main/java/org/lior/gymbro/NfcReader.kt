package org.lior.gymbro

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import android.nfc.tech.NfcB
import android.nfc.tech.NfcF
import android.nfc.tech.NfcV
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.lior.gymbro.core.isRandomNfcId

/**
 * One NFC tag as the phone read it: its id, what it holds, and everything else Android tells about it (for the log).
 */
class NfcTag(
    /** The tag's id (UID) in hex, e.g. "04A2B3C4D5E680"; "" when the tag has none. */
    val id: String,
    /**
     * What the tag holds, as text: each NDEF record's link or text, one per line (an Android app record is left out, it
     * only names an app); null when the tag holds nothing.
     */
    val ndef: String?,
    val techs: List<String>,
    /** The rest, for the log: the tag's technologies, their parameters, every NDEF record. */
    val details: Map<String, Any?>,
) {
    /** Tells one tag from another (the same tag read twice has the same key). */
    val key: String get() = "$id|${ndef.orEmpty()}"

    companion object {
        private const val HEX = "0123456789ABCDEF"
        private const val MAX_VALUE = 2000

        /** Reads what Android already knows of the tag (nothing is sent to the tag): safe on any thread. */
        fun from(tag: Tag): NfcTag {
            val idBytes = tag.id ?: ByteArray(0)
            val id = hex(idBytes)
            val techs = tag.techList.map { it.substringAfterLast('.') }
            val d = LinkedHashMap<String, Any?>()
            d["idBytes"] = idBytes.size
            d["randomId"] = isRandomNfcId(id)
            d["techs"] = techs
            detail(d, "nfcA") { NfcA.get(tag)?.let { "atqa=${hex(it.atqa)} sak=${hex(byteArrayOf(it.sak.toByte()))}" } }
            detail(d, "nfcB") { NfcB.get(tag)?.let { "applicationData=${hex(it.applicationData)} protocolInfo=${hex(it.protocolInfo)}" } }
            detail(d, "nfcF") { NfcF.get(tag)?.let { "manufacturer=${hex(it.manufacturer)} systemCode=${hex(it.systemCode)}" } }
            detail(d, "nfcV") { NfcV.get(tag)?.let { "dsfId=${it.dsfId.toInt() and 0xFF} responseFlags=${it.responseFlags.toInt() and 0xFF}" } }
            detail(d, "isoDep") { IsoDep.get(tag)?.let { "historicalBytes=${hex(it.historicalBytes)} hiLayerResponse=${hex(it.hiLayerResponse)}" } }
            detail(d, "mifareUltralight") { MifareUltralight.get(tag)?.let { "type=${ultralightType(it.type)}" } }
            // Android throws for some tags it takes for MIFARE Classic: kept to this one detail
            detail(d, "mifareClassic") { MifareClassic.get(tag)?.let { "type=${it.type} size=${it.size}" } }
            detail(d, "ndefFormatable") { NdefFormatable.get(tag)?.let { "yes (a tag with no NDEF yet)" } }
            var value: String? = null
            detail(d, "ndef") {
                Ndef.get(tag)?.let { n ->
                    val msg = n.cachedNdefMessage
                    val records: List<NdefRecord> = msg?.records?.toList() ?: emptyList()
                    d["ndefRecords"] = records.map { describe(it) }
                    value = records.mapNotNull { valueOf(it) }.joinToString("\n").take(MAX_VALUE).ifEmpty { null }
                    "type=${n.type} maxSize=${n.maxSize} writable=${n.isWritable} records=${records.size} bytes=${msg?.byteArrayLength ?: 0}"
                }
            }
            return NfcTag(id, value, techs, d)
        }

        private fun detail(d: MutableMap<String, Any?>, name: String, read: () -> String?) {
            try {
                read()?.let { d[name] = it }
            } catch (e: Throwable) {
                d[name] = "could not be read: $e"
            }
        }

        fun hex(b: ByteArray?): String {
            if (b == null) return ""
            val sb = StringBuilder(b.size * 2)
            for (x in b) {
                val v = x.toInt() and 0xFF
                sb.append(HEX[v shr 4]).append(HEX[v and 15])
            }
            return sb.toString()
        }

        private fun ultralightType(t: Int) = when (t) {
            MifareUltralight.TYPE_ULTRALIGHT -> "ultralight"
            MifareUltralight.TYPE_ULTRALIGHT_C -> "ultralight-c"
            else -> "unknown ($t)"
        }

        private fun isAppRecord(r: NdefRecord) =
            r.tnf == NdefRecord.TNF_EXTERNAL_TYPE && String(r.type, Charsets.US_ASCII) == "android.com:pkg"

        /** A record's content as text: a link, a text, or "mime:<type>:<content>"; null for an app record or an empty one. */
        private fun valueOf(r: NdefRecord): String? = when (r.tnf) {
            NdefRecord.TNF_WELL_KNOWN -> when {
                r.type.contentEquals(NdefRecord.RTD_URI) || r.type.contentEquals(NdefRecord.RTD_SMART_POSTER) -> r.toUri()?.toString()
                r.type.contentEquals(NdefRecord.RTD_TEXT) -> text(r.payload)
                else -> "well-known:${String(r.type, Charsets.US_ASCII)}:${printable(r.payload)}"
            }
            NdefRecord.TNF_ABSOLUTE_URI -> r.toUri()?.toString() ?: String(r.type, Charsets.UTF_8)
            NdefRecord.TNF_MIME_MEDIA -> "mime:${r.toMimeType()}:${printable(r.payload)}"
            NdefRecord.TNF_EXTERNAL_TYPE -> if (isAppRecord(r)) null else "ext:${String(r.type, Charsets.US_ASCII)}:${printable(r.payload)}"
            else -> null
        }

        /** A record for the log: its kind, type, id, size and content (an app record: the app it names). */
        private fun describe(r: NdefRecord): String {
            val payload: ByteArray = r.payload ?: ByteArray(0)
            val content = when {
                isAppRecord(r) -> "app=${String(payload, Charsets.UTF_8)}"
                else -> valueOf(r)?.let { "value=$it" } ?: "hex=${hex(payload.copyOf(minOf(payload.size, 64)))}"
            }
            return "${tnfName(r.tnf)} type=${String(r.type, Charsets.US_ASCII)} id=${hex(r.id)} payload=${payload.size}B $content"
        }

        private fun tnfName(t: Short) = when (t) {
            NdefRecord.TNF_EMPTY -> "empty"
            NdefRecord.TNF_WELL_KNOWN -> "well-known"
            NdefRecord.TNF_MIME_MEDIA -> "mime"
            NdefRecord.TNF_ABSOLUTE_URI -> "absolute-uri"
            NdefRecord.TNF_EXTERNAL_TYPE -> "external"
            NdefRecord.TNF_UNKNOWN -> "unknown"
            NdefRecord.TNF_UNCHANGED -> "unchanged"
            else -> "tnf$t"
        }

        /** An NFC Forum text record: a status byte (UTF-16 flag, language code length), the language code, the text. */
        private fun text(p: ByteArray?): String? {
            if (p == null || p.isEmpty()) return ""
            val status = p[0].toInt() and 0xFF
            val lang = status and 0x3F
            if (1 + lang > p.size) return null
            val charset = if ((status and 0x80) != 0) Charsets.UTF_16 else Charsets.UTF_8
            return String(p, 1 + lang, p.size - 1 - lang, charset)
        }

        private fun printable(p: ByteArray?): String {
            if (p == null || p.isEmpty()) return ""
            val s = String(p, Charsets.UTF_8)
            val ok = !s.contains('�') && s.all { it >= ' ' || it == '\n' || it == '\r' || it == '\t' }
            return if (ok) s else "hex:" + hex(p)
        }
    }
}

/**
 * Reads NFC tags for one page while it is on the screen (Android's reader mode: the page gets every tag, and a tag never
 * opens another app on top of GymBro). Only while NFC is turned on: with NFC off GymBro does nothing with it and never
 * asks to turn it on (user: "if I turned off NFC, then it means I don't really want to use NFC"). If NFC is turned on
 * while the page is on the screen, reading starts then.
 *
 * Every tag read goes to the log with all its details (see [NfcTag]). The same tag again within [AGAIN_MS] is not
 * delivered twice.
 */
class NfcReader(
    private val activity: Activity,
    private val onTag: (NfcTag) -> Unit,
    private val onState: (Boolean) -> Unit,
) {
    private val where = activity.javaClass.simpleName
    private val adapter: NfcAdapter? = try {
        NfcAdapter.getDefaultAdapter(activity.applicationContext)
    } catch (e: Exception) {
        AppLog.e("nfc", "could not get the phone's NFC", e, "where" to where)
        null
    }
    private val main = Handler(Looper.getMainLooper())
    private var resumed = false
    /** Reader mode is on for this page, as far as GymBro knows (NFC turned off ends it). */
    private var reading = false
    /** Reader mode was turned on while the page is shown: it is given back when the page goes. */
    private var requested = false
    private var watching = false
    private var lastKey: String? = null
    private var lastAt = 0L

    /** The phone has NFC. */
    val present: Boolean get() = adapter != null

    /** NFC is turned on. */
    val enabled: Boolean
        get() = try { adapter?.isEnabled == true } catch (e: Exception) { false }

    /** Called on one of Android's threads: the tag is read there, and handed to the page on the main thread. */
    private val callback = NfcAdapter.ReaderCallback { tag ->
        val t = try {
            NfcTag.from(tag)
        } catch (e: Throwable) {
            AppLog.e("nfc", "a tag could not be read", e, "where" to where)
            null
        }
        if (t != null) main.post { deliver(t) }
    }

    /** NFC turned on or off while the page is on the screen. */
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val st = intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, 0)
            if (st != NfcAdapter.STATE_ON && st != NfcAdapter.STATE_OFF) return
            val on = st == NfcAdapter.STATE_ON
            if (!on) reading = false
            update(if (on) "NFC turned on" else "NFC turned off")
            if (resumed) onState(on)
        }
    }

    fun resume() {
        resumed = true
        if (adapter == null) {
            logState("none")
            return
        }
        if (!watching) {
            try {
                // NFC's on/off broadcast comes from the system's NFC service, so the receiver must take it from outside
                // the app; no other app can send it (Android protects it)
                ContextCompat.registerReceiver(activity, receiver, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED)
                watching = true
            } catch (e: Exception) {
                AppLog.e("nfc", "could not watch NFC being turned on and off", e, "where" to where)
            }
        }
        update("page shown")
    }

    fun pause() {
        resumed = false
        val a = adapter ?: return
        if (watching) {
            try { activity.unregisterReceiver(receiver) } catch (_: Exception) {}
            watching = false
        }
        if (requested) {
            try {
                a.disableReaderMode(activity)
            } catch (e: Exception) {
                AppLog.e("nfc", "could not stop reading tags", e, "where" to where)
            }
        }
        requested = false
        reading = false
    }

    private fun update(why: String) {
        val a = adapter ?: return
        val on = enabled
        logState(if (on) "on" else "off")
        if (!on) {
            reading = false
            return
        }
        if (!resumed || reading) return
        try {
            a.enableReaderMode(activity, callback, FLAGS, null)
            reading = true
            requested = true
        } catch (e: Exception) {
            AppLog.e("nfc", "could not start reading tags", e, "where" to where, "why" to why)
        }
    }

    private fun logState(st: String) {
        if (st == loggedState) return
        loggedState = st
        when (st) {
            "on" -> AppLog.i("nfc", "NFC is on: GymBro reads tags while it is on the screen", "where" to where)
            "off" -> AppLog.i("nfc", "NFC is off: GymBro reads no tags and does not ask to turn NFC on", "where" to where)
            else -> AppLog.i("nfc", "this phone has no NFC", "where" to where)
        }
    }

    private fun deliver(t: NfcTag) {
        val now = SystemClock.elapsedRealtime()
        val again = t.key == lastKey && now - lastAt < AGAIN_MS
        lastKey = t.key
        lastAt = now
        AppLog.i("nfc", "tag read", "where" to where, "id" to t.id, "ndef" to t.ndef, "pageShown" to resumed, "again" to again,
            *t.details.toList().toTypedArray())
        if (!resumed || again) return
        onTag(t)
    }

    companion object {
        /** Every kind of tag; Android checks each tag for NDEF content (so that [NfcTag.ndef] is there) and beeps. */
        private val FLAGS = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NFC_BARCODE
        const val AGAIN_MS = 1500L

        /** What was last logged of NFC being on or off (logged when it changes, not on every page). */
        @Volatile private var loggedState: String? = null

        /** "on", "off", or "none" (the phone has no NFC). */
        fun state(context: Context): String = try {
            val a = NfcAdapter.getDefaultAdapter(context.applicationContext)
            when {
                a == null -> "none"
                a.isEnabled -> "on"
                else -> "off"
            }
        } catch (e: Exception) {
            "unknown ($e)"
        }
    }
}
