package com.japicraft.avatar;

import com.japicraft.event.InputManager;
import com.japicraft.sound.SoundManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.color.Color;
import net.minestom.server.color.TeamColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.*;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.projectile.SpectralArrowMeta;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.*;
import net.minestom.server.particle.Particle;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.entity.EntityUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

/**
 * Tick-driven combat for a champion and their practice enemies.
 */
final class CombatController {
    static final double ATTACK_RANGE = 6;
    static final int ATTACK_INTERVAL = 20;
    static final int WINDUP = 5;
    static final int ATTACK_DAMAGE = 20;
    static final int ZOMBIE_HEALTH = 100;
    static final int CHAMPION_HEALTH = 100;
    static final double MELEE_RANGE = 1.5;
    static final int MELEE_DAMAGE = 10;
    private static final int MAX_MANA = 100;
    private static final int HEALTH_REGEN_PER_SECOND = 1;
    private static final int MANA_REGEN_PER_SECOND = 2;
    private static final int REGEN_INTERVAL = 20;
    private static final int MELEE_INTERVAL = 24;
    private static final double ZOMBIE_SPEED = 3;
    private static final double PROJECTILE_STEP = 14.0 / 20;
    private static final int RESPAWN_TICKS = 100;
    private static final String TARGET_TEAM = "league_target";
    private static final Tag<CombatController> CHAMPION = Tag.Transient("combatChampion");
    private static final double RING_GROUND_OFFSET = 0.035;

    private final Player player;
    private final LivingEntity avatar;
    private final Entity camera;
    private final Instance instance;
    private final Entity rangeRing = new Entity(EntityType.ITEM_DISPLAY);
    private final Entity playerSelectionRing = new Entity(EntityType.ITEM_DISPLAY);
    private final Entity nameDisplay = new Entity(EntityType.TEXT_DISPLAY);
    private final HealthBar ownHealthBar;
    private final HealthBar otherHealthBar;
    private final List<Enemy> enemies = new ArrayList<>();
    private final List<Projectile> projectiles = new ArrayList<>();
    private final ConcurrentLinkedQueue<ChampionHit> incomingHits = new ConcurrentLinkedQueue<>();
    private LivingEntity hoveredTarget;
    private LivingEntity attackTarget;
    private int attackTargetLife;
    private volatile int life;
    private volatile boolean targetable;
    private boolean targetTeamCreated;
    private int windup;
    private int cooldown;
    private int championHealth = CHAMPION_HEALTH;
    private int mana = MAX_MANA;
    private int regenerationTicks;

    CombatController(Player player, LivingEntity avatar, Entity camera, Instance instance) {
        this.player = player;
        this.avatar = avatar;
        this.camera = camera;
        this.instance = instance;
        avatar.setTag(CHAMPION, this);
        avatar.setEquipment(EquipmentSlot.MAIN_HAND, ItemStack.of(Material.BOW));
        avatar.getAttribute(Attribute.MAX_HEALTH).setBaseValue(CHAMPION_HEALTH);
        avatar.setHealth(CHAMPION_HEALTH);
        ownHealthBar = new HealthBar(avatar, true, 2.65, viewer -> viewer == player);
        otherHealthBar = new HealthBar(avatar, false, 2.65, viewer -> viewer != player && viewer.isOnline());
        configurePrivateEntity(nameDisplay);
        nameDisplay.updateViewableRule(Player::isOnline);
        var nameMeta = (TextDisplayMeta) nameDisplay.getEntityMeta();
        nameMeta.setText(Component.text(player.getUsername(), NamedTextColor.WHITE));
        nameMeta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
        nameMeta.setScale(new Vec(0.8, 0.8, 0.8));
        var nameOffset = EntityUtils.getPassengerPositionOffset(avatar, nameDisplay, 0);
        nameMeta.setTranslation(new Vec(0, 2.88 - nameOffset.y(), 0));
        nameMeta.setBrightness(15, 15);
        nameMeta.setPosRotInterpolationDuration(0);
        nameMeta.setBackgroundColor(0);
        nameMeta.setShadow(true);
        configurePrivateEntity(rangeRing);
        var meta = (ItemDisplayMeta) rangeRing.getEntityMeta();
        meta.setItemStack(ItemStack.of(Material.PAPER).withItemModel("league:attack_range"));
        meta.setScale(new Vec(ATTACK_RANGE * 2, 1, ATTACK_RANGE * 2));
        // The client positions passengers after interpolating their vehicle. A ground-plane
        // translation keeps the ring centered on the mannequin's feet as it rides along.
        var passengerOffset = EntityUtils.getPassengerPositionOffset(avatar, rangeRing, 0);
        meta.setTranslation(new Vec(0, RING_GROUND_OFFSET - passengerOffset.y(), 0));
        meta.setPosRotInterpolationDuration(0);
        meta.setBrightness(15, 15);
        meta.setWidth((float) (ATTACK_RANGE * 2));
        meta.setHeight(1);
        configurePrivateEntity(playerSelectionRing);
        var selectionMeta = (ItemDisplayMeta) playerSelectionRing.getEntityMeta();
        selectionMeta.setScale(new Vec(1.65, 1, 1.65));
        selectionMeta.setBrightness(15, 15);
        selectionMeta.setPosRotInterpolationDuration(1);
    }

