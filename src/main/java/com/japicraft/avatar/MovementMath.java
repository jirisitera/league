package com.japicraft.avatar;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;

/**
 * Projection for the resource pack's 16:9 cursor canvas and a vanilla 70 degree FOV.
 */
public final class MovementMath {
    static final double GROUND_Y = 64;
    static final double SPEED = 4.5;
    static final double CAMERA_HEIGHT = 12;
    // Entity spawn packets encode pitch as an eight-bit angle, while movement syncs
    // use floats. Start at the nearest representable pitch to the original 12:9 view.
    static final float CAMERA_PITCH = 38 * (360f / 256f);
    // Keep the screen center on the champion at the quantized pitch.
    static final double CAMERA_BACK = CAMERA_HEIGHT / Math.tan(Math.toRadians(CAMERA_PITCH));
    private static final double TAN_HALF_FOV = Math.tan(Math.toRadians(70.0 / 2));
    private static final double ASPECT = 16.0 / 9;

    public static Pos camera(Pos avatar) {
        return new Pos(avatar.x(), GROUND_Y + CAMERA_HEIGHT, avatar.z() + CAMERA_BACK, 180, CAMERA_PITCH);
    }

    static Pos cameraEntityPosition(Pos avatar, double eyeHeight) {
        // Projection uses the camera's eyes, while entity movement uses its feet.
        return camera(avatar).sub(0, eyeHeight, 0);
    }

    /**
     * x and y range from -1 to 1; y increases downwards, as in the cursor shader.
     */
    static Pos groundTarget(Pos camera, Vec cursor) {
        Vec ray = cursorRay(camera, cursor);
        if (ray.y() >= -0.0001) {
            return null;
        }
        double distance = (GROUND_Y - camera.y()) / ray.y();
        return new Pos(camera.x() + ray.x() * distance, GROUND_Y, camera.z() + ray.z() * distance);
    }

    static Vec cursorRay(Pos camera, Vec cursor) {
        double pitch = Math.toRadians(camera.pitch());
        // yaw 180 faces north (-Z), with screen right pointing east (+X).
        Vec forward = new Vec(0, -Math.sin(pitch), -Math.cos(pitch));
        Vec up = new Vec(0, Math.cos(pitch), -Math.sin(pitch));
        return forward.add(new Vec(cursor.x() * TAN_HALF_FOV * ASPECT, 0, 0))
            .sub(up.mul(cursor.y() * TAN_HALF_FOV));
    }

    static Pos step(Pos current, Pos target) {
        return step(current, target, SPEED, 0);
    }

    /**
     * Move at the supplied speed and stop at the specified horizontal range.
     */
    static Pos step(Pos current, Pos target, double speed, double stopRange) {
        double dx = target.x() - current.x(), dz = target.z() - current.z();
        double distance = Math.hypot(dx, dz);
        if (distance < 0.0001 || distance <= stopRange) return current;
        double scale = Math.min(speed / 20, distance - stopRange) / distance;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        return new Pos(current.x() + dx * scale, GROUND_Y, current.z() + dz * scale, yaw, 0);
    }

    static Pos face(Pos current, Pos target) {
        double dx = target.x() - current.x(), dz = target.z() - current.z();
        if (Math.hypot(dx, dz) < 0.0001) return current;
        return current.withView((float) Math.toDegrees(Math.atan2(-dx, dz)), 0);
    }
}
