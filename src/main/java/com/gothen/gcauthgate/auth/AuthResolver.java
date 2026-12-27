package com.gothen.gcauthgate.auth;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gothen.gcauthgate.Config;
import com.gothen.gcauthgate.GCAuthgate;
import com.gothen.gcauthgate.LoginMode;
import com.gothen.gcauthgate.OfflineUuidMode;
import com.gothen.gcauthgate.PlayerDataMigrator;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import net.minecraftforge.server.ServerLifecycleHooks;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 三级鉴权：Mojang 正版 → 皮肤站（Yggdrasil 外置登录）→ 离线。
 * <p>
 * 1.4.0 起改成「三态决策 + 并发探测」：
 * <ul>
 *   <li>三个来源并行探测，整体受 {@code auth.totalTimeoutMs} 约束，最坏不会串行叠加到十几秒；</li>
 *   <li>返回 {@link Decision}，明确区分「已处理（放行/拒绝）」与「不参与（交还原版）」，
 *       拒绝时不再傻乎乎再查一次原版；</li>
 *   <li>皮肤站结果要过三道校验：名字必须与请求一致、apiRoot 必须是 https、UUID 不能在 ops.json 里；</li>
 *   <li>离线 UUID 默认与 vanilla 离线服一致（{@code OfflinePlayer:<原始名字>}），改前缀不再伤存档；</li>
 *   <li>装饰名截断时拼一段确定性短哈希，避免两个长名字被截成同一个身份。</li>
 * </ul>
 */
public final class AuthResolver {

    private static final String MOJANG_HAS_JOINED = "https://sessionserver.mojang.com/session/minecraft/hasJoined";
    private static final String USER_AGENT = "GCAuthgate/" + GCAuthgate.VERSION + " (authlib-injector compatible)";
    private static final int MAX_PARALLEL_PROBES = 8;

    /** 本次登录已确认是 Mojang 正版的身份，ChatCompat 靠它决定要不要动签名链。 */
    private static final Set<UUID> PREMIUM = ConcurrentHashMap.newKeySet();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(MAX_PARALLEL_PROBES + 2, r -> {
        Thread t = new Thread(r, "GCAuthgate-Auth");
        t.setDaemon(true);
        return t;
    });
    private static final Semaphore LIMITER = new Semaphore(MAX_PARALLEL_PROBES);
    /** IP -> [分钟序号, 本分钟已尝试次数] */
    private static final Map<String, long[]> ATTEMPTS = new ConcurrentHashMap<>();
    private static final AtomicInteger WARN_ONCE = new AtomicInteger();
    /** 离线玩家名字 -> textures 属性；NO_SKIN 表示查过、站点里没这个号（带过期时间，避免一次查不到就永久没皮肤）。 */
    private static final Property NO_SKIN = new Property("textures", "", (String) null);
    private static final Map<String, CachedSkin> SKIN_CACHE = new ConcurrentHashMap<>();
    /** 查不到时的负缓存时长：站点临时挂掉只影响一分钟，不会让玩家整局游戏都光着。 */
    private static final long NO_SKIN_TTL_MS = 60_000L;

    private record CachedSkin(Property property, long expiresAt) {
        boolean expired(long now) {
            return now > expiresAt;
        }
    }

    private AuthResolver() {
    }

    /** 登录判定结果。handled=false 表示本模组完全不参与，应当交还原版逻辑。 */
    public record Decision(@Nullable GameProfile profile, boolean handled, @Nullable String reason) {

        static Decision allow(GameProfile profile) {
            return new Decision(profile, true, null);
        }

        static Decision deny(String reason) {
            return new Decision(null, true, reason);
        }

        static Decision passThrough() {
            return new Decision(null, false, null);
        }
    }

    private enum State {OK, INVALID, MALFORMED, UNAVAILABLE}

    private record Probe(@Nullable GameProfile profile, State state) {
        static Probe ok(GameProfile p) {
            return new Probe(p, State.OK);
        }

