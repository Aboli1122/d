package com.aicompanion.data;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Persistent data profile for one AI companion.
 * Stored inside the world folder so inventory, armor, home position,
 * Keep Inventory setting, and memory NEVER disappear on save/reload or death.
 */
public class CompanionProfile {
    public String id = UUID.randomUUID().toString();
    public String name = "Arash";
    public String personality = "رفیق صمیمی، شوخ‌طبع و کمک‌کار در ماینکرفت.";
    public boolean keepInventory = true;
    public boolean active = true;

    // Last known world & coordinates
    public String dimension = "minecraft:overworld";
    public double x = 0;
    public double y = 70;
    public double z = 0;

    // Home / bed respawn coordinates
    public boolean hasHome = false;
    public double homeX = 0;
    public double homeY = 70;
    public double homeZ = 0;

    // Current task state
    public String currentTask = "FOLLOW";
    public String taskSummary = "همراهی با بازیکن";

    // Serialized inventory slots (41 slots: 0-35 main, 36-39 armor, 40 offhand)
    // Each entry stores itemId, count, and optional customName so modded items persist cleanly.
    public List<SavedItemSlot> inventory = new ArrayList<>();

    // Long-term memory & recent chat history for natural continuity
    public List<String> memories = new ArrayList<>();
    public List<ChatTurn> recentChat = new ArrayList<>();

    public static class SavedItemSlot {
        public int slot;
        public String itemId;
        public int count;
        public int damage;
        public String customName;

        public SavedItemSlot() {}

        public SavedItemSlot(int slot, String itemId, int count, int damage, String customName) {
            this.slot = slot;
            this.itemId = itemId;
            this.count = count;
            this.damage = damage;
            this.customName = customName;
        }
    }

    public static class ChatTurn {
        public String role;    // "user" or "assistant"
        public String content;

        public ChatTurn() {}
        public ChatTurn(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }

    public void addChatTurn(String role, String content) {
        recentChat.add(new ChatTurn(role, content));
        while (recentChat.size() > 14) {
            recentChat.remove(0);
        }
    }

    public void addMemory(String note) {
        if (note == null || note.isBlank()) return;
        String trimmed = note.trim();
        if (!memories.contains(trimmed)) {
            memories.add(trimmed);
            while (memories.size() > 25) {
                memories.remove(0);
            }
        }
    }
}
