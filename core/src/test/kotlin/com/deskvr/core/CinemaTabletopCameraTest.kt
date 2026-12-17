package com.deskvr.core

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.render.AvatarMesh
import com.deskvr.core.render.ThirdPersonCamera
import com.deskvr.core.screens.CinemaMode
import com.deskvr.core.screens.PalmUp
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.Tabletop
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaTabletopCameraTest {
    private fun screen(id: Int, yaw: Float, dist: Float = 1.2f, curved: Boolean = false) =
        ScreenState(id, ScreenKind.PC_MONITOR, ScreenPose(yaw, 0f, dist), ScreenSize.fromDiagonal(27f, 16f / 9f), curved = curved)

    // ------------------------------------------------------------------ cinema

    @Test fun cinemaSweepsUpAndBackToExactlyTheSamePlace() {
        val states = listOf(screen(1, 0.5f), screen(2, 0f), screen(3, -0.5f))
        val c = CinemaMode()
        c.enter(1, states, headYaw = 0f, headPos = Vec3.ZERO)
        assertTrue(c.active)
        val normal = states[0].rect
        // Starts where the screen is.
        assertNull(c.rectFor(1, normal, 16f / 9f))
        repeat(10) { c.step(100f, false) }
        assertEquals(1f, c.progress, 1e-6f)
        val big = c.rectFor(1, normal, 16f / 9f)!!
        assertEquals(CinemaMode.WIDTH_M / 2f, big.halfWidth, 1e-3f)
        // Straight ahead (where you looked), ~6 m away, curved around you.
        assertTrue(big.center.z < -5.5f && abs(big.center.x) < 1e-3f)
        assertEquals(CinemaMode.DISTANCE_M, big.curveRadius, 1e-6f)
        // Other screens gone, room dark.
        assertEquals(0f, c.alphaOf(2), 1e-4f)
        assertEquals(1f, c.alphaOf(1), 1e-6f)
        assertTrue(c.dim > 0.7f)
        // Nothing moved the layout: exit has nothing to put back.
        assertTrue(c.exit(states).isEmpty())
        assertFalse(c.active)
        assertTrue(c.visible)
        repeat(10) { c.step(100f, false) }
        assertFalse(c.visible)
        assertNull(c.rectFor(1, normal, 16f / 9f))
        assertEquals(1f, c.alphaOf(2), 1e-6f)
    }

    @Test fun cinemaPutsBackScreensThatMovedMeanwhile() {
        val states = listOf(screen(1, 0.5f), screen(2, 0f))
        val c = CinemaMode()
        c.enter(2, states, 0f, Vec3.ZERO)
        val moved = listOf(states[0].copy(pose = ScreenPose(1.2f, 0.3f, 2f)), states[1])
        val back = c.exit(moved)
        assertEquals(1, back.size)
        assertEquals(states[0].pose, back[0].pose)
    }

    @Test fun cinemaFollowsHeadYawAndCapsTallPictures() {
        val c = CinemaMode()
        c.enter(1, listOf(screen(1, 0f)), headYaw = 1.0f, headPos = Vec3(0.2f, 0f, 0f))
        val r = c.cinemaRect(16f / 9f)
        val dir = (r.center - Vec3(0.2f, 0f, 0f)).normalized()
        assertEquals(ScreenPose(1.0f, 0f, 1f).direction.x, dir.x, 0.05f)
        val tall = c.cinemaRect(9f / 16f)
        assertTrue(tall.halfHeight * 2f <= CinemaMode.MAX_HEIGHT_M + 1e-4f)
        assertTrue(CinemaMode.widthDeg() in 60f..75f)
    }

    @Test fun cinemaMidSweepIsBetweenBothPlaces() {
        val s = screen(1, 0f)
        val c = CinemaMode()
        c.enter(1, listOf(s), 0f, Vec3.ZERO)
        c.step(CinemaMode.SWEEP_MS / 2f, false)
        val mid = c.rectFor(1, s.rect, 16f / 9f)!!
        assertTrue(mid.halfWidth > s.rect.halfWidth && mid.halfWidth < CinemaMode.WIDTH_M / 2f)
        assertTrue(mid.center.z < s.rect.center.z && mid.center.z > -CinemaMode.DISTANCE_M)
        assertTrue(c.chromeDistance(1, 1.2f) in 1.2f..CinemaMode.DISTANCE_M)
    }

    // ------------------------------------------------------------------ tabletop

    @Test fun tabletopMiniaturesSitWhereTheScreensAre() {
        val states = listOf(screen(1, 0.6f), screen(2, 0f), screen(3, -0.6f, dist = 2f))
        val t = Tabletop()
        val palm = Vec3(0f, -0.3f, -0.4f)
        t.show(palm, Vec3.ZERO, states, fromHand = true)
        assertTrue(t.scale <= Tabletop.DEFAULT_SCALE)
        // Farthest screen edge within the model radius.
        for (s in states) assertTrue(t.miniature(s).center.distanceTo(palm) <= Tabletop.MAX_MODEL_RADIUS_M + 1e-3f)
        // Straight-ahead screen is straight ahead of the model's centre.
        val m2 = t.miniature(states[1]).center
        assertTrue(m2.z < palm.z && abs(m2.x - palm.x) < 1e-4f)
        // Round trip.
        val w = t.toWorld(t.toModel(Vec3(0.3f, 0.1f, -1f)))
        assertEquals(0.3f, w.x, 1e-4f); assertEquals(-1f, w.z, 1e-4f)
    }

    @Test fun draggingAMiniatureMovesTheRealScreen() {
        val states = listOf(screen(1, 0f), screen(2, 0.7f))
        val t = Tabletop()
        val c = Vec3(0f, -0.25f, -0.45f)
        t.show(c, Vec3.ZERO, states, fromHand = false)
        val mini = t.miniature(states[0]).center
        // A ray from the eye straight at the miniature.
        val ray = Ray(Vec3.ZERO, mini.normalized())
        val (id, dist) = t.hit(ray, states)!!
        assertEquals(1, id)
        t.beginDrag(id, ray, dist, states)
        assertEquals(1, t.draggingId)
        // Point a bit to the left: the real screen goes to the left.
        val left = Ray(Vec3.ZERO, (mini + Vec3(-0.05f, 0f, 0f)).normalized())
        val (mid, pose) = t.dragTo(left)!!
        assertEquals(1, mid)
        assertTrue("yaw ${pose.yaw}", pose.yaw > 0.2f)
        assertTrue(pose.distance in ScreenPose.MIN_DISTANCE..ScreenPose.MAX_DISTANCE)
        assertEquals(1, t.endDrag())
        assertNull(t.draggingId)
    }

    @Test fun modelFollowsThePalmButNotWhileDragging() {
        val s = listOf(screen(1, 0f))
        val t = Tabletop()
        t.show(Vec3.ZERO, Vec3.ZERO, s, fromHand = true)
        t.follow(Vec3(0.1f, 0f, 0f), 1f)
        assertEquals(0.1f, t.center.x, 1e-5f)
        val r = Ray(Vec3(0f, 0f, 1f), Vec3(0f, 0f, -1f))
        t.beginDrag(1, r, 1f, s)
        t.follow(Vec3(0.5f, 0f, 0f), 1f)
        assertEquals(0.1f, t.center.x, 1e-5f)
    }

    @Test fun palmUpIsToldApartFromTheRecenterPalm() {
        // Recenter: palm held up toward you, fingers straight up the picture, no lean.
        assertFalse(PalmUp.isPalmUp(0f, -120f, 5f, wristY = 0.6f))
        // Palm up in front of you: fingers lean away from the camera.
        assertTrue(PalmUp.isPalmUp(5f, -40f, 70f, wristY = 0.7f))
        // Same lean but high in the view (reaching up): not the tabletop.
        assertFalse(PalmUp.isPalmUp(5f, -40f, 70f, wristY = 0.2f))
        // Hand hanging down.
        assertFalse(PalmUp.isPalmUp(0f, 100f, 80f, wristY = 0.8f))
    }

    // ------------------------------------------------------------------ third-person camera

    @Test fun cameraStartsBehindYourShoulderAndLooksAtYou() {
        val cam = ThirdPersonCamera()
        val head = Vec3(0f, 0f, 0f)
        cam.placeDefault(head, headYaw = 0f)
        assertTrue(cam.placed)
        // Behind you (+z) and to your right (+x).
        assertTrue("${cam.position}", cam.position.z > 0.5f && cam.position.x > 0.3f)
        cam.update(cam.aimPoint(head, Vec3(0f, 0f, -1.2f)), 1f)
        // Looks forward-ish, toward you and your screens.
        assertTrue(cam.forward.z < -0.5f)
        // The view matrix sends the target to the middle of the picture, in front of the camera.
        val v = cam.viewMatrix()
        val t = cam.target
        val x = v[0] * t.x + v[4] * t.y + v[8] * t.z + v[12]
        val y = v[1] * t.x + v[5] * t.y + v[9] * t.z + v[13]
        val z = v[2] * t.x + v[6] * t.y + v[10] * t.z + v[14]
        assertEquals(0f, x, 1e-3f); assertEquals(0f, y, 1e-3f); assertTrue(z < 0f)
    }

    @Test fun cameraNeverGoesInsideYourHeadAndSmoothsTheAim() {
        val cam = ThirdPersonCamera()
        cam.place(Vec3(0f, 0f, 2f), Vec3.ZERO)
        cam.moveTo(Vec3(0f, 0f, 0.05f), Vec3.ZERO)
        assertEquals(ThirdPersonCamera.MIN_DISTANCE_M, cam.position.length(), 1e-4f)
        cam.update(Vec3(1f, 0f, 0f), 0.016f)
        assertTrue(cam.target.x in 0.001f..0.2f)
        cam.lens = ThirdPersonCamera.Lens.WIDE
        assertTrue(cam.verticalFovDeg() > 55f)
    }

    // ------------------------------------------------------------------ avatar

    @Test fun avatarMeshFillsEveryVertexAndStaysAroundTheHead() {
        for (style in AvatarMesh.Style.entries) {
            val a = AvatarMesh(style)
            val eyes = Vec3(0.1f, 1.2f, 0.3f)
            a.build(eyes, Quat.fromYaw(0.4f), 0.016f)
            if (style == AvatarMesh.Style.NONE) { assertFalse(a.built); continue }
            assertTrue(a.built)
            assertEquals(a.skin.vertices.size, a.skin.w)
            assertEquals(a.goggles.vertices.size, a.goggles.w)
            for (part in listOf(a.skin, a.goggles)) {
                for (i in part.indices) assertTrue(i.toInt() * AvatarMesh.FLOATS_PER_VERTEX < part.vertices.size)
                var k = 0
                while (k < part.vertices.size) {
                    val p = Vec3(part.vertices[k], part.vertices[k + 1], part.vertices[k + 2])
                    assertTrue(p.distanceTo(eyes) < 0.75f)
                    k += AvatarMesh.FLOATS_PER_VERTEX
                }
            }
        }
    }

    @Test fun shouldersTurnLazilyAfterTheHead() {
        val a = AvatarMesh()
        a.build(Vec3.ZERO, Quat.IDENTITY, 0.016f)
        assertEquals(0f, a.bodyYaw, 1e-4f)
        a.build(Vec3.ZERO, Quat.fromYaw(0.3f), 0.016f)
        assertEquals(0f, a.bodyYaw, 1e-4f) // small glance: body stays
        repeat(200) { a.build(Vec3.ZERO, Quat.fromYaw(1.5f), 0.016f) }
        assertNotNull(a.bodyYaw)
        assertTrue("body ${a.bodyYaw}", a.bodyYaw > 1.0f)
    }
}

class CameraModelMeshTest {
    @org.junit.Test fun buildsEveryVertex() {
        val m = com.deskvr.core.render.CameraModelMesh()
        m.build(Vec3(1f, 1f, 1f), Vec3(0f, 0f, -1f))
        assertEquals(m.body.vertices.size, m.body.w)
        assertEquals(m.light.vertices.size, m.light.w)
    }
}
