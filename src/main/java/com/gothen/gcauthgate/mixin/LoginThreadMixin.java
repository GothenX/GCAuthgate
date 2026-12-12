package com.gothen.gcauthgate.mixin;

import com.gothen.gcauthgate.auth.AuthResolver;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.exceptions.AuthenticationUnavailableException;
import com.mojang.authlib.minecraft.MinecraftSessionService;
import com.mojang.authlib.yggdrasil.ProfileResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.net.InetAddress;

/**
 * 接管服务端「这个玩家到底有没有登录过」的那一次校验。
 * <p>
 * vanilla 在 online-mode=true 时会开一条 User Authenticator 线程
 * （{@code ServerLoginPacketListenerImpl$1}），线程体里调用
 * {@code MinecraftSessionService.hasJoinedServer(name, serverHash, address)}，
 * 返回 null 就断开，也就是大家最熟悉的 "Failed to verify username"。
 * <p>
 * 这里把这个调用换成自己的三级判定：Mojang 正版 → 皮肤站（Yggdrasil）→ 离线。
 * 只要返回一个非空的 {@link ProfileResult}，后面的加密/压缩、NeoForge 握手、进入游戏全都按原版流程继续，
 * 不用重写 login 状态机，也不会和 FML 的登录扩展冲突。
 * <p>
 * 26.1.2（authlib 7）适配点：方法签名从
 * {@code hasJoinedServer(GameProfile, String, InetAddress) -> GameProfile}
 * 换成了 {@code hasJoinedServer(String username, String serverHash, InetAddress) -> ProfileResult}，
 * 玩家名改由第一个参数直接传入，返回值外面多包了一层 {@link ProfileResult}（这个 record 还带 actions）。
 * <p>
 * 整个类用 remap = false：26.x 起 Minecraft 运行时就是官方名（不再混淆），既不需要 refmap，
 * 也不会因为换了 NeoForge 小版本就失效。
 */
@Mixin(targets = "net.minecraft.server.network.ServerLoginPacketListenerImpl$1", remap = false)
public class LoginThreadMixin {

    @Redirect(method = "run", at = @At(value = "INVOKE", remap = false,
            target = "Lcom/mojang/authlib/minecraft/MinecraftSessionService;hasJoinedServer(Ljava/lang/String;Ljava/lang/String;Ljava/net/InetAddress;)Lcom/mojang/authlib/yggdrasil/ProfileResult;"))
    private ProfileResult gcauthgate$hasJoined(MinecraftSessionService service, String username, String serverHash,
                                               InetAddress address) throws AuthenticationUnavailableException {
        AuthResolver.Decision decision = AuthResolver.decide(username, serverHash, address);
        if (decision.handled()) {
            // 放行返回 profile；拒绝返回 null，外层按原版走失败分支直接踢人
            GameProfile profile = decision.profile();
            return profile == null ? null : new ProfileResult(profile);
        }
        // 本模组完全不参与（没开 Mojang 校验且没配任何站点）：原样交回
        return service.hasJoinedServer(username, serverHash, address);
    }
}
