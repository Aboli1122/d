package com.aicompanion.entity;

import com.aicompanion.AiCompanionMod;
import com.aicompanion.ai.AiAction;
import com.aicompanion.config.ModConfig;
import com.aicompanion.data.CompanionProfile;
import com.aicompanion.skills.ModularBuilder;
import com.aicompanion.skills.SmartChestSorter;
import com.mojang.datafixers.util.Pair;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.entity.*;
import net.minecraft.entity.ai.goal.*;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.World;
import net.minecraft.world.gen.structure.Structure;

import java.util.*;

/**
 * Humanoid AI Companion entity with:
 * - Full persistent 41-slot inventory (36 main + 4 armor + 1 offhand)
 * - Keep Inventory on death (never drops items when enabled)
 * - Right-click to open inventory chest UI
 * - Sleeps in nearby bed when the player sleeps
 * - Executes chained agentic AI actions from local Ollama
 */
public class CompanionEntity extends PathAwareEntity {

    public static final int INV_SIZE = 45; // 5x9 container GUI (0..35 main, 36..39 armor, 40 offhand)
    private final SimpleInventory companionInventory = new SimpleInventory(INV_SIZE);
    private String profileId = "";
    private UUID ownerUuid = null;

    private final Queue<AiAction.ToolStep> actionQueue = new ArrayDeque<>();
    private AiAction.ToolStep activeStep = null;
    private Queue<ModularBuilder.Placement> buildQueue = new ArrayDeque<>();
    private BlockPos exploreTarget = null;
    private int actionTicks = 0;
    private int doneCount = 0;
    private boolean restingWithPlayer = false;

    public CompanionEntity(EntityType<? extends PathAwareEntity> type, World world) {
        super(type, world);
        this.setPersistent();
        this.setCanPickUpLoot(true);
    }

    public static DefaultAttributeContainer.Builder createCompanionAttributes() {
        return PathAwareEntity.createMobAttributes()
                .add(EntityAttributes.MAX_HEALTH, 20.0)
                .add(EntityAttributes.MOVEMENT_SPEED, 0.32)
                .add(EntityAttributes.ATTACK_DAMAGE, 4.0)
                .add(EntityAttributes.FOLLOW_RANGE, 40.0);
    }

    @Override
    protected void initGoals() {
        this.goalSelector.add(0, new SwimGoal(this));
        this.goalSelector.add(1, new MeleeAttackGoal(this, 1.15, true));
        this.goalSelector.add(4, new LookAtEntityGoal(this, PlayerEntity.class, 10.0F));
        this.goalSelector.add(5, new LookAroundGoal(this));

        this.targetSelector.add(1, new RevengeGoal(this));
        this.targetSelector.add(2, new ActiveTargetGoal<>(this, HostileEntity.class, true));
    }

    public String getProfileId() { return profileId; }
    public void setProfileId(String id) { this.profileId = id; }
    public void setOwnerUuid(UUID uuid) { this.ownerUuid = uuid; }
    public SimpleInventory getCompanionInventory() { return companionInventory; }

public void enqueueActions(List<AiAction.ToolStep> steps) {
        if (steps == null || steps.isEmpty()) return;

        // If currently doing a passive task (follow/stay/idle), interrupt it immediately!
        if (activeStep != null) {
            String cur = activeStep.tool == null ? "" : activeStep.tool.toLowerCase(Locale.ROOT);
            if (cur.equals("follow") || cur.equals("stay") || cur.equals("idle")) {
                activeStep = null;
                this.getNavigation().stop();
            }
        }

        for (AiAction.ToolStep s : steps) {
            if (s == null || s.tool == null) continue;
            if ("stop".equalsIgnoreCase(s.tool)) {
                clearTasks();
                return;
            }
            actionQueue.add(s);
        }
        if (activeStep == null) {
            advanceNextAction();
        }
    }

