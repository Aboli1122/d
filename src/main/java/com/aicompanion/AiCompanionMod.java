package com.aicompanion;

import com.aicompanion.config.ModConfig;
import com.aicompanion.entity.CompanionEntity;
import com.aicompanion.manager.CompanionManager;
import com.aicompanion.network.CompanionPayloads;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;

public class AiCompanionMod implements ModInitializer {
    public static final String MOD_ID = "aicompanion";
    public static final CompanionManager MANAGER = new CompanionManager();

    public static final RegistryKey<EntityType<?>> COMPANION_KEY = RegistryKey.of(
            RegistryKeys.ENTITY_TYPE, Identifier.of(MOD_ID, "companion")
    );

    public static final EntityType<CompanionEntity> COMPANION_ENTITY_TYPE = Registry.register(
            Registries.ENTITY_TYPE,
            COMPANION_KEY,
            EntityType.Builder.create(CompanionEntity::new, SpawnGroup.MISC)
                    .dimensions(0.6f, 1.8f)
                    .build(COMPANION_KEY)
    );

    @Override
    public void onInitialize() {
        ModConfig.load();
        FabricDefaultAttributeRegistry.register(COMPANION_ENTITY_TYPE, CompanionEntity.createCompanionAttributes());
        CompanionPayloads.registerAll();

        // Lifecycle & periodic auto-save
        ServerLifecycleEvents.SERVER_STARTED.register(MANAGER::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(MANAGER::saveAll);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            MANAGER.onServerTick(server);
            if (server.getTicks() % 600 == 0) {
                MANAGER.saveAll(server);
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                server.execute(() -> MANAGER.syncListToPlayer(handler.player))
        );

        // Listen to normal player chat (no slash commands needed!)
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String raw = message.getContent().getString();
            MANAGER.handlePlayerChat(sender, raw);
        });

        // Networking receivers for the P-key Mod Menu
        ServerPlayNetworking.registerGlobalReceiver(CompanionPayloads.RequestSync.ID, (payload, ctx) ->
                ctx.server().execute(() -> MANAGER.syncListToPlayer(ctx.player()))
        );

        ServerPlayNetworking.registerGlobalReceiver(CompanionPayloads.AddCompanion.ID, (payload, ctx) ->
                ctx.server().execute(() ->
                        MANAGER.createCompanion(ctx.player(), payload.name(), payload.personality(), payload.keepInventory())
                )
        );

        ServerPlayNetworking.registerGlobalReceiver(CompanionPayloads.CompanionAction.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    switch (payload.actionType()) {
                        case "remove" -> MANAGER.removeCompanion(ctx.server(), payload.profileId());
                        case "summon" -> MANAGER.summonCompanion(ctx.player(), payload.profileId());
                        case "stop" -> MANAGER.stopCompanion(payload.profileId());
                        case "toggle_keep_inv" -> MANAGER.toggleKeepInventory(ctx.server(), payload.profileId());
                    }
                })
        );

        ServerPlayNetworking.registerGlobalReceiver(CompanionPayloads.UpdateSettings.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    ModConfig cfg = ModConfig.get();
                    cfg.ollamaUrl = payload.ollamaUrl().trim();
                    cfg.modelName = payload.modelName().trim();
                    ModConfig.save();
                    MANAGER.syncListToAll(ctx.server());
                })
        );
    }
}
