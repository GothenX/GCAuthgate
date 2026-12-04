package com.gothen.gcauthgate.auth;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gothen.gcauthgate.LoginMode;
import com.gothen.gcauthgate.GCAuthgate;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * 三级鉴权：Mojang 正版 → 皮肤站（Yggdrasil 外置登录）→ 离线。
 */
public final class AuthResolver {

    private static final String MOJANG_HAS_JOINED = "https://sessionserver.mojang.com/session/minecraft/hasJoined";
    private static final String USER_AGENT = "GCAuthgate/1.0 (authlib-injector compatible)";
    private static final int TIMEOUT_MS = 6000;

    private AuthResolver() {
    }

    /** 单次探测结果：成功拿到档案 / 明确不存在 / 服务不可用。 */
    private record Probe(@Nullable GameProfile profile, boolean unavailable) {
        static Probe ok(GameProfile p) {
            return new Probe(p, false);
        }

        static Probe invalid() {
            return new Probe(null, false);
        }

        static Probe down() {
            return new Probe(null, true);
        }
    }

    @Nullable
    public static GameProfile resolve(GameProfile requested, String serverIdHash, @Nullable InetAddress address) {
        String username = requested.getName();
        GCAuthgate.Conf conf = GCAuthgate.CONFIG;

        if (conf.tryMojang()) {
            Probe probe = queryMojang(username, serverIdHash, address);
            if (probe.profile() != null) {
                log(username, "Mojang 正版验证通过");
                return probe.profile();
            }
            if (probe.unavailable() && conf.failOnMojangOutage()) {
                // 正版验证服务器不可达时宁可拒绝，也不要把正版玩家当成离线号，避免出现两份玩家数据
                GCAuthgate.LOGGER.warn("[GCAuthgate] {} 登录时无法连接 Mojang 验证服务器，按配置拒绝登录", username);
                return null;
            }
        }

        for (String root : conf.skinSites()) {
            Probe probe = queryYggdrasil(root, username, serverIdHash);
            if (probe.profile() != null) {
                log(username, "皮肤站验证通过：" + root);
                return applySkinSiteSuffix(probe.profile(), conf);
            }
        }

        if (!conf.allowOffline()) {
            log(username, "未通过任何验证，且已禁止离线登录");
            return null;
        }
        if (isProtected(username)) {
            log(username, "该名字在 protectedNames 中，拒绝离线登录");
            return null;
        }

        // SEPARATE：离线身份在名字前面加点，UUID 由加点后的名字算出来，和正版账号彽底隔离
        String finalName = conf.mode() == LoginMode.SEPARATE
                ? decorate(username, conf.offlineNamePrefix(), "")
                : username;

        if (isNameOnline(finalName)) {
            log(username, "已有同名玩家在线（" + finalName + "），拒绝本次登录");
            return null;
        }

        log(username, "以离线身份进入，服务端名字：" + finalName);
        return offlineProfile(finalName);
    }

    /** 皮肤站玩家：SEPARATE 下在名字后面加点，只改显示名，UUID 仍用皮肤站返回的那个（数据不会丢）。 */
    private static GameProfile applySkinSiteSuffix(GameProfile profile, GCAuthgate.Conf conf) {
        if (conf.mode() != LoginMode.SEPARATE) {
            return profile;
        }
        String suffix = conf.skinSiteNameSuffix();
        if (suffix == null || suffix.isBlank()) {
            return profile;
        }
        GameProfile renamed = new GameProfile(profile.getId(), decorate(profile.getName(), "", suffix));
        profile.getProperties().forEach(renamed.getProperties()::put);
        return renamed;
    }

    /**
     * 名字前后加上标记，并裁剪到 Minecraft 名字上限 16 字符。
     * 名字里只保留字母、数字、下划线、点，其余字符剔除。
     */
    static String decorate(String name, @Nullable String prefix, @Nullable String suffix) {
        String pre = sanitize(prefix);
        String suf = sanitize(suffix);
        if (pre.isEmpty() && suf.isEmpty()) {
            return name;
        }

        int room = 16 - pre.length() - suf.length();
        if (room < 1) {
            // 配置写得离谱（标记本身快占满 16 字符）时，优先保住至少 1 个原名字符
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

        String base = name.length() > room ? name.substring(0, room) : name;
        return pre + base + suf;
    }

    private static String sanitize(@Nullable String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9_.]", "");
    }

    private static boolean isNameOnline(String name) {
        try {
            net.minecraft.server.MinecraftServer server =
                    net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
            return server != null && server.getPlayerList().getPlayerByName(name) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 与 vanilla 离线模式完全一致的 UUID（OfflinePlayer:名字 的 v3 UUID）。 */
    public static GameProfile offlineProfile(String username) {
        return new GameProfile(
                UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8)),
                username);
    }

    private static Probe queryMojang(String username, String serverIdHash, @Nullable InetAddress address) {
        StringBuilder url = new StringBuilder(MOJANG_HAS_JOINED)
                .append("?username=").append(enc(username))
                .append("&serverId=").append(enc(serverIdHash));
        if (GCAuthgate.CONFIG.sendIp() && address != null) {
            url.append("&ip=").append(enc(address.getHostAddress()));
        }
        return probeUrl(url.toString(), username);
    }

    private static Probe queryYggdrasil(String apiRoot, String username, String serverIdHash) {
        String root = apiRoot.endsWith("/") ? apiRoot.substring(0, apiRoot.length() - 1) : apiRoot;
        String url = root + "/sessionserver/session/minecraft/hasJoined"
                + "?username=" + enc(username) + "&serverId=" + enc(serverIdHash);
        return probeUrl(url, username);
    }

    private static Probe probeUrl(String url, String username) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code == 204 || code == 404) {
                // 该验证源里没有这个账号 / 校验不通过，属于“明确无效”
                return Probe.invalid();
            }
            if (code != 200) {
                return Probe.down();
            }
            try (InputStream in = conn.getInputStream()) {
                JsonElement el = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                GameProfile profile = el.isJsonObject() ? parse(el.getAsJsonObject(), username) : null;
                return profile != null ? Probe.ok(profile) : Probe.invalid();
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
                    // textures 等属性原样带回去，服务端会随 GameProfile 下发给客户端，皮肤站皮肤因此直接生效
                    profile.getProperties().put(name, new Property(name, value, signature));
                }
            }
            return profile;
        } catch (Exception e) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] 解析验证结果失败（{}）: {}", fallbackName, e.toString());
            return null;
        }
    }

    private static boolean isProtected(String username) {
        List<String> list = GCAuthgate.CONFIG.protectedNames();
        for (String s : list) {
            if (s.equalsIgnoreCase(username)) {
                return true;
            }
        }
        return false;
    }

    private static void log(String username, String action) {
        if (GCAuthgate.CONFIG.debug()) {
            GCAuthgate.LOGGER.info("[GCAuthgate] {} -> {}", username, action);
        }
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