    static Pos arrowDirection(Pos position, Vec direction) {
        // Vanilla arrows use atan2(x, z) and positive pitch upwards, unlike living entities.
        float yaw = (float) Math.toDegrees(Math.atan2(direction.x(), direction.z()));
        float pitch = (float) Math.toDegrees(Math.atan2(direction.y(), Math.hypot(direction.x(), direction.z())));
        return position.withView(yaw, pitch);
    }

    CompletableFuture<Void> spawn(Pos origin) {
        enemies.add(new Enemy(origin.add(-4, 0, -5)));
        enemies.add(new Enemy(origin.add(0, 0, -4)));
        enemies.add(new Enemy(origin.add(4, 0, -5)));
        var spawns = new ArrayList<CompletableFuture<Void>>();
        spawns.add(rangeRing.setInstance(instance, origin.add(EntityUtils.getPassengerPositionOffset(avatar, rangeRing, 0))));
        spawns.add(playerSelectionRing.setInstance(instance, origin.add(0, RING_GROUND_OFFSET, 0)));
        spawns.add(ownHealthBar.spawn(instance, origin));
        spawns.add(otherHealthBar.spawn(instance, origin));
        spawns.add(nameDisplay.setInstance(instance, origin.add(EntityUtils.getPassengerPositionOffset(avatar, nameDisplay, 0))));
        for (Enemy enemy : enemies) spawns.add(enemy.spawn());
        return CompletableFuture.allOf(spawns.toArray(CompletableFuture[]::new));
    }

    void ready() {
        avatar.addPassenger(rangeRing);
        ownHealthBar.attach();
        otherHealthBar.attach();
        avatar.addPassenger(nameDisplay);
        showChampionHealth();
        showMana();
        // Practice enemies are private to the owner, including their outline colors.
        var settings = new TeamsPacket.Settings(Component.empty(), Component.empty(), Component.empty(),
            TeamsPacket.NameTagVisibility.NEVER, TeamsPacket.CollisionRule.NEVER, TeamColor.RED, (byte) 0);
        player.sendPacket(new TeamsPacket(TARGET_TEAM, new TeamsPacket.CreateTeamAction(settings, List.of())));
        targetTeamCreated = true;
        targetable = true;
    }

    private void configurePrivateEntity(Entity entity) {
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        entity.setSilent(true);
        entity.setSynchronizationTicks(Integer.MAX_VALUE);
        entity.updateViewableRule(viewer -> viewer == player);
    }

    private Enemy practiceEnemy(LivingEntity entity) {
        return enemies.stream().filter(enemy -> enemy.zombie == entity).findFirst().orElse(null);
    }

    private boolean canAttack(LivingEntity entity) {
        if (entity == avatar || entity.isRemoved() || entity.isDead() || !entity.isActive()
            || entity.getInstance() != instance || !entity.isViewer(player)) return false;
        CombatController champion = entity.getTag(CHAMPION);
        if (champion != null) return champion.targetable;
        Enemy enemy = practiceEnemy(entity);
        return enemy != null && enemy.alive();
    }

    private int targetLife(LivingEntity entity) {
        CombatController champion = entity.getTag(CHAMPION);
        return champion == null ? 0 : champion.life;
    }

