package com.gothen.gcauthgate;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * JSON 配置加载。
 * <p>
 * 文件位置：{@code config/gcauthgate/config.json}。首次启动不存在时按默认值生成一份；
 * 任何一项读取失败都回退到「最严格 / 最安全」的默认值，不会因为解析问题静默放宽鉴权。
 * <p>
 * 这里不再使用 ForgeConfigSpec（toml），全部走自管 JSON，便于在不依赖 Forge 配置面板的
 * 专用服务端上直接手改。
 */
public final class Config {

    private static final String FILE_NAME = "config.json";

    // ---- 原始值（解析后缓存） ----
    private final ServerMode mode;
    private final boolean tryMojang;
    private final boolean sendIp;
    private final boolean failOnMojangOutage;
    private final List<String> skinSites;
    private final boolean requireHttps;
    private final boolean rejectOpUuids;
    private final boolean useSiteUuidDirectly;
    private final LoginMode loginMode;
    private final String offlineNamePrefix;
    private final String skinSiteNameSuffix;
    private final boolean allowOffline;
    private final List<String> protectedNames;
    private final OfflineUuidMode uuidMode;
    private final boolean skinLookupForOffline;
    private final int timeoutMs;
    private final int totalTimeoutMs;
    private final int attemptsPerMinute;
    private final boolean allowUnsignedChat;
    private final boolean debug;
    private final boolean acceptThirdPartySkins;

    private Config(JsonObject root) {
        JsonObject modeObj = group(root, "mode");
        this.mode = ServerMode.parse(str(modeObj, "value", "fresh"));

        JsonObject mojang = group(root, "mojang");
        this.tryMojang = bool(mojang, "tryMojangFirst", true);
        this.sendIp = bool(mojang, "sendPlayerIp", false);
        this.failOnMojangOutage = bool(mojang, "denyWhenMojangUnreachable", true);

        JsonObject sites = group(root, "skinSites");
        this.skinSites = strList(sites, "apiRoots", List.of("https://littleskin.cn/api/yggdrasil"));
        this.requireHttps = bool(sites, "requireHttps", true);
        this.rejectOpUuids = bool(sites, "rejectOpUuids", true);
        this.useSiteUuidDirectly = bool(sites, "useSiteUuidDirectly", true);

        JsonObject login = group(root, "login");
        this.loginMode = LoginMode.parse(str(login, "mode", "SEPARATE"));
        this.offlineNamePrefix = str(login, "offlineNamePrefix", ".");
        this.skinSiteNameSuffix = str(login, "skinSiteNameSuffix", ".");

        JsonObject offline = group(root, "offline");
        this.allowOffline = bool(offline, "allowOfflineLogin", true);
        this.protectedNames = strList(offline, "protectedNames", List.of());
        this.uuidMode = OfflineUuidMode.parse(str(offline, "uuidMode", "VANILLA"));
        this.skinLookupForOffline = bool(offline, "skinLookupForOffline", true);

        JsonObject auth = group(root, "auth");
        this.timeoutMs = intRange(auth, "timeoutMs", 4000, 500, 30000);
        this.totalTimeoutMs = intRange(auth, "totalTimeoutMs", 6000, 1000, 60000);
        this.attemptsPerMinute = intRange(auth, "attemptsPerMinute", 20, 0, 600);

        JsonObject chat = group(root, "chat");
        this.allowUnsignedChat = bool(chat, "allowUnsignedChat", true);

        JsonObject debugObj = group(root, "debug");
        this.debug = bool(debugObj, "logEveryAuthAttempt", false);

        JsonObject client = group(root, "client");
        this.acceptThirdPartySkins = bool(client, "acceptThirdPartySkins", true);
    }

    // ------------------------------------------------------------------ 加载入口

    public static Config load() {
        Path file = configPath();
        try {
            if (!Files.exists(file)) {
                writeDefault(file);
                GCAuthgate.LOGGER.info("[GCAuthgate] 已生成默认配置 {}", file);
            }
            try (InputStream in = Files.newInputStream(file)) {
                JsonElement el = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                if (el.isJsonObject()) {
                    return new Config(el.getAsJsonObject());
                }
                GCAuthgate.LOGGER.error("[GCAuthgate] 配置不是 JSON 对象，按默认值处理");
            }
        } catch (Exception e) {
            GCAuthgate.LOGGER.error("[GCAuthgate] 读取配置失败，按最严格默认值处理: {}", e.toString());
        }
        return new Config(new JsonObject());
    }

    /** 配置文件路径：config/gcauthgate/config.json。 */
    public static Path configPath() {
        return FMLPaths.CONFIGDIR.get().resolve("gcauthgate").resolve(FILE_NAME);
    }

