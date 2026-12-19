package com.japicraft.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.event.player.PlayerSkinInitEvent;
import net.minestom.server.tag.Tag;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.Function;

/**
 * Resolves public, signed Mojang skin data for offline-mode usernames.
 */
public final class SkinLookup {
    private static final Tag<PlayerSkin> PENDING = Tag.Transient("offlineSkin");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    // Called during asynchronous configuration, before the player skin is initialized.
    public static void prepare(Player player, Function<String, PlayerSkin> lookup) {
        PlayerSkin skin = lookup.apply(player.getUsername());
        if (skin != null) player.setTag(PENDING, skin);
    }

    public static void initialize(PlayerSkinInitEvent event) {
        Player player = event.getPlayer();
        if (event.getSkin() == null) {
            PlayerSkin skin = player.getTag(PENDING);
            if (skin != null) event.setSkin(skin);
        }
        player.removeTag(PENDING);
    }

    public static PlayerSkin fetch(String username) {
        if (!username.matches("[A-Za-z0-9_]{1,16}")) return null;
        try {
            JsonObject account = getJson("https://api.minecraftservices.com/minecraft/profile/lookup/name/" + username);
            if (account == null) return null;
            String id = account.get("id").getAsString();
            if (!id.matches("[0-9a-fA-F]{32}")) return null;

            JsonObject profile = getJson("https://sessionserver.mojang.com/session/minecraft/profile/" + id + "?unsigned=false");
            return profile == null ? null : signedSkin(profile);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(SkinLookup.class).warn("Could not look up the public skin for {}: {}", username, e.getMessage());
            return null;
        }
    }

    private static JsonObject getJson(String url) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4)).GET().build();
        var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 204 || response.statusCode() == 404) return null;
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    static PlayerSkin signedSkin(JsonObject profile) {
        if (!profile.has("properties")) return null;
        for (var entry : profile.getAsJsonArray("properties")) {
            var property = entry.getAsJsonObject();
            if ("textures".equals(property.get("name").getAsString())
                && property.has("value") && property.has("signature")) {
                return new PlayerSkin(property.get("value").getAsString(), property.get("signature").getAsString());
            }
        }
        return null;
    }
}
