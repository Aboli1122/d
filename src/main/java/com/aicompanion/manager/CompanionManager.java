package com.aicompanion.manager;

import com.aicompanion.AiCompanionMod;
import com.aicompanion.ai.OllamaClient;
import com.aicompanion.config.ModConfig;
import com.aicompanion.data.CompanionProfile;
import com.aicompanion.data.CompanionStorage;
import com.aicompanion.entity.CompanionEntity;
import com.aicompanion.network.CompanionPayloads;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;

import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

public class CompanionManager {
    private final CompanionStorage storage = new CompanionStorage();
    private final Map<String, CompanionEntity> spawned = new LinkedHashMap<>();
    private final Queue<String> pendingRespawns = new ConcurrentLinkedQueue<>();

    public CompanionStorage getStorage() {
        return storage;
    }

    public void onServerStarted(MinecraftServer server) {
        storage.load(server);
        spawned.clear();
        ServerWorld overworld = server.getOverworld();
        // Re-link or spawn saved active companions without duplicating
        for (CompanionProfile p : storage.getAll()) {
            if (p.active) {
                spawnOrLink(overworld, p, null);
            }
        }
    }

    public void onServerTick(MinecraftServer server) {
        while (!pendingRespawns.isEmpty()) {
            String id = pendingRespawns.poll();
            CompanionProfile p = storage.getById(id);
            if (p != null && p.active) {
                ServerWorld world = server.getOverworld();
                ServerPlayerEntity first = server.getPlayerManager().getPlayerList().isEmpty()
                        ? null : server.getPlayerManager().getPlayerList().get(0);
                if (p.hasHome) {
                    p.x = p.homeX; p.y = p.homeY; p.z = p.homeZ;
                } else if (first != null) {
                    p.x = first.getX() + 1.5; p.y = first.getY(); p.z = first.getZ() + 1.5;
                }
                spawned.remove(id);
                spawnOrLink(world, p, first);
            }
        }
    }

    public void scheduleRespawn(MinecraftServer server, String profileId) {
        pendingRespawns.add(profileId);
    }

    public void saveAll(MinecraftServer server) {
        for (CompanionEntity entity : spawned.values()) {
            if (entity != null && !entity.isRemoved()) {
                entity.syncProfileSnapshot();
            }
        }
        storage.save(server);
    }

    public CompanionProfile createCompanion(ServerPlayerEntity player, String name, String personality, boolean keepInv) {
        CompanionProfile p = new CompanionProfile();
        p.name = (name == null || name.isBlank()) ? "Companion" : name.trim();
        p.personality = (personality == null || personality.isBlank())
                ? ModConfig.get().defaultPersonality : personality.trim();
        p.keepInventory = keepInv;
        p.x = player.getX() + 1.5;
        p.y = player.getY();
        p.z = player.getZ() + 1.5;
        p.homeX = p.x; p.homeY = p.y; p.homeZ = p.z;
        p.hasHome = true;

        storage.put(p);
        ServerWorld sw = (ServerWorld) player.getEntityWorld();
        CompanionEntity entity = spawnOrLink(sw, p, player);
        saveAll(sw.getServer());
        entity.broadcastChat(sw, "سلام رفیق! من " + p.name + " هستم، خوشحالم که کنارتم. هر کاری داشتی همین‌جا تو چت بهم بگو!");
        syncListToAll(sw.getServer());
        return p;
    }

    public void removeCompanion(MinecraftServer server, String profileId) {
        CompanionEntity entity = spawned.remove(profileId);
        if (entity != null && !entity.isRemoved()) {
            entity.remove(Entity.RemovalReason.DISCARDED);
        }
        storage.remove(profileId);
        saveAll(server);
        syncListToAll(server);
    }

