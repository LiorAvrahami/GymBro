package org.lior.gymbro

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.slider.Slider
import org.lior.gymbro.core.Limits
import org.lior.gymbro.core.Station
import org.lior.gymbro.core.StationUse
import org.lior.gymbro.core.Stats
import org.lior.gymbro.core.fmtWeight
import org.lior.gymbro.core.matchNfc
import org.lior.gymbro.core.stepWeight
import java.time.ZoneId

/**
 * One station, opened from the launcher (a tap, its QR code or its NFC tag): the reps (6 to 15), the difficulty and the
 * weight of the set just done; Submit registers the set ("StationUse") and goes back to the launcher. Everything starts
 * at what was done last time on this station.
 *
 * Opened with [EXTRA_USE_ID] (the launcher's "edit / undo" bar, or a set in the statistics' history) the page changes a
 * set already entered (user, 2026-12-09: "if I made a mistake"): it starts at that set's values, Save keeps the change
 * (the set keeps its time), and the trash button, where the pencil is, deletes the set.
 */
class StationActivity : GymActivity() {
    private lateinit var station: Station
    /** The set being changed; null when a new set is entered. */
    private var changing: StationUse? = null
    private lateinit var reps: Slider
    private lateinit var difficulty: Slider
    private lateinit var weightText: TextView
    private var weight = 0.0
    private var openedAt = 0L
    private var source = ""
    private var submitted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val useId = intent.getStringExtra(EXTRA_USE_ID)
        if (useId != null) {
            val u = Repo.data.use(useId)
            if (u == null) {
                AppLog.w("station", "opened to change a set that is not there", "useId" to useId)
                Toast.makeText(this, "That set is not there any more", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            changing = u
            // the set's station, a deleted one too (its sets stay in the history)
            station = Repo.data.station(u.stationId)
                ?: Station(id = u.stationId, name = u.stationName.ifEmpty { "Unknown station" }, createdAt = 0)
        } else {
            val id = intent.getStringExtra(EXTRA_ID)
            val s = id?.let { Repo.data.station(it) }
            if (s == null || s.deleted) {
                AppLog.w("station", "opened for a station that is not there", "id" to id)
                finish()
                return
            }
            station = s
        }
        val s = station
        val e = changing
        source = intent.getStringExtra(EXTRA_SOURCE) ?: ""
        openedAt = savedInstanceState?.getLong("openedAt") ?: System.currentTimeMillis()
        setContentView(R.layout.activity_station)
        reps = findViewById(R.id.station_reps)
        difficulty = findViewById(R.id.station_difficulty)
        weightText = findViewById(R.id.station_weight)

        // a new set starts at the last set on this station, a set being changed at its own values
        val start = e ?: Stats.lastUse(Repo.data.uses, s.id)
        reps.value = (savedInstanceState?.getInt("reps") ?: start?.reps ?: Limits.REPS_DEFAULT).coerceIn(Limits.REPS_MIN, Limits.REPS_MAX).toFloat()
        difficulty.value = (savedInstanceState?.getInt("difficulty") ?: start?.difficulty ?: Limits.DIFFICULTY_DEFAULT)
            .coerceIn(Limits.DIFFICULTY_MIN, Limits.DIFFICULTY_MAX).toFloat()
        weight = savedInstanceState?.getDouble("weight") ?: start?.weight ?: 0.0
        if (e == null) {
            AppLog.i("station", "opened", "station" to s.name, "id" to s.id, "source" to source, "qr" to s.qrValue, "nfc" to s.nfcId,
                "increment" to s.weightIncrement, "lastUse" to start?.let { "${it.reps}x${fmtWeight(it.weight)} d${it.difficulty} at ${it.time}" })
        } else {
            AppLog.i("station", "opened to change a set", "station" to s.name, "stationId" to s.id, "stationDeleted" to s.deleted,
                "useId" to e.id, "set" to "${e.reps}x${fmtWeight(e.weight)} d${e.difficulty}", "time" to e.time,
                "editedAt" to e.editedAt, "isLastSet" to (Repo.data.lastUse?.id == e.id))
        }

        val repsValue = findViewById<TextView>(R.id.station_reps_value)
        val diffValue = findViewById<TextView>(R.id.station_difficulty_value)
        repsValue.text = reps.value.toInt().toString()
        diffValue.text = difficulty.value.toInt().toString()
        reps.addOnChangeListener { _, v, _ -> repsValue.text = v.toInt().toString() }
        difficulty.addOnChangeListener { _, v, _ -> diffValue.text = v.toInt().toString() }
        reps.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) = AppLog.i("station", "reps set", "reps" to slider.value.toInt())
        })
        difficulty.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) = AppLog.i("station", "difficulty set", "difficulty" to slider.value.toInt())
        })

        findViewById<ImageButton>(R.id.station_weight_up).setOnClickListener { changeWeight(1) }
        findViewById<ImageButton>(R.id.station_weight_down).setOnClickListener { changeWeight(-1) }
        weightText.setOnClickListener { typeWeight() }
        findViewById<ImageButton>(R.id.station_back).setOnClickListener {
            AppLog.i("station", "back tapped (nothing saved)", "station" to station.name, "changing" to changing?.id)
            finish()
        }
        findViewById<ImageView>(R.id.station_image).setOnClickListener {
            AppLog.i("station", "picture tapped: gallery", "images" to station.images.size)
            if (station.images.isEmpty()) Toast.makeText(this, "No pictures yet: add them with the pencil", Toast.LENGTH_SHORT).show()
            else startActivity(Intent(this, GalleryActivity::class.java).putExtra(GalleryActivity.EXTRA_ID, station.id))
        }
        val editButton = findViewById<ImageButton>(R.id.station_edit)
        if (e == null) {
            editButton.setOnClickListener {
                AppLog.i("station", "edit tapped", "station" to station.name)
                startActivity(Intent(this, EditStationActivity::class.java).putExtra(EditStationActivity.EXTRA_ID, station.id))
            }
        } else {
            // changing a set: the pencil's place deletes the set, and Submit saves the change
            editButton.setImageResource(R.drawable.ic_trash)
            editButton.setBackgroundResource(R.drawable.bg_danger)
            editButton.setPadding(dp(26), dp(26), dp(26), dp(26))
            editButton.contentDescription = "Delete this set"
            editButton.setOnClickListener { confirmDelete(e) }
            findViewById<TextView>(R.id.station_submit_text).text = "Save"
        }
        findViewById<android.view.View>(R.id.station_submit).setOnClickListener { submit() }
        show()
    }

    override fun onResume() {
        super.onResume()
        if (changing != null) return
        // back from editing: the station may have a new name, picture or increment, or be gone
        val s = Repo.data.station(station.id)
        if (s == null || s.deleted) { finish(); return }
        if (s != station) { station = s; show() }
    }

    private fun show() {
        findViewById<TextView>(R.id.station_name).text = station.name + if (station.deleted) " (deleted)" else ""
        val iv = findViewById<ImageView>(R.id.station_image)
        ImageLoader.into(iv, station.mainImage?.let { Repo.imageFile(it) }, dp(110), R.drawable.ic_dumbbell)
        val info = StringBuilder()
        val e = changing
        if (e != null) {
            info.append("Changing the set of ${Fmt.dateTime(e.time)} (${Fmt.ago(e.time)})\n")
            info.append("It was ${e.reps} × ${fmtWeight(e.weight)} kg, difficulty ${e.difficulty}")
            if (e.editedAt > 0) info.append("\n(changed before, ${Fmt.ago(e.editedAt)})")
        } else {
            val data = Repo.data
            val zone = ZoneId.systemDefault()
            val last = Stats.lastUse(data.uses, station.id)
            val today = data.uses.filter { it.stationId == station.id && Stats.dayOf(it.time, zone) == Stats.dayOf(System.currentTimeMillis(), zone) }
            if (today.isNotEmpty()) info.append("Today: ${today.size} sets, ${today.sumOf { it.reps }} reps\n")
            if (last != null) info.append("Last: ${last.reps} × ${fmtWeight(last.weight)} kg, difficulty ${last.difficulty}, ${Fmt.ago(last.time)}")
            else info.append("First time on this station")
        }
        findViewById<TextView>(R.id.station_info).text = info
        findViewById<TextView>(R.id.station_increment).text = "steps of ${fmtWeight(station.weightIncrement)} kg · tap the number to type it"
        weightText.text = fmtWeight(weight)
    }

    private fun changeWeight(steps: Int) {
        weight = stepWeight(weight, station.weightIncrement, steps)
        weightText.text = fmtWeight(weight)
        AppLog.i("station", if (steps > 0) "weight up" else "weight down", "weight" to weight)
    }

    private fun typeWeight() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(fmtWeight(weight))
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle("Weight used (kg)")
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                val v = input.text.toString().trim().replace(',', '.').toDoubleOrNull()
                if (v != null && v >= 0 && !v.isInfinite()) {
                    weight = v
                    weightText.text = fmtWeight(weight)
                    AppLog.i("station", "weight typed", "weight" to weight)
                } else AppLog.w("station", "weight typed but not a number", "text" to input.text.toString())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun submit() {
        if (submitted) return
        submitted = true
        val now = System.currentTimeMillis()
        val e = changing
        if (e != null) {
            saveChange(e, now)
            return
        }
        val u = StationUse(
            id = Repo.newId(),
            stationId = station.id,
            time = now,
            reps = reps.value.toInt(),
            weight = weight,
            difficulty = difficulty.value.toInt(),
            stationName = station.name,
            source = source,
            openedAt = openedAt,
        )
        AppLog.i("station", "submit tapped", "secondsOnPage" to (now - openedAt) / 1000)
        Repo.addUse(u)
        Toast.makeText(this, "${station.name}: ${u.reps} × ${fmtWeight(u.weight)} kg saved", Toast.LENGTH_SHORT).show()
        finish()
    }

    /** Save on a set being changed: its new reps, difficulty and weight; it keeps its id and its time. */
    private fun saveChange(e: StationUse, now: Long) {
        val r = reps.value.toInt()
        val d = difficulty.value.toInt()
        if (r == e.reps && d == e.difficulty && weight == e.weight) {
            AppLog.i("station", "save tapped: the set is unchanged, nothing saved", "useId" to e.id)
            Toast.makeText(this, "Nothing changed", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val u = e.copy(reps = r, weight = weight, difficulty = d, editedAt = now)
        AppLog.i("station", "save tapped: the set is changed", "useId" to e.id, "secondsOnPage" to (now - openedAt) / 1000)
        Repo.updateUse(u)
        Toast.makeText(this, "${station.name}: now ${u.reps} × ${fmtWeight(u.weight)} kg", Toast.LENGTH_SHORT).show()
        finish()
    }

    /** The trash button on a set being changed: the set goes (undo). */
    private fun confirmDelete(e: StationUse) {
        AppLog.i("station", "delete set tapped", "useId" to e.id)
        AlertDialog.Builder(this)
            .setTitle("Delete this set?")
            .setMessage("${station.name}: ${e.reps} × ${fmtWeight(e.weight)} kg, difficulty ${e.difficulty}\n${Fmt.dateTime(e.time)}")
            .setPositiveButton("Delete") { _, _ ->
                AppLog.i("station", "set deleted (undo)", "useId" to e.id)
                Repo.deleteUse(e.id)
                Toast.makeText(this, "Set deleted", Toast.LENGTH_SHORT).show()
                finish()
            }
            .setNegativeButton("Keep") { _, _ -> AppLog.i("station", "delete set cancelled", "useId" to e.id) }
            .show()
    }

    /** A tag opens nothing on this page (Submit or back first); another station's tag is pointed out. */
    override fun onNfcTag(tag: NfcTag) {
        val m = matchNfc(Repo.data.stations, tag.id, tag.ndef)
        AppLog.i("station", "NFC tag read on the station page", "tag" to tag.id, "matches" to m?.station?.name, "by" to m?.by,
            "thisStation" to (m?.station?.id == station.id))
        if (m != null && m.station.id != station.id) {
            val button = if (changing == null) "Submit" else "Save"
            Toast.makeText(this, "That is \"${m.station.name}\": $button or go back to open it", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::reps.isInitialized) return
        outState.putLong("openedAt", openedAt)
        outState.putInt("reps", reps.value.toInt())
        outState.putInt("difficulty", difficulty.value.toInt())
        outState.putDouble("weight", weight)
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_SOURCE = "source"
        /** A set to change instead of entering a new one. */
        const val EXTRA_USE_ID = "useId"
    }
}
