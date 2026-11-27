package com.aicompanion.client;

import com.aicompanion.ai.OllamaClient;
import com.aicompanion.network.CompanionPayloads;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.List;

/**
 * Press 'P' in-game to open this menu:
 * - Add new AI companions with custom name, personality, and Keep Inventory toggle
 * - Manage existing companions (Summon, Stop, KeepInv ON/OFF, Remove)
 * - Configure & test local Ollama connection (default: http://127.0.0.1:11434 + qwen2.5:7b)
 */
public class CompanionMenuScreen extends Screen {
    private TextFieldWidget nameField;
    private TextFieldWidget personalityField;
    private TextFieldWidget ollamaUrlField;
    private TextFieldWidget modelField;
    private boolean newKeepInv = true;
    private int selectedIndex = 0;

    public CompanionMenuScreen() {
        super(Text.literal("AI Companion Manager (Ollama)"));
    }

    @Override
    protected void init() {
        super.init();
        if (ClientPlayNetworking.canSend(CompanionPayloads.RequestSync.ID)) {
            ClientPlayNetworking.send(new CompanionPayloads.RequestSync());
        }

        int left = this.width / 2 - 190;
        int right = this.width / 2 + 10;
        int top = 34;

        // --- LEFT COLUMN: ADD COMPANION ---
        nameField = new TextFieldWidget(this.textRenderer, left, top + 14, 170, 18, Text.literal("Name"));
        nameField.setPlaceholder(Text.literal("Companion Name (e.g. Arash)"));
        this.addDrawableChild(nameField);

        personalityField = new TextFieldWidget(this.textRenderer, left, top + 48, 170, 18, Text.literal("Personality"));
        personalityField.setMaxLength(180);
        personalityField.setText("رفیق صمیمی، شوخ‌طبع و کمک‌کار");
        this.addDrawableChild(personalityField);

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Keep Inventory: " + (newKeepInv ? "ON" : "OFF")),
                btn -> {
                    newKeepInv = !newKeepInv;
                    btn.setMessage(Text.literal("Keep Inventory: " + (newKeepInv ? "ON" : "OFF")));
                }
        ).dimensions(left, top + 72, 170, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("§a+ Add AI Companion"),
                btn -> {
                    String n = nameField.getText().trim();
                    if (n.isEmpty()) n = "Companion";
                    if (ClientPlayNetworking.canSend(CompanionPayloads.AddCompanion.ID)) {
                        ClientPlayNetworking.send(new CompanionPayloads.AddCompanion(n, personalityField.getText().trim(), newKeepInv));
                    }
                    nameField.setText("");
                }
        ).dimensions(left, top + 96, 170, 20).build());

        // --- LEFT BOTTOM: OLLAMA SETTINGS ---
        int oTop = top + 132;
        ollamaUrlField = new TextFieldWidget(this.textRenderer, left, oTop + 14, 170, 18, Text.literal("Ollama URL"));
        ollamaUrlField.setMaxLength(120);
        ollamaUrlField.setText(ClientCompanionState.ollamaUrl);
        this.addDrawableChild(ollamaUrlField);

        modelField = new TextFieldWidget(this.textRenderer, left, oTop + 48, 170, 18, Text.literal("Model"));
        modelField.setMaxLength(80);
        modelField.setText(ClientCompanionState.modelName);
        this.addDrawableChild(modelField);

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Save Ollama"),
                btn -> {
                    if (ClientPlayNetworking.canSend(CompanionPayloads.UpdateSettings.ID)) {
                        ClientPlayNetworking.send(new CompanionPayloads.UpdateSettings(
                                ollamaUrlField.getText().trim(), modelField.getText().trim()));
                    }
                }
        ).dimensions(left, oTop + 72, 82, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Test"),
                btn -> {
                    ClientCompanionState.testStatus = "Testing...";
                    OllamaClient.testConnection(ollamaUrlField.getText().trim(), modelField.getText().trim())
                            .thenAccept(res -> ClientCompanionState.testStatus = res);
                }
        ).dimensions(left + 88, oTop + 72, 82, 20).build());

        // --- RIGHT COLUMN: ACTIVE COMPANIONS CONTROLS ---
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("< Prev"),
                btn -> {
                    if (!ClientCompanionState.companions.isEmpty()) {
                        selectedIndex = (selectedIndex - 1 + ClientCompanionState.companions.size()) % ClientCompanionState.companions.size();
                    }
                }
        ).dimensions(right, top + 14, 82, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Next >"),
                btn -> {
                    if (!ClientCompanionState.companions.isEmpty()) {
                        selectedIndex = (selectedIndex + 1) % ClientCompanionState.companions.size();
                    }
                }
        ).dimensions(right + 88, top + 14, 82, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Summon Near Me"),
                btn -> sendAction("summon")
        ).dimensions(right, top + 112, 170, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Stop Current Task"),
                btn -> sendAction("stop")
        ).dimensions(right, top + 136, 170, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Toggle Keep Inventory"),
                btn -> sendAction("toggle_keep_inv")
        ).dimensions(right, top + 160, 170, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("§cRemove Companion"),
                btn -> sendAction("remove")
        ).dimensions(right, top + 184, 170, 20).build());
    }

    private void sendAction(String type) {
        List<CompanionPayloads.CompanionSummary> list = ClientCompanionState.companions;
        if (list.isEmpty()) return;
        if (selectedIndex >= list.size()) selectedIndex = 0;
        if (ClientPlayNetworking.canSend(CompanionPayloads.CompanionAction.ID)) {
            ClientPlayNetworking.send(new CompanionPayloads.CompanionAction(list.get(selectedIndex).id(), type));
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        int left = this.width / 2 - 190;
        int right = this.width / 2 + 10;
        int top = 34;

        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 12, 0xFFFFFFFF);

        // Labels
        context.drawTextWithShadow(this.textRenderer, "New Companion Name:", left, top + 2, 0xFFDDDDDD);
        context.drawTextWithShadow(this.textRenderer, "Personality:", left, top + 36, 0xFFDDDDDD);
        context.drawTextWithShadow(this.textRenderer, "Ollama URL (separate from LAN 2212):", left, top + 134, 0xFFAAAAFF);
        context.drawTextWithShadow(this.textRenderer, "Ollama Model:", left, top + 168, 0xFFAAAAFF);

        if (!ClientCompanionState.testStatus.isEmpty()) {
            int color = ClientCompanionState.testStatus.startsWith("OK") ? 0xFF55FF55 : 0xFFFFAA55;
            context.drawTextWithShadow(this.textRenderer, ClientCompanionState.testStatus, left, top + 230, color);
        }

        // Right column info box
        List<CompanionPayloads.CompanionSummary> list = ClientCompanionState.companions;
        context.drawTextWithShadow(this.textRenderer, "Active Companions (" + list.size() + "):", right, top + 2, 0xFFFFFF55);
        if (list.isEmpty()) {
            context.drawTextWithShadow(this.textRenderer, "No companions yet.", right, top + 46, 0xFFAAAAAA);
            context.drawTextWithShadow(this.textRenderer, "Add one on the left!", right, top + 60, 0xFFAAAAAA);
        } else {
            if (selectedIndex >= list.size()) selectedIndex = 0;
            CompanionPayloads.CompanionSummary sel = list.get(selectedIndex);
            context.drawTextWithShadow(this.textRenderer, "Selected: " + sel.name() + " (" + (selectedIndex + 1) + "/" + list.size() + ")", right, top + 44, 0xFF55FFFF);
            context.drawTextWithShadow(this.textRenderer, "Task: " + sel.currentTask(), right, top + 58, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, "Keep Inventory: " + (sel.keepInventory() ? "§aON" : "§cOFF"), right, top + 72, 0xFFFFFFFF);
            context.drawTextWithShadow(this.textRenderer, "Tip: Right-click companion", right, top + 90, 0xFFAAAAAA);
            context.drawTextWithShadow(this.textRenderer, "in-game to open inventory!", right, top + 100, 0xFFAAAAAA);
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
