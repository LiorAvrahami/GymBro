package org.lior.gymbro

import androidx.appcompat.app.AppCompatActivity

/**
 * Every GymBro page. While a page is on the screen and NFC is on, the phone reads NFC tags for GymBro: the station's
 * edit page links a tag to the station, the launcher opens the station whose tag it is, and on every other page a tag
 * is only logged, so that a station's tag never opens another app (its link in the browser) over GymBro.
 * With NFC off nothing happens, and GymBro never asks to turn it on (see [NfcReader]).
 */
open class GymActivity : AppCompatActivity() {
    /** Made at the first use (in onCreate or later: it needs the page's context). */
    protected val nfc: NfcReader by lazy { NfcReader(this, { onNfcTag(it) }, { onNfcStateChanged(it) }) }

    override fun onResume() {
        super.onResume()
        nfc.resume()
    }

    override fun onPause() {
        nfc.pause()
        super.onPause()
    }

    /** A tag was read while the page is on the screen. */
    protected open fun onNfcTag(tag: NfcTag) {
        AppLog.i("nfc", "tag not used on this page", "page" to javaClass.simpleName, "id" to tag.id)
    }

    /** NFC was turned on or off while the page is on the screen. */
    protected open fun onNfcStateChanged(on: Boolean) {}
}
