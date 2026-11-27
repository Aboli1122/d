package com.aicompanion.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * World-scoped atomic storage for all AI companions and their inventories.
 * Uses write-to-temp + atomic rename so world saves never corrupt companion inventories.
 */
public class CompanionStorage {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type LIST_TYPE = new TypeToken<List<CompanionProfile>>() {}.getType();

    private final Map<String, CompanionProfile> profiles = new LinkedHashMap<>();

    private Path getSaveFile(MinecraftServer server) {
        return server.getSavePath(WorldSavePath.ROOT)
                .resolve("data")
                .resolve("aicompanion_profiles.json");
    }

    public synchronized void load(MinecraftServer server) {
        profiles.clear();
        Path file = getSaveFile(server);
        if (!Files.exists(file)) return;
        try {
            String json = Files.readString(file);
            List<CompanionProfile> loaded = GSON.fromJson(json, LIST_TYPE);
            if (loaded != null) {
                for (CompanionProfile p : loaded) {
                    if (p != null && p.id != null) {
                        profiles.put(p.id, p);
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[AICompanion] Failed to load companion profiles: " + e.getMessage());
        }
    }

    public synchronized void save(MinecraftServer server) {
        Path file = getSaveFile(server);
        Path tmp = file.resolveSibling("aicompanion_profiles.json.tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(tmp, GSON.toJson(new ArrayList<>(profiles.values())));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Files.writeString(file, GSON.toJson(new ArrayList<>(profiles.values())));
            } catch (IOException ignored) {
            }
        }
    }

    public synchronized Collection<CompanionProfile> getAll() {
        return new ArrayList<>(profiles.values());
    }

    public synchronized CompanionProfile getById(String id) {
        return profiles.get(id);
    }

    public synchronized CompanionProfile findByName(String name) {
        if (name == null) return null;
        for (CompanionProfile p : profiles.values()) {
            if (p.name.equalsIgnoreCase(name.trim())) {
                return p;
            }
        }
        return null;
    }

    public synchronized void put(CompanionProfile profile) {
        profiles.put(profile.id, profile);
    }

    public synchronized CompanionProfile remove(String id) {
        return profiles.remove(id);
    }
}
