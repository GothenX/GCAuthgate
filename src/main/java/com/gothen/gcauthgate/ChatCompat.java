package com.gothen.gcauthgate;

import com.gothen.gcauthgate.auth.AuthResolver;
import net.minecraft.network.chat.SignedMessageChain;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Field;

/**
 * enforce-secure-profile=true 时，服务端会给每个连接装上 SignedMessageChain.Decoder.REJECT_ALL，
 * 离线玩家（拿不到 Mojang 签名的会话密钥）一说话就会被判「聊天消息验证失败」踢掉。
 * <p>
 * 1.4.0 起只对「非 Mojang 身份」生效：正版玩家的签名链（含举报所需的签名消息）原样保留，
 * 不会再出现「默认给全服关掉聊天签名」的副作用。
 * <p>
 * 用反射而不是 mixin，是为了不引入 refmap 依赖，换 Forge 小版本也不会因为 SRG 名字变化而崩。
 */
@Mod.EventBusSubscriber(modid = GCAuthgate.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ChatCompat {

    private ChatCompat() {
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!GCAuthgate.CONFIG.allowUnsignedChat()) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player) || player.connection == null) {
            return;
        }
        // 正版玩家保留签名校验
        if (AuthResolver.isPremiumIdentity(player.getUUID())) {
            return;
        }
        try {
            Object conn = player.connection;
            for (Field field : conn.getClass().getDeclaredFields()) {
                if (field.getType() == SignedMessageChain.Decoder.class) {
                    field.setAccessible(true);
                    field.set(conn, SignedMessageChain.Decoder.unsigned(player.getUUID()));
                    return;
                }
            }
            GCAuthgate.LOGGER.warn("[GCAuthgate] 没找到聊天解码器字段，enforce-secure-profile 可能仍会拦截离线玩家发言");
        } catch (Throwable t) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] 未签名聊天兼容处理失败: {}", t.toString());
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            AuthResolver.forgetPremium(player.getUUID());
        }
    }
}
