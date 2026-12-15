package com.japicraft;

import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.*;
import net.minestom.server.event.server.ServerListPingEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.packet.client.play.ClientInputPacket;
import net.minestom.server.network.packet.server.common.PostEffectsPacket;
import net.minestom.server.ping.Status;

import java.util.List;

public class EventManager {
    public static void register(InstanceContainer instance, ResourcePackManager pack, Entity camera) {
        GlobalEventHandler events = MinecraftServer.getGlobalEventHandler();
        events.addListener(AsyncPlayerConfigurationEvent.class, event -> {
            event.setSpawningInstance(instance);
            event.getPlayer().setRespawnPoint(League.INPUT_POSITION);
            // load the shaders during configuration, before enabling the effect.
            pack.send(event.getPlayer());
        });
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
            var mount = new Entity(EntityType.ITEM_DISPLAY);
            mount.setNoGravity(true);
            player.setTag(League.MOUNT, mount);
            mount.setInstance(instance, League.INPUT_POSITION).thenRun(() -> {
                mount.addPassenger(player);
                player.spectate(camera);
                InputManager.reset(player);
                player.sendPacket(new PostEffectsPacket(List.of(Key.key("league", "cursor"))));
            });
        });
        events.addListener(PlayerLoadedEvent.class, event -> {
            // reassert the detached camera after the client finishes loading the world.
            event.getPlayer().spectate(camera);
            InputManager.updateProbe(event.getPlayer());
        });
        events.addListener(PlayerPacketEvent.class, event -> {
            // keep the input body mounted, including when shift is held.
            if (event.getPacket() instanceof ClientInputPacket) {
                event.setCancelled(true);
                return;
            }
            InputManager.record(event.getPlayer(), event.getPacket());
        });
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
        events.addListener(PlayerDisconnectEvent.class, event -> {
            Entity mount = event.getPlayer().getTag(League.MOUNT);
            if (mount != null) {
                mount.remove();
            }
        });
    }
}
