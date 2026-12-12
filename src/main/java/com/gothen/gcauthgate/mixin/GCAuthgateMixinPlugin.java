package com.gothen.gcauthgate.mixin;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * 本模组只对专用服务端有意义。
 * <p>
 * {@code ServerLoginPacketListenerImpl$1} 只在专用服务端在线验证时才会被用到，但 jar 被误塞进
 * 客户端 mods 目录时，客户端没有服务端侧类加载顺序的保证，混入失败会直接把客户端弄崩。
 * 这里在客户端环境统一返回 false，让整个 mixin 配置变成空操作。
 */
public class GCAuthgateMixinPlugin implements IMixinConfigPlugin {

    private boolean dedicatedServer;

    @Override
    public void onLoad(String mixinPackage) {
        dedicatedServer = FMLEnvironment.getDist() == Dist.DEDICATED_SERVER;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return dedicatedServer;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
