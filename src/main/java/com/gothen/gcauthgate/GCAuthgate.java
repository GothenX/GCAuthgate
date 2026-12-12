package com.gothen.gcauthgate;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;

/**
 * GCAuthgate —— 让「正版 / 皮肤站 / 离线」三种玩家共存于一台 online-mode=true 的 Forge 服务器。
 */
@Mod(GCAuthgate.MODID)
public class GCAuthgate {

    public static final String MODID = "gcauthgate";
    public static final String VERSION = "1.4.0";
    public static final Logger LOGGER = LogManager.getLogger("GCAuthgate");

    public static final ForgeConfigSpec SPEC;
    public static final Conf CONFIG;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        CONFIG = new Conf(builder);
        SPEC = builder.build();
    }

    public GCAuthgate() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, SPEC, "gcauthgate-common.toml");
        if (!FMLEnvironment.production) {
            LOGGER.info("GCAuthgate 已加载（开发环境）");
        } else {
            LOGGER.info("GCAuthgate {} 已加载：正版优先 → 皮肤站 → 离线回退", VERSION);
        }
    }

    /**
     * 配置项。读取失败时一律走「最严格」的兜底（关闭离线、关闭未签名聊天、Mojang 不可达即拒绝），
     * 并打 ERROR，避免因为配置解析问题静默放宽鉴权。
     */
    public static final class Conf {

        public final ForgeConfigSpec.BooleanValue tryMojang;
        public final ForgeConfigSpec.BooleanValue allowOffline;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> skinSites;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> protectedNames;
        public final ForgeConfigSpec.BooleanValue sendIp;
        public final ForgeConfigSpec.BooleanValue allowUnsignedChat;
        public final ForgeConfigSpec.BooleanValue failOnMojangOutage;
        public final ForgeConfigSpec.ConfigValue<String> loginMode;
        public final ForgeConfigSpec.ConfigValue<String> offlineNamePrefix;
        public final ForgeConfigSpec.ConfigValue<String> skinSiteNameSuffix;
        public final ForgeConfigSpec.ConfigValue<String> offlineUuidMode;
        public final ForgeConfigSpec.BooleanValue skinLookupForOffline;
        public final ForgeConfigSpec.BooleanValue requireHttps;
        public final ForgeConfigSpec.BooleanValue rejectOpUuids;
        public final ForgeConfigSpec.BooleanValue useSiteUuidDirectly;
        public final ForgeConfigSpec.IntValue timeoutMs;
        public final ForgeConfigSpec.IntValue totalTimeoutMs;
        public final ForgeConfigSpec.IntValue attemptsPerMinute;
        public final ForgeConfigSpec.BooleanValue debug;

        Conf(ForgeConfigSpec.Builder b) {
            b.comment("是否先向 Mojang 官方验证（正版玩家走这条路径）").push("mojang");
            tryMojang = b.define("tryMojangFirst", true);
            sendIp = b.comment("是否把玩家 IP 一并发给 Mojang（prevent-proxy-connections 时才需要）")
                    .define("sendPlayerIp", false);
            failOnMojangOutage = b.comment("Mojang 验证服务器不可达时是否直接拒绝登录（推荐 true，防止正版玩家被当成离线号产生两份数据）")
                    .define("denyWhenMojangUnreachable", true);
            b.pop();

            b.comment("Yggdrasil 外置登录（皮肤站）API 根地址，按顺序尝试。",
                            "LittleSkin 为 https://littleskin.cn/api/yggdrasil",
                            "自建 Blessing Skin 一般为 https://你的域名/api/yggdrasil")
                    .push("skinSites");
            skinSites = b.defineListAllowEmpty("apiRoots",
                    List.of("https://littleskin.cn/api/yggdrasil"),
                    o -> o instanceof String s && !s.isBlank());
            requireHttps = b.comment("要求 apiRoots 必须是 https（关掉等于允许明文校验，中间人可以伪造通过）")
                    .define("requireHttps", true);
            rejectOpUuids = b.comment("皮肤站返回的 UUID 如果在 ops.json 里，直接拒绝该次登录（防止站点伪造管理员 UUID 顶号）")
                    .define("rejectOpUuids", true);
            useSiteUuidDirectly = b.comment("直接采用皮肤站返回的 UUID（默认，与 authlib-injector 行为一致、不破坏已有存档）",
                            "改成 false 会再用「站点地址 + 站点 UUID」哈希一次，多站点互相不可伪造，",
                            "但已有皮肤站玩家的 UUID 会全部变化")
                    .define("useSiteUuidDirectly", true);
            b.pop();

            b.comment("非正版身份怎么落库").push("login");
            loginMode = b.comment("登录身份模式：",
                            "SEPARATE —— 身份分离（推荐）。非正版身份自动打标记，如 Gothen -> .Gothen、SkinGuy -> SkinGuy.，",
                            "            哪怕和正版玩家重名，名字和 UUID 都不一样，绝不串号。",
                            "OPEN     —— 不管名字。离线玩家直接使用原名进服，正版玩家不在时别人可以用他的名字进来，",
                            "            同名会同时存在两个玩家，风险最高，只建议内部测试服用。")
                    .define("mode", "SEPARATE");
            offlineNamePrefix = b.comment("SEPARATE 模式下离线玩家名字前面加的东西（留空则不加）")
                    .define("offlineNamePrefix", ".");
            skinSiteNameSuffix = b.comment("SEPARATE 模式下皮肤站玩家名字后面加的东西（留空则不加）",
                            "只改显示名，UUID 仍然用皮肤站返回的那个，玩家数据不会变")
                    .define("skinSiteNameSuffix", ".");
            b.pop();

            b.comment("离线回退").push("offline");
            allowOffline = b.comment("前面两种验证都失败时，是否允许以离线身份进入")
                    .define("allowOfflineLogin", true);
            protectedNames = b.comment("这些名字绝不接受离线登录（防止别人顶号管理员），皮肤站返回同名也会被拒")
                    .defineListAllowEmpty("protectedNames", List.of(), o -> o instanceof String);
            offlineUuidMode = b.comment("离线 UUID 怎么算：",
                            "VANILLA   —— OfflinePlayer:<原始名字>，与离线服完全一致；改 offlineNamePrefix 不影响存档（默认，推荐）",
                            "DECORATED —— OfflinePlayer:<装饰后的名字>，1.3.0 及更早版本的算法。",
                            "             如果你是从旧版升级、并且已经有离线玩家的存档，改成 DECORATED 才能接上。")
                    .define("uuidMode", "VANILLA");
            skinLookupForOffline = b.comment("离线玩家按名字去皮肤站查一次皮肤（api/profiles/minecraft）",
                            "查到就把站点签好的 textures 属性挂上去，客户端正常显示皮肤；查不到就是默认皮肤。",
                            "只影响离线分支，皮肤站/正版玩家本来就是站点或 Mojang 给的。")
                    .define("skinLookupForOffline", true);
            b.pop();

            b.comment("探测与限流").push("auth");
            timeoutMs = b.comment("单次 HTTP 探测的超时（毫秒）")
                    .defineInRange("timeoutMs", 4000, 500, 30000);
            totalTimeoutMs = b.comment("一次登录所有探测加起来的总预算（毫秒），超出就不再等、直接走离线判定")
                    .defineInRange("totalTimeoutMs", 6000, 1000, 60000);
            attemptsPerMinute = b.comment("同一 IP 每分钟最多发起多少次登录尝试（0 = 不限制）",
                            "用来防止有人靠疯狂重连把服务器当跳板去刷 Mojang / 皮肤站")
                    .defineInRange("attemptsPerMinute", 20, 0, 600);
            b.pop();

            b.comment("聊天", "enforce-secure-profile=true 时，非正版身份会被「无效的玩家档案公钥签名」和聊天消息校验两道坎拦住；这里只对非正版身份放开").push("chat");
            allowUnsignedChat = b.comment("允许未签名聊天并跳过档案公钥签名校验（仅对离线/皮肤站玩家生效，正版玩家不受影响），默认开启")
                    .define("allowUnsignedChat", true);
            b.pop();

            b.comment("调试").push("debug");
            debug = b.define("logEveryAuthAttempt", false);
            b.pop();
        }

        private static void broken(String key, Exception e) {
            LOGGER.error("[GCAuthgate] 读取配置 {} 失败，已按最严格策略处理: {}", key, e.toString());
        }

        public boolean tryMojang() {
            try {
                return !SPEC.isLoaded() || tryMojang.get();
            } catch (Exception e) {
                broken("mojang.tryMojangFirst", e);
                return true;
            }
        }

        public boolean allowOffline() {
            try {
                return SPEC.isLoaded() && allowOffline.get();
            } catch (Exception e) {
                broken("offline.allowOfflineLogin", e);
                return false;
            }
        }

        public boolean sendIp() {
            try {
                return SPEC.isLoaded() && sendIp.get();
            } catch (Exception e) {
                return false;
            }
        }

        public boolean debug() {
            try {
                return SPEC.isLoaded() && debug.get();
            } catch (Exception e) {
                return false;
            }
        }

        public boolean allowUnsignedChat() {
            try {
                return !SPEC.isLoaded() || allowUnsignedChat.get();
            } catch (Exception e) {
                broken("chat.allowUnsignedChat", e);
                return false;
            }
        }

        public boolean failOnMojangOutage() {
            try {
                return !SPEC.isLoaded() || failOnMojangOutage.get();
            } catch (Exception e) {
                broken("mojang.denyWhenMojangUnreachable", e);
                return true;
            }
        }

        public boolean requireHttps() {
            try {
                return !SPEC.isLoaded() || requireHttps.get();
            } catch (Exception e) {
                return true;
            }
        }

        public boolean rejectOpUuids() {
            try {
                return !SPEC.isLoaded() || rejectOpUuids.get();
            } catch (Exception e) {
                return true;
            }
        }

        public boolean useSiteUuidDirectly() {
            try {
                return !SPEC.isLoaded() || useSiteUuidDirectly.get();
            } catch (Exception e) {
                return true;
            }
        }

        public int timeoutMs() {
            try {
                return SPEC.isLoaded() ? timeoutMs.get() : 4000;
            } catch (Exception e) {
                return 4000;
            }
        }

        public int totalTimeoutMs() {
            try {
                return SPEC.isLoaded() ? totalTimeoutMs.get() : 6000;
            } catch (Exception e) {
                return 6000;
            }
        }

        public int attemptsPerMinute() {
            try {
                return SPEC.isLoaded() ? attemptsPerMinute.get() : 20;
            } catch (Exception e) {
                return 20;
            }
        }

        public List<String> skinSites() {
            try {
                if (!SPEC.isLoaded()) {
                    return List.of("https://littleskin.cn/api/yggdrasil");
                }
                return skinSites.get().stream().map(String::valueOf).toList();
            } catch (Exception e) {
                broken("skinSites.apiRoots", e);
                return List.of("https://littleskin.cn/api/yggdrasil");
            }
        }

        public List<String> protectedNames() {
            try {
                if (!SPEC.isLoaded()) {
                    return List.of();
                }
                return protectedNames.get().stream().map(String::valueOf).toList();
            } catch (Exception e) {
                return List.of();
            }
        }

        public LoginMode mode() {
            try {
                return SPEC.isLoaded() ? LoginMode.parse(loginMode.get()) : LoginMode.SEPARATE;
            } catch (Exception e) {
                return LoginMode.SEPARATE;
            }
        }

        public boolean skinLookupForOffline() {
            try {
                return !SPEC.isLoaded() || skinLookupForOffline.get();
            } catch (Exception e) {
                return true;
            }
        }

        public OfflineUuidMode uuidMode() {
            try {
                return SPEC.isLoaded() ? OfflineUuidMode.parse(offlineUuidMode.get()) : OfflineUuidMode.VANILLA;
            } catch (Exception e) {
                return OfflineUuidMode.VANILLA;
            }
        }

        public String offlineNamePrefix() {
            try {
                return SPEC.isLoaded() ? offlineNamePrefix.get() : ".";
            } catch (Exception e) {
                return ".";
            }
        }

        public String skinSiteNameSuffix() {
            try {
                return SPEC.isLoaded() ? skinSiteNameSuffix.get() : ".";
            } catch (Exception e) {
                return ".";
            }
        }
    }
}