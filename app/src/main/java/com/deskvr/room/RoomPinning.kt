package com.deskvr.room

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.deskvr.camera.ArCoreCamera
import com.deskvr.core.head.PositionFusion
import com.deskvr.core.math.Vec3
import com.deskvr.core.room.RoomFrame
import com.deskvr.core.room.RoomLockState
import com.deskvr.core.room.YawPose
import com.deskvr.core.screens.ScreenPose
import com.deskvr.screens.ScreenEntity
import com.google.ar.core.Anchor
import java.io.File
import kotlin.math.exp

/**
 * Screens pinned to real places in your room (Claude above the desk, YouTube on the wall beside it).
 *
 * In a session: each pinned screen hangs on an ARCore anchor, so walking around the room (position tracking)
 * leaves it where it is, and ARCore's own corrections keep it on the spot.
 *
 * Between sessions (goggles off, back later): ARCore starts a brand-new world each time, so DeskVR keeps
 * small pictures of flat, detailed spots near your pins ("landmarks", core.room.RoomFrame). When ARCore
 * recognises one, every pinned screen goes back exactly where it was. Until then, pinned screens sit where
 * they were relative to you (your seat), which is close if you sit at the same desk.
 *
 * Never worse than unpinned: tracking lost = everything holds still; a recognition that would put a screen in
 * the floor or across the house is ignored; no position tracking = screens behave as before.
 *
 * GL thread only (it uses ARCore's session through [ArCoreCamera]).
 */
class RoomPinning(private val dir: File, private val notify: (text: String, icon: String) -> Unit) {
    val room = RoomFrame()
    private val anchors = HashMap<Int, Anchor>()
    private var sessionId = -1
    private var landmarksSent = false
    private var captureDue = false
    @Volatile private var captureName: String? = null
    private var captureSinceMs = 0L
    private var trackedMs = 0L
    private var sessionStartMs = 0L
    private var lastLostMs = 0L
    @Volatile private var refusedNotice: String? = null

    /** Shown in the performance overlay and as notices. */
    var state = RoomLockState.NONE
        private set

    init {
        try {
            val f = File(dir, ROOM_FILE)
            if (f.exists()) room.decode(f.readText())
        } catch (e: Exception) { Log.w(TAG, "Room file unreadable: ${e.message}") }
    }

