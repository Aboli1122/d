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

/**
 * Non-blocking HTTP bridge to local Ollama (default: http://127.0.0.1:11434).
 * Completely independent of Minecraft's Open-to-LAN port (e.g. 2212).
 * Runs off the main game thread so FPS stays completely smooth.
 */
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
        return "تو یک بازیکن واقعی و هم‌بازی هوشمند داخل بازی ماینکرفت هستی.\n"
            + "اسم تو: " + profile.name + "\n"
            + "شخصیت تو: " + profile.personality + "\n"
            + "قوانین مهم:\n"
            + "1. همیشه به زبان فارسی طبیعی، صمیمی و کوتاه (۱ تا ۲ جمله) مثل یک دوست واقعی جواب بده.\n"
            + "2. خروجی تو حتماً باید فقط یک JSON معتبر با ساختار زیر باشد و هیچ متن اضافه‌ای بیرون JSON ننویس:\n"
            + "{\n"
            + "  \"reply\": \"پاسخ صمیمی تو به بازیکن در چت\",\n"
            + "  \"actions\": [\n"
            + "    {\"tool\": \"نام_ابزار\", \"target\": \"هدف_اختیاری\", \"count\": 1, \"note\": \"توضیح_اختیاری\"}\n"
            + "  ]\n"
            + "}\n"
            + "ابزارهای در دسترس تو (می‌توانی چند ابزار را پشت سر هم بگذاری یا اگر فقط گپ می‌زنید لیست actions را خالی بگذاری):\n"
            + "- follow: دنبال کردن بازیکن و دفاع از او\n"
            + "- stay: ماندن سر جای فعلی و نگهبانی از محیط\n"
            + "- sort_chests: بررسی چست پر/مبدأ و مرتب‌سازی هوشمند همه آیتم‌ها (حتی آیتم‌های مادشده) داخل چست‌های اطراف بر اساس آیتم‌های داخل هر چست، Item Frame و تابلوها\n"
            + "- chop_wood: قطع درخت‌های اطراف و جمع کردن چوب (count = تعداد لاگ)\n"
            + "- mine: ماین کردن سنگ معدن یا بلوک مشخص (target مثل diamond, iron, coal, gold, stone و count = تعداد)\n"
            + "- collect_items: جمع‌آوری آیتم‌های ریخته‌شده روی زمین\n"
            + "- find_structure: جستجوی سازه‌ها مثل village, stronghold, outpost, fortress, temple, ancient_city, mansion (target = نام انگلیسی سازه) و حرکت به سمت آن\n"
            + "- build_structure: ساخت سازه بلاک‌به‌بلاک (target = house یا barn یا storage)\n"
            + "- hunt_mobs: شکار و فارم کردن ماب‌ها (target = hostile یا zombie, skeleton, cow, sheep, pig, creeper و count = تعداد)\n"
            + "- sleep: رفتن به نزدیک‌ترین تخت و خوابیدن\n"
            + "- come_here: آمدن سریع کنار بازیکن\n"
            + "- set_home: ثبت موقعیت فعلی به عنوان خانه\n"
            + "- remember: ذخیره یک نکته مهم در حافظه بلندمدت (note = متن نکته)\n"
            + "- stop: توقف کار فعلی و استراحت\n\n"
            + "وضعیت فعلی دنیای بازی و اینونتوری تو:\n" + worldContext;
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
            options.addProperty("temperature", 0.5);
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
                    err.reply = "خطا در ارتباط با Ollama (کد " + resp.statusCode() + "). مطمئن شو مدل " + cfg.modelName + " نصب است.";
                    return err;
                }

                JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
                String content = root.getAsJsonObject("message").get("content").getAsString().trim();
                return parseActionJson(content);
            } catch (Exception e) {
                AiAction err = new AiAction();
                err.reply = "نتونستم به Ollama وصل بشم! چک کن برنامه Ollama روی سیستمت باز باشه (" + cfg.ollamaUrl + ").";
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