    /**
     * Pick the closest attackable champion or practice zombie under the cursor.
     */
    InputManager.CursorMode updateHover(Pos camera, Vec cursor) {
        Vec ray = MovementMath.cursorRay(camera, cursor);
        LivingEntity hovered = Stream.concat(enemies.stream().filter(Enemy::alive).map(enemy -> enemy.zombie),
                instance.getEntities().stream().filter(LivingEntity.class::isInstance).map(LivingEntity.class::cast)
                    .filter(entity -> entity.getTag(CHAMPION) != null))
            .filter(this::canAttack)
            .filter(entity -> entity.getBoundingBox().expand(0.35, 0.2, 0.35)
                .boundingBoxRayIntersectionCheck(camera.asVec(), ray, entity.getPosition()))
            .min(Comparator.comparingDouble(entity -> camera.distanceSquared(entity.getPosition())))
            .orElse(null);
        setHovered(hovered);
        if (hovered == null) return InputManager.CursorMode.NORMAL;
        return hovered == attackTarget ? InputManager.CursorMode.ATTACK : InputManager.CursorMode.HOVER;
    }

    private void setHovered(LivingEntity target) {
        if (hoveredTarget == target) return;
        LivingEntity previous = hoveredTarget;
        hoveredTarget = target;
        refreshOutline(previous);
        refreshOutline(target);
    }

    private void refreshOutline(LivingEntity entity) {
        if (entity == null || entity.isRemoved()) return;
        boolean outlined = canAttack(entity) && (entity == hoveredTarget || entity == attackTarget);
        Enemy enemy = practiceEnemy(entity);
        if (enemy != null) {
            entity.setGlowing(outlined);
            ((ItemDisplayMeta) enemy.selectionRing.getEntityMeta()).setItemStack(outlined && entity == attackTarget
                ? ItemStack.of(Material.PAPER).withItemModel("league:selection_ring") : ItemStack.AIR);
        } else if (entity.isViewer(player)) {
            // Champions have multiple viewers; change their glow for this player only.
            var flags = entity.getMetadataPacket().entries().get(0);
            byte value = flags == null ? 0 : (Byte) flags.value();
            byte updated = (byte) (outlined ? value | 0x40 : value & ~0x40);
            player.sendPacket(new EntityMetaDataPacket(entity.getEntityId(), Map.of(0, Metadata.Byte(updated))));
        }
    }

    private void updatePlayerSelectionRing() {
        var meta = (ItemDisplayMeta) playerSelectionRing.getEntityMeta();
        if (attackTarget == null || attackTarget.getTag(CHAMPION) == null || !canAttack(attackTarget)) {
            meta.setItemStack(ItemStack.AIR);
            return;
        }
        Pos target = attackTarget.getPosition();
        Pos ring = new Pos(target.x(), target.y() + RING_GROUND_OFFSET, target.z());
        if (!instance.loadChunk(ring.chunkX(), ring.chunkZ()).isDone()) {
            meta.setItemStack(ItemStack.AIR);
            return;
        }
        if (!playerSelectionRing.getPosition().samePoint(ring)) playerSelectionRing.teleport(ring).join();
        meta.setItemStack(ItemStack.of(Material.PAPER).withItemModel("league:selection_ring"));
    }

    boolean select(Pos camera, Vec cursor) {
        updateHover(camera, cursor);
        if (hoveredTarget == null) {
            cancelAttack();
            return false;
        }
        if (attackTarget != hoveredTarget || attackTargetLife != targetLife(hoveredTarget)) {
            cancelAttack();
            attackTarget = hoveredTarget;
            attackTargetLife = targetLife(attackTarget);
            player.sendPacket(new TeamsPacket(TARGET_TEAM,
                new TeamsPacket.AddEntitiesToTeamAction(List.of(attackTarget.getUuid().toString()))));
            refreshOutline(attackTarget);
            updatePlayerSelectionRing();
        }
        return true;
    }

    void cancelAttack() {
        LivingEntity previous = attackTarget;
        attackTarget = null;
        if (previous != null) {
            player.sendPacket(new TeamsPacket(TARGET_TEAM,
                new TeamsPacket.RemoveEntitiesToTeamAction(List.of(previous.getUuid().toString()))));
            refreshOutline(previous);
            updatePlayerSelectionRing();
        }
        cancelWindup();
    }

    private void cancelWindup() {
        if (windup > 0) avatar.refreshActiveHand(false, false, false);
        windup = 0;
    }

