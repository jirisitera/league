package com.japicraft.server;

import com.sun.net.httpserver.HttpServer;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.minestom.server.entity.Player;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

public class ResourcePackManager {
    private final HttpServer http;
    private final ResourcePackInfo pack;

    public ResourcePackManager() {
        byte[] bytes;
        try (InputStream input = ResourcePackManager.class.getResourceAsStream("/pack.zip")) {

            if (input == null) {
                throw new IOException("Missing resource pack.");
            }
            bytes = input.readAllBytes();

            pack = ResourcePackInfo.resourcePackInfo(
                UUID.nameUUIDFromBytes(bytes),
                URI.create(System.getenv().getOrDefault("LEAGUE_PACK_URL", "http://127.0.0.1:25566/pack.zip")),
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes))
            );
            http = HttpServer.create(new InetSocketAddress("0.0.0.0", 25566), 0);

        } catch (IOException | NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
        http.createContext("/pack.zip", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/zip");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        http.start();
    }

    public void send(Player player) {
        player.sendResourcePacks(ResourcePackRequest.resourcePackRequest().packs(pack).required(true).build());
    }

    public void stop() {
        http.stop(0);
    }
}
