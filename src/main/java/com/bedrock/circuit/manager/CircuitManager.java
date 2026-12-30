package com.bedrock.circuit.manager;

import com.bedrock.circuit.CircuitPlugin;
import com.bedrock.circuit.entity.CircuitEntity;
import com.bedrock.circuit.entity.CircuitState;
import com.bedrock.circuit.player.PlayerController;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class CircuitManager {

    private final CircuitPlugin plugin;
    private final NamespacedKey circuitKey;

    private final Map<UUID, CircuitEntity> entities = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerController> controllers = new ConcurrentHashMap<>();
    private final Set<UUID> totemBypassVictims = ConcurrentHashMap.newKeySet();

    private BukkitTask tickTask;
    private long currentTick = 0L;

    public CircuitManager(CircuitPlugin plugin) {
        this.plugin = plugin;
        this.circuitKey = new NamespacedKey(plugin, "circuit_mob");
    }

    public void startTicker() {
        stopTicker();
        this.tickTask = new BukkitRunnable() {
            @Override
            public void run() {
                currentTick++;
                for (CircuitEntity ce : new ArrayList<>(entities.values())) {
                    if (!ce.getEntity().isValid() || ce.getEntity().isDead()) {
                        entities.remove(ce.getEntityId());
                        continue;
                    }
                    ce.tick(currentTick);
                }
                for (PlayerController pc : new ArrayList<>(controllers.values())) {
                    pc.tick(currentTick);
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    public void stopTicker() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
    }

    public CircuitEntity spawnCircuit(Location groundLocation) {
        if (groundLocation == null || groundLocation.getWorld() == null) return null;
        Location under = groundLocation.clone().subtract(0, 2.4, 0);

        Zombie zombie = (Zombie) groundLocation.getWorld().spawnEntity(under, EntityType.ZOMBIE);
        zombie.setAI(false);
        zombie.setGravity(false);
        zombie.setSilent(true);
        zombie.setInvulnerable(true);
        zombie.setPersistent(true);
        zombie.setRemoveWhenFarAway(false);
        zombie.setAdult();
        zombie.setCanPickupItems(false);
        zombie.setCollidable(false);
        zombie.setInvisible(plugin.getModelBridge().isEnabled());
        zombie.getPersistentDataContainer().set(circuitKey, PersistentDataType.BYTE, (byte) 1);

        if (zombie.getEquipment() != null) {
            zombie.getEquipment().clear();
        }

        plugin.getModelBridge().attachModel(zombie, true);
        plugin.getModelBridge().playAnimation(zombie, CircuitState.SPAWNING.getAnimationName(), true);
        plugin.getSoundManager().playSpawnSounds(groundLocation);

        CircuitEntity ce = new CircuitEntity(plugin, zombie, groundLocation, currentTick);
        entities.put(zombie.getUniqueId(), ce);
        return ce;
    }

    public boolean togglePlayerControl(Player player) {
        UUID id = player.getUniqueId();
        PlayerController existing = controllers.remove(id);
        if (existing != null) {
            existing.restore();
            return false;
        }
        PlayerController controller = new PlayerController(plugin, player);
        controllers.put(id, controller);
        controller.onActivate();
        return true;
    }

    public int killAll(boolean killControllingPlayers) {
        int removed = 0;
        for (CircuitEntity ce : new ArrayList<>(entities.values())) {
            ce.remove();
            removed++;
        }
        entities.clear();

        for (PlayerController pc : new ArrayList<>(controllers.values())) {
            Player p = plugin.getServer().getPlayer(pc.getPlayerId());
            pc.restore();
            if (killControllingPlayers && p != null && p.isOnline()) {
                killIgnoringTotem(p, p.getLocation());
            }
            removed++;
        }
        controllers.clear();
        return removed;
    }

    public void dealArmorIgnoringDamage(Player target, double damage, Entity source) {
        if (target == null || target.isDead()) return;
        double newHp = target.getHealth() - damage;
        target.playHurtAnimation(0f);
        if (newHp <= 0.0) {
            target.setHealth(0.0);
        } else {
            target.setHealth(newHp);
        }
    }

    public void killIgnoringTotem(Player victim, Location soundLocation) {
        if (victim == null || !victim.isOnline()) return;
        UUID id = victim.getUniqueId();
        totemBypassVictims.add(id);
        try {
            plugin.getSoundManager().playKillSound(victim, soundLocation);
            plugin.getSoundManager().stopChaseMusic(victim);
            victim.setHealth(0.0);
        } finally {
            totemBypassVictims.remove(id);
        }
    }

    public boolean isCircuitEntity(Entity entity) {
        if (entity == null) return false;
        return entities.containsKey(entity.getUniqueId())
                || entity.getPersistentDataContainer().has(circuitKey, PersistentDataType.BYTE);
    }

    public boolean isPlayerControlling(UUID playerId) {
        return controllers.containsKey(playerId);
    }

    public PlayerController getController(UUID playerId) {
        return controllers.get(playerId);
    }

    public boolean isTotemBypassed(UUID playerId) {
        return totemBypassVictims.contains(playerId);
    }

    public long getCurrentTick() {
        return currentTick;
    }

    public void handlePlayerQuit(UUID playerId) {
        PlayerController pc = controllers.remove(playerId);
        if (pc != null) {
            pc.restore();
        }
        totemBypassVictims.remove(playerId);
        plugin.getSoundManager().stopChaseMusic(playerId);
        plugin.getScreenEffects().cleanup(playerId);
    }

    public void shutdown() {
        stopTicker();
        killAll(false);
        totemBypassVictims.clear();
    }
}
