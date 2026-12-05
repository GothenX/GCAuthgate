package com.gothen.gcauthgate.mixin;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * 本模组只对专用服务端有意义。
 * <p>
 * 1.20.1 的 ServerLoginPacketListenerImpl 在客户端也有（集成服务器），但 mixin 目标
 * {@code ServerLoginPacketListenerImpl$1} 只有在 online-mode 开服时才会被用到；
 * 更关键的是：jar 被误塞进客户端 mods 目录时，客户端根本没有服务器侧类加载顺序的保证，
 * 混入失败会直接把客户端弄崩。这里在客户端环境统一返回 false，让整个 mixin 配置变成空操作。
 */
public class GCAuthgateMixinPlugin implements IMixinConfigPlugin {

    private boolean dedicatedServer;

    @Override
    public void onLoad(String mixinPackage) {
        dedicatedServer = FMLLoader.getDist() == Dist.DEDICATED_SERVER;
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
