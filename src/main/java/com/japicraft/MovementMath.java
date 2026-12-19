package com.japicraft;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;

/** Projection for the resource pack's 16:9 cursor canvas and a vanilla 70 degree FOV. */
final class MovementMath {
    static final double GROUND_Y = 64;
    static final double SPEED = 4.5;
    static final double CAMERA_HEIGHT = 12;
    static final double CAMERA_BACK = 9;
    static final float CAMERA_PITCH = (float) Math.toDegrees(Math.atan2(CAMERA_HEIGHT, CAMERA_BACK));
    private static final double TAN_HALF_FOV = Math.tan(Math.toRadians(70.0 / 2));
    private static final double ASPECT = 16.0 / 9;

    static Pos camera(Pos avatar) {
        return new Pos(avatar.x(), GROUND_Y + CAMERA_HEIGHT, avatar.z() + CAMERA_BACK, 180, CAMERA_PITCH);
    }

    static Pos cameraEntityPosition(Pos avatar, double eyeHeight) {
        // Projection uses the camera's eyes, while entity movement uses its feet.
        return camera(avatar).sub(0, eyeHeight, 0);
    }

    /** x and y range from -1 to 1; y increases downwards, as in the cursor shader. */
    static Pos groundTarget(Pos camera, Vec cursor) {
        double pitch = Math.toRadians(camera.pitch());
        // yaw 180 faces north (-Z), with screen right pointing east (+X).
        Vec forward = new Vec(0, -Math.sin(pitch), -Math.cos(pitch));
        Vec up = new Vec(0, Math.cos(pitch), -Math.sin(pitch));
        Vec ray = forward.add(new Vec(cursor.x() * TAN_HALF_FOV * ASPECT, 0, 0))
            .sub(up.mul(cursor.y() * TAN_HALF_FOV));
        if (ray.y() >= -0.0001) {
            return null;
        }
        double distance = (GROUND_Y - camera.y()) / ray.y();
        return new Pos(camera.x() + ray.x() * distance, GROUND_Y, camera.z() + ray.z() * distance);
    }

    static Pos step(Pos current, Pos target) {
        double dx = target.x() - current.x(), dz = target.z() - current.z();
        double distance = Math.hypot(dx, dz);
        if (distance < 0.0001) return current;
        double scale = Math.min(SPEED / 20, distance) / distance;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        return new Pos(current.x() + dx * scale, GROUND_Y, current.z() + dz * scale, yaw, 0);
    }
}
