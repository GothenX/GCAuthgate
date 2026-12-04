package com.gothen.gcauthgate;

/**
 * 非正版身份如何落库。
 */
public enum LoginMode {

    /**
     * 不管名字：离线玩家用原名进服，可以顶别人的名字（包括正版玩家的名字）。
     * 同名时服务端会同时存在两个同名玩家，风险最高，只建议内部服/测试服用。
     */
    OPEN,

    /**
     * 身份分离：非正版身份自动加标记（如离线 .Steve / 皮肤站 Steve.），
     * 哪怕和正版玩家重名，名字和 UUID 都不同，不会串号。
     */
    SEPARATE;

    public static LoginMode parse(String raw) {
        if (raw == null) {
            return SEPARATE;
        }
        String s = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (s.equals("OPEN") || s.equals("不管名字") || s.equals("NONE")) {
            return OPEN;
        }
        return SEPARATE;
    }
}