    private static void writeDefault(Path file) throws Exception {
        Files.createDirectories(file.getParent());
        JsonObject root = new JsonObject();

        JsonObject mode = new JsonObject();
        mode.addProperty("value", "fresh");
        mode.addProperty("comment",
                "fresh(A)=新开服就装本 Mod，按现有逻辑运行；legacy(B)=老服后加装，首次进服把旧 UUID 存档复制一份到新 UUID（旧档保留）。");
        root.add("mode", mode);

        JsonObject mojang = new JsonObject();
        mojang.addProperty("tryMojangFirst", true);
        mojang.addProperty("sendPlayerIp", false);
        mojang.addProperty("denyWhenMojangUnreachable", true);
        root.add("mojang", mojang);

        JsonObject sites = new JsonObject();
        JsonArray roots = new JsonArray();
        roots.add("https://littleskin.cn/api/yggdrasil");
        sites.add("apiRoots", roots);
        sites.addProperty("requireHttps", true);
        sites.addProperty("rejectOpUuids", true);
        sites.addProperty("useSiteUuidDirectly", true);
        root.add("skinSites", sites);

        JsonObject login = new JsonObject();
        login.addProperty("mode", "SEPARATE");
        login.addProperty("offlineNamePrefix", ".");
        login.addProperty("skinSiteNameSuffix", ".");
        root.add("login", login);

        JsonObject offline = new JsonObject();
        offline.addProperty("allowOfflineLogin", true);
        offline.add("protectedNames", new JsonArray());
        offline.addProperty("uuidMode", "VANILLA");
        offline.addProperty("skinLookupForOffline", true);
        root.add("offline", offline);

        JsonObject auth = new JsonObject();
        auth.addProperty("timeoutMs", 4000);
        auth.addProperty("totalTimeoutMs", 6000);
        auth.addProperty("attemptsPerMinute", 20);
        root.add("auth", auth);

        JsonObject chat = new JsonObject();
        chat.addProperty("allowUnsignedChat", true);
        root.add("chat", chat);

        JsonObject debugObj = new JsonObject();
        debugObj.addProperty("logEveryAuthAttempt", false);
        root.add("debug", debugObj);

        JsonObject client = new JsonObject();
        client.addProperty("acceptThirdPartySkins", true);
        client.addProperty("comment",
                "客户端装同一个 jar 时生效：不再要求皮肤属性由 Mojang 签名、也不再限制贴图域名，皮肤站/离线皮肤才能对全员可见。");
        root.add("client", client);

        try (OutputStream out = Files.newOutputStream(file)) {
            out.write(new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                    .toJson(root).getBytes(StandardCharsets.UTF_8));
        }
    }

    // ------------------------------------------------------------------ 取值辅助

    private static JsonObject group(JsonObject root, String name) {
        JsonElement el = root.get(name);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
    }

    private static boolean bool(JsonObject o, String key, boolean def) {
        JsonElement el = o.get(key);
        if (el != null && el.isJsonPrimitive()) {
            try {
                return el.getAsBoolean();
            } catch (Exception ignored) {
            }
        }
        return def;
    }

    private static String str(JsonObject o, String key, String def) {
        JsonElement el = o.get(key);
        if (el != null && el.isJsonPrimitive()) {
            return el.getAsString();
        }
        return def;
    }

    private static int intRange(JsonObject o, String key, int def, int min, int max) {
        JsonElement el = o.get(key);
        if (el != null && el.isJsonPrimitive()) {
            try {
                return Math.max(min, Math.min(max, el.getAsInt()));
            } catch (Exception ignored) {
            }
        }
        return def;
    }

    private static List<String> strList(JsonObject o, String key, List<String> def) {
        JsonElement el = o.get(key);
        if (el != null && el.isJsonArray()) {
            List<String> out = new ArrayList<>();
            for (JsonElement item : el.getAsJsonArray()) {
                if (item != null && item.isJsonPrimitive()) {
                    String s = item.getAsString();
                    if (s != null && !s.isBlank()) {
                        out.add(s);
                    }
                }
            }
            return out;
        }
        return new ArrayList<>(def);
    }

    // ------------------------------------------------------------------ 对外取值

    public ServerMode serverMode() {
        return mode;
    }

    public boolean tryMojang() {
        return tryMojang;
    }

    public boolean allowOffline() {
        return allowOffline;
    }

    public boolean sendIp() {
        return sendIp;
    }

    public boolean debug() {
        return debug;
    }

    /** 客户端是否接受非 Mojang 签发的皮肤（仅客户端装本模组时有意义）。 */
    public boolean acceptThirdPartySkins() {
        return acceptThirdPartySkins;
    }

    public boolean allowUnsignedChat() {
        return allowUnsignedChat;
    }

    public boolean failOnMojangOutage() {
        return failOnMojangOutage;
    }

    public boolean requireHttps() {
        return requireHttps;
    }

    public boolean rejectOpUuids() {
        return rejectOpUuids;
    }

    public boolean useSiteUuidDirectly() {
        return useSiteUuidDirectly;
    }

    public int timeoutMs() {
        return timeoutMs;
    }

    public int totalTimeoutMs() {
        return totalTimeoutMs;
    }

    public int attemptsPerMinute() {
        return attemptsPerMinute;
    }

    public List<String> skinSites() {
        return skinSites;
    }

    public List<String> protectedNames() {
        return protectedNames;
    }

    public LoginMode mode() {
        return loginMode;
    }

    public boolean skinLookupForOffline() {
        return skinLookupForOffline;
    }

    public OfflineUuidMode uuidMode() {
        return uuidMode;
    }

    public String offlineNamePrefix() {
        return offlineNamePrefix;
    }

    public String skinSiteNameSuffix() {
        return skinSiteNameSuffix;
    }

    /** 工具方法：判断名字是否在受保护列表里（大小写不敏感）。 */
    public boolean isProtected(String username) {
        if (username == null) {
            return false;
        }
        for (String s : protectedNames) {
            if (s.equalsIgnoreCase(username)) {
                return true;
            }
        }
        return false;
    }
}
