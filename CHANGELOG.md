# 更新日志

## 1.3.0

- 改名为 **GCAuthgate（鉴权门）**，modid 变为 `gcauthgate`，配置文件改为 `config/gcauthgate-common.toml`
- 增加模组图标与游戏内介绍页
- 离线玩家名字标记改成**点在前**（`.Steve`），皮肤站玩家标记**点在后**（`Steve.`）

## 1.2.0

- 新增 `login.mode`：`SEPARATE`（身份分离）与 `OPEN`（不管名字）
- 非正版身份自动改名，与正版账号完全隔离，不再串号

## 1.1.0

- 新增登录身份模式配置
- Mojang 验证服务器不可达时可拒绝登录，避免正版玩家被误判成离线号

## 1.0.0

- 首个版本：正版 → 皮肤站（Yggdrasil）→ 离线 三级判定
- 离线玩家聊天兼容（绕开 enforce-secure-profile）