    public void clearTasks() {
        actionQueue.clear();
        buildQueue.clear();
        exploreTarget = null;
        doneCount = 0;
        restingWithPlayer = false;
        this.wakeUp();
        this.getNavigation().stop();

        // Stay in place instead of snapping back to follow
        AiAction.ToolStep stay = new AiAction.ToolStep();
        stay.tool = "stay";
        activeStep = stay;
    }

    private void advanceNextAction() {
        activeStep = actionQueue.poll();
        doneCount = 0;
        actionTicks = 0;
        buildQueue.clear();
        exploreTarget = null;
        if (activeStep == null) {
            AiAction.ToolStep stay = new AiAction.ToolStep();
            stay.tool = "stay";
            activeStep = stay;
        }
    }
    
    @Override
    public void tick() {
        super.tick();
        if (this.getEntityWorld().isClient()) return;
        ServerWorld sw = (ServerWorld) this.getEntityWorld();

        // Sync held weapon & armor from companionInventory every second
        if (this.age % 20 == 0) {
            syncEquipmentFromInventory();
            autoPickUpNearbyItems(sw);
            syncProfileSnapshot();
        }

        // Check if owner is sleeping -> sleep together!
        ServerPlayerEntity owner = getOwnerPlayer(sw);
        if (owner != null && owner.isSleeping()) {
            handleSleepWithPlayer(sw, owner);
            return;
        } else if (restingWithPlayer) {
            restingWithPlayer = false;
            this.wakeUp();
        }

        if (activeStep == null) {
            advanceNextAction();
        }
        tickActiveTask(sw, owner);
    }

    private void handleSleepWithPlayer(ServerWorld sw, ServerPlayerEntity owner) {
        if (this.isSleeping()) return;
        BlockPos bedPos = findNearestFreeBed(sw, this.getBlockPos(), 16);
        if (bedPos != null) {
            if (this.squaredDistanceTo(bedPos.getX() + 0.5, bedPos.getY(), bedPos.getZ() + 0.5) < 6.0) {
                this.sleep(bedPos);
                restingWithPlayer = true;
            } else {
                this.getNavigation().startMovingTo(bedPos.getX() + 0.5, bedPos.getY(), bedPos.getZ() + 0.5, 1.15);
            }
        } else if (!restingWithPlayer) {
            restingWithPlayer = true;
            this.getNavigation().stop();
            broadcastChat(sw, "شب بخیر! تخت خالی نزدیک نبود ولی کنارت استراحت می‌کنم.");
        }
    }

