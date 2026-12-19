package com.japicraft;

import net.kyori.adventure.text.Component;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientPlayerRotationPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.CameraPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.network.player.ResolvableProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AvatarControllerTest {
    @Test
    @Timeout(30)
    void playersHaveTheirOwnSkinsMovementCamerasAndCleanup() {
        MinecraftServer.init(new Auth.Offline());
        try {
            InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
            RecordingConnection aliceConnection = new RecordingConnection();
            RecordingConnection bobConnection = new RecordingConnection();
            PlayerSkin aliceSkin = new PlayerSkin("alice-textures", "alice-signature");
            PlayerSkin bobSkin = new PlayerSkin("bob-textures", "bob-signature");
            Player alice = player("Alice", aliceSkin, aliceConnection, instance);
            Player bob = player("Bob", bobSkin, bobConnection, instance);
            InputManager.reset(alice);
            InputManager.reset(bob);
            AvatarController.spawn(alice, instance).join();
            AvatarController.spawn(bob, instance).join();

            Entity aliceAvatar = champion(instance, "Alice");
            Entity bobAvatar = champion(instance, "Bob");
            assertEquals(EntityType.MANNEQUIN, aliceAvatar.getEntityType());
            assertEquals(EntityType.MANNEQUIN, bobAvatar.getEntityType());
            var aliceMeta = (MannequinMeta) aliceAvatar.getEntityMeta();
            var bobMeta = (MannequinMeta) bobAvatar.getEntityMeta();
            assertEquals(new ResolvableProfile(aliceSkin), aliceMeta.getProfile());
            assertEquals(new ResolvableProfile(bobSkin), bobMeta.getProfile());
            assertEquals((byte) 0x7f, aliceMeta.getDisplayedSkinParts());
            assertNull(aliceMeta.getDescription());
            assertTrue(aliceAvatar.isViewer(bob));
            assertTrue(bobAvatar.isViewer(alice));

            Entity aliceCamera = camera(instance, aliceConnection);
            Entity bobCamera = camera(instance, bobConnection);
            assertNotEquals(aliceCamera.getEntityId(), bobCamera.getEntityId());
            assertEquals(EntityType.MANNEQUIN, aliceCamera.getEntityType());
            assertTrue(aliceCamera.isInvisible());
            assertTrue(aliceCamera.isViewer(alice));
            assertFalse(aliceCamera.isViewer(bob));
            assertFalse(bobCamera.isViewer(alice));
            assertNotSame(alice.getTag(League.MOUNT), bob.getTag(League.MOUNT));
            assertEquals(MovementMath.camera(aliceAvatar.getPosition()),
                aliceCamera.getPosition().add(0, aliceCamera.getEyeHeight(), 0));

            Pos aliceStart = aliceAvatar.getPosition();
            Pos bobStart = bobAvatar.getPosition();
            moveRight(alice);
            assertTrue(aliceConnection.packets.stream().anyMatch(ParticlePacket.class::isInstance));
            assertFalse(bobConnection.packets.stream().anyMatch(ParticlePacket.class::isInstance));
            AvatarController.tick(alice);
            AvatarController.tick(bob);
            assertTrue(aliceAvatar.getPosition().x() > aliceStart.x());
            assertEquals(bobStart, bobAvatar.getPosition());

            Pos aliceBeforeBobMoves = aliceAvatar.getPosition();
            moveRight(bob);
            AvatarController.tick(bob);
            assertTrue(bobAvatar.getPosition().x() > bobStart.x());
            assertEquals(aliceBeforeBobMoves, aliceAvatar.getPosition());

            // A new click relocates the ring to the new projected destination.
            InputManager.record(alice, new ClientPlayerRotationPacket(-45, 0, false, false));
            Pos newTarget = MovementMath.groundTarget(MovementMath.camera(aliceAvatar.getPosition()), InputManager.cursor(alice));
            int alicePacketCount = aliceConnection.packets.size();
            int bobPacketCount = bobConnection.packets.size();
            AvatarController.click(alice);
            var ring = aliceConnection.packets.subList(alicePacketCount, aliceConnection.packets.size())
                .stream().filter(ParticlePacket.class::isInstance).map(ParticlePacket.class::cast).toList();
            assertEquals(16, ring.size());
            assertEquals(newTarget.x(), ring.stream().mapToDouble(ParticlePacket::x).average().orElseThrow(), 0.0001);
            assertEquals(newTarget.z(), ring.stream().mapToDouble(ParticlePacket::z).average().orElseThrow(), 0.0001);
            assertEquals(bobPacketCount, bobConnection.packets.size());
            for (int tick = 0; tick < 200; tick++) AvatarController.tick(alice);
            assertEquals(newTarget.x(), aliceAvatar.getPosition().x(), 0.0001);
            assertEquals(newTarget.z(), aliceAvatar.getPosition().z(), 0.0001);
            alicePacketCount = aliceConnection.packets.size();
            for (int tick = 0; tick < 20; tick++) AvatarController.tick(alice);
            assertEquals(alicePacketCount, aliceConnection.packets.size());

            AvatarController.disconnect(alice);
            assertTrue(aliceAvatar.isRemoved());
            assertTrue(aliceCamera.isRemoved());
            assertFalse(bobAvatar.isRemoved());
            assertFalse(bobCamera.isRemoved());
            Pos bobBeforeDisconnectTick = bobAvatar.getPosition();
            AvatarController.tick(bob);
            assertTrue(bobAvatar.getPosition().x() > bobBeforeDisconnectTick.x());

            // Replacing a session also cleans up its old avatar, camera, and mount.
            Entity oldBobMount = bob.getTag(League.MOUNT);
            AvatarController.spawn(bob, instance).join();
            assertTrue(bobAvatar.isRemoved());
            assertTrue(bobCamera.isRemoved());
            assertTrue(oldBobMount.isRemoved());
            assertFalse(champion(instance, "Bob").isRemoved());
            AvatarController.disconnect(bob);
        } finally {
            MinecraftServer.stopCleanly();
        }
    }

    private static void moveRight(Player player) {
        // Acknowledge the initial rotation correction, then move the cursor right.
        InputManager.record(player, new ClientPlayerRotationPacket(0, 0, false, false));
        InputManager.record(player, new ClientPlayerRotationPacket(45, 0, false, false));
        AvatarController.click(player);
    }

    private static Player player(String name, PlayerSkin skin, RecordingConnection connection,
                                 InstanceContainer instance) {
        Player player = new Player(connection, new GameProfile(UUID.randomUUID(), name)) {
            @Override
            public PlayerSkin getSkin() {
                return skin;
            }
        };
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, League.INPUT_POSITION).join();
        return player;
    }

    private static Entity champion(InstanceContainer instance, String name) {
        return instance.getEntities().stream()
            .filter(entity -> Component.text(name + "'s champion").equals(entity.getCustomName()))
            .findFirst().orElseThrow();
    }

    private static Entity camera(InstanceContainer instance, RecordingConnection connection) {
        int id = connection.packets.stream().filter(CameraPacket.class::isInstance)
            .map(CameraPacket.class::cast).mapToInt(CameraPacket::cameraId).findFirst().orElseThrow();
        return instance.getEntities().stream().filter(entity -> entity.getEntityId() == id)
            .findFirst().orElseThrow();
    }

    private static final class RecordingConnection extends PlayerConnection {
        private final List<SendablePacket> packets = new ArrayList<>();

        @Override
        public void sendPacket(SendablePacket packet) {
            packets.add(packet);
        }

        @Override
        public SocketAddress getRemoteAddress() {
            return new InetSocketAddress("127.0.0.1", 12345);
        }
    }
}
