package com.japicraft;

import com.japicraft.event.EventManager;
import com.japicraft.server.ResourcePackManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.block.Block;
import net.minestom.server.ping.Status;
import net.minestom.server.tag.Tag;

import java.io.IOException;
import java.io.InputStream;

public class League {
    public static final Pos INPUT_POSITION = new Pos(8, -28, 8);
    public static final Tag<Entity> MOUNT = Tag.Transient("cursorMount");
    public static final byte[] FAVICON = League.loadIcon();
    public static final Component DESCRIPTION = Component.text("League Test Server").color(TextColor.fromHexString("#CCCCCC"));
    public static final Status.VersionInfo VERSION_INFO = new Status.VersionInfo("League", MinecraftServer.PROTOCOL_VERSION);

    private static InstanceContainer createWorld() {
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();

        instance.setChunkSupplier(LightingChunk::new);
        instance.setGenerator(unit -> {
            // The hidden input body stays underwater as it follows the avatar.
            unit.modifier().fillHeight(-28, -24, Block.WATER);
            unit.modifier().fillHeight(60, 61, Block.BEDROCK);
            unit.modifier().fillHeight(61, 63, Block.DIRT);
            unit.modifier().fillHeight(63, 64, Block.GRASS_BLOCK);
        });

        instance.setTime(6000);
        var clock = instance.defaultClock();
        if (clock != null) {
            clock.pause();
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

    void main() {
        MinecraftServer server = MinecraftServer.init(new Auth.Offline());
        ResourcePackManager pack = new ResourcePackManager();
        InstanceContainer instance = League.createWorld();

        EventManager.register(instance, pack);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            pack.stop();
            MinecraftServer.stopCleanly();
        }));
        server.start("0.0.0.0", 25565);
    }
}
