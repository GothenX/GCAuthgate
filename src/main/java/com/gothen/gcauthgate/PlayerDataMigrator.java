package com.gothen.gcauthgate;

import com.mojang.authlib.GameProfile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/**
 * LEGACY（B 模式）下的旧存档迁移。
 * <p>
 * 老服加装本模组后，玩家身份（UUID）可能与旧档不同。玩家在新 UUID 下首次进服时：
 * <ol>
 *   <li>若新 UUID 下已经有 playerdata，说明已接过档，什么都不做；</li>
 *   <li>否则在旧 playerdata 里按名字找出旧记录（.dat 根 NBT 的 {@code Name} 字段，大小写不敏感）；</li>
 *   <li>把旧的 {@code playerdata / stats / advancements} 复制一份到新 UUID，旧档原样保留不动。</li>
 * </ol>
 * 复制而不是移动，旧 UUID 下的数据不删，随时可以回退；找不到旧记录就按正常新玩家处理。
 */
public final class PlayerDataMigrator {

    private PlayerDataMigrator() {
    }

    /**
     * 在 LEGACY 模式下调用。放行前尝试把旧存档接到新 UUID。
     *
     * @param newProfile 模组判定后得到的新身份（新 UUID + 显示名）
     * @param rawName    玩家原始登录名（未装饰），用于在旧档里按名字匹配
     */
    public static void migrateIfLegacy(GameProfile newProfile, String rawName) {
        if (GCAuthgate.CONFIG.serverMode() != ServerMode.LEGACY) {
            return;
        }
        if (newProfile == null || newProfile.getId() == null || rawName == null) {
            return;
        }
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) {
                return;
            }
            Path playerData = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
            Path stats = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
            Path advancements = server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR);

            migrate(playerData, stats, advancements, newProfile.getId(), rawName);
        } catch (Throwable t) {
            // 迁移失败不拦截登录：玩家照常进新档，记一条警告便于排查
            GCAuthgate.LOGGER.warn("[GCAuthgate] LEGACY 存档迁移失败（{}）: {}", rawName, t.toString());
        }
    }

    /**
     * 真正干活的版本：目录直接给进来，方便单独验证。
     *
     * @return true 表示这次确实复制了旧档；false 表示已接过档 / 没有旧记录 / 失败
     */
    public static boolean migrate(Path playerData, Path stats, Path advancements, UUID newId, String rawName)
            throws java.io.IOException {
        Path newDat = playerData.resolve(newId + ".dat");
        if (Files.exists(newDat)) {
            // 新 UUID 已有存档：已经接过档或是老玩家，不重复迁移
            return false;
        }

        UUID oldId = findOldUuid(playerData, rawName);
        if (oldId == null) {
            // 没有旧记录：按新玩家正常处理
            return false;
        }

        Path oldDat = playerData.resolve(oldId + ".dat");
        Files.copy(oldDat, newDat, StandardCopyOption.REPLACE_EXISTING);
        copyIfPresent(stats, oldId, stats, newId);
        copyIfPresent(advancements, oldId, advancements, newId);

        GCAuthgate.LOGGER.info("[GCAuthgate] LEGACY 迁移：玩家 {} 旧存档 {} 已复制到新 UUID {}（旧档保留）",
                rawName, oldId, newId);
        return true;
    }

    /** 在 playerdata 目录里按名字找旧 UUID；找不到返回 null。 */
    private static UUID findOldUuid(Path playerData, String rawName) {
        File[] files = playerData.toFile().listFiles();
        if (files == null) {
            return null;
        }
        String want = rawName.toLowerCase(java.util.Locale.ROOT);
        for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".dat")) {
                continue;
            }
            String uuidStr = name.substring(0, name.length() - 4);
            UUID oldId;
            try {
                oldId = UUID.fromString(uuidStr);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            try {
                CompoundTag tag = NbtIo.readCompressed(f);
                String stored = tag.getString("Name");
                if (stored != null && stored.toLowerCase(java.util.Locale.ROOT).equals(want)) {
                    return oldId;
                }
            } catch (Throwable ignored) {
                // 读不动的 .dat 跳过，不影响其它记录
            }
        }
        return null;
    }

    /** 若旧目录下存在 <oldId>.json，复制成 <newId>.json；不存在则跳过。 */
    private static void copyIfPresent(Path oldDir, UUID oldId, Path newDir, UUID newId) {
        try {
            Path oldFile = oldDir.resolve(oldId + ".json");
            if (!Files.exists(oldFile)) {
                return;
            }
            Files.createDirectories(newDir);
            Files.copy(oldFile, newDir.resolve(newId + ".json"), StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable t) {
            GCAuthgate.LOGGER.warn("[GCAuthgate] 迁移附属数据（stats/advancements）失败: {}", t.toString());
        }
    }
}
