package org.lior.gymbro

import android.Manifest
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import com.google.android.material.snackbar.Snackbar
import org.lior.gymbro.core.Stats
import org.lior.gymbro.core.fmtWeight
import org.lior.gymbro.core.launcherOrder
import org.lior.gymbro.core.matchNfc
import java.time.ZoneId

/**
 * The launcher: pick the station you are working out on, by tapping its picture, by showing its QR code to the camera
 * (the scanner is on all the while this page is on the screen) or by holding the phone to its NFC tag (while NFC is on).
 * Each station shows the reps done on it today. The bar above the stations is the set entered last: tap it to change or
 * delete that set (edit / undo).
 */
class MainActivity : GymActivity() {
    private lateinit var grid: StationGrid
    private lateinit var empty: TextView
    private lateinit var banner: TextView
    private lateinit var cameraOff: TextView
    private lateinit var scanHint: TextView
    private lateinit var scanner: QrScanner
    /** A page is being opened (a second tap, scan or tag before it shows must not open another). */
    private var opening = false
    /** The tag that opened the last station; back on this page it is not taken again at once (the phone may still be at it). */
    private var lastNfcKey: String? = null
    private var nfcBlockedKey: String? = null
    private var nfcBlockedUntil = 0L

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        AppLog.i("main", "camera permission answered", "granted" to ok)
        updateCamera()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Repo.hasFolder) {
            AppLog.i("main", "no data folder yet: the setup page first")
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        grid = findViewById(R.id.main_grid)
        empty = findViewById(R.id.main_empty)
        banner = findViewById(R.id.main_banner)
        cameraOff = findViewById(R.id.main_camera_off)
        scanHint = findViewById(R.id.main_scan_hint)
        findViewById<ImageButton>(R.id.main_stats).setOnClickListener {
            AppLog.i("main", "statistics tapped")
            startActivity(Intent(this, StatsActivity::class.java))
        }
        findViewById<ImageButton>(R.id.main_add).setOnClickListener {
            AppLog.i("main", "add station tapped")
            startActivity(Intent(this, EditStationActivity::class.java))
        }
        findViewById<View>(R.id.main_last).setOnClickListener { editLastSet() }
        banner.setOnClickListener {
            AppLog.i("main", "storage banner tapped")
            startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_CHANGE, true))
        }
        cameraOff.setOnClickListener {
            AppLog.i("main", "camera permission asked from the scanner frame")
            permission.launch(Manifest.permission.CAMERA)
        }
        scanner = QrScanner(this, findViewById<PreviewView>(R.id.main_preview), "launcher") { value, format -> onCode(value, format) }
        if (!scanner.hasPermission) permission.launch(Manifest.permission.CAMERA)
    }

    private fun updateCamera() {
        val ok = scanner.hasPermission
        cameraOff.visibility = if (ok) View.GONE else View.VISIBLE
        scanHint.visibility = if (ok) View.VISIBLE else View.GONE
        showScanHint()
        if (ok) scanner.start()
    }

    private fun showScanHint() {
        scanHint.text = if (nfc.enabled) "Scan a QR or tap NFC" else "Scan a station's QR"
    }

    override fun onNfcStateChanged(on: Boolean) = showScanHint()

    override fun onResume() {
        super.onResume()
        opening = false
        scanner.enabled = true
        scanner.blockLast()
        nfcBlockedKey = lastNfcKey
        nfcBlockedUntil = SystemClock.elapsedRealtime() + NFC_BLOCK_MS
        updateCamera()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        scanner.enabled = false
    }

    private fun refresh() {
        val data = Repo.data
        val stations = launcherOrder(data.stations)
        val today = Stats.repsTodayByStation(data.uses, System.currentTimeMillis(), ZoneId.systemDefault())
        grid.removeAllViews()
        for (s in stations) {
            val tile = StationTile(this)
            tile.name = s.name
            tile.repsToday = today[s.id] ?: 0
            tile.contentDescription = s.name
            s.mainImage?.let { img ->
                val f = Repo.imageFile(img)
                ImageLoader.load(f, dp(200)) { bmp -> if (bmp != null) tile.bitmap = bmp }
            }
            tile.setOnClickListener {
                AppLog.i("main", "station tapped", "station" to s.name, "id" to s.id, "repsToday" to tile.repsToday)
                openStation(s.id, "grid")
            }
            tile.setOnLongClickListener {
                AppLog.i("main", "station long-pressed: edit", "station" to s.name, "id" to s.id)
                startActivity(Intent(this, EditStationActivity::class.java).putExtra(EditStationActivity.EXTRA_ID, s.id))
                true
            }
            grid.addView(tile)
        }
        empty.visibility = if (stations.isEmpty()) View.VISIBLE else View.GONE
        showLast()
        AppLog.i("main", "launcher shown", "stations" to stations.size, "withQr" to stations.count { it.hasQr },
            "withNfc" to stations.count { it.hasNfc }, "repsToday" to today.values.sum(), "nfc" to NfcReader.state(this),
            "lastSet" to data.lastUse?.id)
        // is the user's data folder still there?
        Thread {
            val ok = Repo.folderReachable()
            val failed = Repo.lastFolderWriteOk == false
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                when {
                    !ok -> showBanner("Your data folder (${Repo.folderDescription()}) cannot be reached, so the data is only on this phone's app storage. Tap to choose the folder again.")
                    failed -> showBanner("The last save to your data folder failed (${Repo.lastFolderError}). Tap to choose the folder again.")
                    else -> banner.visibility = View.GONE
                }
            }
        }.start()
    }

    /** The bar with the set entered last (hidden until the first set). */
    private fun showLast() {
        val bar = findViewById<View>(R.id.main_last)
        val data = Repo.data
        val u = data.lastUse
        if (u == null) {
            bar.visibility = View.GONE
            return
        }
        val name = data.station(u.stationId)?.name ?: u.stationName.ifEmpty { "?" }
        val text = SpannableStringBuilder("Last set: ")
        val from = text.length
        text.append(name)
        text.setSpan(StyleSpan(Typeface.BOLD), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.append("\n${u.reps} × ${fmtWeight(u.weight)} kg · difficulty ${u.difficulty} · ${Fmt.ago(u.time)}")
        if (u.editedAt > 0) text.append(" · changed")
        findViewById<TextView>(R.id.main_last_text).text = text
        bar.contentDescription = "Last set: $name, ${u.reps} reps, ${fmtWeight(u.weight)} kilograms. Tap to change or delete it."
        bar.visibility = View.VISIBLE
    }

    private fun editLastSet() {
        val u = Repo.data.lastUse ?: return
        AppLog.i("main", "last set tapped: edit / undo", "useId" to u.id, "station" to u.stationName, "time" to u.time,
            "reps" to u.reps, "weight" to u.weight, "difficulty" to u.difficulty)
        openPage(Intent(this, StationActivity::class.java).putExtra(StationActivity.EXTRA_USE_ID, u.id), "last set")
    }

    private fun showBanner(text: String) {
        if (banner.visibility != View.VISIBLE || banner.text != text) AppLog.w("main", "storage banner shown", "text" to text)
        banner.text = text
        banner.visibility = View.VISIBLE
    }

    private fun onCode(value: String, format: String) {
        val s = Repo.data.stationByQr(value)
        if (s != null) {
            AppLog.i("main", "QR matched a station", "station" to s.name, "id" to s.id, "value" to value)
            openStation(s.id, "qr")
        } else {
            AppLog.i("main", "QR of no station", "value" to value, "format" to format)
            Snackbar.make(grid, "Unknown code: $value", Snackbar.LENGTH_LONG)
                .setAction("Add station") {
                    AppLog.i("main", "add station from an unknown code", "value" to value)
                    startActivity(Intent(this, EditStationActivity::class.java)
                        .putExtra(EditStationActivity.EXTRA_QR, value).putExtra(EditStationActivity.EXTRA_QR_FORMAT, format))
                }.show()
        }
    }

    /** A station's NFC tag opens the station, like its QR code (user, 2026-12-09). */
    override fun onNfcTag(tag: NfcTag) {
        if (tag.key == nfcBlockedKey && SystemClock.elapsedRealtime() < nfcBlockedUntil) {
            AppLog.i("main", "NFC tag left: it opened the last station and the phone is still at it", "id" to tag.id)
            return
        }
        if (opening) {
            AppLog.i("main", "NFC tag left: a page is already opening", "id" to tag.id)
            return
        }
        val m = matchNfc(Repo.data.stations, tag.id, tag.ndef)
        if (m != null) {
            AppLog.i("main", "NFC tag matched a station", "station" to m.station.name, "id" to m.station.id, "by" to m.by,
                "tag" to tag.id)
            lastNfcKey = tag.key
            openStation(m.station.id, "nfc")
        } else {
            AppLog.i("main", "NFC tag of no station", "tag" to tag.id, "ndef" to tag.ndef)
            Snackbar.make(grid, "Unknown NFC tag. To link it, long-press its station", Snackbar.LENGTH_LONG)
                .setAction("Add station") {
                    AppLog.i("main", "add station from an unknown NFC tag", "tag" to tag.id)
                    startActivity(Intent(this, EditStationActivity::class.java)
                        .putExtra(EditStationActivity.EXTRA_NFC_ID, tag.id.ifEmpty { null })
                        .putExtra(EditStationActivity.EXTRA_NFC_NDEF, tag.ndef))
                }.show()
        }
    }

    private fun openStation(id: String, source: String) =
        openPage(Intent(this, StationActivity::class.java).putExtra(StationActivity.EXTRA_ID, id).putExtra(StationActivity.EXTRA_SOURCE, source),
            "station ($source)")

    private fun openPage(i: Intent, what: String) {
        if (opening) {
            AppLog.i("main", "a page is already opening", "what" to what)
            return
        }
        opening = true
        scanner.enabled = false
        startActivity(i)
    }

    companion object {
        /** How long, back on the launcher, the tag that opened the last station is left alone. */
        private const val NFC_BLOCK_MS = 4000L
    }
}
