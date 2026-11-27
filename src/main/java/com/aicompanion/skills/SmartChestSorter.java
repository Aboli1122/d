package com.aicompanion.skills;

import com.aicompanion.entity.CompanionEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

import java.util.*;

/**
 * Mod-aware intelligent chest sorter:
 * 1. Scans all chests within radius around the companion.
 * 2. Detects destination chest categories using:
 *    - Existing items inside each chest
 *    - Item Frames attached to the chest
 *    - Signs attached to the chest (Persian & English keywords)
 *    - Vanilla + Modded item registry IDs & item tags
 * 3. Moves items from the most mixed/unsorted source chest (or companion inventory)
 *    into their matching destination chests.
 */
public class SmartChestSorter {

    public static class SortReport {
        public int movedStacks = 0;
        public int movedItems = 0;
        public int scannedChests = 0;
    }

    public static SortReport sortNearbyChests(ServerWorld world, CompanionEntity companion, BlockPos center, int radius) {
        SortReport report = new SortReport();
        List<BlockPos> chestPositions = new ArrayList<>();

        BlockPos.Mutable mutable = new BlockPos.Mutable();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -4; dy <= 4; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    mutable.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    BlockEntity be = world.getBlockEntity(mutable);
                    if (be instanceof ChestBlockEntity) {
                        chestPositions.add(mutable.toImmutable());
                    }
                }
            }
        }

        report.scannedChests = chestPositions.size();
        if (chestPositions.size() < 2) {
            return report;
        }

        // Identify the source chest: chest with the highest number of distinct item types (dump/unsorted chest)
        BlockPos sourcePos = null;
        int maxVariety = -1;
        for (BlockPos pos : chestPositions) {
            Inventory inv = getChestInventory(world, pos);
            if (inv == null) continue;
            Set<Item> distinct = new HashSet<>();
            for (int i = 0; i < inv.size(); i++) {
                ItemStack s = inv.getStack(i);
                if (!s.isEmpty()) distinct.add(s.getItem());
            }
            if (distinct.size() > maxVariety) {
                maxVariety = distinct.size();
                sourcePos = pos;
            }
        }

        if (sourcePos == null || maxVariety <= 0) {
            return report;
        }

        Inventory sourceInv = getChestInventory(world, sourcePos);
        if (sourceInv == null) return report;

        // Build signatures for all destination chests
        Map<BlockPos, ChestSignature> destinations = new LinkedHashMap<>();
        for (BlockPos pos : chestPositions) {
            if (pos.equals(sourcePos)) continue;
            destinations.put(pos, analyzeChest(world, pos));
        }

        // Move each stack from source chest to the best-matching destination chest
        for (int slot = 0; slot < sourceInv.size(); slot++) {
            ItemStack stack = sourceInv.getStack(slot);
            if (stack.isEmpty()) continue;

            BlockPos bestDest = findBestDestination(stack, destinations, world);
            if (bestDest == null) continue;

            Inventory destInv = getChestInventory(world, bestDest);
            if (destInv == null) continue;

            int before = stack.getCount();
            ItemStack remainder = insertIntoInventory(destInv, stack.copy());
            int moved = before - remainder.getCount();
            if (moved > 0) {
                sourceInv.setStack(slot, remainder);
                sourceInv.markDirty();
                destInv.markDirty();
                report.movedStacks++;
                report.movedItems += moved;
            }
        }

        return report;
    }

    private static Inventory getChestInventory(ServerWorld world, BlockPos pos) {
        BlockEntity be = world.getBlockEntity(pos);
        return (be instanceof Inventory inv) ? inv : null;
    }

    private static class ChestSignature {
        Set<Item> exactItems = new HashSet<>();
        Set<String> keywords = new HashSet<>();
        Set<String> namespaces = new HashSet<>();
        boolean hasFreeSpace = false;
    }

    private static ChestSignature analyzeChest(ServerWorld world, BlockPos pos) {
        ChestSignature sig = new ChestSignature();
        Inventory inv = getChestInventory(world, pos);
        if (inv != null) {
            for (int i = 0; i < inv.size(); i++) {
                ItemStack s = inv.getStack(i);
                if (s.isEmpty()) {
                    sig.hasFreeSpace = true;
                } else {
                    sig.exactItems.add(s.getItem());
                    Identifier id = Registries.ITEM.getId(s.getItem());
                    sig.namespaces.add(id.getNamespace());
                    for (String part : id.getPath().split("_")) {
                        if (part.length() >= 3) sig.keywords.add(part.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }

        // Check attached Item Frames
        Box box = new Box(pos).expand(1.2);
        for (ItemFrameEntity frame : world.getEntitiesByClass(ItemFrameEntity.class, box, e -> true)) {
            ItemStack held = frame.getHeldItemStack();
            if (!held.isEmpty()) {
                sig.exactItems.add(held.getItem());
                Identifier id = Registries.ITEM.getId(held.getItem());
                for (String part : id.getPath().split("_")) {
                    if (part.length() >= 3) sig.keywords.add(part.toLowerCase(Locale.ROOT));
                }
            }
        }

        // Check adjacent Signs for labels (English & Persian)
        for (BlockPos adj : List.of(pos.north(), pos.south(), pos.east(), pos.west(), pos.up())) {
            BlockEntity be = world.getBlockEntity(adj);
            if (be instanceof SignBlockEntity sign) {
                for (int line = 0; line < 4; line++) {
                    String text = sign.getFrontText().getMessage(line, false).getString().toLowerCase(Locale.ROOT);
                    if (!text.isBlank()) {
                        sig.keywords.add(text);
                        mapPersianKeywords(text, sig.keywords);
                    }
                }
            }
        }
        return sig;
    }

    private static void mapPersianKeywords(String persian, Set<String> out) {
        if (persian.contains("الماس") || persian.contains("دایمند")) out.add("diamond");
        if (persian.contains("آهن") || persian.contains("آیرون")) out.add("iron");
        if (persian.contains("طلا") || persian.contains("گلد")) out.add("gold");
        if (persian.contains("مس") || persian.contains("کاپر")) out.add("copper");
        if (persian.contains("ندرایت")) out.add("netherite");
        if (persian.contains("زغال")) out.add("coal");
        if (persian.contains("سنگ")) out.add("stone");
        if (persian.contains("چوب")) { out.add("log"); out.add("planks"); out.add("wood"); }
        if (persian.contains("غذا")) { out.add("beef"); out.add("bread"); out.add("apple"); out.add("cooked"); }
        if (persian.contains("اور") || persian.contains("معدن")) { out.add("ore"); out.add("ingot"); out.add("raw"); }
    }

    private static BlockPos findBestDestination(ItemStack stack, Map<BlockPos, ChestSignature> dests, ServerWorld world) {
        Item item = stack.getItem();
        Identifier id = Registries.ITEM.getId(item);
        String path = id.getPath().toLowerCase(Locale.ROOT);
        String[] tokens = path.split("_");

        BlockPos best = null;
        int bestScore = 0;

        for (Map.Entry<BlockPos, ChestSignature> entry : dests.entrySet()) {
            Inventory inv = getChestInventory(world, entry.getKey());
            if (inv == null || !canFitAny(inv, stack)) continue;

            ChestSignature sig = entry.getValue();
            int score = 0;

            if (sig.exactItems.contains(item)) {
                score += 100; // Exact same item or Item Frame match
            }
            for (String token : tokens) {
                if (token.length() >= 3 && sig.keywords.contains(token)) {
                    score += 25; // Same material family (e.g., diamond, iron, oak, modded ore)
                }
            }
            if (!id.getNamespace().equals("minecraft") && sig.namespaces.contains(id.getNamespace())) {
                score += 15; // Same mod items grouped together
            }

            if (score > bestScore) {
                bestScore = score;
                best = entry.getKey();
            }
        }
        return best;
    }

    private static boolean canFitAny(Inventory inv, ItemStack stack) {
        for (int i = 0; i < inv.size(); i++) {
            ItemStack cur = inv.getStack(i);
            if (cur.isEmpty()) return true;
            if (ItemStack.areItemsAndComponentsEqual(cur, stack) && cur.getCount() < cur.getMaxCount()) {
                return true;
            }
        }
        return false;
    }

    private static ItemStack insertIntoInventory(Inventory inv, ItemStack stack) {
        // First merge into existing stacks
        for (int i = 0; i < inv.size() && !stack.isEmpty(); i++) {
            ItemStack cur = inv.getStack(i);
            if (!cur.isEmpty() && ItemStack.areItemsAndComponentsEqual(cur, stack)) {
                int space = cur.getMaxCount() - cur.getCount();
                if (space > 0) {
                    int toMove = Math.min(space, stack.getCount());
                    cur.increment(toMove);
                    stack.decrement(toMove);
                }
            }
        }
        // Then fill empty slots
        for (int i = 0; i < inv.size() && !stack.isEmpty(); i++) {
            if (inv.getStack(i).isEmpty()) {
                inv.setStack(i, stack.copy());
                return ItemStack.EMPTY;
            }
        }
        return stack;
    }
}
