package com.gothen.gcauthgate;

import com.gothen.gcauthgate.auth.AuthResolver;
import net.minecraft.network.chat.SignedMessageChain;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.lang.reflect.Field;

/**
 * enforce-secure-profile=true 时，服务端会给每个连接装上 {@code SignedMessageChain.Decoder}，
 * 离线玩家（拿不到 Mojang 签名的会话密钥）一说话就会被判「聊天消息验证失败」踢掉。
 * <p>
 * 只对「非 Mojang 身份」生效：正版玩家的签名链（含举报所需的签名消息）原样保留，
 * 不会出现「默认给全服关掉聊天签名」的副作用。
 * <p>
 * 26.1.2 适配点：{@code Decoder.unsigned(...)} 多了一个 {@code BooleanSupplier} 参数，
 * 传的是 {@code server::enforceSecureProfile}——为 true 时拒绝未签名消息。我们给非正版玩家换成
 * {@code () -> false}，等于「这条连接不强制签名」。
 * <p>
 * 用反射而不是 mixin，是为了不引入 refmap 依赖，换 NeoForge 小版本也不会因为字段名变化而崩
 * （字段按类型找，不按名字）。
 */
@EventBusSubscriber(modid = GCAuthgate.MODID)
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
                    field.set(conn, SignedMessageChain.Decoder.unsigned(player.getUUID(), () -> false));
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
