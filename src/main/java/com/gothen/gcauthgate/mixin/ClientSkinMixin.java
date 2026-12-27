package com.gothen.gcauthgate.mixin;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gothen.gcauthgate.GCAuthgate;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.mojang.authlib.minecraft.MinecraftSessionService;
import com.mojang.authlib.properties.Property;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * 让原版客户端认下「非 Mojang 签发」的皮肤。
 * <p>
 * 1.20.1 客户端在 {@code SkinManager.loadSkin} 里写死 {@code requireSecure=true}：
 * <ul>
 *   <li>authlib 的 {@code getTextures(profile, true)} 会用 <b>Mojang 的 profile 公钥</b>校验 textures 属性签名，
 *       皮肤站（LittleSkin 等）签的签名一律校验失败，直接抛 {@code InsecurePublicKeyException}；</li>
 *   <li>签名缺失同样拒绝；</li>
 *   <li>即使签名过了，{@code TextureUrlChecker} 还只允许 {@code *.minecraft.net} / {@code *.mojang.com} 的贴图地址。</li>
 * </ul>
 * 于是服务端明明把皮肤塞进了 GameProfile，客户端也只拿到空表，退回默认皮肤 —— 只有玩家自己的
 * UUID 命中「本机登录账号」时，客户端才用自己的属性、以 {@code requireSecure=false} 再取一次，
 * 这就是「皮肤站皮肤只有自己能看到」的全部真相。
 * <p>
 * 这里把那次 {@code getTextures} 调用换成本地解码：直接 base64 解开 textures 属性里的 JSON，
 * 不校验签名、不校验域名（只接受 http/https 的贴图地址），Mojang 自己的皮肤也走同一条路，
 * 结果和原版一致。解码不出东西时原样交回原版逻辑，所以失败也不会把客户端弄崩。
 * <p>
 * 只在客户端生效（本文件放在 client mixin 配置里），且需要配置 {@code client.acceptThirdPartySkins=true}。
 */
@Mixin(targets = "net.minecraft.client.resources.SkinManager", remap = false)
public class ClientSkinMixin {

    @Redirect(method = "m_118821_", require = 0, remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lcom/mojang/authlib/minecraft/MinecraftSessionService;getTextures(Lcom/mojang/authlib/GameProfile;Z)Ljava/util/Map;"))
    private Map<MinecraftProfileTexture.Type, MinecraftProfileTexture> gcauthgate$localTextures(
            MinecraftSessionService service, GameProfile profile, boolean requireSecure) {
        if (GCAuthgate.CONFIG.acceptThirdPartySkins()) {
            try {
                Map<MinecraftProfileTexture.Type, MinecraftProfileTexture> local = decode(profile);
                if (!local.isEmpty()) {
                    return local;
                }
            } catch (Throwable t) {
                if (GCAuthgate.CONFIG.debug()) {
                    GCAuthgate.LOGGER.warn("[GCAuthgate] 本地解析皮肤失败，交回原版: {}", t.toString());
                }
            }
        }
        try {
            return service.getTextures(profile, requireSecure);
        } catch (Throwable t) {
            return ImmutableMap.of();
        }
    }

    /** 把 textures 属性里的 base64 JSON 解成贴图表；没有属性 / 解不开就返回空表。 */
    private static Map<MinecraftProfileTexture.Type, MinecraftProfileTexture> decode(GameProfile profile) {
        Property property = null;
        for (Property p : profile.getProperties().get("textures")) {
            property = p;
            break;
        }
        if (property == null) {
            return ImmutableMap.of();
        }
        String json = new String(Base64.getDecoder().decode(property.getValue()), StandardCharsets.UTF_8);
        JsonElement el = JsonParser.parseString(json);
        if (!el.isJsonObject()) {
            return ImmutableMap.of();
        }
        JsonElement textures = el.getAsJsonObject().get("textures");
        if (textures == null || !textures.isJsonObject()) {
            return ImmutableMap.of();
        }
        Map<MinecraftProfileTexture.Type, MinecraftProfileTexture> out = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : textures.getAsJsonObject().entrySet()) {
            MinecraftProfileTexture.Type type;
            try {
                type = MinecraftProfileTexture.Type.valueOf(entry.getKey());
            } catch (IllegalArgumentException unknown) {
                continue;
            }
            if (!entry.getValue().isJsonObject()) {
                continue;
            }
            JsonObject tex = entry.getValue().getAsJsonObject();
            JsonElement urlEl = tex.get("url");
            if (urlEl == null || !urlEl.isJsonPrimitive()) {
                continue;
            }
            String url = urlEl.getAsString();
            if (!isHttp(url)) {
                // 只接受 http/https，避免 file: 之类的本地路径被当成皮肤地址
                continue;
            }
            Map<String, String> metadata = new HashMap<>();
            JsonElement metaEl = tex.get("metadata");
            if (metaEl != null && metaEl.isJsonObject()) {
                for (Map.Entry<String, JsonElement> m : metaEl.getAsJsonObject().entrySet()) {
                    if (m.getValue().isJsonPrimitive()) {
                        metadata.put(m.getKey(), m.getValue().getAsString());
                    }
                }
            }
            out.put(type, new MinecraftProfileTexture(url, metadata));
        }
        return out;
    }

    private static boolean isHttp(String url) {
        try {
            String scheme = new URI(url).getScheme();
            return "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
        } catch (Exception e) {
            return false;
        }
    }
}
