package com.gothen.gcauthgate;

/**
 * 服务器加装本模组时所处的阶段，决定是否做旧存档迁移。
 */
public enum ServerMode {

    /**
     * A —— 新开服就装载本模组。按现有逻辑正常运行，不做任何旧档迁移。
     */
    FRESH,

    /**
     * B —— 已有玩家游玩之后才加装本模组。
     * <p>
     * 加装后玩家身份（UUID）可能与旧档不同，首次进服时若新 UUID 下还没有存档，
     * 就按名字在旧 playerdata 里找出旧记录，把 playerdata / stats / advancements
     * 复制一份到新 UUID（旧档保留不动），让玩家接上原来的数据。
     */
    LEGACY;

    public static ServerMode parse(String raw) {
        if (raw == null) {
            return FRESH;
        }
        String s = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (s.equals("LEGACY") || s.equals("B") || s.equals("OLD") || s.equals("老服") || s.equals("已有玩家")) {
            return LEGACY;
        }
        return FRESH;
    }
}
