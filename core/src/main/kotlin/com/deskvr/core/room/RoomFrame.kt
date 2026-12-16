package com.deskvr.core.room

import com.deskvr.core.head.PositionFusion
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import kotlin.math.atan2

/** A position plus a heading (turn about the vertical axis). Gravity is shared, so this is all a room needs. */
data class YawPose(val pos: Vec3, val yaw: Float) {
    fun apply(p: Vec3): Vec3 = pos + Quat.fromYaw(yaw).rotate(p)
    fun inverseApply(p: Vec3): Vec3 = Quat.fromYaw(-yaw).rotate(p - pos)
    fun inverse(): YawPose = YawPose(Quat.fromYaw(-yaw).rotate(-pos), -yaw)
    /** This after [o]: (this * o).apply(p) == apply(o.apply(p)). */
    operator fun times(o: YawPose): YawPose = YawPose(apply(o.pos), PositionFusion.wrap(yaw + o.yaw))

    companion object {
        val IDENTITY = YawPose(Vec3.ZERO, 0f)
        /** Heading of a pose whose local +X axis is [x] (works for wall and table pictures alike). */
        fun yawOfXAxis(x: Vec3): Float = atan2(-x.z, x.x)
    }
}

/**
 * One saved picture of a flat, detailed spot in the room (a poster, a book shelf, a picture frame),
 * that ARCore can recognise again in a later session. [pose] is where it is in the ROOM frame.
 */
data class Landmark(val name: String, val widthM: Float, val pose: YawPose)

/**
 * The room frame: the coordinates pinned screens are saved in, so they survive taking the goggles off.
 *
 * ARCore starts a NEW, unrelated world every session (its local anchors don't persist), so the room frame
 * is tied to the real room by [Landmark]s: when ARCore sees one again, the room frame's place in this
 * session's ARCore world ([roomToAr]) is known and every pinned screen goes back exactly where it was.
 * Until then pinned screens sit where they were relative to you (your seat), which is close when you sit
 * at the same desk, and nothing is ever moved to a place that doesn't make sense (see [plausible]).
 */
class RoomFrame {
    val landmarks = ArrayList<Landmark>()
    /** Room frame -> this session's ARCore world; null until a landmark is seen (or the room is (re)made here). */
    var roomToAr: YawPose? = null
        private set
    /** Which landmark locked the room this session (for the log and the status line). */
    var lockedBy: String? = null
        private set

    val locked: Boolean get() = roomToAr != null

    /**
     * ARCore sees landmark [name] at [seenInAr]. Returns true when this locks the room for this session.
     * Once locked, later sightings change nothing: ARCore's own anchors keep pinned screens steady, and a
     * mistaken match must never throw every pinned screen across the room.
     */
    fun sighted(name: String, seenInAr: YawPose): Boolean {
        if (roomToAr != null) return false
        val lm = landmarks.firstOrNull { it.name == name } ?: return false
        roomToAr = seenInAr * lm.pose.inverse()
        lockedBy = name
        return true
    }

    /** What locking on [name] seen at [seenInAr] would make of a room point (to check plausibility first). */
    fun preview(name: String, seenInAr: YawPose, room: Vec3): Vec3? {
        val lm = landmarks.firstOrNull { it.name == name } ?: return null
        return (seenInAr * lm.pose.inverse()).apply(room)
    }

    /** Makes this session's ARCore world the room frame (first pin ever, or re-learning the room here). Forgets old landmarks. */
    fun startHere() {
        landmarks.clear()
        roomToAr = YawPose.IDENTITY
        lockedBy = "here"
    }

    /** Forgets this session's lock (ARCore restarted: its world is new). Landmarks stay. */
    fun newSession() { roomToAr = null; lockedBy = null }

    fun toAr(room: Vec3): Vec3? = roomToAr?.apply(room)
    fun toRoom(ar: Vec3): Vec3? = roomToAr?.inverseApply(ar)

    /** Saves a landmark seen at [poseInAr] (requires a lock). Replaces one of the same name; keeps at most [MAX_LANDMARKS]. */
    fun addLandmark(name: String, widthM: Float, poseInAr: YawPose): Boolean {
        val t = roomToAr ?: return false
        landmarks.removeAll { it.name == name }
        landmarks += Landmark(name, widthM, t.inverse() * poseInAr)
        while (landmarks.size > MAX_LANDMARKS) landmarks.removeAt(0)
        return true
    }

    fun encode(): String = buildString {
        append(HEADER).append('\n')
        for (l in landmarks) {
            append("landmark|").append(l.name).append('|').append(l.widthM).append('|')
            append(l.pose.pos.x).append('|').append(l.pose.pos.y).append('|').append(l.pose.pos.z).append('|').append(l.pose.yaw).append('\n')
        }
    }

    fun decode(text: String) {
        landmarks.clear()
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != HEADER) return
        for (line in lines.drop(1)) {
            val p = line.split('|')
            if (p.size != 7 || p[0] != "landmark") continue
            val nums = p.drop(2).map { it.toFloatOrNull() }
            if (nums.any { it == null || !it.isFinite() }) continue
            val n = nums.map { it!! }
            if (n[0] <= 0f || n[0] > 5f) continue
            landmarks += Landmark(p[1], n[0], YawPose(Vec3(n[1], n[2], n[3]), n[4]))
        }
        while (landmarks.size > MAX_LANDMARKS) landmarks.removeAt(0)
    }

    companion object {
        const val HEADER = "deskvr-room-v1"
        const val MAX_LANDMARKS = 4

        /**
         * Would putting pinned screens at [pinsAr] make sense for a head at [headAr]? Rejects a bad
         * recognition before it can throw screens into the floor or across the house: every screen must be
         * within [maxM] of you and between [minDy] and [maxDy] of your head height.
         */
        fun plausible(pinsAr: List<Vec3>, headAr: Vec3, maxM: Float = 8f, minDy: Float = -1.6f, maxDy: Float = 2.5f): Boolean =
            pinsAr.all {
                val d = it - headAr
                d.length() <= maxM && d.y >= minDy && d.y <= maxDy
            }
    }
}

/** What the room-pinning status line says. */
enum class RoomLockState(val text: String) {
    /** No screen is pinned. */
    NONE(""),
    /** Position tracking is off or ARCore is unavailable: pinned screens stay where they are relative to you. */
    NO_TRACKING("Pinned screens need position tracking"),
    /** Pinned screens are where they were relative to your seat; the room hasn't been recognised yet. */
    SEAT("Pinned screens: look around the room to lock them in place"),
    /** Pinned screens are anchored to the room. */
    LOCKED("Pinned screens locked to your room"),
    /** ARCore lost tracking: everything is held where it was. */
    HELD("Room tracking paused: screens held in place"),
}
