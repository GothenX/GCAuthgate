package com.gothen.gcauthgate;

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
 * 这里在玩家登录完成后，把解码器换成 unsigned 版本，让离线/皮肤站玩家也能正常聊天。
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
}