    /**
     * Returns the combat movement for this tick, or null when ground movement is active.
     */
    Pos attackStep(Pos position) {
        if (attackTarget == null) return null;
        if (!canAttack(attackTarget) || attackTargetLife != targetLife(attackTarget)) {
            cancelAttack();
            return position;
        }
        updatePlayerSelectionRing();
        Pos enemyPosition = attackTarget.getPosition();
        if (position.distance(enemyPosition) > ATTACK_RANGE + 0.0001) {
            cancelWindup();
            return MovementMath.step(position, enemyPosition, MovementMath.SPEED, ATTACK_RANGE);
        }

        if (windup > 0) {
            if (--windup == 0) {
                avatar.refreshActiveHand(false, false, false);
                avatar.swingMainHand();
                launch(position, attackTarget, attackTargetLife);
                SoundManager.playPersonal(player, camera, SoundManager.Cue.BOW_FIRE);
                playForTarget(position, SoundManager.Cue.BOW_FIRE);
                cooldown = ATTACK_INTERVAL - WINDUP;
            }
        } else if (cooldown == 0) {
            windup = WINDUP;
            avatar.refreshActiveHand(true, false, false);
            SoundManager.playPersonal(player, camera, SoundManager.Cue.BOW_DRAW);
            playForTarget(position, SoundManager.Cue.BOW_DRAW);
        }
        return MovementMath.face(position, enemyPosition);
    }

    private void playForTarget(Pos source, SoundManager.Cue cue) {
        CombatController target = attackTarget.getTag(CHAMPION);
        if (target != null) SoundManager.play(target.player, target.avatar.getPosition(), source, cue);
    }

    /**
     * Advance projectiles, enemy movement, and melee attacks. True when the champion is defeated.
     */
    boolean tick(Pos championPosition) {
        if (cooldown > 0) cooldown--;
        // Champions can occupy different tick threads. Apply incoming hits on the
        // victim's own tick so its health, displays and respawn state stay consistent.
        ChampionHit hit;
        while ((hit = incomingHits.poll()) != null) {
            if (targetable && hit.life == life && !hit.attacker.isRemoved()) {
                SoundManager.playPersonal(player, camera, SoundManager.Cue.ARROW_IMPACT);
                hurtChampion(hit.attacker, ATTACK_DAMAGE, DamageType.MOB_PROJECTILE);
                if (championHealth <= 0) {
                    resetAfterDefeat();
                    return true;
                }
            }
        }
        projectiles.removeIf(Projectile::tick);
        for (Enemy enemy : enemies) {
            enemy.tick(championPosition);
            if (championHealth <= 0) {
                resetAfterDefeat();
                return true;
            }
        }
        regenerate();
        return false;
    }

    private void launch(Pos origin, LivingEntity target, int targetLife) {
        var projectile = new Projectile(origin.add(0, 1.35, 0), target, targetLife);
        projectiles.add(projectile);
    }

    private void hurtChampion(LivingEntity zombie) {
        hurtChampion(zombie, MELEE_DAMAGE, DamageType.MOB_ATTACK);
    }

    private void hurtChampion(LivingEntity attacker, int amount, RegistryKey<DamageType> damageType) {
        setChampionHealth(championHealth - amount);
        avatar.sendPacketToViewers(new DamageEventPacket(
            avatar.getEntityId(), damageType, attacker.getEntityId(), attacker.getEntityId(), null));
        SoundManager.playPersonal(player, camera, SoundManager.Cue.CHAMPION_HURT);
    }

    private void setChampionHealth(int health) {
        int bounded = Math.clamp(health, 0, CHAMPION_HEALTH);
        if (championHealth == bounded) return;
        championHealth = bounded;
        // Keep the mannequin alive; the combat controller handles defeat and respawn.
        avatar.setHealth(Math.max(1, championHealth));
        showChampionHealth();
    }

    private void regenerate() {
        if (!targetable || ++regenerationTicks < REGEN_INTERVAL) return;
        regenerationTicks = 0;
        setChampionHealth(championHealth + HEALTH_REGEN_PER_SECOND);
        setMana(mana + MANA_REGEN_PER_SECOND);
    }

    boolean trySpendMana(int cost) {
        if (cost < 0) throw new IllegalArgumentException("Mana cost cannot be negative");
        if (mana < cost) return false;
        setMana(mana - cost);
        return true;
    }

    private void setMana(int value) {
        int bounded = Math.clamp(value, 0, MAX_MANA);
        if (mana == bounded) return;
        mana = bounded;
        showMana();
    }

    private void showMana() {
        player.setExp((float) mana / MAX_MANA);
    }

    private void showChampionHealth() {
        ownHealthBar.update(championHealth, CHAMPION_HEALTH);
        otherHealthBar.update(championHealth, CHAMPION_HEALTH);
    }

