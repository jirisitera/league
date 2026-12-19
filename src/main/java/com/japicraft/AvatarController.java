package com.japicraft;

import net.kyori.adventure.text.Component;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.packet.server.play.BundlePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;

import java.util.concurrent.CompletableFuture;

/** One independent avatar/camera pair per connected player. */
final class AvatarController {
    private static final Tag<AvatarController> SESSION = Tag.Transient("avatarSession");
    private final Player player;
    private final LivingEntity avatar = new LivingEntity(EntityType.MANNEQUIN);
    // Matching entity types gives the avatar and camera the same client interpolation.
    private final LivingEntity camera = new LivingEntity(EntityType.MANNEQUIN);
    private final Entity mount = new Entity(EntityType.ITEM_DISPLAY);
    private Pos position = new Pos(8, MovementMath.GROUND_Y, 8);
    private Pos target = position;
    private int markerTicks;
    private boolean ready;

    private AvatarController(Player player) {
        this.player = player;
    }

    static CompletableFuture<Void> spawn(Player player, InstanceContainer instance) {
        disconnect(player);
        var session = new AvatarController(player);
        player.setTag(SESSION, session);
        player.setTag(League.MOUNT, session.mount);
        session.avatar.setNoGravity(true);
        session.avatar.setInvulnerable(true);
        session.avatar.setSilent(true);
        session.avatar.setCustomName(Component.text(player.getUsername() + "'s champion"));
        session.avatar.setCustomNameVisible(true);
        var mannequin = (MannequinMeta) session.avatar.getEntityMeta();
        // Reuse the authenticated skin (including slim/wide model data) without a lookup.
        var skin = player.getSkin();
        mannequin.setProfile(skin != null ? new ResolvableProfile(skin)
            : new ResolvableProfile(new GameProfile(player.getUuid(), player.getUsername())));
        mannequin.setDisplayedSkinParts((byte) 0x7f);
        mannequin.setDescription(null);
        mannequin.setImmovable(false);
        session.camera.setNoGravity(true);
        session.camera.setHasPhysics(false);
        session.camera.setInvisible(true);
        session.camera.setInvulnerable(true);
        session.camera.setSilent(true);
        session.mount.setNoGravity(true);
        // Every move explicitly synchronizes both entities. Avoid independent idle re-syncs.
        session.avatar.setSynchronizationTicks(Integer.MAX_VALUE);
        session.camera.setSynchronizationTicks(Integer.MAX_VALUE);
        // Keep automatic visibility active from spawn, including for mounted players.
        // An explicit rule also makes Minestom deliver movement directly instead of
        // buffering it per chunk, so our owner-side bundle includes both entities.
        session.avatar.updateViewableRule(viewer -> viewer.isOnline());
        session.camera.setAutoViewable(false);
        session.mount.setAutoViewable(false);
        return CompletableFuture.allOf(
            session.avatar.setInstance(instance, session.position),
            session.camera.setInstance(instance, session.cameraPosition(session.position)),
            session.mount.setInstance(instance, League.INPUT_POSITION)
        ).thenRun(() -> {
            if (player.getTag(SESSION) != session || !player.isOnline()) {
                session.removeEntities();
                return;
            }
            session.camera.addViewer(player);
            session.mount.addViewer(player);
            session.mount.addPassenger(player);
            session.ready = true;
            session.attachCamera();
        });
    }

    static void loaded(Player player) {
        var session = player.getTag(SESSION);
        if (session != null && session.ready) session.attachCamera();
    }

    private void attachCamera() {
        player.spectate(camera);
        InputManager.updateProbe(player);
    }

    private Pos cameraPosition(Pos avatarPosition) {
        return MovementMath.cameraEntityPosition(avatarPosition, camera.getEyeHeight());
    }

    static void click(Player player) {
        var session = player.getTag(SESSION);
        if (session == null || !session.ready) return;
        Pos destination = MovementMath.groundTarget(MovementMath.camera(session.position), InputManager.cursor(player));
        if (destination != null) {
            session.target = destination;
            session.markerTicks = 0;
            session.showDestination();
        }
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

    static void tick(Player player) {
        var session = player.getTag(SESSION);
        if (session == null || !session.ready) return;
        Pos next = MovementMath.step(session.position, session.target);
        if (next.samePoint(session.position)) return;
        if (++session.markerTicks >= 4) {
            session.markerTicks = 0;
            session.showDestination();
        }
        Pos cameraPosition = session.cameraPosition(next);
        var instance = player.getInstance();
        // Do not open a bundle across an asynchronous teleport. Retry on the next
        // player tick if either destination chunk still needs to finish loading.
        var chunks = CompletableFuture.allOf(
            instance.loadChunk(next.chunkX(), next.chunkZ()),
            instance.loadChunk(cameraPosition.chunkX(), cameraPosition.chunkZ())
        );
        if (!chunks.isDone()) return;
        chunks.join(); // Already complete; propagate loading failures without blocking.

        player.sendPacket(new BundlePacket());
        try {
            session.avatar.teleport(next).join();
            session.camera.teleport(cameraPosition).join();
            session.position = next;
        } finally {
            player.sendPacket(new BundlePacket());
        }
        // Moving the real body too keeps chunk streaming centered on the champion.
        session.mount.teleport(new Pos(next.x(), League.INPUT_POSITION.y(), next.z()));
    }

    static void disconnect(Player player) {
        var session = player.getTag(SESSION);
        player.removeTag(SESSION);
        player.removeTag(League.MOUNT);
        if (session != null) session.removeEntities();
    }

    private void removeEntities() {
        ready = false;
        avatar.remove();
        camera.remove();
        mount.remove();
    }
}
