package com.aicompanion.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
            .getConfigDir().resolve("aicompanion_config.json");

    public String ollamaUrl = "http://127.0.0.1:11434";
    public String modelName = "qwen2.5:7b";
    public int requestTimeoutSeconds = 45;
    public int chestScanRadius = 16;
    public boolean autoReplyWhenSingleCompanion = true;
    public boolean defaultKeepInventory = true;
    public String defaultPersonality = "رفیق صمیمی، شوخ‌طبع، باهوش و کمک‌کار در ماینکرفت که فارسی روان و خودمانی حرف می‌زند.";

    private static ModConfig instance;

    public static ModConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH);
                ModConfig loaded = GSON.fromJson(json, ModConfig.class);
                instance = (loaded != null) ? loaded : new ModConfig();
            } catch (Exception e) {
                instance = new ModConfig();
            }
        } else {
            instance = new ModConfig();
            save();
        }
    }

    public static void save() {
        if (instance == null) instance = new ModConfig();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(instance));
        } catch (IOException ignored) {
        }
    }
}
