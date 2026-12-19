package com.japicraft.avatar;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.utils.entity.EntityUtils;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * A viewer-specific textured bar that rides its champion or zombie.
 */
final class HealthBar {
    private static final double BAR_WIDTH = 0.95;
    private static final double BAR_HEIGHT = BAR_WIDTH * 4 / 22;
    private final LivingEntity parent;
    private final Entity display = new Entity(EntityType.ITEM_DISPLAY);
    private final String color;
    private final ItemDisplayMeta meta;
    private int stage;

    HealthBar(LivingEntity parent, boolean green, double height, Predicate<Player> viewers) {
        this.parent = parent;
        color = green ? "green" : "red";
        display.setNoGravity(true);
        display.setHasPhysics(false);
        display.setSilent(true);
        display.setSynchronizationTicks(Integer.MAX_VALUE);
        display.updateViewableRule(viewers);
        meta = (ItemDisplayMeta) display.getEntityMeta();
        meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
        // The models sample the 22x4 visible region of the original 44x4 textures.
        meta.setScale(new Vec(BAR_WIDTH, BAR_HEIGHT, 1));
        var offset = EntityUtils.getPassengerPositionOffset(parent, display, 0);
        meta.setTranslation(new Vec(0, height - offset.y(), 0));
        meta.setBrightness(15, 15);
        meta.setPosRotInterpolationDuration(0);
        update(100, 100);
    }

    CompletableFuture<Void> spawn(Instance instance, Pos origin) {
        return display.setInstance(instance, origin.add(EntityUtils.getPassengerPositionOffset(parent, display, 0)));
    }

    void attach() {
        parent.addPassenger(display);
    }

    void update(float health, float maxHealth) {
        int nextStage = 21 - (int) Math.ceil(Math.clamp(health / maxHealth, 0, 1) * 20);
        if (stage == nextStage) return;
        stage = nextStage;
        meta.setItemStack(ItemStack.of(Material.PAPER).withItemModel("league:healthbar")
            .withCustomModelData(List.of(), List.of(), List.of(color + "_" + stage), List.of()));
    }

    void remove() {
        display.remove();
    }
}
