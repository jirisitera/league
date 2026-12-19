package com.japicraft.event;

import com.japicraft.League;
import com.japicraft.avatar.AvatarController;
import com.japicraft.server.ResourcePackManager;
import com.japicraft.server.SkinLookup;
import net.kyori.adventure.key.Key;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.*;
import net.minestom.server.event.server.ServerListPingEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.packet.client.play.ClientInputPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerRotationPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.common.PostEffectsPacket;
import net.minestom.server.ping.Status;

import java.util.List;

public class EventManager {
    public static void register(InstanceContainer instance, ResourcePackManager pack) {
        GlobalEventHandler events = MinecraftServer.getGlobalEventHandler();
        events.addListener(AsyncPlayerConfigurationEvent.class, event -> {
            event.setSpawningInstance(instance);
            event.getPlayer().setRespawnPoint(League.INPUT_POSITION);
            // load the shaders during configuration, before enabling the effect.
            pack.send(event.getPlayer());
            if (event.isFirstConfig() && MinecraftServer.process().auth() instanceof Auth.Offline) {
                SkinLookup.prepare(event.getPlayer(), SkinLookup::fetch);
            }
        });
        events.addListener(PlayerSkinInitEvent.class, SkinLookup::initialize);
        events.addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) {
                return;
            }
            var player = event.getPlayer();
            player.setGameMode(GameMode.ADVENTURE);
            player.setInvisible(true);
            player.setInvulnerable(true);
            player.setNoGravity(true);
            player.setSilent(true);
            InputManager.reset(player);
            AvatarController.spawn(player, instance);
            player.sendPacket(new PostEffectsPacket(List.of(Key.key("league", "cursor"))));
        });
        events.addListener(PlayerLoadedEvent.class, event -> {
            // reassert the detached camera after the client finishes loading the world.
            AvatarController.loaded(event.getPlayer());
        });
        events.addListener(PlayerPacketEvent.class, event -> {
            // keep the input body mounted, including when shift is held.
            if (event.getPacket() instanceof ClientInputPacket input) {
                event.setCancelled(true);
                AvatarController.input(event.getPlayer(), input);
                return;
            }
            InputManager.record(event.getPlayer(), event.getPacket());
            if (event.getPacket() instanceof ClientUseItemPacket use) {
                // This packet carries the rotation at click time; consume it before projecting.
                InputManager.record(event.getPlayer(), new ClientPlayerRotationPacket(use.yaw(), use.pitch(), false, false));
                AvatarController.click(event.getPlayer());
            } else if (event.getPacket() instanceof ClientPlayerBlockPlacementPacket) {
                AvatarController.click(event.getPlayer());
            }
        });
        events.addListener(PlayerTickEvent.class, event -> AvatarController.tick(event.getPlayer()));
        events.addListener(ServerListPingEvent.class, event -> event.setStatus(Status.builder()
            .playerInfo(Status.PlayerInfo.builder()
                .maxPlayers(50)
                .onlinePlayers(MinecraftServer.getConnectionManager().getOnlinePlayerCount())
                .build()
            )
            .favicon(League.FAVICON)
            .description(League.DESCRIPTION)
            .versionInfo(League.VERSION_INFO)
            .enforcesSecureChat(true)
            .build()
        ));
        events.addListener(PlayerSwapItemEvent.class, event -> event.setCancelled(true));
        events.addListener(InventoryPreClickEvent.class, event -> event.setCancelled(true));
        events.addListener(PlayerDisconnectEvent.class, event -> AvatarController.disconnect(event.getPlayer()));
    }
}
