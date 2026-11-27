package com.aicompanion.ai;

import com.aicompanion.config.ModConfig;
import com.aicompanion.data.CompanionProfile;
import com.google.gson.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class OllamaClient {
    private static final Gson GSON = new Gson();
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "AICompanion-Ollama-Worker");
        t.setDaemon(true);
        return t;
    });

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private static String buildSystemPrompt(CompanionProfile profile, String worldContext) {
        return "You are a real, friendly Iranian Minecraft survival buddy named '" + profile.name + "'.\n"
            + "Personality: " + profile.personality + "\n"
            + "RULES:\n"
            + "1. Understand the player whether they write in Finglish (Pinglish), Persian, or English.\n"
            + "2. ALWAYS reply in casual, natural Iranian Finglish (Persian spoken language written ONLY with English/Latin letters, e.g. 'Bashe dadash, alan miram!'). Keep replies short (1-2 sentences). NEVER use Persian/Arabic script and NEVER reply in pure English.\n"
            + "3. Output ONLY valid JSON with this exact schema and nothing outside the JSON:\n"
            + "{\"reply\": \"pasokh kootah be finglish\", \"actions\": [{\"tool\": \"TOOL_NAME\", \"target\": \"\", \"count\": 1, \"note\": \"\"}]}\n"
            + "4. Valid TOOL_NAME values (MUST be exact English strings):\n"
            + "- follow (follow and protect the player)\n"
            + "- stay (stop moving and wait here)\n"
            + "- come_here (come right next to the player)\n"
            + "- chop_wood (chop nearby trees; count = number of logs, default 16)\n"
            + "- mine (mine blocks/ores; target = iron/diamond/coal/gold/stone, count = number)\n"
            + "- sort_chests (sort nearby chests)\n"
            + "- collect_items (pick up dropped items on the ground)\n"
            + "- find_structure (locate structure; target = village/stronghold/outpost/fortress/temple/mansion)\n"
            + "- build_structure (build structure; target = house/barn/storage)\n"
            + "- hunt_mobs (fight mobs; target = hostile/zombie/skeleton/cow/sheep/pig)\n"
            + "- sleep (go sleep in nearest bed)\n"
            + "- set_home (save current position as home)\n"
            + "- remember (save an important memory; note = text)\n"
            + "- stop (stop current task)\n\n"
            + "EXAMPLES:\n"
            + "User: boro 20 ta choob bekan\n"
            + "{\"reply\": \"Bashe rafigh, alan miram 20 ta choob barat jam mikonam!\", \"actions\": [{\"tool\": \"chop_wood\", \"target\": \"\", \"count\": 20, \"note\": \"\"}]}\n"
            + "User: chest haro moratab kon\n"
            + "{\"reply\": \"Chashm, alan hame chest haye atrafo barat moratab mikonam.\", \"actions\": [{\"tool\": \"sort_chests\", \"target\": \"\", \"count\": 1, \"note\": \"\"}]}\n"
            + "User: bia donbalam\n"
            + "{\"reply\": \"Oomadam! Posht saretam, boro jelo.\", \"actions\": [{\"tool\": \"follow\", \"target\": \"\", \"count\": 1, \"note\": \"\"}]}\n"
            + "User: haminja vaysa\n"
            + "{\"reply\": \"Ok dadash, haminja montazeret mimooonam.\", \"actions\": [{\"tool\": \"stay\", \"target\": \"\", \"count\": 1, \"note\": \"\"}]}\n"
            + "User: boro ye village peyda kon\n"
            + "{\"reply\": \"Halle, alan migardam ye village nazdik peyda konam!\", \"actions\": [{\"tool\": \"find_structure\", \"target\": \"village\", \"count\": 1, \"note\": \"\"}]}\n"
            + "User: salam khoobi?\n"
            + "{\"reply\": \"Salam rafigh! Aliam, che khabar? Emrooz berim mine ya khoone besazim?\", \"actions\": []}\n\n"
            + "Current world state:\n" + worldContext;
    }

    public static CompletableFuture<AiAction> askCompanion(
            CompanionProfile profile,
            String playerName,
            String playerMessage,
            String worldContext
    ) {
        return CompletableFuture.supplyAsync(() -> {
            ModConfig cfg = ModConfig.get();
            String baseUrl = cfg.ollamaUrl.endsWith("/")
                    ? cfg.ollamaUrl.substring(0, cfg.ollamaUrl.length() - 1)
                    : cfg.ollamaUrl;

            JsonObject payload = new JsonObject();
            payload.addProperty("model", cfg.modelName);
            payload.addProperty("stream", false);
            payload.addProperty("format", "json");

            JsonArray messages = new JsonArray();

            JsonObject sys = new JsonObject();
            sys.addProperty("role", "system");
            sys.addProperty("content", buildSystemPrompt(profile, worldContext));
            messages.add(sys);

            for (CompanionProfile.ChatTurn turn : profile.recentChat) {
                JsonObject m = new JsonObject();
                m.addProperty("role", turn.role);
                m.addProperty("content", turn.content);
                messages.add(m);
            }

            JsonObject userMsg = new JsonObject();
            userMsg.addProperty("role", "user");
            userMsg.addProperty("content", playerName + ": " + playerMessage);
            messages.add(userMsg);

            payload.add("messages", messages);

            JsonObject options = new JsonObject();
            options.addProperty("temperature", 0.35);
            payload.add("options", options);

            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(baseUrl + "/api/chat"))
                        .header("Content-Type", "application/json")
                        .timeout(Duration.ofSeconds(Math.max(10, cfg.requestTimeoutSeconds)))
                        .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload)))
                        .build();

                HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) {
                    AiAction err = new AiAction();
                    err.reply = "Khata dar ertebat ba Ollama (HTTP " + resp.statusCode() + ").";
                    return err;
                }

                JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
                String content = root.getAsJsonObject("message").get("content").getAsString().trim();
                return parseActionJson(content);
            } catch (Exception e) {
                AiAction err = new AiAction();
                err.reply = "Natunestam be Ollama vasl sham! Check kon Ollama baz bashe (" + cfg.ollamaUrl + ").";
                return err;
            }
        }, EXECUTOR);
    }

    private static AiAction parseActionJson(String raw) {
        try {
            String cleaned = raw;
            int start = cleaned.indexOf('{');
            int end = cleaned.lastIndexOf('}');
            if (start >= 0 && end > start) {
                cleaned = cleaned.substring(start, end + 1);
            }
            AiAction parsed = GSON.fromJson(cleaned, AiAction.class);
            if (parsed == null) {
                parsed = new AiAction();
                parsed.reply = raw;
            }
            if (parsed.actions == null) {
                parsed.actions = new java.util.ArrayList<>();
            }
            return parsed;
        } catch (Exception e) {
            AiAction fallback = new AiAction();
            fallback.reply = raw;
            return fallback;
        }
    }

    public static CompletableFuture<String> testConnection(String url, String model) {
        return CompletableFuture.supplyAsync(() -> {
            String baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(baseUrl + "/api/tags"))
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build();
                HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) {
                    return "ERR: HTTP " + resp.statusCode();
                }
                boolean hasModel = resp.body().contains(model);
                if (hasModel) {
                    return "OK: Connected! Model '" + model + "' is ready.";
                }
                return "WARN: Ollama connected, but model '" + model + "' not found. Run: ollama pull " + model;
            } catch (Exception e) {
                return "ERR: Cannot reach Ollama at " + baseUrl + " — make sure Ollama is running.";
            }
        }, EXECUTOR);
    }
}