    private BlockPos findNearestFreeBed(ServerWorld sw, BlockPos center, int radius) {
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    m.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    BlockState st = sw.getBlockState(m);
                    if (st.getBlock() instanceof BedBlock && !st.get(BedBlock.OCCUPIED)) {
                        return m.toImmutable();
                    }
                }
            }
        }
        return null;
    }

    private void tickActiveTask(ServerWorld sw, ServerPlayerEntity owner) {
        actionTicks++;
        String tool = activeStep.tool == null ? "follow" : activeStep.tool.toLowerCase(Locale.ROOT);

        switch (tool) {
            case "follow" -> {
                if (owner != null) {
                    double distSq = this.squaredDistanceTo(owner);
                    if (distSq > 400.0) {
                        this.refreshPositionAndAngles(owner.getX() + 1.5, owner.getY(), owner.getZ() + 1.5, owner.getYaw(), 0);
                    } else if (distSq > 9.0) {
                        this.getNavigation().startMovingTo(owner, 1.15);
                    }
                }
            }
            case "come_here" -> {
                if (owner != null) {
                    this.refreshPositionAndAngles(owner.getX() + 1.2, owner.getY(), owner.getZ() + 1.2, owner.getYaw(), 0);
                }
                advanceNextAction();
            }
            case "stay" -> {
                this.getNavigation().stop();
            }
            case "set_home" -> {
                CompanionProfile p = AiCompanionMod.MANAGER.getStorage().getById(profileId);
                if (p != null) {
                    p.hasHome = true;
                    p.homeX = this.getX();
                    p.homeY = this.getY();
                    p.homeZ = this.getZ();
                    AiCompanionMod.MANAGER.saveAll(sw.getServer());
                }
                broadcastChat(sw, "اینجا رو به عنوان خونه‌مون ثبت کردم!");
                advanceNextAction();
            }
            case "remember" -> {
                CompanionProfile p = AiCompanionMod.MANAGER.getStorage().getById(profileId);
                if (p != null) {
                    p.addMemory(activeStep.note);
                    AiCompanionMod.MANAGER.saveAll(sw.getServer());
                }
                advanceNextAction();
            }
            case "sleep" -> {
                BlockPos bed = findNearestFreeBed(sw, this.getBlockPos(), 16);
                if (bed != null) {
                    if (this.squaredDistanceTo(bed.getX() + 0.5, bed.getY(), bed.getZ() + 0.5) < 6.0) {
                        this.sleep(bed);
                        advanceNextAction();
                    } else {
                        this.getNavigation().startMovingTo(bed.getX() + 0.5, bed.getY(), bed.getZ() + 0.5, 1.15);
                    }
                } else {
                    broadcastChat(sw, "تخت خالی اطراف پیدا نکردم!");
                    advanceNextAction();
                }
            }
            case "sort_chests" -> {
                int r = ModConfig.get().chestScanRadius;
                BlockPos center = (owner != null && this.squaredDistanceTo(owner) < 256) ? owner.getBlockPos() : this.getBlockPos();
                SmartChestSorter.SortReport rep = SmartChestSorter.sortNearbyChests(sw, this, center, r);
                if (rep.scannedChests < 2) {
                    broadcastChat(sw, "حداقل دو تا چست نزدیک هم پیدا نکردم که مرتبشون کنم.");
                } else if (rep.movedItems == 0) {
                    broadcastChat(sw, "همه چست‌ها رو گشتم (" + rep.scannedChests + " چست) — همه چی مرتب بود یا چست مقصد مشابه پیدا نشد.");
                } else {
                    broadcastChat(sw, "مرتب‌سازی تمام شد! " + rep.movedItems + " آیتم رو بین " + rep.scannedChests + " چست جابه‌جا کردم.");
                }
                advanceNextAction();
            }
            case "chop_wood" -> {
                int goal = Math.max(1, activeStep.count);
                if (actionTicks % 12 == 0) {
                    BlockPos logPos = findNearestMatchingBlock(sw, 14, st -> st.isIn(BlockTags.LOGS));
                    if (logPos == null) {
                        broadcastChat(sw, "چوب‌بری تموم شد (" + doneCount + " چوب جمع شد)، درخت دیگه‌ای نزدیک نیست.");
                        advanceNextAction();
                    } else if (this.squaredDistanceTo(logPos.getX() + 0.5, logPos.getY(), logPos.getZ() + 0.5) <= 16.0) {
                        sw.breakBlock(logPos, true, this);
                        doneCount++;
                        if (doneCount >= goal) {
                            broadcastChat(sw, doneCount + " تا چوب برات زدم و جمع کردم!");
                            advanceNextAction();
                        }
                    } else {
                        this.getNavigation().startMovingTo(logPos.getX() + 0.5, logPos.getY(), logPos.getZ() + 0.5, 1.15);
                    }
                }
            }
            case "mine" -> {
                int goal = Math.max(1, activeStep.count);
                String targetKey = activeStep.target == null ? "ore" : activeStep.target.toLowerCase(Locale.ROOT);
                if (actionTicks % 14 == 0) {
                    BlockPos orePos = findNearestMatchingBlock(sw, 16, st -> {
                        String id = Registries.BLOCK.getId(st.getBlock()).getPath().toLowerCase(Locale.ROOT);
                        return id.contains(targetKey);
                    });
                    if (orePos == null) {
                        broadcastChat(sw, "بلوک «" + targetKey + "» توی این محدوده پیدا نکردم (" + doneCount + " تا کندم).");
                        advanceNextAction();
                    } else if (this.squaredDistanceTo(orePos.getX() + 0.5, orePos.getY(), orePos.getZ() + 0.5) <= 20.0) {
                        sw.breakBlock(orePos, true, this);
                        doneCount++;
                        if (doneCount >= goal) {
                            broadcastChat(sw, doneCount + " تا «" + targetKey + "» برات ماین کردم!");
                            advanceNextAction();
                        }
                    } else {
                        this.getNavigation().startMovingTo(orePos.getX() + 0.5, orePos.getY(), orePos.getZ() + 0.5, 1.15);
                    }
                }
            }
            case "collect_items" -> {
                autoPickUpNearbyItems(sw);
                List<ItemEntity> items = sw.getEntitiesByClass(ItemEntity.class, this.getBoundingBox().expand(16), e -> !e.isRemoved());
                if (items.isEmpty() || actionTicks > 200) {
                    broadcastChat(sw, "آیتم‌های روی زمین رو جمع کردم!");
                    advanceNextAction();
                } else {
                    ItemEntity nearest = items.get(0);
                    this.getNavigation().startMovingTo(nearest, 1.2);
                }
            }
            case "find_structure" -> {
                if (exploreTarget == null) {
                    exploreTarget = locateStructureByName(sw, activeStep.target);
                    if (exploreTarget == null) {
                        broadcastChat(sw, "نتونستم سازه‌ی «" + activeStep.target + "» رو اطراف پیدا کنم.");
                        advanceNextAction();
                    } else {
                        int dist = (int) Math.sqrt(this.getBlockPos().getSquaredDistance(exploreTarget));
                        broadcastChat(sw, "پیداش کردم! «" + activeStep.target + "» در مختصات X=" + exploreTarget.getX()
                                + " Z=" + exploreTarget.getZ() + " (فاصله حدود " + dist + " بلاک). دارم می‌رم سمتش!");
                    }
                } else {
                    this.getNavigation().startMovingTo(exploreTarget.getX() + 0.5, this.getY(), exploreTarget.getZ() + 0.5, 1.2);
                    if (actionTicks > 240 || this.getBlockPos().isWithinDistance(exploreTarget, 24)) {
                        advanceNextAction();
                    }
                }
            }
            case "build_structure" -> {
                if (buildQueue.isEmpty() && doneCount == 0) {
                    BlockPos base = this.getBlockPos().offset(this.getHorizontalFacing(), 2);
                    buildQueue = ModularBuilder.createBlueprint(activeStep.target, base);
                }
                if (actionTicks % 5 == 0) {
                    ModularBuilder.Placement next = buildQueue.poll();
                    if (next == null) {
                        broadcastChat(sw, "ساخت سازه تموم شد! امیدوارم خوشت بیاد.");
                        advanceNextAction();
                    } else {
                        this.getNavigation().startMovingTo(next.pos().getX() + 0.5, next.pos().getY(), next.pos().getZ() + 0.5, 1.1);
                        ModularBuilder.placeNextBlock(sw, this, next);
                        doneCount++;
                    }
                }
            }
            case "hunt_mobs" -> {
                String filter = activeStep.target == null ? "hostile" : activeStep.target.toLowerCase(Locale.ROOT);
                List<LivingEntity> mobs = sw.getEntitiesByClass(LivingEntity.class, this.getBoundingBox().expand(20), e -> {
                    if (e == this || e instanceof PlayerEntity || e instanceof CompanionEntity) return false;
                    if (filter.equals("hostile")) return e instanceof HostileEntity;
                    String id = Registries.ENTITY_TYPE.getId(e.getType()).getPath().toLowerCase(Locale.ROOT);
                    return id.contains(filter);
                });
                if (!mobs.isEmpty()) {
                    this.setTarget(mobs.get(0));
                } else if (actionTicks > 200) {
                    broadcastChat(sw, "اطراف رو پاکسازی کردم، ماب دیگه‌ای از «" + filter + "» نیست.");
                    advanceNextAction();
                }
            }
            default -> {
                // Idle
            }
        }
    }

    private BlockPos locateStructureByName(ServerWorld sw, String query) {
        String q = (query == null || query.isBlank()) ? "village" : query.toLowerCase(Locale.ROOT);
        var reg = sw.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE);
        List<RegistryEntry<Structure>> matches = new ArrayList<>();
        reg.streamEntries().forEach(entry -> {
            String path = entry.registryKey().getValue().getPath().toLowerCase(Locale.ROOT);
            if (path.contains(q)) {
                matches.add(entry);
            }
        });
        if (matches.isEmpty()) return null;
        Pair<BlockPos, RegistryEntry<Structure>> found = sw.getChunkManager().getChunkGenerator()
                .locateStructure(sw, RegistryEntryList.of(matches), this.getBlockPos(), 100, false);
        return found != null ? found.getFirst() : null;
    }

    private BlockPos findNearestMatchingBlock(ServerWorld sw, int radius, java.util.function.Predicate<BlockState> predicate) {
        BlockPos origin = this.getBlockPos();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -5; dy <= 8; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    m.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    if (predicate.test(sw.getBlockState(m))) {
                        double d = origin.getSquaredDistance(m);
                        if (d < bestDist) {
                            bestDist = d;
                            best = m.toImmutable();
                        }
                    }
                }
            }
        }
        return best;
    }

    private void autoPickUpNearbyItems(ServerWorld sw) {
        Box box = this.getBoundingBox().expand(2.5);
        for (ItemEntity itemEntity : sw.getEntitiesByClass(ItemEntity.class, box, e -> !e.isRemoved() && !e.cannotPickup())) {
            ItemStack stack = itemEntity.getStack();
            ItemStack rem = companionInventory.addStack(stack.copy());
            if (rem.isEmpty()) {
                itemEntity.discard();
            } else if (rem.getCount() != stack.getCount()) {
                itemEntity.setStack(rem);
            }
        }
    }

    private void syncEquipmentFromInventory() {
        this.equipStack(EquipmentSlot.MAINHAND, companionInventory.getStack(0));
        this.equipStack(EquipmentSlot.HEAD, companionInventory.getStack(36));
        this.equipStack(EquipmentSlot.CHEST, companionInventory.getStack(37));
        this.equipStack(EquipmentSlot.LEGS, companionInventory.getStack(38));
        this.equipStack(EquipmentSlot.FEET, companionInventory.getStack(39));
        this.equipStack(EquipmentSlot.OFFHAND, companionInventory.getStack(40));
    }

    @Override
    protected ActionResult interactMob(PlayerEntity player, Hand hand) {
        if (!this.getEntityWorld().isClient() && hand == Hand.MAIN_HAND) {
            Text title = Text.literal(this.getName().getString() + " — Inventory (Keep Inv)");
            player.openHandledScreen(new SimpleNamedScreenHandlerFactory(
(syncId, playerInv, p) -> new GenericContainerScreenHandler(net.minecraft.screen.ScreenHandlerType.GENERIC_9X5, syncId, playerInv, companionInventory, 5),
                    title
            ));
            return ActionResult.SUCCESS;
        }
        return ActionResult.SUCCESS;
    }

    @Override
    public void onDeath(DamageSource damageSource) {
        if (!this.getEntityWorld().isClient()) {
            ServerWorld sw = (ServerWorld) this.getEntityWorld();
            CompanionProfile profile = AiCompanionMod.MANAGER.getStorage().getById(profileId);
            if (profile != null && profile.keepInventory) {
                // Save full inventory BEFORE death and respawn cleanly without dropping anything!
                syncProfileSnapshot();
                AiCompanionMod.MANAGER.saveAll(sw.getServer());
                broadcastChat(sw, "مردم ولی چون Keep Inventory روشنه هیچی از وسایلم گم نشد! الان دوباره میام پیشت.");
                AiCompanionMod.MANAGER.scheduleRespawn(sw.getServer(), profileId);
            }
        }
        super.onDeath(damageSource);
    }

    @Override
    protected void dropInventory(ServerWorld world) {
        CompanionProfile profile = AiCompanionMod.MANAGER.getStorage().getById(profileId);
        if (profile != null && profile.keepInventory) {
            return; // Keep Inventory: NEVER drop items!
        }
        super.dropInventory(world);
    }

    public void loadFromProfile(CompanionProfile p) {
        this.profileId = p.id;
        this.setCustomName(Text.literal(p.name));
        this.setCustomNameVisible(true);
        companionInventory.clear();
        for (CompanionProfile.SavedItemSlot s : p.inventory) {
            if (s.slot >= 0 && s.slot < companionInventory.size()) {
                Identifier id = Identifier.tryParse(s.itemId);
                if (id != null && Registries.ITEM.containsId(id)) {
                    Item item = Registries.ITEM.get(id);
                    ItemStack stack = new ItemStack(item, Math.max(1, s.count));
                    if (s.damage > 0 && stack.isDamageable()) {
                        stack.setDamage(Math.min(s.damage, stack.getMaxDamage() - 1));
                    }
                    companionInventory.setStack(s.slot, stack);
                }
            }
        }
        syncEquipmentFromInventory();
    }

    public void syncProfileSnapshot() {
        CompanionProfile p = AiCompanionMod.MANAGER.getStorage().getById(profileId);
        if (p == null) return;
        p.x = this.getX();
        p.y = this.getY();
        p.z = this.getZ();
        p.dimension = this.getEntityWorld().getRegistryKey().getValue().toString();
        p.currentTask = activeStep != null ? activeStep.tool : "idle";

        p.inventory.clear();
        for (int i = 0; i < companionInventory.size(); i++) {
            ItemStack s = companionInventory.getStack(i);
            if (!s.isEmpty()) {
                String id = Registries.ITEM.getId(s.getItem()).toString();
                p.inventory.add(new CompanionProfile.SavedItemSlot(i, id, s.getCount(), s.getDamage(), null));
            }
        }
    }

    public String buildWorldContext(ServerWorld sw, ServerPlayerEntity player) {
        StringBuilder sb = new StringBuilder();
        sb.append("- جان فعلی تو: ").append((int) this.getHealth()).append("/").append((int) this.getMaxHealth()).append("\n");
        sb.append("- موقعیت تو: X=").append((int) getX()).append(", Y=").append((int) getY()).append(", Z=").append((int) getZ()).append("\n");
        sb.append("- زمان روز: ").append(sw.isDay() ? "روز" : "شب").append("\n");
        if (player != null) {
            sb.append("- موقعیت بازیکن: X=").append((int) player.getX()).append(", Y=").append((int) player.getY()).append(", Z=").append((int) player.getZ()).append("\n");
        }
        sb.append("- آیتم‌های اینونتوری تو: ");
        int listed = 0;
        for (int i = 0; i < companionInventory.size() && listed < 15; i++) {
            ItemStack s = companionInventory.getStack(i);
            if (!s.isEmpty()) {
                sb.append(Registries.ITEM.getId(s.getItem()).getPath()).append("x").append(s.getCount()).append(", ");
                listed++;
            }
        }
        if (listed == 0) sb.append("خالی");
        sb.append("\n");

        CompanionProfile p = AiCompanionMod.MANAGER.getStorage().getById(profileId);
        if (p != null && !p.memories.isEmpty()) {
            sb.append("- حافظه بلندمدت تو: ").append(String.join(" | ", p.memories)).append("\n");
        }
        return sb.toString();
    }

    private ServerPlayerEntity getOwnerPlayer(ServerWorld sw) {
        if (ownerUuid != null) {
            ServerPlayerEntity p = sw.getServer().getPlayerManager().getPlayer(ownerUuid);
            if (p != null) return p;
        }
        List<ServerPlayerEntity> players = sw.getPlayers();
        return players.isEmpty() ? null : players.get(0);
    }

    public void broadcastChat(ServerWorld sw, String msg) {
        Text line = Text.literal("§b<" + this.getName().getString() + "> §f" + msg);
        sw.getServer().getPlayerManager().broadcast(line, false);
    }
}
