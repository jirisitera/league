package com.japicraft.avatar;

import com.japicraft.League;
import com.japicraft.event.InputManager;
import com.japicraft.sound.SoundManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.packet.client.play.ClientInputPacket;
import net.minestom.server.network.packet.server.play.BundlePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * One independent avatar/camera pair per connected player.
 */
public final class AvatarController {
    static final double DASH_RANGE = 4;
    static final double DASH_SPEED = 16;
    static final int DASH_COOLDOWN = 60;
    private static final Tag<AvatarController> SESSION = Tag.Transient("avatarSession");
    private static final Pos SPAWN = new Pos(8, MovementMath.GROUND_Y, 8);
    private static final int DASH_MANA_COST = 20;
    private final Player player;
    private final LivingEntity avatar = new LivingEntity(EntityType.MANNEQUIN);
    // Matching entity types gives the avatar and camera the same client interpolation.
    private final LivingEntity camera = new LivingEntity(EntityType.MANNEQUIN);
    private final Entity mount = new Entity(EntityType.ITEM_DISPLAY);
    private final CombatController combat;
    private Pos position = SPAWN;
    private Pos target = position;
    private int markerTicks;
    private double stepDistance;
    private boolean ready;
    private boolean respawning;
    private boolean shiftHeld;
    private Pos dashTarget;
    private int dashCooldown;

    private AvatarController(Player player, InstanceContainer instance) {
        this.player = player;
        this.combat = new CombatController(player, avatar, camera, instance);
    }

    public static CompletableFuture<Void> spawn(Player player, InstanceContainer instance) {
        disconnect(player);
        var session = new AvatarController(player, instance);
        player.setTag(SESSION, session);
        player.setTag(League.MOUNT, session.mount);
        session.avatar.setNoGravity(true);
        session.avatar.setInvulnerable(true);
        session.avatar.setSilent(true);
        var mannequin = (MannequinMeta) session.avatar.getEntityMeta();
        // Online login supplies signed textures. Offline login supplies a synthetic UUID,
        // so send an unresolved name-only profile for the client's public skin lookup.
        var skin = player.getSkin();
        mannequin.setProfile(skin != null ? new ResolvableProfile(skin)
            : new ResolvableProfile(new ResolvableProfile.Partial(player.getUsername(), null, List.of())));
        mannequin.setDisplayedSkinParts((byte) 0x7f);
        mannequin.setDescription(null);
        mannequin.setImmovable(false);
        session.camera.setNoGravity(true);
        session.camera.setHasPhysics(false);
        session.camera.setInvisible(true);
        session.camera.setInvulnerable(true);
        // The client rejects entity-bound sound packets if their emitter is silent.
        // This invisible, floating camera is the emitter for explicit personal sounds.
        session.camera.setSilent(false);
        session.mount.setNoGravity(true);
        // Every move explicitly synchronizes both entities. Avoid independent idle re-syncs.
        session.avatar.setSynchronizationTicks(Integer.MAX_VALUE);
        session.camera.setSynchronizationTicks(Integer.MAX_VALUE);
        // Keep automatic visibility active from spawn, including for mounted players.
        // An explicit rule also makes Minestom deliver movement directly instead of
        // buffering it per chunk, so our owner-side bundle includes both entities.
        session.avatar.updateViewableRule(Player::isOnline);
        session.camera.setAutoViewable(false);
        session.mount.setAutoViewable(false);
        return CompletableFuture.allOf(
            session.avatar.setInstance(instance, session.position),
            session.camera.setInstance(instance, session.cameraPosition(session.position)),
            session.mount.setInstance(instance, League.INPUT_POSITION),
            session.combat.spawn(session.position)
        ).thenRun(() -> {
            if (player.getTag(SESSION) != session || !player.isOnline()) {
                session.removeEntities();
                return;
            }
            session.camera.addViewer(player);
            session.mount.addViewer(player);
            session.mount.addPassenger(player);
            session.combat.ready();
            session.ready = true;
            session.attachCamera();
            InputManager.refreshHover(player);
        });
    }

    public static void loaded(Player player) {
        var session = player.getTag(SESSION);
        if (session != null && session.ready) session.attachCamera();
    }

    public static InputManager.CursorMode hover(Player player) {
        var session = player.getTag(SESSION);
        if (session == null || !session.ready || session.respawning) return InputManager.CursorMode.NORMAL;
        return session.combat.updateHover(MovementMath.camera(session.position), InputManager.cursor(player));
    }

    public static void click(Player player) {
        var session = player.getTag(SESSION);
        if (session == null || !session.ready || session.respawning) return;
        Pos camera = MovementMath.camera(session.position);
        var cursor = InputManager.cursor(player);
        boolean attacking = session.combat.select(camera, cursor);
        InputManager.refreshHover(player);
        if (attacking) {
            session.target = session.dashTarget != null ? session.dashTarget : session.position;
            session.markerTicks = 0;
            return;
        }
        Pos destination = MovementMath.groundTarget(camera, cursor);
        if (destination != null) {
            session.target = destination;
            session.markerTicks = 0;
            session.showDestination();
        }
    }

    public static void input(Player player, ClientInputPacket input) {
        var session = player.getTag(SESSION);
        if (session == null) return;
        boolean pressed = input.shift() && !session.shiftHeld;
        session.shiftHeld = input.shift();
        if (pressed && session.ready && !session.respawning) session.startDash();
    }

    public static void tick(Player player) {
        var session = player.getTag(SESSION);
        if (session == null || !session.ready) return;
        session.advance();
        // Camera movement, zombie movement and deaths can change the hovered target
        // even while the player's mouse is stationary.
        InputManager.refreshHover(player);
    }