    private void resetAfterDefeat() {
        targetable = false;
        life++;
        incomingHits.clear();
        setHovered(null);
        cancelAttack();
        cooldown = 0;
        projectiles.forEach(Projectile::remove);
        projectiles.clear();
        for (Enemy enemy : enemies) {
            enemy.remove();
            enemy.respawn = 1;
        }
        setChampionHealth(CHAMPION_HEALTH);
        setMana(MAX_MANA);
        regenerationTicks = 0;
        SoundManager.playPersonal(player, camera, SoundManager.Cue.CHAMPION_DEFEAT);
        player.sendMessage(Component.text("Your champion was defeated. Practice reset.", NamedTextColor.RED));
    }

    void respawned() {
        targetable = true;
    }

    void remove() {
        targetable = false;
        incomingHits.clear();
        setHovered(null);
        cancelAttack();
        if (targetTeamCreated) {
            player.sendPacket(new TeamsPacket(TARGET_TEAM, new TeamsPacket.RemoveTeamAction()));
            targetTeamCreated = false;
        }
        ownHealthBar.remove();
        otherHealthBar.remove();
        nameDisplay.remove();
        rangeRing.remove();
        playerSelectionRing.remove();
        projectiles.forEach(Projectile::remove);
        enemies.forEach(Enemy::remove);
    }

    private record ChampionHit(LivingEntity attacker, int life) {
    }

    private final class Enemy {
        final Pos origin;
        LivingEntity zombie;
        HealthBar healthDisplay;
        Entity selectionRing;
        boolean aggro;
        int meleeCooldown;
        int groanCooldown;
        double stepDistance;
        int respawn;

        Enemy(Pos origin) {
            this.origin = origin;
        }

        CompletableFuture<Void> spawn() {
            zombie = new LivingEntity(EntityType.ZOMBIE);
            configurePrivateEntity(zombie);
            zombie.getAttribute(Attribute.MAX_HEALTH).setBaseValue(ZOMBIE_HEALTH);
            zombie.setHealth(ZOMBIE_HEALTH);
            // LivingEntity.damage normally sends its own sound packet as well as
            // damage animation. This arena mixes the sound explicitly below.
            zombie.eventNode().addListener(EntityDamageEvent.class, event -> event.setSound(null));
            healthDisplay = new HealthBar(zombie, false, 2.35, viewer -> viewer == player);
            selectionRing = new Entity(EntityType.ITEM_DISPLAY);
            configurePrivateEntity(selectionRing);
            var ring = (ItemDisplayMeta) selectionRing.getEntityMeta();
            ring.setScale(new Vec(1.65, 1, 1.65));
            var offset = EntityUtils.getPassengerPositionOffset(zombie, selectionRing, 0);
            ring.setTranslation(new Vec(0, RING_GROUND_OFFSET - offset.y(), 0));
            ring.setBrightness(15, 15);
            ring.setPosRotInterpolationDuration(0);
            updateHealth();
            aggro = false;
            meleeCooldown = 0;
            groanCooldown = 20;
            stepDistance = 0;
            return CompletableFuture.allOf(zombie.setInstance(instance, origin),
                healthDisplay.spawn(instance, origin),
                selectionRing.setInstance(instance, origin.add(offset))).thenRun(() -> {
                zombie.addPassenger(selectionRing);
                healthDisplay.attach();
            });
        }

        boolean alive() {
            return zombie != null && zombie.isActive() && !zombie.isRemoved() && !zombie.isDead();
        }

        void updateHealth() {
            healthDisplay.update(zombie.getHealth(), ZOMBIE_HEALTH);
        }

        void hit(Entity projectile) {
            if (!alive()) return;
            if (!zombie.damage(Damage.fromProjectile(avatar, projectile, ATTACK_DAMAGE))) return;
            Pos champion = avatar.getPosition();
            Pos zombiePosition = zombie.getPosition();
            SoundManager.play(player, champion, zombiePosition, SoundManager.Cue.ARROW_IMPACT);
            updateHealth();
            aggro = true;
            if (zombie.isDead()) {
                SoundManager.play(player, champion, zombiePosition, SoundManager.Cue.ZOMBIE_DEATH);
                if (hoveredTarget == zombie) setHovered(null);
                if (attackTarget == zombie) cancelAttack();
                respawn = RESPAWN_TICKS;
            } else {
                SoundManager.play(player, champion, zombiePosition, SoundManager.Cue.ZOMBIE_HURT);
            }
        }

