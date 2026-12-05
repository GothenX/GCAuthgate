package com.gothen.gcauthgate;

/**
 * 离线身份 UUID 的派生方式。
 */
public enum OfflineUuidMode {

    /**
     * 与 vanilla 离线服完全一致：UUID = OfflinePlayer:<原始名字>。
     * 显示名（带前缀）不影响 UUID，所以改 offlineNamePrefix 不会伤到存档。
     */
    VANILLA,

    /**
     * 旧版行为：UUID = OfflinePlayer:<装饰后的名字>。
     * 与当前已经生成的存档一致，但改前缀/后缀配置会让所有离线玩家换身份。
     */
    DECORATED;

    public static OfflineUuidMode parse(String raw) {
        if (raw != null && raw.trim().equalsIgnoreCase("DECORATED")) {
            return DECORATED;
        }
        return VANILLA;
    }
}
