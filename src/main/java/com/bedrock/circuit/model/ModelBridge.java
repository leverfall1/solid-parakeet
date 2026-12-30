package com.bedrock.circuit.model;

import com.bedrock.circuit.CircuitPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Optional ModelEngine 4 reflection bridge.
 * Safely activates Circuit's Blockbench animations (idle, walk, spawn, crawl_low,
 * crawl_crouch, chase, rage_start, rage_run, rage_break, grab, peek, reveal)
 * without hard-requiring ModelEngine at compile or runtime.
 */
public final class ModelBridge {

    private final CircuitPlugin plugin;
    private boolean enabled;
    private final Map<UUID, String> lastPlayedAnimation = new ConcurrentHashMap<>();

    // Cached reflection handles for ModelEngine 4
    private Class<?> apiClass;
    private Method createModeledEntityMethod;
    private Method getModeledEntityMethod;
    private Method createActiveModelMethod;
    private Method removeModeledEntityMethod;

    public ModelBridge(CircuitPlugin plugin) {
        this.plugin = plugin;
        refreshHook();
    }

    public void refreshHook() {
        this.enabled = false;
        if (!plugin.getPluginConfig().useModelEngine) {
            return;
        }
        if (Bukkit.getPluginManager().getPlugin("ModelEngine") == null) {
            return;
        }
        try {
            apiClass = Class.forName("com.ticxo.modelengine.api.ModelEngineAPI");
            createModeledEntityMethod = apiClass.getMethod("createModeledEntity", Entity.class);
            getModeledEntityMethod = apiClass.getMethod("getModeledEntity", UUID.class);
            createActiveModelMethod = apiClass.getMethod("createActiveModel", String.class);
            removeModeledEntityMethod = apiClass.getMethod("removeModeledEntity", UUID.class);
            this.enabled = true;
            plugin.getLogger().info("Hooked into ModelEngine successfully (blueprint: "
                    + plugin.getPluginConfig().blueprintId + ").");
        } catch (Throwable t) {
            plugin.getLogger().warning("ModelEngine detected but API hook failed: " + t.getMessage()
                    + ". Running in native visual fallback mode.");
            this.enabled = false;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void attachModel(Entity entity, boolean hideBaseEntity) {
        if (!enabled || entity == null) return;
        try {
            String blueprint = plugin.getPluginConfig().blueprintId;
            Object activeModel = createActiveModelMethod.invoke(null, blueprint);
            if (activeModel == null) {
                plugin.getLogger().warning("ModelEngine blueprint '" + blueprint + "' not found. "
                        + "Place circuit.bbmodel into plugins/ModelEngine/blueprints/ and reload ModelEngine.");
                return;
            }
            Object modeledEntity = createModeledEntityMethod.invoke(null, entity);
            if (modeledEntity == null) return;

            // modeledEntity.setBaseEntityVisible(!hideBaseEntity)
            try {
                Method setVisible = modeledEntity.getClass().getMethod("setBaseEntityVisible", boolean.class);
                setVisible.invoke(modeledEntity, !hideBaseEntity);
            } catch (NoSuchMethodException ignored) {
            }

            // modeledEntity.addModel(activeModel, true)
            for (Method m : modeledEntity.getClass().getMethods()) {
                if (m.getName().equals("addModel") && m.getParameterCount() == 2) {
                    m.invoke(modeledEntity, activeModel, true);
                    break;
                }
            }
            lastPlayedAnimation.remove(entity.getUniqueId());
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed to attach ModelEngine model: " + t.getMessage());
        }
    }

    public void playAnimation(Entity entity, String animationName, boolean forceRestart) {
        if (!enabled || entity == null || animationName == null) return;
        UUID uuid = entity.getUniqueId();
        if (!forceRestart && animationName.equals(lastPlayedAnimation.get(uuid))) {
            return;
        }
        try {
            Object modeledEntity = getModeledEntityMethod.invoke(null, uuid);
            if (modeledEntity == null) return;

            String blueprint = plugin.getPluginConfig().blueprintId;
            Method getModel = null;
            for (Method m : modeledEntity.getClass().getMethods()) {
                if (m.getName().equals("getModel") && m.getParameterCount() == 1) {
                    getModel = m;
                    break;
                }
            }
            if (getModel == null) return;
            Object optOrModel = getModel.invoke(modeledEntity, blueprint);
            if (optOrModel == null) return;

            Object activeModel = optOrModel;
            if (optOrModel instanceof java.util.Optional<?> opt) {
                if (opt.isEmpty()) return;
                activeModel = opt.get();
            }

            Method getHandler = activeModel.getClass().getMethod("getAnimationHandler");
            Object handler = getHandler.invoke(activeModel);
            if (handler == null) return;

            // handler.playAnimation(name, lerpIn, lerpOut, speed, force)
            for (Method m : handler.getClass().getMethods()) {
                if (m.getName().equals("playAnimation") && m.getParameterCount() == 5) {
                    m.invoke(handler, animationName, 0.15, 0.15, 1.0, forceRestart);
                    lastPlayedAnimation.put(uuid, animationName);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // Silently ignore animation lookup errors to keep tick loop clean
        }
    }

    public void detachModel(Entity entity) {
        if (entity == null) return;
        lastPlayedAnimation.remove(entity.getUniqueId());
        if (!enabled) return;
        try {
            removeModeledEntityMethod.invoke(null, entity.getUniqueId());
        } catch (Throwable ignored) {
        }
    }
}
