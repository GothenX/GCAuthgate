# 更新日志

## 1.4.0

按代码审查报告（P0/P1/P2）做的一轮加固，**默认行为尽量保持兼容**。

- 皮肤站结果要过三道校验才认：返回的 `name` 必须与请求一致、`apiRoots` 必须是 https（`requireHttps`）、
  UUID 不能在 `ops.json` 里（`rejectOpUuids`）。另提供 `useSiteUuidDirectly=false`，
  用「站点地址 + 站点 UUID」再哈希一次，使多站点之间互相不可伪造（默认关，开了会换 UUID）
- `decorate()` 截断时补 4 位确定性短哈希（MD5 派生，非 `hashCode`），两个长名字不会再被截成同一个身份
- 离线 UUID 与显示名解耦：新增 `offline.uuidMode`，默认 `VANILLA`（`OfflinePlayer:<原始名字>`），
  改前缀不再让全体离线玩家换身份；旧存档用 `DECORATED` 接上
- 判定结果改成三态 `Decision(profile, handled, reason)`：明确拒绝时不再向下兜底再查一次原版
  （旧版会白等两个 6 秒超时，且 `allowOfflineLogin=false` 时正版仍会被原版逻辑放进来）
- 三个来源改为并行探测，共享 `auth.totalTimeoutMs`（默认 6000ms）预算；新增 `auth.timeoutMs`、
  每 IP 每分钟登录尝试上限 `auth.attemptsPerMinute`
- 配置读取失败一律按最严格策略兜底并打 ERROR，不再静默放宽（`allowOffline` / `allowUnsignedChat`）
- `ChatCompat` 只对非 Mojang 身份生效，正版玩家的聊天签名链不再被关掉；登出时清理记录
- 新增 `GCAuthgateMixinPlugin`：非专用服务端（客户端 / 集成服）不应用 mixin，误装客户端不会崩
- 放行日志无条件 INFO：`[GCAuthgate] <名字> <- <IP> via mojang|site:<地址>|offline`
- `USER_AGENT` 与 `VERSION` 对齐到 1.4.0；删除无用的 `pack.mcmeta`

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