        void tick(Pos championPosition) {
            if (!alive()) {
                if (respawn <= 0) return;
                if (--respawn == RESPAWN_TICKS - 20) remove();
                if (respawn == 0) {
                    if (instance.loadChunk(origin.chunkX(), origin.chunkZ()).isDone()) {
                        spawn().join();
                        SoundManager.play(player, championPosition, origin, SoundManager.Cue.ZOMBIE_RESPAWN);
                    } else respawn = 1;
                }
                return;
            }
            if (!aggro) return;
            if (meleeCooldown > 0) meleeCooldown--;
            Pos current = zombie.getPosition();
            if (--groanCooldown <= 0) {
                SoundManager.play(player, championPosition, current, SoundManager.Cue.ZOMBIE_GROAN);
                groanCooldown = ThreadLocalRandom.current().nextInt(70, 111);
            }
            Pos next = MovementMath.face(MovementMath.step(current, championPosition, ZOMBIE_SPEED, MELEE_RANGE), championPosition);
            if (!next.equals(current) && instance.loadChunk(next.chunkX(), next.chunkZ()).isDone()) {
                zombie.teleport(next).join();
                stepDistance += current.distance(next);
                if (stepDistance >= SoundManager.STEP_DISTANCE) {
                    SoundManager.play(player, championPosition, next, SoundManager.Cue.ZOMBIE_STEP);
                    stepDistance -= SoundManager.STEP_DISTANCE;
                }
            }
            if (zombie.getPosition().distance(championPosition) <= MELEE_RANGE + 0.0001 && meleeCooldown == 0) {
                zombie.swingMainHand();
                SoundManager.play(player, championPosition, zombie.getPosition(), SoundManager.Cue.ZOMBIE_MELEE);
                hurtChampion(zombie);
                meleeCooldown = MELEE_INTERVAL;
            }
        }

        void remove() {
            if (selectionRing != null) selectionRing.remove();
            if (zombie != null) zombie.remove();
            if (healthDisplay != null) healthDisplay.remove();
        }
    }

    private final class Projectile {
        final Entity visual = new Entity(EntityType.SPECTRAL_ARROW);
        final LivingEntity target;
        final int targetLife;

        Projectile(Pos origin, LivingEntity target, int targetLife) {
            this.target = target;
            this.targetLife = targetLife;
            configurePrivateEntity(visual);
            if (target.getTag(CHAMPION) != null) visual.updateViewableRule(Player::isOnline);
            ((SpectralArrowMeta) visual.getEntityMeta()).setShooter(avatar);
            Vec delta = target.getPosition().add(0, 1, 0).sub(origin).asVec();
            visual.setInstance(instance, arrowDirection(origin, delta)).join();
            sendFlightVelocity(delta.normalize().mul(PROJECTILE_STEP));
        }

        boolean tick() {
            if (!canAttack(target) || targetLife != targetLife(target)) {
                remove();
                return true;
            }
            Pos current = visual.getPosition();
            Vec delta = target.getPosition().add(0, 1, 0).sub(current).asVec();
            double distance = delta.length();
            if (distance <= PROJECTILE_STEP) {
                CombatController champion = target.getTag(CHAMPION);
                if (champion != null) {
                    champion.incomingHits.add(new ChampionHit(avatar, targetLife));
                    SoundManager.play(player, avatar.getPosition(), target.getPosition(), SoundManager.Cue.ARROW_IMPACT);
                } else {
                    Enemy enemy = practiceEnemy(target);
                    if (enemy != null) enemy.hit(visual);
                }
                remove();
                return true;
            }
            Vec step = delta.mul(PROJECTILE_STEP / distance);
            Pos next = arrowDirection(current.add(step), delta);
            if (!instance.loadChunk(next.chunkX(), next.chunkZ()).isDone()) return false;
            visual.teleport(next).join();
            sendFlightVelocity(step);
            var dust = Particle.DUST.withProperties(new Color(255, 207, 89), 0.7f);
            player.sendPacket(new ParticlePacket(dust, true, true, current.x(), current.y(), current.z(), 0, 0, 0, 0, 1));
            return false;
        }

        void remove() {
            visual.remove();
        }

        private void sendFlightVelocity(Vec step) {
            // The client uses arrow velocity to animate its rotation. The server still
            // advances it exactly once per combat tick using the homing step above.
            var packet = new EntityVelocityPacket(visual.getEntityId(), step);
            visual.getViewers().forEach(viewer -> viewer.sendPacket(packet));
        }
    }
}
