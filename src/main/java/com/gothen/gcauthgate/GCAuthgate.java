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
            LOGGER.info("GCAuthgate 已加载：正版优先 → 皮肤站 → 离线回退");
        }
    }

    /** 配置项，读取时对未加载/异常做兜底，避免登录线程被配置问题打断。 */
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
            allowOffline = b.comment("前面两种验证都失败时，是否允许以离线身份进入（UUID 用 OfflinePlayer:名字 计算）")
                    .define("allowOfflineLogin", true);
            protectedNames = b.comment("这些名字绝不接受离线登录（防止别人顶号管理员）")
                    .defineListAllowEmpty("protectedNames", List.of(), o -> o instanceof String);
            b.pop();

            b.comment("聊天", "enforce-secure-profile=true 时离线玩家说话会被判定验证失败，这里放开").push("chat");
            allowUnsignedChat = b.comment("允许未签名聊天（兼容离线/皮肤站玩家说话），默认开启")
                    .define("allowUnsignedChat", true);
            b.pop();

            b.comment("调试").push("debug");
            debug = b.define("logEveryAuthAttempt", false);
            b.pop();
        }

        public boolean tryMojang() {
            try {
                return SPEC.isLoaded() ? tryMojang.get() : true;
            } catch (Exception e) {
                return true;
            }
        }

        public boolean allowOffline() {
            try {
                return SPEC.isLoaded() ? allowOffline.get() : true;
            } catch (Exception e) {
                return true;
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
                return true;
            }
        }

        public boolean failOnMojangOutage() {
            try {
                return !SPEC.isLoaded() || failOnMojangOutage.get();
            } catch (Exception e) {
                return true;
            }
        }

        public List<String> skinSites() {
            try {
                if (!SPEC.isLoaded()) {
                    return List.of("https://littleskin.cn/api/yggdrasil");
                }
                return skinSites.get().stream().map(String::valueOf).toList();
            } catch (Exception e) {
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
