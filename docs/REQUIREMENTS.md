# GymBro — Requirements (living notes)

Status: **built**; NFC and edit / undo added 2026-12-09 (see README.md for how each screen works).

## Purpose
1. Track personal gym training and progress over time.
2. Track and guide the user through a live training session.

## Platform & architecture
- A **real installed app, not a web app**: native Android, Kotlin, built like https://github.com/LiorAvrahami/6SteP
  (GitHub Actions builds a signed APK and publishes it as a release).
- **Data durability is critical.** The data must survive app updates **and uninstalling**: it is kept in a folder the
  user picks (Storage Access Framework) as well as in the app; daily backups in that folder.

## Stations
- Example: Technogym "ARM CURL" (`reference/station-arm-curl-technogym.jpg`): a placard with a QR code.
- Choose the station by **scanning its QR code** or **tapping it in a grid of pictures**.

## The layout draft (`design/app_layout.free`, user 2026-11-24)
- **Launcher**: stats button (pie chart icon), add-station button, live camera view for the QR scanner (always on while
  the page is shown, except with the screen off). All stations on one screen: smaller buttons / more columns as needed.
  Next to each station: the reps done today on it. Stations without a barcode first, without splitting them visibly.
  For now a station is shown as the picture taken of it.
- **StationSelectedPage**: station image (opens the gallery of its images), station name label, back icon; reps
  slider 6–15 (big bold gray label); difficulty slider (big bold gray label); "weight used" numeric up/down in the
  station's increments (number left, big up/down triangle buttons right); pencil to edit the station; submit (check)
  — registers a "StationUse" and returns to the launcher.
- **NewStation**: station name; camera button for a **square** photo (then shows the photo; tapping again replaces it;
  a gray + in a lighter gray circle at its bottom right adds more images, shown in the gallery); QR scanner view that
  shows the scanned value; weight increment (keyboard input, default 5, light gray large bold).

## Statistics view (designed by Claude)
- A button that exports **all the user data to one file in Downloads**, for diagnostics: lots of logging, all the
  images and QR values included.

## NFC and edit / undo (user, 2026-12-09)
- "There's NFC in all of these stations": in the edit-station and new-station pages, holding the phone to the station's
  NFC reads it and links it to the station; on the launcher, tapping a station's NFC opens it, like scanning its QR code.
- Only while NFC is turned on. If NFC is off, never ask to turn it on ("if I turned off NFC, then it means I don't really
  want to use NFC").
- Undo or edit the last set: a button on the launcher opens the last set entered, to fix a mistake (e.g. a wrong
  weight) or delete it.

## Notes / decisions
- The first message said "after a minute, prompt a screen to select the reps". The layout draft replaced it: opening a
  station shows the page where the reps are entered, and Submit returns to the launcher.
- Difficulty: 1–10. Weights in kg. Reps/difficulty/weight start at the last set's values on that station.
- NFC (2026-12-09): a tag is matched by its id. An unlinked tag whose content equals a station's QR code opens that
  station. Content alone is not trusted otherwise (all the gym's tags may hold one link); only for a tag whose id
  changes at every tap. On pages other than the launcher and the edit page a tag only gets logged, so that it never
  opens another app over GymBro. A tag's link is stored with the station and in the export, like the QR values.
- The station grid's order is unchanged by NFC: stations without a QR code first, as the draft says.
- Edit / undo (2026-12-09): the launcher's "last set" bar opens the set entered last on the station page; Save keeps
  the change (the set keeps its time; `editedAt` marks it), the trash button deletes it. Sets in the statistics'
  history open the same way. When the app's and the folder's copies differ, the later change of a set wins.
