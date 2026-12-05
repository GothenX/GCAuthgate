package com.gothen.gcauthgate.mixin;

import com.gothen.gcauthgate.auth.AuthResolver;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftSessionService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import javax.annotation.Nullable;
import java.net.InetAddress;

/**
 * 接管服务端「这个玩家到底有没有登录过」的那一次校验。
 * <p>
 * vanilla 在 online-mode=true 时会开一条 User Authenticator 线程
 * （{@code ServerLoginPacketListenerImpl$1}），线程体里调用
 * {@code MinecraftSessionService.hasJoinedServer(profile, serverHash, address)}，
 * 返回 null 就断开，也就是大家最熟悉的 "Failed to verify username"。
 * <p>
 * 这里把这个调用换成自己的三级判定：Mojang 正版 → 皮肤站（Yggdrasil）→ 离线。
 * 只要返回一个非空 GameProfile，后面的加密/压缩、Forge 握手、进入游戏全都按原版流程继续，
 * 不用重写 login 状态机，也不会和 FML 的登录扩展冲突。
 * <p>
 * 1.4.0 起按「三态」处理：{@code handled=true} 时无论放行还是拒绝都直接返回，
 * 不再向下兜底再查一遍原版（旧写法会让「Mojang 不可达」白等两个超时，也让
 * 「allowOfflineLogin=false」在正版玩家身上被原版逻辑绕过）。
 * <p>
 * 注意：整个类用 remap = false，且只依赖 authlib 的接口方法名（库类不被重映射），
 * 所以既不依赖 SRG 名字，也不需要 refmap，换 Forge 小版本不会失效。
 */
@Mixin(targets = "net.minecraft.server.network.ServerLoginPacketListenerImpl$1", remap = false)
public class LoginThreadMixin {

    @Redirect(method = "run", at = @At(value = "INVOKE", remap = false,
            target = "Lcom/mojang/authlib/minecraft/MinecraftSessionService;hasJoinedServer(Lcom/mojang/authlib/GameProfile;Ljava/lang/String;Ljava/net/InetAddress;)Lcom/mojang/authlib/GameProfile;"))
    private GameProfile gcauthgate$hasJoined(MinecraftSessionService service, GameProfile requested,
                                             String serverHash, @Nullable InetAddress address) throws Exception {
        AuthResolver.Decision decision = AuthResolver.decide(requested, serverHash, address);
        if (decision.handled()) {
            // 放行返回 profile；拒绝返回 null，外层按原版走失败分支直接踢人
            return decision.profile();
        }
        // 本模组完全不参与（没开 Mojang 校验且没配任何站点）：原样交回
        return service.hasJoinedServer(requested, serverHash, address);
    }
}
