package com.aicompanion.network;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

public class CompanionPayloads {

    public record CompanionSummary(String id, String name, String personality, boolean keepInventory, String currentTask) {
        public static final PacketCodec<RegistryByteBuf, CompanionSummary> CODEC = PacketCodec.tuple(
                PacketCodecs.STRING, CompanionSummary::id,
                PacketCodecs.STRING, CompanionSummary::name,
                PacketCodecs.STRING, CompanionSummary::personality,
                PacketCodecs.BOOLEAN, CompanionSummary::keepInventory,
                PacketCodecs.STRING, CompanionSummary::currentTask,
                CompanionSummary::new
        );
    }

    public record RequestSync() implements CustomPayload {
        public static final Id<RequestSync> ID = new Id<>(Identifier.of("aicompanion", "req_sync"));
        public static final PacketCodec<RegistryByteBuf, RequestSync> CODEC = PacketCodec.unit(new RequestSync());
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public record SyncState(List<CompanionSummary> companions, String ollamaUrl, String modelName) implements CustomPayload {
        public static final Id<SyncState> ID = new Id<>(Identifier.of("aicompanion", "sync_state"));
        public static final PacketCodec<RegistryByteBuf, SyncState> CODEC = PacketCodec.tuple(
                CompanionSummary.CODEC.collect(PacketCodecs.toCollection(ArrayList::new)), SyncState::companions,
                PacketCodecs.STRING, SyncState::ollamaUrl,
                PacketCodecs.STRING, SyncState::modelName,
                SyncState::new
        );
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public record AddCompanion(String name, String personality, boolean keepInventory) implements CustomPayload {
        public static final Id<AddCompanion> ID = new Id<>(Identifier.of("aicompanion", "add_companion"));
        public static final PacketCodec<RegistryByteBuf, AddCompanion> CODEC = PacketCodec.tuple(
                PacketCodecs.STRING, AddCompanion::name,
                PacketCodecs.STRING, AddCompanion::personality,
                PacketCodecs.BOOLEAN, AddCompanion::keepInventory,
                AddCompanion::new
        );
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public record CompanionAction(String profileId, String actionType) implements CustomPayload {
        // actionType: "remove", "summon", "stop", "toggle_keep_inv"
        public static final Id<CompanionAction> ID = new Id<>(Identifier.of("aicompanion", "companion_action"));
        public static final PacketCodec<RegistryByteBuf, CompanionAction> CODEC = PacketCodec.tuple(
                PacketCodecs.STRING, CompanionAction::profileId,
                PacketCodecs.STRING, CompanionAction::actionType,
                CompanionAction::new
        );
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public record UpdateSettings(String ollamaUrl, String modelName) implements CustomPayload {
        public static final Id<UpdateSettings> ID = new Id<>(Identifier.of("aicompanion", "update_settings"));
        public static final PacketCodec<RegistryByteBuf, UpdateSettings> CODEC = PacketCodec.tuple(
                PacketCodecs.STRING, UpdateSettings::ollamaUrl,
                PacketCodecs.STRING, UpdateSettings::modelName,
                UpdateSettings::new
        );
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public static void registerAll() {
        PayloadTypeRegistry.playC2S().register(RequestSync.ID, RequestSync.CODEC);
        PayloadTypeRegistry.playC2S().register(AddCompanion.ID, AddCompanion.CODEC);
        PayloadTypeRegistry.playC2S().register(CompanionAction.ID, CompanionAction.CODEC);
        PayloadTypeRegistry.playC2S().register(UpdateSettings.ID, UpdateSettings.CODEC);

        PayloadTypeRegistry.playS2C().register(SyncState.ID, SyncState.CODEC);
    }
}