        static Probe invalid() {
            return new Probe(null, State.INVALID);
        }

        static Probe malformed() {
            return new Probe(null, State.MALFORMED);
        }

        static Probe down() {
            return new Probe(null, State.UNAVAILABLE);
        }
    }

    // ------------------------------------------------------------------ 对外入口

    public static Decision decide(GameProfile requested, String serverIdHash, @Nullable InetAddress address) {
        String username = requested.getName();
        Config conf = GCAuthgate.CONFIG;

        if (!underRateLimit(address)) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] {} <- {} 登录尝试过于频繁，已拒绝",
                    username, address == null ? "?" : address.getHostAddress());
            return Decision.deny("too many login attempts");
        }

        List<String> roots = conf.skinSites();
        boolean anyWork = conf.tryMojang() || !roots.isEmpty();
        if (!anyWork) {
            return Decision.passThrough();
        }

        long deadline = System.currentTimeMillis() + conf.totalTimeoutMs();

        Future<Probe> mojang = conf.tryMojang()
                ? submit(() -> queryMojang(username, serverIdHash, address))
                : null;
        List<Future<Probe>> sites = new ArrayList<>(roots.size());
        for (String root : roots) {
            sites.add(submit(() -> querySite(root, username, serverIdHash)));
        }

        Probe mojangProbe = null;
        if (mojang != null) {
            mojangProbe = await(mojang, deadline);
            if (mojangProbe != null && mojangProbe.state() == State.OK) {
                PREMIUM.add(mojangProbe.profile().getId());
                info(username, address, "mojang", null);
                return Decision.allow(mojangProbe.profile());
            }
        }

        for (int i = 0; i < roots.size(); i++) {
            String root = roots.get(i);
            Probe probe = await(sites.get(i), deadline);
            if (probe == null || probe.state() != State.OK) {
                continue;
            }
            GameProfile profile = probe.profile();
            if (!profile.getName().equalsIgnoreCase(username)) {
                GCAuthgate.LOGGER.warn("[GCAuthgate] 皮肤站 {} 返回的名字({}) 与请求的 {} 不一致，拒绝",
                        root, profile.getName(), username);
                continue;
            }
            if (isProtected(profile.getName())) {
                GCAuthgate.LOGGER.warn("[GCAuthgate] {} 在 protectedNames 中，拒绝皮肤站登录（{}）", username, root);
                continue;
            }
            if (conf.rejectOpUuids() && isOp(profile)) {
                GCAuthgate.LOGGER.warn("[GCAuthgate] 皮肤站 {} 返回的 UUID 属于 OP，已拒绝（疑似伪造）: {}", root, profile.getId());
                continue;
            }
            GameProfile result = finishSiteProfile(profile, root, conf);
            PlayerDataMigrator.migrateIfLegacy(result, username);
            info(username, address, "site", root);
            return Decision.allow(result);
        }

        // Mojang 只是「连不上」时按配置拒绝：宁可拒绝，也不要把正版玩家判成离线号导致数据分裂。
        // 放在皮肤站分支之后，站点自证成功的登录不受 Mojang 抽风牵连。
        if (mojang != null && (mojangProbe == null || mojangProbe.state() == State.UNAVAILABLE)
                && conf.failOnMojangOutage()) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] {} 登录时无法确认 Mojang 正版状态，按配置拒绝登录", username);
            return Decision.deny("mojang unreachable");
        }

        // ---- 离线 ----
        if (!conf.allowOffline()) {
            return Decision.deny("offline login disabled");
        }
        if (isProtected(username)) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] {} 在 protectedNames 中，拒绝离线登录", username);
            return Decision.deny("protected name");
        }

        String display = conf.mode() == LoginMode.SEPARATE
                ? decorate(username, conf.offlineNamePrefix(), "")
                : username;
        UUID id = offlineUuid(username, display, conf.uuidMode());

        if (isIdentityOnline(id, display)) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] {} 对应的身份已在线（{}），拒绝本次登录", username, display);
            return Decision.deny("already online");
        }

        GameProfile offlineProfile = new GameProfile(id, display);
        if (conf.skinLookupForOffline()) {
            Property texture = findOfflineTexture(username, roots, deadline);
            if (texture != null) {
                offlineProfile.getProperties().put("textures", texture);
            }
        }

        PlayerDataMigrator.migrateIfLegacy(offlineProfile, username);
        info(username, address, "offline", null);
        return Decision.allow(offlineProfile);
    }

    public static boolean isPremiumIdentity(UUID id) {
        return id != null && PREMIUM.contains(id);
    }

    public static void forgetPremium(UUID id) {
        if (id != null) {
            PREMIUM.remove(id);
        }
    }

    /** 与 vanilla 离线模式一致的 UUID。 */
    public static UUID offlineUuid(String rawName, String displayName, OfflineUuidMode mode) {
        String seed = mode == OfflineUuidMode.DECORATED ? displayName : rawName;
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + seed).getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ 皮肤站结果处理

    /** 只改显示名；UUID 默认沿用站点返回的那个（与 authlib-injector 一致，不破坏已有存档）。 */
    private static GameProfile finishSiteProfile(GameProfile profile, String apiRoot, Config conf) {
        UUID id = conf.useSiteUuidDirectly() ? profile.getId() : namespacedSiteUuid(apiRoot, profile.getId());
        String name = conf.mode() == LoginMode.SEPARATE
                ? decorate(profile.getName(), "", conf.skinSiteNameSuffix())
                : profile.getName();
        if (id.equals(profile.getId()) && name.equals(profile.getName())) {
            return profile;
        }
        GameProfile renamed = new GameProfile(id, name);
        profile.getProperties().forEach(renamed.getProperties()::put);
        return renamed;
    }

    /** 用「站点地址 + 站点内 UUID」再哈希一次，使各站点之间不可互相伪造。 */
    private static UUID namespacedSiteUuid(String apiRoot, UUID siteUuid) {
        String seed = "gcauthgate:site:" + apiRoot.toLowerCase(Locale.ROOT) + ":" + siteUuid;
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ 名字装饰

    /**
     * 名字前后加标记并裁剪到 16 字符。超长时拼一段确定性短哈希，保证「不同原名 → 不同装饰名」，
     * 不会出现两个 16 字符 ID 被截成同一个身份的情况。
     */
    static String decorate(String name, @Nullable String prefix, @Nullable String suffix) {
        String pre = sanitize(prefix);
        String suf = sanitize(suffix);
        if (pre.isEmpty() && suf.isEmpty()) {
            return name;
        }

        int room = 16 - pre.length() - suf.length();
        if (room < 1) {
            // 标记本身快占满 16 字符：削掉标记的尾巴，至少留 1 个原名字符
            int excess = 1 - room;
            if (suf.length() >= excess) {
                suf = suf.substring(0, suf.length() - excess);
            } else {
                int left = excess - suf.length();
                suf = "";
                pre = pre.substring(0, Math.max(0, pre.length() - left));
            }
            room = Math.max(1, 16 - pre.length() - suf.length());
        }

        String base = name;
        if (name.length() > room) {
            String hash = shortHash(name);
            int keep = room - hash.length() - 1;
            if (keep < 1) {
                base = (name.substring(0, 1) + hash).substring(0, Math.min(room, 1 + hash.length()));
            } else {
                base = name.substring(0, keep) + "_" + hash;
            }
            if (base.length() > room) {
                base = base.substring(0, room);
            }
        }
        return pre + base + suf;
    }

    /**
     * 名字的确定性短哈希（4 位 base36）。
     * 用 MD5 取 24 位再取模，而不是 {@code String.hashCode()}——后者的高位几乎不变，
     * 只差最后一个字符的两个名字（如 16 个 A 与 15 个 A + B）会算出同一个前缀。
     */
    static String shortHash(String name) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("MD5").digest(name.getBytes(StandardCharsets.UTF_8));
            long v = ((long) (d[0] & 0xFF) << 16) | ((long) (d[1] & 0xFF) << 8) | (d[2] & 0xFF);
            String s = Long.toString(v % 1679616L, 36); // 36^4
            while (s.length() < 4) {
                s = "0" + s;
            }
            return s;
        } catch (Exception e) {
            return Integer.toHexString(name.hashCode() & 0xFFFF);
        }
    }

    private static String sanitize(@Nullable String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9_.]", "");
    }

    // ------------------------------------------------------------------ 探测

    private static Future<Probe> submit(java.util.concurrent.Callable<Probe> task) {
        return POOL.submit(() -> {
            boolean acquired = false;
            try {
                acquired = LIMITER.tryAcquire(1, TimeUnit.SECONDS);
                if (!acquired) {
                    return Probe.down();
                }
                return task.call();
            } catch (Exception e) {
                return Probe.down();
            } finally {
                if (acquired) {
                    LIMITER.release();
                }
            }
        });
    }

    /** 等到 deadline 为止；超时或异常一律当作「不可用」，绝不让登录线程无限等。 */
    @Nullable
    private static Probe await(Future<Probe> future, long deadline) {
        try {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                future.cancel(true);
                return null;
            }
            return future.get(left, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            future.cancel(true);
            return null;
        }
    }

    private static Probe queryMojang(String username, String serverIdHash, @Nullable InetAddress address) {
        StringBuilder url = new StringBuilder(MOJANG_HAS_JOINED)
                .append("?username=").append(enc(username))
                .append("&serverId=").append(enc(serverIdHash))
                // 不带 unsigned=false，Mojang 只回 UUID/名字，不带 textures，客户端就没皮肤
                .append("&unsigned=false");
        if (GCAuthgate.CONFIG.sendIp() && address != null) {
            url.append("&ip=").append(enc(address.getHostAddress()));
        }
        return probeUrl(url.toString(), username);
    }

    private static Probe querySite(String apiRoot, String username, String serverIdHash) {
        String root = apiRoot.endsWith("/") ? apiRoot.substring(0, apiRoot.length() - 1) : apiRoot;
        if (!isAcceptableRoot(root)) {
            return Probe.invalid();
        }
        String url = root + "/sessionserver/session/minecraft/hasJoined"
                + "?username=" + enc(username) + "&serverId=" + enc(serverIdHash)
                + "&unsigned=false";
        return probeUrl(url, username);
    }

    private static boolean isAcceptableRoot(String root) {
        try {
            URI uri = URI.create(root);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ("https".equals(scheme)) {
                return true;
            }
            if ("http".equals(scheme) && !GCAuthgate.CONFIG.requireHttps()
                    && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()))) {
                return true;
            }
            if (WARN_ONCE.getAndIncrement() == 0) {
                GCAuthgate.LOGGER.warn("[GCAuthgate] 皮肤站地址 {} 不是 https，已跳过（requireHttps=false 时只放行 localhost）", root);
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static Probe probeUrl(String url, String username) {
        HttpURLConnection conn = null;
        int timeout = GCAuthgate.CONFIG.timeoutMs();
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(timeout);
            conn.setReadTimeout(timeout);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code == 204 || code == 404) {
                return Probe.invalid();
            }
            if (code == 403 || code == 401) {
                // 对面明确否认这次会话（非正版 / sessionId 对不上），是「账号无效」而不是「验证源挂了」，
                // 不能让它把整台服拖进 outage 分支，否则皮肤站与离线玩家会被一起误杀
                return Probe.invalid();
            }
            if (code == 429) {
                // 对面活着只是限流：既不当成「账号无效」，也不该把整台服拖进「Mojang 挂了」的判定
                GCAuthgate.LOGGER.warn("[GCAuthgate] 验证源限流(429): {}", url);
                return Probe.down();
            }
            if (code != 200) {
                return Probe.down();
            }
            try (InputStream in = conn.getInputStream()) {
                JsonElement el = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                if (!el.isJsonObject()) {
                    return Probe.malformed();
                }
                GameProfile profile = parse(el.getAsJsonObject(), username);
                return profile != null ? Probe.ok(profile) : Probe.malformed();
            }
        } catch (Exception e) {
            if (GCAuthgate.CONFIG.debug()) {
                GCAuthgate.LOGGER.warn("[GCAuthgate] 验证请求失败 {} : {}", url, e.toString());
            }
            return Probe.down();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @Nullable
    private static GameProfile parse(JsonObject obj, String fallbackName) {
        if (!obj.has("id") || !obj.has("name")) {
            return null;
        }
        try {
            GameProfile profile = new GameProfile(undashed(obj.get("id").getAsString()),
                    obj.get("name").getAsString());
            if (obj.has("properties") && obj.get("properties").isJsonArray()) {
                JsonArray props = obj.getAsJsonArray("properties");
                for (JsonElement el : props) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    JsonObject prop = el.getAsJsonObject();
                    if (!prop.has("name") || !prop.has("value")) {
                        continue;
                    }
                    String name = prop.get("name").getAsString();
                    String value = prop.get("value").getAsString();
                    String signature = prop.has("signature") && !prop.get("signature").isJsonNull()
                            ? prop.get("signature").getAsString() : null;
                    profile.getProperties().put(name, new Property(name, value, signature));
                }
            }
            return profile;
        } catch (Exception e) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] 解析验证结果失败（{}）: {}", fallbackName, e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------ 离线皮肤

    /**
     * 离线玩家没有 Mojang 会话，自然不会有 textures。
     * 这里按名字去配置的皮肤站查一次（api/profiles/minecraft -> profile/<uuid>?unsigned=false），
     * 查到就把站点签好的 textures 属性挂上去，客户端就能正常显示皮肤；查不到就是默认皮肤。
     */
    @Nullable
    private static Property findOfflineTexture(String username, List<String> roots, long deadline) {
        String cacheKey = username.toLowerCase(Locale.ROOT);
        CachedSkin cached = SKIN_CACHE.get(cacheKey);
        if (cached != null) {
            if (!cached.expired(System.currentTimeMillis())) {
                return cached.property() == NO_SKIN ? null : cached.property();
            }
            SKIN_CACHE.remove(cacheKey, cached);
        }
        for (String apiRoot : roots) {
            String root = apiRoot.endsWith("/") ? apiRoot.substring(0, apiRoot.length() - 1) : apiRoot;
            if (!isAcceptableRoot(root)) {
                continue;
            }
            if (deadline - System.currentTimeMillis() < 800) {
                break;
            }
            try {
                JsonElement lookup = postJson(root + "/api/profiles/minecraft",
                        "[\"" + username.replace("\\", "\\\\").replace("\"", "\\\"") + "\"]", deadline);
                if (lookup == null || !lookup.isJsonArray() || lookup.getAsJsonArray().isEmpty()) {
                    continue;
                }
                JsonElement first = lookup.getAsJsonArray().get(0);
                if (!first.isJsonObject() || !first.getAsJsonObject().has("id")) {
                    continue;
                }
                String siteId = first.getAsJsonObject().get("id").getAsString();
                if (deadline - System.currentTimeMillis() < 800) {
                    break;
                }
                JsonElement profile = getJson(root + "/sessionserver/session/minecraft/profile/"
                        + siteId + "?unsigned=false", deadline);
                if (profile == null || !profile.isJsonObject()) {
                    continue;
                }
                JsonObject obj = profile.getAsJsonObject();
                if (!obj.has("properties") || !obj.get("properties").isJsonArray()) {
                    continue;
                }
                for (JsonElement el : obj.getAsJsonArray("properties")) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    JsonObject prop = el.getAsJsonObject();
                    if (!prop.has("name") || !prop.has("value")
                            || !"textures".equals(prop.get("name").getAsString())) {
                        continue;
                    }
                    String signature = prop.has("signature") && !prop.get("signature").isJsonNull()
                            ? prop.get("signature").getAsString() : null;
                    Property texture = new Property("textures", prop.get("value").getAsString(), signature);
                    remember(cacheKey, texture);
                    return texture;
                }
            } catch (Exception e) {
                if (GCAuthgate.CONFIG.debug()) {
                    GCAuthgate.LOGGER.warn("[GCAuthgate] 离线皮肤查询失败 {} : {}", root, e.toString());
                }
            }
        }
        remember(cacheKey, NO_SKIN);
        return null;
    }

    private static void remember(String key, Property property) {
        if (SKIN_CACHE.size() > 8192) {
            SKIN_CACHE.clear();
        }
        long ttl = property == NO_SKIN ? NO_SKIN_TTL_MS : Long.MAX_VALUE / 4;
        SKIN_CACHE.put(key, new CachedSkin(property, System.currentTimeMillis() + ttl));
    }

    @Nullable
    private static JsonElement getJson(String url, long deadline) {
        return request(url, null, deadline);
    }

    @Nullable
    private static JsonElement postJson(String url, String body, long deadline) {
        return request(url, body, deadline);
    }

    /** 只用于皮肤查询的轻量请求；失败一律返回 null，不影响登录主流程。 */
    @Nullable
    private static JsonElement request(String url, @Nullable String body, long deadline) {
        HttpURLConnection conn = null;
        long left = deadline - System.currentTimeMillis();
        int timeout = (int) Math.max(500, Math.min(GCAuthgate.CONFIG.timeoutMs(), left));
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(timeout);
            conn.setReadTimeout(timeout);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                try (java.io.OutputStream out = conn.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            if (conn.getResponseCode() != 200) {
                return null;
            }
            try (InputStream in = conn.getInputStream()) {
                return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------ 环境辅助

    private static boolean isProtected(String username) {
        for (String s : GCAuthgate.CONFIG.protectedNames()) {
            if (s.equalsIgnoreCase(username)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOp(GameProfile profile) {
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            return server != null && server.getPlayerList().isOp(profile);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isIdentityOnline(UUID id, String name) {
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) {
                return false;
            }
            PlayerList list = server.getPlayerList();
            return list.getPlayerByName(name) != null || list.getPlayer(id) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean underRateLimit(@Nullable InetAddress address) {
        int limit = GCAuthgate.CONFIG.attemptsPerMinute();
        if (limit <= 0 || address == null) {
            return true;
        }
        long minute = System.currentTimeMillis() / 60_000L;
        String key = address.getHostAddress();
        if (ATTEMPTS.size() > 4096) {
            ATTEMPTS.clear();
        }
        long[] slot = ATTEMPTS.compute(key,
                (k, v) -> (v == null || v[0] != minute) ? new long[]{minute, 1} : new long[]{minute, v[1] + 1});
        return slot[1] <= limit;
    }

    /** 离线/皮肤站登录无条件记一条 INFO（含来源 IP），出事才有据可查；正版登录只在 debug 下记。 */
    private static void info(String username, @Nullable InetAddress address, String via, @Nullable String detail) {
        String ip = address == null ? "?" : address.getHostAddress();
        if ("mojang".equals(via)) {
            if (GCAuthgate.CONFIG.debug()) {
                GCAuthgate.LOGGER.info("[GCAuthgate] {} <- {} via mojang", username, ip);
            }
            return;
        }
        GCAuthgate.LOGGER.info("[GCAuthgate] {} <- {} via {}{}", username, ip, via,
                detail == null ? "" : ":" + detail);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static UUID undashed(String s) {
        String clean = s.replace("-", "");
        if (clean.length() != 32) {
            throw new IllegalArgumentException("非法 UUID: " + s);
        }
        return new UUID(Long.parseUnsignedLong(clean.substring(0, 16), 16),
                Long.parseUnsignedLong(clean.substring(16, 32), 16));
    }
}