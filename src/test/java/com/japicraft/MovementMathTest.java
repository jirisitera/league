package com.japicraft;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MovementMathTest {
    private final Pos spawn = new Pos(8, 64, 8);

    @Test
    void screenCenterHitsGroundUnderChampion() {
        Pos target = MovementMath.groundTarget(MovementMath.camera(spawn), Vec.ZERO);
        assertNotNull(target);
        assertEquals(spawn.x(), target.x(), 0.0001);
        assertEquals(spawn.z(), target.z(), 0.0001);
        assertEquals(64, target.y());
    }

    @Test
    void livingCameraEyesPreserveViewpointAndCursorProjection() {
        double eyeHeight = 1.74;
        Pos feet = MovementMath.cameraEntityPosition(spawn, eyeHeight);
        Pos eyes = feet.add(0, eyeHeight, 0);
        assertEquals(MovementMath.camera(spawn), eyes);
        Pos target = MovementMath.groundTarget(eyes, Vec.ZERO);
        assertNotNull(target);
        assertEquals(spawn.x(), target.x(), 0.0001);
        assertEquals(spawn.z(), target.z(), 0.0001);
    }

    @Test
    void screenAxesMatchTheCamera() {
        Pos camera = MovementMath.camera(spawn);
        assertTrue(MovementMath.groundTarget(camera, new Vec(1, 0, 0)).x() > spawn.x());
        assertTrue(MovementMath.groundTarget(camera, new Vec(-1, 0, 0)).x() < spawn.x());
        assertTrue(MovementMath.groundTarget(camera, new Vec(0, -1, 0)).z() < spawn.z());
        assertTrue(MovementMath.groundTarget(camera, new Vec(0, 1, 0)).z() > spawn.z());
    }

    @Test
    void allCanvasCornersHitGroundInFrontOfCamera() {
        for (int x : new int[]{-1, 1}) {
            for (int y : new int[]{-1, 1}) {
                Pos target = MovementMath.groundTarget(MovementMath.camera(spawn), new Vec(x, y, 0));
                assertNotNull(target);
                assertTrue(Double.isFinite(target.x()));
                assertTrue(Double.isFinite(target.z()));
                assertEquals(64, target.y());
            }
        }
    }

    @Test
    void targetingMovesWithCameraAcrossChunkBoundaries() {
        Pos moved = spawn.add(128, 0, -96);
        Vec cursor = new Vec(0.7, -0.3, 0);
        Pos before = MovementMath.groundTarget(MovementMath.camera(spawn), cursor);
        Pos after = MovementMath.groundTarget(MovementMath.camera(moved), cursor);
        assertEquals(128, after.x() - before.x(), 0.0001);
        assertEquals(-96, after.z() - before.z(), 0.0001);
    }

    @Test
    void diagonalMovementHasTheSameSpeedAsStraightMovement() {
        Pos straight = MovementMath.step(spawn, spawn.add(10, 0, 0));
        Pos diagonal = MovementMath.step(spawn, spawn.add(10, 0, 10));
        assertEquals(4.5 / 20, straight.distance(spawn), 0.0001);
        assertEquals(straight.distance(spawn), diagonal.distance(spawn), 0.0001);
    }

    @Test
    void arrivalDoesNotOvershootOrDrift() {
        Pos target = spawn.add(0.01, 0, 0.01);
        Pos arrived = MovementMath.step(spawn, target);
        assertTrue(arrived.samePoint(target));
        assertEquals(arrived, MovementMath.step(arrived, target));
    }

    @Test
    void newDestinationImmediatelyChangesDirection() {
        Pos east = MovementMath.step(spawn, spawn.add(10, 0, 0));
        Pos west = MovementMath.step(east, spawn.add(-10, 0, 0));
        assertTrue(west.x() < east.x());
        assertEquals(90, west.yaw(), 0.0001);
    }

    @Test
    void upwardRayDoesNotCreateAnInvalidDestination() {
        assertNull(MovementMath.groundTarget(new Pos(0, 82, 0, 180, 0), Vec.ZERO));
    }
}
