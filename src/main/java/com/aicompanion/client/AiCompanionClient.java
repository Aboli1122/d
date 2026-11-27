package com.aicompanion.client;

import com.aicompanion.AiCompanionMod;
import com.aicompanion.network.CompanionPayloads;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.option.KeyBinding;
import org.lwjgl.glfw.GLFW;

public class AiCompanionClient implements ClientModInitializer {
    private static KeyBinding openMenuKey;

    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(AiCompanionMod.COMPANION_ENTITY_TYPE, CompanionRenderer::new);

        // Keybind: P opens the AI Companion Menu
        openMenuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.aicompanion.open_menu",
                GLFW.GLFW_KEY_P,
                KeyBinding.Category.MISC
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openMenuKey.wasPressed()) {
                if (client.player != null && client.currentScreen == null) {
                    client.setScreen(new CompanionMenuScreen());
                }
            }
        });

        ClientPlayNetworking.registerGlobalReceiver(CompanionPayloads.SyncState.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    ClientCompanionState.companions = payload.companions();
                    ClientCompanionState.ollamaUrl = payload.ollamaUrl();
                    ClientCompanionState.modelName = payload.modelName();
                })
        );
    }
}
