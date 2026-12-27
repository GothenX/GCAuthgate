package com.gothen.gcauthgate;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * GCAuthgate —— 让「正版 / 皮肤站 / 离线」三种玩家共存于一台 online-mode=true 的 Forge 服务器。
 */
@Mod(GCAuthgate.MODID)
public class GCAuthgate {

    public static final String MODID = "gcauthgate";
    public static final String VERSION = "1.4.0";
    public static final Logger LOGGER = LogManager.getLogger("GCAuthgate");

    public static final Config CONFIG;

    static {
        CONFIG = Config.load();
    }

    public GCAuthgate() {
        if (!FMLEnvironment.production) {
            LOGGER.info("GCAuthgate 已加载（开发环境）");
        } else {
            LOGGER.info("GCAuthgate {} 已加载：正版优先 → 皮肤站 → 离线回退（模式 {}）",
                    VERSION, CONFIG.serverMode());
        }
    }
}