    public void summonCompanion(ServerPlayerEntity player, String profileId) {
        CompanionProfile p = storage.getById(profileId);
        if (p == null) return;
        ServerWorld sw = (ServerWorld) player.getEntityWorld();
        CompanionEntity entity = spawned.get(profileId);
        if (entity == null || entity.isRemoved()) {
            p.x = player.getX() + 1.5; p.y = player.getY(); p.z = player.getZ() + 1.5;
            entity = spawnOrLink(sw, p, player);
        } else {
            entity.refreshPositionAndAngles(player.getX() + 1.5, player.getY(), player.getZ() + 1.5, player.getYaw(), 0);
        }
        entity.broadcastChat(sw, "اومدم کنارت!");
    }

    public void stopCompanion(String profileId) {
        CompanionEntity entity = spawned.get(profileId);
        if (entity != null && !entity.isRemoved()) {
            entity.clearTasks();
        }
    }

    public void toggleKeepInventory(MinecraftServer server, String profileId) {
        CompanionProfile p = storage.getById(profileId);
        if (p == null) return;
        p.keepInventory = !p.keepInventory;
        saveAll(server);
        syncListToAll(server);
    }

    private CompanionEntity spawnOrLink(ServerWorld world, CompanionProfile p, ServerPlayerEntity owner) {
        CompanionEntity existing = spawned.get(p.id);
        if (existing != null && !existing.isRemoved()) return existing;

        CompanionEntity entity = new CompanionEntity(AiCompanionMod.COMPANION_ENTITY_TYPE, world);
        entity.refreshPositionAndAngles(p.x, p.y, p.z, 0, 0);
        entity.loadFromProfile(p);
        if (owner != null) entity.setOwnerUuid(owner.getUuid());
        world.spawnEntity(entity);
        spawned.put(p.id, entity);
        return entity;
    }

    public void handlePlayerChat(ServerPlayerEntity player, String message) {
        if (message == null || message.isBlank() || message.startsWith("/")) return;
        List<CompanionEntity> active = new ArrayList<>();
        for (CompanionEntity e : spawned.values()) {
            if (e != null && !e.isRemoved()) active.add(e);
        }
        if (active.isEmpty()) return;

        // Route message: check if player addressed a specific companion by name
        CompanionEntity target = null;
        String lower = message.toLowerCase(Locale.ROOT);
        for (CompanionEntity e : active) {
            if (lower.contains(e.getName().getString().toLowerCase(Locale.ROOT))) {
                target = e;
                break;
            }
        }
        if (target == null && (active.size() == 1 || ModConfig.get().autoReplyWhenSingleCompanion)) {
            target = active.get(0);
        }
        if (target == null) return;

        CompanionEntity chosen = target;
        CompanionProfile profile = storage.getById(chosen.getProfileId());
        if (profile == null) return;

        ServerWorld sw = (ServerWorld) player.getEntityWorld();
        String worldCtx = chosen.buildWorldContext(sw, player);
        String pName = player.getName().getString();

        OllamaClient.askCompanion(profile, pName, message, worldCtx).thenAccept(action -> {
            sw.getServer().execute(() -> {
                profile.addChatTurn("user", pName + ": " + message);
                if (action.reply != null && !action.reply.isBlank()) {
                    profile.addChatTurn("assistant", action.reply);
                    chosen.broadcastChat(sw, action.reply);
                }
                if (action.actions != null && !action.actions.isEmpty()) {
                    chosen.enqueueActions(action.actions);
                }
                saveAll(sw.getServer());
            });
        });
    }

    public void syncListToPlayer(ServerPlayerEntity player) {
        List<CompanionPayloads.CompanionSummary> list = new ArrayList<>();
        for (CompanionProfile p : storage.getAll()) {
            list.add(new CompanionPayloads.CompanionSummary(p.id, p.name, p.personality, p.keepInventory, p.currentTask));
        }
        ModConfig cfg = ModConfig.get();
        ServerPlayNetworking.send(player, new CompanionPayloads.SyncState(list, cfg.ollamaUrl, cfg.modelName));
    }

    public void syncListToAll(MinecraftServer server) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            syncListToPlayer(p);
        }
    }
}
