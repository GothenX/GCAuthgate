package com.gothen.gcauthgate.mixin;

import com.gothen.gcauthgate.GCAuthgate;
import com.gothen.gcauthgate.auth.AuthResolver;
import net.minecraft.network.chat.RemoteChatSession;
import net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.ProfilePublicKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * 绕开「无效的玩家档案公钥签名」（Invalid signature for profile public key）这道坎。
 * <p>
 * 收到玩家的聊天会话包时，服务端会用 Mojang 的系统公钥校验该玩家聊天密钥的签名：
 * 正版玩家没问题；离线/皮肤站客户端拿不到 Mojang 签发的档案公钥，签名校验必然失败，
 * 于是被踢出，客户端看到「无效的玩家档案公钥签名，请尝试重启游戏」。
 * <p>
 * 这里只对「非 Mojang 身份」做放行：正版玩家原样走原版校验，聊天签名、举报链都不受影响。
 * 放行时直接用客户端带来的公钥构造一个未签名会话，跳过签名校验；后续聊天解码器仍由
 * {@code ChatCompat} 换成未签名解码器，和离线聊天兼容逻辑保持一致。
 * <p>
 * 26.1.2 适配：运行时已是官方名（不再 SRG），{@code remap = false} 直接按官方成员名 shadow；
 * 目标方法 {@code handleChatSessionUpdate}，私有写入会话方法 {@code resetPlayerChatState}。
 * 任何一步失败都只是记一条警告并交回原版流程，不会把登录链路搞坏。
 */
@Mixin(targets = "net.minecraft.server.network.ServerGamePacketListenerImpl", remap = false)
public class ProfileKeyMixin {

    @Shadow
    public ServerPlayer player;

    @Shadow
    private void resetPlayerChatState(RemoteChatSession session) {
    }

    @Inject(method = "handleChatSessionUpdate", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void gcauthgate$onChatSessionUpdate(ServerboundChatSessionUpdatePacket packet, CallbackInfo ci) {
        if (!GCAuthgate.CONFIG.allowUnsignedChat()) {
            return;
        }
        try {
            if (player == null) {
                return;
            }
            UUID uuid = player.getUUID();
            // 正版玩家保留签名校验
            if (uuid == null || AuthResolver.isPremiumIdentity(uuid)) {
                return;
            }

            RemoteChatSession.Data data = packet.chatSession();
            if (data == null) {
                return;
            }
            ProfilePublicKey.Data keyData = data.profilePublicKey();
            if (keyData == null) {
                return;
            }

            ProfilePublicKey key = new ProfilePublicKey(keyData);
            RemoteChatSession session = new RemoteChatSession(data.sessionId(), key);

            // 复用原版的会话写入逻辑（刷新解码器、同步玩家会话、广播会话信息包）
            resetPlayerChatState(session);
            ci.cancel();
        } catch (Throwable t) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] 档案公钥兼容处理失败，交回原版校验: {}", t.toString());
        }
    }
}
