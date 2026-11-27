package com.aicompanion.skills;

import com.aicompanion.entity.CompanionEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayDeque;
import java.util.Queue;

/**
 * Generates clean, playable blueprints (house, barn/stable, storage room)
 * and lets the companion place blocks step-by-step like a real survival player.
 */
public class ModularBuilder {

    public record Placement(BlockPos pos, BlockState fallbackState) {}

    public static Queue<Placement> createBlueprint(String type, BlockPos origin) {
        Queue<Placement> queue = new ArrayDeque<>();
        String t = (type == null) ? "house" : type.toLowerCase();

        if (t.contains("barn") || t.contains("stable") || t.contains("طویله")) {
            // 7x7 fenced animal barn with corner pillars and wood roof
            for (int x = 0; x < 7; x++) {
                for (int z = 0; z < 7; z++) {
                    boolean border = (x == 0 || x == 6 || z == 0 || z == 6);
                    boolean corner = (x == 0 || x == 6) && (z == 0 || z == 6);
                    if (border) {
                        if (x == 3 && z == 0) {
                            queue.add(new Placement(origin.add(x, 0, z), Blocks.OAK_FENCE_GATE.getDefaultState()));
                        } else if (corner) {
                            for (int y = 0; y < 4; y++) {
                                queue.add(new Placement(origin.add(x, y, z), Blocks.OAK_LOG.getDefaultState()));
                            }
                        } else {
                            queue.add(new Placement(origin.add(x, 0, z), Blocks.OAK_FENCE.getDefaultState()));
                        }
                    }
                    queue.add(new Placement(origin.add(x, 4, z), Blocks.SPRUCE_SLAB.getDefaultState()));
                }
            }
            return queue;
        }

        if (t.contains("storage") || t.contains("انبار")) {
            // 5x5 storage hut with chests along back wall
            buildSimpleBox(queue, origin, 5, 4, 5);
            queue.add(new Placement(origin.add(1, 1, 3), Blocks.CHEST.getDefaultState()));
            queue.add(new Placement(origin.add(2, 1, 3), Blocks.CHEST.getDefaultState()));
            queue.add(new Placement(origin.add(3, 1, 3), Blocks.CHEST.getDefaultState()));
            return queue;
        }

        // Default: cozy 7x5x7 survival house with floor, walls, windows, roof, and interior lighting
        buildSimpleBox(queue, origin, 7, 5, 7);
        queue.add(new Placement(origin.add(3, 1, 5), Blocks.CRAFTING_TABLE.getDefaultState()));
        queue.add(new Placement(origin.add(4, 1, 5), Blocks.FURNACE.getDefaultState()));
        queue.add(new Placement(origin.add(2, 1, 5), Blocks.CHEST.getDefaultState()));
        queue.add(new Placement(origin.add(3, 3, 3), Blocks.TORCH.getDefaultState()));
        return queue;
    }

    private static void buildSimpleBox(Queue<Placement> queue, BlockPos origin, int w, int h, int d) {
        // Floor
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                queue.add(new Placement(origin.add(x, 0, z), Blocks.COBBLESTONE.getDefaultState()));
            }
        }
        // Walls
        for (int y = 1; y < h - 1; y++) {
            for (int x = 0; x < w; x++) {
                for (int z = 0; z < d; z++) {
                    boolean border = (x == 0 || x == w - 1 || z == 0 || z == d - 1);
                    if (!border) continue;
                    // Doorway at front center
                    if (z == 0 && x == w / 2 && (y == 1 || y == 2)) continue;
                    boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == d - 1);
                    if (corner) {
                        queue.add(new Placement(origin.add(x, y, z), Blocks.OAK_LOG.getDefaultState()));
                    } else if (y == 2 && (x == w / 2 || z == d / 2)) {
                        queue.add(new Placement(origin.add(x, y, z), Blocks.GLASS.getDefaultState()));
                    } else {
                        queue.add(new Placement(origin.add(x, y, z), Blocks.OAK_PLANKS.getDefaultState()));
                    }
                }
            }
        }
        // Roof
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                queue.add(new Placement(origin.add(x, h - 1, z), Blocks.OAK_PLANKS.getDefaultState()));
            }
        }
    }

    /**
     * Places the next block using blocks from companion's inventory when available.
     */
    public static boolean placeNextBlock(ServerWorld world, CompanionEntity companion, Placement step) {
        BlockState toPlace = step.fallbackState();
        // Try to consume a matching or general building block from companion inventory
        for (int i = 0; i < 36; i++) {
            ItemStack s = companion.getCompanionInventory().getStack(i);
            if (!s.isEmpty() && s.getItem() instanceof BlockItem blockItem) {
                if (blockItem.getBlock() == step.fallbackState().getBlock()) {
                    toPlace = blockItem.getBlock().getDefaultState();
                    s.decrement(1);
                    break;
                }
            }
        }
        if (world.getBlockState(step.pos()).isReplaceable() || world.isAir(step.pos())) {
            world.setBlockState(step.pos(), toPlace);
            return true;
        }
        return false;
    }
}
