package com.gothen.gcauthgate.mixin;

import com.gothen.gcauthgate.GCAuthgate;
import com.gothen.gcauthgate.auth.AuthResolver;
import net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.Inject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * 绕开「无效的玩家档案公钥签名」（Invalid signature for profile public key）这道坎。
 * <p>
 * 1.20.1 在收到玩家的聊天会话包时，会用 Mojang 的系统公钥校验该玩家聊天密钥的签名：
 * 正版玩家没问题；离线/皮肤站客户端拿不到 Mojang 签发的档案公钥，签名校验必然失败，
 * 于是被踢出，客户端看到「无效的玩家档案公钥签名，请尝试重启游戏」。
 * <p>
 * 这里只对「非 Mojang 身份」做放行：正版玩家原样走原版校验，聊天签名、举报链都不受影响。
 * 放行时直接用客户端带来的公钥构造一个未签名会话，跳过签名校验；后续聊天解码器仍由
 * {@code ChatCompat} 换成未签名解码器，和离线聊天兼容逻辑保持一致。
 * <p>
 * 整个类用 {@code remap = false}，字段/方法名走 SRG 反射，不依赖 refmap，换 Forge 小版本也不会因为
 * 映射名变化而崩。反射任何一步失败都只是记一条警告，然后交回原版流程，不会把登录链路搞坏。
 */
@Mixin(targets = "net.minecraft.server.network.ServerGamePacketListenerImpl", remap = false)
public class ProfileKeyMixin {

    /** 监听器里存 ServerPlayer 的字段（SRG）。 */
    private static final String F_PLAYER = "f_9743_";
    /** 监听器里存 RemoteChatSession 的字段（SRG）。 */
    private static final String F_CHAT_SESSION = "f_252494_";
    /** 监听器里存聊天消息解码器的字段（SRG）。 */
    private static final String F_DECODER = "f_240889_";
    /** 监听器私有方法：写入会话并刷新解码器（SRG）。 */
    private static final String M_SET_CHAT_SESSION = "m_253005_";
    /** 玩家身上的会话写入方法（SRG）。 */
    private static final String M_PLAYER_SET_SESSION = "m_252981_";

    @Inject(method = "m_252797_", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void gcauthgate$onChatSessionUpdate(ServerboundChatSessionUpdatePacket packet, CallbackInfo ci) {
        if (!GCAuthgate.CONFIG.allowUnsignedChat()) {
            return;
        }
        try {
            Object player = readField(this, F_PLAYER);
            if (player == null) {
                return;
            }
            UUID uuid = readUuid(player);
            if (uuid == null || AuthResolver.isPremiumIdentity(uuid)) {
                return;
            }

            Object sessionData = callNoArg(packet, "f_252446_");
            if (sessionData == null) {
                return;
            }
            Object keyData = callNoArg(sessionData, "f_243937_");

            Object key = constructProfilePublicKey(keyData);
            Object session = constructRemoteChatSession(uuid, key);

            // 先走原版的「写入会话」私有方法；失败再退到直接写字段
            if (!invokeSetSession(this, session)) {
                writeField(this, F_CHAT_SESSION, session);
                writeField(this, F_DECODER, null);
                invoke(player, M_PLAYER_SET_SESSION, session);
            }
            ci.cancel();
        } catch (Throwable t) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] 档案公钥兼容处理失败，交回原版校验: {}", t.toString());
        }
    }

    private static Object constructProfilePublicKey(Object keyData) throws Exception {
        Class<?> keyClass = Class.forName("net.minecraft.world.entity.player.ProfilePublicKey");
        Class<?> dataClass = Class.forName("net.minecraft.world.entity.player.ProfilePublicKey$Data");
        Constructor<?> ctor = keyClass.getConstructor(dataClass);
        return ctor.newInstance(keyData);
    }

    private static Object constructRemoteChatSession(UUID uuid, Object key) throws Exception {
        Class<?> sessionClass = Class.forName("net.minecraft.network.chat.RemoteChatSession");
        Class<?> keyClass = Class.forName("net.minecraft.world.entity.player.ProfilePublicKey");
        Constructor<?> ctor = sessionClass.getConstructor(UUID.class, keyClass);
        return ctor.newInstance(uuid, key);
    }

    private static boolean invokeSetSession(Object target, Object session) {
        try {
            Method m = findMethod(target.getClass(), M_SET_CHAT_SESSION);
            m.setAccessible(true);
            m.invoke(target, session);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Object invoke(Object target, String methodName, Object arg) {
        try {
            Method m = findMethod(target.getClass(), methodName);
            m.setAccessible(true);
            return m.invoke(target, arg);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object callNoArg(Object target, String methodName) {
        try {
            Method m = findMethod(target.getClass(), methodName);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    private static UUID readUuid(Object player) {
        for (Method m : player.getClass().getMethods()) {
            if (m.getReturnType() == UUID.class && m.getParameterCount() == 0) {
                try {
                    return (UUID) m.invoke(player);
                } catch (Throwable t) {
                    // 继续找下一个
                }
            }
        }
        return null;
    }

    private static Object readField(Object target, String name) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static void writeField(Object target, String name, Object value) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Field findField(Class<?> cls, String name) throws NoSuchFieldException {
        while (cls != null) {
            for (Field f : cls.getDeclaredFields()) {
                if (f.getName().equals(name)) {
                    return f;
                }
            }
            cls = cls.getSuperclass();
        }
        throw new NoSuchFieldException(name);
    }

    private static Method findMethod(Class<?> cls, String name) throws NoSuchMethodException {
        while (cls != null) {
            for (Method m : cls.getDeclaredMethods()) {
                if (m.getName().equals(name)) {
                    return m;
                }
            }
            cls = cls.getSuperclass();
        }
        throw new NoSuchMethodException(name);
    }
}
