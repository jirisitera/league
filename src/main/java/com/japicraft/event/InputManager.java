package com.japicraft.event;

import com.japicraft.avatar.AvatarController;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerPositionAndRotationPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerRotationPacket;
import net.minestom.server.network.packet.server.play.BundlePacket;
import net.minestom.server.network.packet.server.play.PlayerRotationPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.tag.Tag;

import java.util.List;

public class InputManager {
    private static final float YAW_LIMIT = 90;
    private static final float PITCH_LIMIT = 90f / (16f / 9f);
    private static final Tag<State> STATE = Tag.Transient("cursorInput");

    static void reset(Player player) {
        var state = new State();
        player.setTag(STATE, state);
        correct(player, state, 0, 0);
    }

    static void record(Player player, ClientPacket packet) {
        State state = player.getTag(STATE);
        if (state == null) {
            return;
        }
        float yaw, pitch, dx;
        switch (packet) {
            case ClientPlayerRotationPacket rotation -> {
                yaw = rotation.yaw();
                pitch = rotation.pitch();
                // rotation-only packets preserve turns larger than half a revolution.
                dx = yaw - state.rawYaw;
            }
            case ClientPlayerPositionAndRotationPacket move -> {
                // position packets wrap yaw; keep the input baseline continuous.
                dx = wrap(move.position().yaw() - state.rawYaw, 360);
                yaw = state.rawYaw + dx;
                pitch = move.position().pitch();
            }
            default -> {
                return;
            }
        }
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            return;
        }
        float dy = pitch - state.rawPitch;
        if (state.correcting) {
            // ignore in-flight movement and the rotation echo caused by our correction
            dx = dy = 0;
            if (Math.abs(wrap(yaw - state.correctionYaw, 360)) < 0.0001f && Math.abs(pitch - state.correctionPitch) < 0.0001f) {
                state.correcting = false;
                yaw = state.correctionYaw;
            }
        }
        state.yaw = Math.clamp(state.yaw + dx, -YAW_LIMIT, YAW_LIMIT);
        state.pitch = Math.clamp(state.pitch + dy, -PITCH_LIMIT, PITCH_LIMIT);
        state.rawYaw = yaw;
        state.rawPitch = pitch;
        state.cursorMode = AvatarController.hover(player);
        // rebase native pitch before its +/-90 degree stop traps vertical input
        if (!state.correcting && Math.abs(pitch) >= 75) {
            correct(player, state, wrap(yaw, 360), state.pitch);
        } else {
            updateProbe(player);
        }
    }

    public static Vec cursor(Player player) {
        State state = player.getTag(STATE);
        return state == null ? Vec.ZERO : new Vec(state.yaw / YAW_LIMIT, state.pitch / PITCH_LIMIT, 0);
    }

    public static void refreshHover(Player player) {
        State state = player.getTag(STATE);
        if (state == null) return;
        CursorMode mode = AvatarController.hover(player);
        if (mode != state.cursorMode) {
            state.cursorMode = mode;
            updateProbe(player);
        }
    }

    private static void correct(Player player, State state, float yaw, float pitch) {
        state.correcting = true;
        state.correctionYaw = yaw;
        state.correctionPitch = pitch;
        // deliver the probe and rotation together so the shader sees one baseline
        // slot 45 is the client's offhand slot in the player inventory
        player.sendPacket(new BundlePacket());
        updateProbe(player);
        player.sendPacket(new SetSlotPacket(0, 0, (short) 45, player.getEquipment(EquipmentSlot.OFF_HAND)));
        player.sendPacket(new PlayerRotationPacket(yaw, false, pitch, false));
        player.sendPacket(new BundlePacket());
    }

    public static void updateProbe(Player player) {
        State state = player.getTag(STATE);
        if (state == null) {
            return;
        }
        int mouseYaw = encode(state.yaw + 720, 1440, 16777215);
        int mousePitch = encode(state.pitch + 180, 360, 65535);
        int rawYaw = encode(wrap(state.correcting ? state.correctionYaw : state.rawYaw, 1440) + 720, 1440, 16777215);
        int rawPitch = encode((state.correcting ? state.correctionPitch : state.rawPitch) + 90, 180, 65535);
        // the shader decodes each angle pair from two colors: yaw uses 24 bits
        // pitch uses 16 bits. pixel (1, 19)'s blue channel selects the cursor sprite.
        // the spare blue channel in pixel (3, 19) pauses
        // prediction during corrections; pixel (4, 19) marks a valid probe
        player.setEquipment(EquipmentSlot.OFF_HAND, ItemStack.of(Material.ECHO_SHARD)
            .withItemModel("league:probe")
            .withCustomModelData(List.of(), List.of(), List.of(), List.of(
                new Color(mouseYaw >>> 16, (mouseYaw >>> 8) & 255, mousePitch >>> 8),
                new Color(mousePitch & 255, mouseYaw & 255, state.cursorMode.encoded),
                new Color(rawYaw >>> 16, (rawYaw >>> 8) & 255, rawPitch >>> 8),
                new Color(rawPitch & 255, rawYaw & 255, state.correcting ? 255 : 0),
                new Color(91, 126, 209)
            )));
    }

    private static int encode(float value, float range, int max) {
        return (int) Math.round(Math.clamp((double) value / range, 0, 1) * max);
    }

    private static float wrap(float angle, float range) {
        return ((angle + range / 2) % range + range) % range - range / 2;
    }

    public enum CursorMode {
        NORMAL(0), HOVER(127), ATTACK(255);

        final int encoded;

        CursorMode(int encoded) {
            this.encoded = encoded;
        }
    }

    private static final class State {
        float yaw, pitch, rawYaw, rawPitch;
        boolean correcting;
        float correctionYaw, correctionPitch;
        CursorMode cursorMode = CursorMode.NORMAL;
    }
}