    /**
     * Once per frame, after the head position has been updated. [held] = screen ids a hand is holding.
     * Returns true when a screen's saved state changed (pin position), so the layout is saved.
     */
    fun update(ar: ArCoreCamera?, fusion: PositionFusion, screens: List<ScreenEntity>, held: (Int) -> Boolean, dtS: Float, nowMs: Long): Boolean {
        val pinned = screens.filter { it.state.pinned }
        refusedNotice?.let { refusedNotice = null; notify(it, "alert") }
        if (ar == null || !ar.running) {
            state = if (pinned.isEmpty()) RoomLockState.NONE else RoomLockState.NO_TRACKING
            return false
        }
        if (ar.sessionId != sessionId) {
            // A new ARCore world: old anchors and the old lock mean nothing now.
            sessionId = ar.sessionId
            anchors.clear()
            room.newSession()
            landmarksSent = false
            sessionStartMs = nowMs
            trackedMs = 0L
        }
        if (!landmarksSent && room.landmarks.isNotEmpty() && ar.trackingState == "tracking") {
            landmarksSent = true
            sendLandmarks(ar, null)
        }
        if (ar.trackingState != "tracking") {
            if (pinned.isNotEmpty()) state = RoomLockState.HELD
            lastLostMs = nowMs
            return false // hold everything where it is
        }
        var changed = false
        trackedMs += (dtS * 1000f).toLong()
        // A new landmark ARCore never managed to see again (too blurry, not flat): give up on it.
        if (captureName != null && nowMs - captureSinceMs > CAPTURE_TIMEOUT_MS) {
            Log.i(TAG, "Landmark $captureName was never recognised; dropped")
            captureName = null
            save()
        }
        // A landmark seen: lock the room (first time this session), or learn a just-captured landmark.
        for (s in ar.sightings) {
            val seen = YawPose(s.pos, YawPose.yawOfXAxis(s.xAxis))
            val name = captureName
            if (room.locked && name != null && s.name == name) {
                room.addLandmark(name, s.widthM, seen)
                captureName = null
                save()
                Log.i(TAG, "Landmark $name learned (${"%.2f".format(s.widthM)} m wide)")
            } else if (!room.locked) {
                val targets = pinned.mapNotNull { e -> e.state.roomPos?.let { room.preview(s.name, seen, it) } }
                val head = fusion.worldToAr(fusion.position)
                if (head != null && targets.isNotEmpty() && !RoomFrame.plausible(targets, head)) {
                    Log.w(TAG, "Landmark ${s.name} would move pinned screens somewhere impossible; ignored")
                    continue
                }
                if (room.sighted(s.name, seen)) {
                    Log.i(TAG, "Room recognised from landmark ${s.name}")
                    for (e in pinned) {
                        val rp = e.state.roomPos ?: continue
                        val a = room.toAr(rp) ?: continue
                        reanchor(ar, e, a)
                    }
                    // Pins made before the room was recognised now get room positions too.
                    changed = assignRoomPositions(ar, pinned) || changed
                    if (pinned.isNotEmpty()) notify("Pinned screens back in place", "pin")
                }
            }
        }
        // Not recognised after a while (moved house, different lighting): make this the room, so new pins and
        // moves are saved properly from now on. Pinned screens stay where they are now.
        if (!room.locked && pinned.isNotEmpty() && trackedMs > RELEARN_AFTER_MS) {
            room.startHere()
            Log.i(TAG, "Room not recognised in ${RELEARN_AFTER_MS / 1000} s: learning it again here")
            for (e in pinned) e.state = e.state.copy(roomPos = null)
            changed = assignRoomPositions(ar, pinned) || changed
            captureDue = true
            save()
        }
        // Pinned screens follow their anchors (smoothly, so a re-lock glides instead of jumping).
        val k = 1f - exp(-dtS / 0.2f)
        for (e in pinned) {
            if (held(e.id)) continue
            var a = anchors[e.id]
            if (a == null) {
                // Restored or pinned while the room isn't known: anchor where it is now (your seat's frame).
                val p = fusion.worldToAr(e.state.pose.center) ?: continue
                a = ar.createAnchor(p) ?: continue
                anchors[e.id] = a
            }
            val pa = ar.anchorPosition(a) ?: continue
            val w = fusion.arToWorld(pa) ?: continue
            val cur = e.state.pose.center
            if (cur.distanceTo(w) < 0.002f) continue
            val next = if (cur.distanceTo(w) > 3f) w else cur.lerp(w, k)
            poseAt(next)?.let { e.state = e.state.copy(pose = it) }
        }
        if (captureDue && room.locked && captureName == null) {
            captureDue = false
            captureLandmark(ar)
        }
        state = when {
            pinned.isEmpty() -> RoomLockState.NONE
            room.locked -> RoomLockState.LOCKED
            else -> RoomLockState.SEAT
        }
        return changed
    }

    /** Pin or unpin [e] where it is now. Returns the message to show. GL thread. */
    fun toggle(ar: ArCoreCamera?, fusion: PositionFusion, e: ScreenEntity, all: List<ScreenEntity>): Pair<String, String> {
        if (e.state.pinned) {
            anchors.remove(e.id)?.detach()
            e.state = e.state.copy(pinned = false, roomPos = null)
            return "Unpinned: this screen moves with layouts and recenter again" to "pinOff"
        }
        if (ar == null || !ar.running) return "Pinning to your room needs position tracking (Settings > Position tracking)" to "alert"
        if (ar.trackingState != "tracking") return "Can't see the room well enough. Look around slowly, then pin again." to "alert"
        val p = fusion.worldToAr(e.state.pose.center) ?: return "Room tracking is still starting. Try again in a moment." to "alert"
        val a = ar.createAnchor(p) ?: return "ARCore couldn't pin here. Look around slowly, then pin again." to "alert"
        anchors.remove(e.id)?.detach()
        anchors[e.id] = a
        e.state = e.state.copy(pinned = true)
        // The very first pin makes this the room.
        if (!room.locked && room.landmarks.isEmpty()) room.startHere()
        if (room.locked) {
            e.state = e.state.copy(roomPos = room.toRoom(p))
            // A picture of what you're looking at (the wall behind the screen), to find the room again next time.
            if (room.landmarks.size < RoomFrame.MAX_LANDMARKS) captureDue = true
            save()
            return "Pinned here. It stays put when you walk around or take the goggles off." to "pin"
        }
        return "Pinned. Look around the room so DeskVR recognises it and saves this spot." to "pin"
    }