    public static void disconnect(Player player) {
        var session = player.getTag(SESSION);
        player.removeTag(SESSION);
        player.removeTag(League.MOUNT);
        if (session != null) session.removeEntities();
    }

    private void attachCamera() {
        player.spectate(camera);
        InputManager.updateProbe(player);
    }

    private Pos cameraPosition(Pos avatarPosition) {
        return MovementMath.cameraEntityPosition(avatarPosition, camera.getEyeHeight());
    }

    private void startDash() {
        if (dashTarget != null) return;
        if (dashCooldown > 0) {
            showDashCooldown();
            return;
        }
        Pos destination = MovementMath.groundTarget(MovementMath.camera(position), InputManager.cursor(player));
        if (destination == null) return;
        double distance = position.distance(destination);
        if (distance < 0.0001) return;
        if (!combat.trySpendMana(DASH_MANA_COST)) {
            player.sendActionBar(Component.text("Not enough mana", NamedTextColor.RED));
            return;
        }
        double fraction = Math.min(1, DASH_RANGE / distance);
        dashTarget = position.add((destination.x() - position.x()) * fraction, 0,
            (destination.z() - position.z()) * fraction);
        target = dashTarget;
        markerTicks = 0;
        combat.cancelAttack();
        dashCooldown = DASH_COOLDOWN;
        SoundManager.playPersonal(player, camera, SoundManager.Cue.DASH);
        showDashCooldown();
    }

    private void showDashCooldown() {
        if (dashCooldown == 0) {
            player.sendActionBar(Component.text("Dash ready", NamedTextColor.GREEN));
        } else {
            player.sendActionBar(Component.text(String.format(Locale.ROOT, "Dash  %.1fs", dashCooldown / 20.0),
                NamedTextColor.GRAY));
        }
    }

    private void showDashTrail(Pos from) {
        var dust = Particle.DUST.withProperties(new Color(110, 220, 255), 0.9f);
        avatar.sendPacketToViewers(new ParticlePacket(dust, true, true,
            from.x(), from.y() + 0.2, from.z(), 0.18f, 0.1f, 0.18f, 0, 4));
    }

    private void showDestination() {
        var dust = Particle.DUST.withProperties(new Color(80, 255, 100), 0.8f);
        // A small green ground ring, sent only to the player who issued the order.
        // Particles fade naturally, so retargeting leaves a brief click acknowledgement.
        for (int i = 0; i < 16; i++) {
            double angle = i * Math.PI * 2 / 16;
            player.sendPacket(new ParticlePacket(dust, true, true,
                target.x() + Math.cos(angle) * 0.45, target.y() + 0.15,
                target.z() + Math.sin(angle) * 0.45,
                0, 0, 0, 0, 1));
        }
    }

    private void advance() {
        if (dashCooldown > 0 && --dashCooldown % 10 == 0) showDashCooldown();
        if (combat.tick(position)) {
            respawning = true;
            dashTarget = null;
        }
        boolean dashing = dashTarget != null && !respawning;
        Pos attackStep = dashing || respawning ? null : combat.attackStep(position);
        Pos next;
        if (respawning) {
            target = SPAWN;
            next = SPAWN;
        } else if (dashing) {
            next = MovementMath.step(position, dashTarget, DASH_SPEED, 0);
        } else if (attackStep != null) {
            next = attackStep;
            target = position;
        } else {
            next = MovementMath.step(position, target);
        }
        if (next.equals(position)) {
            if (dashing) dashTarget = null;
            if (respawning) {
                stepDistance = 0;
                combat.respawned();
            }
            respawning = false;
            return;
        }
        if (attackStep == null && !respawning && !dashing && ++markerTicks >= 4) {
            markerTicks = 0;
            showDestination();
        }
        Pos cameraPosition = cameraPosition(next);
        var instance = player.getInstance();
        // Do not open a bundle across an asynchronous teleport. Retry on the next
        // player tick if either destination chunk still needs to finish loading.
        var chunks = CompletableFuture.allOf(
            instance.loadChunk(next.chunkX(), next.chunkZ()),
            instance.loadChunk(cameraPosition.chunkX(), cameraPosition.chunkZ())
        );
        if (!chunks.isDone()) return;
        chunks.join(); // Already complete; propagate loading failures without blocking.

        boolean moved = !next.samePoint(position);
        Pos previous = position;
        double traveled = position.distance(next);
        boolean wasRespawning = respawning;
        player.sendPacket(new BundlePacket());
        try {
            avatar.teleport(next).join();
            if (moved) {
                camera.teleport(cameraPosition).join();
            }
            position = next;
            if (dashing && next.samePoint(dashTarget)) dashTarget = null;
            if (attackStep != null) target = next;
            respawning = false;
        } finally {
            player.sendPacket(new BundlePacket());
        }
        // Moving the real body too keeps chunk streaming centered on the champion.
        if (wasRespawning) {
            stepDistance = 0;
            combat.respawned();
        }
        if (moved) {
            mount.teleport(new Pos(next.x(), League.INPUT_POSITION.y(), next.z()));
            if (dashing) {
                showDashTrail(previous);
                stepDistance = 0;
            } else if (!wasRespawning) {
                stepDistance += traveled;
                if (stepDistance >= SoundManager.STEP_DISTANCE) {
                    SoundManager.playPersonal(player, camera, SoundManager.Cue.CHAMPION_STEP);
                    stepDistance -= SoundManager.STEP_DISTANCE;
                }
            }
        }
    }

    private void removeEntities() {
        ready = false;
        combat.remove();
        avatar.remove();
        camera.remove();
        mount.remove();
    }
}
