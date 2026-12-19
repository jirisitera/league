package com.japicraft.sound;

import com.japicraft.avatar.MovementMath;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.EntitySoundEffectPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.sound.SoundEvent;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Server-selected audio, mixed relative to the champion rather than the detached camera.
 */
public final class SoundManager {
    public static final double STEP_DISTANCE = 1.15;
    static final double HEARING_RANGE = 10;

    public static void playPersonal(Player player, Entity camera, Cue cue) {
        // An entity-bound vanilla sound follows the moving listener for the duration
        // of the sample, avoiding a stationary sound source trailing behind the camera.
        var random = ThreadLocalRandom.current();
        float pitch = cue.pitch * random.nextFloat(0.94f, 1.06f);
        player.sendPacket(new EntitySoundEffectPacket(cue.event, cue.category, camera.getEntityId(),
            cue.volume, pitch, random.nextLong()));
    }

    public static void play(Player player, Pos champion, Pos source, Cue cue) {
        double dx = source.x() - champion.x();
        double dz = source.z() - champion.z();
        double distance = Math.hypot(dx, dz);
        if (distance >= HEARING_RANGE) return;

        // Full volume nearby, then fade to silence based on ground distance to the champion.
        float volume = cue.volume * (float) Math.clamp((HEARING_RANGE - distance) / (HEARING_RANGE - 2), 0, 1);
        Pos camera = MovementMath.camera(champion);
        // Place the sound near the real client listener, with the original horizontal
        // direction preserved for stereo panning. Keep the offset small because vanilla
        // sound files apply their own attenuation in addition to the volume above.
        Pos origin = camera.add(dx * 0.25, 0, dz * 0.25);
        var random = ThreadLocalRandom.current();
        float pitch = cue.pitch * random.nextFloat(0.94f, 1.06f);
        player.sendPacket(new SoundEffectPacket(cue.event, cue.category, origin, volume, pitch, random.nextLong()));
    }

    public enum Cue {
        CHAMPION_STEP(SoundEvent.BLOCK_GRASS_STEP, Sound.Source.PLAYER, 0.3f, 1.0f),
        DASH(SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, Sound.Source.PLAYER, 0.75f, 1.15f),
        BOW_DRAW(SoundEvent.ITEM_CROSSBOW_LOADING_START, Sound.Source.PLAYER, 1.0f, 1.15f),
        BOW_FIRE(SoundEvent.ENTITY_ARROW_SHOOT, Sound.Source.PLAYER, 0.85f, 1.1f),
        ARROW_IMPACT(SoundEvent.ENTITY_ARROW_HIT, Sound.Source.PLAYER, 0.75f, 1.0f),
        ZOMBIE_GROAN(SoundEvent.ENTITY_ZOMBIE_AMBIENT, Sound.Source.HOSTILE, 0.5f, 0.95f),
        ZOMBIE_STEP(SoundEvent.BLOCK_GRASS_STEP, Sound.Source.HOSTILE, 0.35f, 0.9f),
        ZOMBIE_HURT(SoundEvent.ENTITY_ZOMBIE_HURT, Sound.Source.HOSTILE, 0.6f, 1.0f),
        ZOMBIE_MELEE(SoundEvent.ENTITY_PLAYER_ATTACK_STRONG, Sound.Source.HOSTILE, 1.0f, 0.9f),
        CHAMPION_HURT(SoundEvent.ENTITY_PLAYER_HURT, Sound.Source.PLAYER, 0.65f, 1.0f),
        ZOMBIE_DEATH(SoundEvent.ENTITY_ZOMBIE_DEATH, Sound.Source.HOSTILE, 0.8f, 1.0f),
        ZOMBIE_RESPAWN(SoundEvent.BLOCK_NOTE_BLOCK_PLING, Sound.Source.HOSTILE, 0.35f, 1.3f),
        CHAMPION_DEFEAT(SoundEvent.BLOCK_NOTE_BLOCK_BASS, Sound.Source.PLAYER, 0.8f, 0.75f);

        final SoundEvent event;
        final Sound.Source category;
        final float volume;
        final float pitch;

        Cue(SoundEvent event, Sound.Source category, float volume, float pitch) {
            this.event = event;
            this.category = category;
            this.volume = volume;
            this.pitch = pitch;
        }
    }
}