    /** A hand let go of [e] after moving it: a pinned screen is pinned again at its new place. */
    fun moved(ar: ArCoreCamera?, fusion: PositionFusion, e: ScreenEntity) {
        if (!e.state.pinned || ar == null || !ar.running) return
        val p = fusion.worldToAr(e.state.pose.center) ?: return
        reanchor(ar, e, p)
        if (room.locked) e.state = e.state.copy(roomPos = room.toRoom(p))
    }

    /** A screen closed. */
    fun forget(id: Int) { anchors.remove(id)?.detach() }

    private fun reanchor(ar: ArCoreCamera, e: ScreenEntity, arPos: Vec3) {
        val a = ar.createAnchor(arPos) ?: return
        anchors.remove(e.id)?.detach()
        anchors[e.id] = a
    }

    private fun assignRoomPositions(ar: ArCoreCamera, pinned: List<ScreenEntity>): Boolean {
        var changed = false
        for (e in pinned) {
            if (e.state.roomPos != null) continue
            val a = anchors[e.id] ?: continue
            val p = ar.anchorPosition(a) ?: continue
            e.state = e.state.copy(roomPos = room.toRoom(p))
            changed = true
        }
        return changed
    }

    private fun captureLandmark(ar: ArCoreCamera) {
        val name = "lm${System.currentTimeMillis() / 1000}"
        ar.captureCentre { bmp ->
            // GL thread. Save the picture, then hand ARCore every landmark including this one.
            try {
                File(dir, "room-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } catch (e: Exception) { Log.w(TAG, "Landmark picture not saved: ${e.message}"); return@captureCentre }
            captureName = name
            captureSinceMs = android.os.SystemClock.uptimeMillis()
            sendLandmarks(ar, name to bmp)
        }
    }

    /** Gives ARCore the saved landmark pictures (plus a new one), off the GL thread. */
    private fun sendLandmarks(ar: ArCoreCamera, extra: Pair<String, Bitmap>?) {
        val list = ArrayList<Triple<String, Bitmap, Float>>()
        for (l in room.landmarks) {
            val f = File(dir, "room-${l.name}.png")
            val bmp = try { BitmapFactory.decodeFile(f.path) } catch (_: Exception) { null } ?: continue
            list += Triple(l.name, bmp, l.widthM)
        }
        if (extra != null) list += Triple(extra.first, extra.second, 0f)
        if (list.isEmpty()) return
        ar.setLandmarks(list) { refused ->
            if (extra != null && extra.first in refused) {
                // Not enough detail (a plain wall): pins still work this session; next time they come back seat-relative.
                captureName = null
                refusedNotice = "Pinned. Tip: a poster or shelf behind a pinned screen helps DeskVR find it again next time."
            }
        }
    }

    private fun save() {
        try {
            File(dir, ROOM_FILE).writeText(room.encode())
            // Pictures of landmarks no longer listed are deleted.
            val keep = room.landmarks.map { "room-${it.name}.png" }.toSet() + listOfNotNull(captureName?.let { "room-$it.png" })
            dir.listFiles { f -> f.name.startsWith("room-lm") && f.name.endsWith(".png") }?.forEach { if (it.name !in keep) it.delete() }
        } catch (e: Exception) { Log.w(TAG, "Room not saved: ${e.message}") }
    }

    companion object {
        private const val TAG = "DeskVR-Room"
        private const val ROOM_FILE = "room.txt"
        /** How long to look for a saved landmark before learning the room afresh. */
        private const val RELEARN_AFTER_MS = 60_000L
        /** How long a new landmark may take to be recognised in the session it was made in. */
        private const val CAPTURE_TIMEOUT_MS = 20_000L

        /** A screen pose (facing you, upright) with its centre at [p]; null for a point too close to be a screen. */
        fun poseAt(p: Vec3): ScreenPose? {
            if (p.length() < 0.3f) return null
            val pose = ScreenPose.fromPoint(p)
            return pose.copy(pitch = pose.pitch.coerceIn(-ScreenPose.MAX_PITCH, ScreenPose.MAX_PITCH))
        }
    }
}
