package com.japicraft;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.block.Block;
import net.minestom.server.ping.Status;
import net.minestom.server.tag.Tag;

import java.io.IOException;
import java.io.InputStream;

public class League {
    public static final Pos INPUT_POSITION = new Pos(8, -28, 8);
    public static final Pos CAMERA_POSITION = new Pos(8, 65.62, 8);
    public static final Tag<Entity> MOUNT = Tag.Transient("cursorMount");
    public static final byte[] FAVICON = League.loadIcon();
    public static final Component DESCRIPTION = Component.text("League Test Server").color(TextColor.fromHexString("#CCCCCC"));
    public static final Status.VersionInfo VERSION_INFO = new Status.VersionInfo("League", MinecraftServer.PROTOCOL_VERSION);

    void main() {
        MinecraftServer server = MinecraftServer.init(new Auth.Online());
        ResourcePackManager pack = new ResourcePackManager();
        InstanceContainer instance = League.createWorld();

        Entity camera = new Entity(EntityType.ITEM_DISPLAY);
        camera.setNoGravity(true);
        camera.setInstance(instance, CAMERA_POSITION);

        EventManager.register(instance, pack, camera);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            pack.stop();
            MinecraftServer.stopCleanly();
        }));
        server.start("0.0.0.0", 25565);
    }

    private static InstanceContainer createWorld() {
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();

        instance.setChunkSupplier(LightingChunk::new);
        instance.setGenerator(unit -> {
            unit.modifier().fillHeight(60, 61, Block.BEDROCK);
            unit.modifier().fillHeight(61, 63, Block.DIRT);
            unit.modifier().fillHeight(63, 64, Block.GRASS_BLOCK);
        });

        instance.setTime(6000);
        var clock = instance.defaultClock();
        if (clock != null) {
            clock.pause();
        }

        for (int y = 0; y < 3; y++) {
            instance.setBlock(INPUT_POSITION.add(0, y, 0), Block.WATER);
        }
        return instance;
    }

    private static byte[] loadIcon() {
        try (InputStream stream = League.class.getResourceAsStream("/icon.png")) {
            if (stream == null) {
                return null;
            }
            return stream.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }
}
