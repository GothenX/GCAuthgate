# GCAuthgate（鉴权门）

让**正版玩家、皮肤站玩家、离线玩家**同时进入一台开启 `online-mode=true` 的 Forge 服务器。

模组在服务端接管「这个玩家到底有没有登录过」的那一次校验，三个来源**并行**探测：

1. **Mojang 正版** —— 官方 `sessionserver`，成功就用官方档案（UUID、皮肤签名属性都原样保留）；
2. **皮肤站（Yggdrasil 外置登录）** —— 每个 API 根地址的
   `/sessionserver/session/minecraft/hasJoined`，成功就用站点返回的 UUID 与 `textures` 属性；
3. **离线** —— 前两者都失败时，按 `OfflinePlayer:<原始名字>` 生成和离线服完全一致的 UUID。

明确拒绝（受保护名字、关闭离线、Mojang 不可达且配置为拒绝）时**直接踢人并给出原因**，不再回退到原版再查一次。

## 版本

| 项 | 值 |
| --- | --- |
| 模组版本 | 1.4.0 |
| Minecraft | 1.20.1 |
| Forge | **任意 1.20.1 的 Forge**（`mods.toml` 里 forge 依赖写的是 `*`，不卡版本号） |
| Java | 17 |
| 端 | 服务端**必装**；客户端**选装** —— 装了皮肤站/离线皮肤才能对全员可见（见下方「皮肤」） |

## 安装

1. 把 `GCAuthgate-1.4.0-forge-1.20.1.jar` 丢进服务端 `mods/`；
2. 确认 `server.properties`：
   - `online-mode=true`（必须，否则模组完全不参与流程）；
   - `enforce-secure-profile=false`（建议，见下方「聊天」）；
3. 启动一次，生成 `config/gcauthgate/config.json`，按需修改后重启；
4. 想让第三方皮肤对**所有人**可见时，把这个 jar 同样放进**客户端** `mods/`（不装也不会崩，只是别人看到默认皮肤）。

> **不需要**在服务端加 `-javaagent:authlib-injector.jar`。本模组自己完成 Yggdrasil 校验。
> 但**别和服务端的 authlib-injector agent 同时用**：两者都改 `hasJoinedServer` 这一层，会互相覆盖、重复查询。

## A / B 两种开服模式（重点）

`config/gcauthgate/config.json` 里的 `mode.value`：

| 值 | 场景 | 行为 |
| --- | --- | --- |
| `fresh`（A，默认） | 新开服就装本模组 | 走原有逻辑，玩家进来就是新身份 |
| `legacy`（B） | **老服已经跑了很久**，后来才加装 | 玩家第一次进服时，先在旧存档里按名字找到原来的 UUID，把 `playerdata` / `stats` / `advancements` **复制一份**到新 UUID，**旧档原样保留**，随时可以回退 |

`legacy` 的几个细节：

- 只在「新 UUID 下还没有 `.dat`」时才迁移，接过一次档的玩家不会重复迁移；
- 匹配方式是读旧 `.dat` 根 NBT 的 `Name` 字段，**大小写不敏感**；
- 复制而不是移动：旧 UUID 下的 `.dat`、统计、进度全都不动，新身份出问题可以直接删掉新档退回；
- 迁移失败（文件被占用、权限不足）只记一条 WARN，**不会拦登录**，玩家照常按新身份进服；
- 没找到旧记录的玩家按正常新玩家处理。

## 皮肤

先说结论，再说原因。

**1.20.1 的客户端在 `SkinManager` 里写死 `requireSecure=true`**，于是：

1. authlib 的 `getTextures(profile, true)` 会用 **Mojang 的 profile 公钥**校验 `textures` 属性的签名，
   皮肤站（LittleSkin 等）签的签名一律校验失败，直接返回空；
2. 签名缺失同样返回空；
3. 即使签名过了，`TextureUrlChecker` 还只允许 `*.minecraft.net` / `*.mojang.com` 的贴图地址。

服务端把皮肤塞进 `GameProfile` 也没用，客户端取到空表后还会 `profile.getProperties().clear()`；
**只有当这个 UUID 恰好等于本机登录账号时**，客户端才用自己的属性、以 `requireSecure=false` 再取一次
—— 这就是「皮肤站皮肤只有自己能看到」的全部真相，离线无皮也是同一个原因。

本模组的处理是两端各一半：

- **服务端**：皮肤站 / 离线查到的 `textures` 属性原样带到 `ServerPlayer`，一个字节都不剥，也不改签名；
- **客户端（选装同一个 jar）**：`ClientSkinMixin` 把那次 `getTextures` 换成本地解码 —— 不验签名、不验域名
  （只接受 `http/https` 的贴图地址），Mojang 自己的皮肤走同一条路，结果和原版一致。解码不出东西就原样交回原版。

两端都装 → 皮肤对全员可见。客户端没装 → 回到原版行为（默认皮肤），**不会崩**。
如果客户端用的是皮肤站自家启动器（自带 authlib-injector），注入器已经放开签名与域名，也可以不装。
配置项 `client.acceptThirdPartySkins`（默认 `true`）可以关掉客户端这一半。

## 登录身份模式

```json
"login": { "mode": "SEPARATE", "offlineNamePrefix": ".", "skinSiteNameSuffix": "." }
```

| 模式 | 行为 | 适不适合公开服 |
| --- | --- | --- |
| `SEPARATE`（默认/推荐） | 非正版身份**自动打标记**：离线 `Gothen` → `.Gothen`（点在前），皮肤站 `SkinGuy` → `SkinGuy.`（点在后）。名字与正版彻底分开 | 适合 |
| `OPEN`（不管名字） | 离线玩家**直接用原名**进服。正版玩家不在时，别人可以用他的名字进来 | 只建议内部测试服 |

细节：

- 超长名字会裁剪到 16 字符，并补一段确定性短哈希，保证**不同原名不会被截成同一个身份**；
- 标记里的非法字符会被剔除（`.` 和 `_` 保留）；两个标记都能留空，也能换成 `_` 之类；
- **离线 UUID 默认和离线服一致**（`offline.uuidMode = VANILLA`），所以改 `offlineNamePrefix` 只是改显示名；
- 皮肤站玩家只改显示名，UUID 沿用站点返回值（与 authlib-injector 一致，数据不会错乱）；
- `offline.protectedNames` 里的名字，**离线分支和皮肤站分支都会拦**；
- 同一个身份已经在线时，重复登录会被拒绝。

## 玩家怎么进

- **正版玩家**：正常登录器启动，直接进。
- **皮肤站玩家**：登录器里选 LittleSkin / 自建皮肤站（客户端侧 authlib-injector 注入）。
- **离线玩家**：任何离线启动器，走第三级判定。

## 完整配置（`config/gcauthgate/config.json`）

首次启动自动生成；任何一项读失败都回退到最严格的默认值，不会静默放宽鉴权。

```json
{
  "mode": {
    "value": "fresh"
  },
  "mojang": {
    "tryMojangFirst": true,
    "sendPlayerIp": false,
    "denyWhenMojangUnreachable": true
  },
  "skinSites": {
    "apiRoots": ["https://littleskin.cn/api/yggdrasil"],
    "requireHttps": true,
    "rejectOpUuids": true,
    "useSiteUuidDirectly": true
  },
  "login": {
    "mode": "SEPARATE",
    "offlineNamePrefix": ".",
    "skinSiteNameSuffix": "."
  },
  "offline": {
    "allowOfflineLogin": true,
    "protectedNames": [],
    "uuidMode": "VANILLA",
    "skinLookupForOffline": true
  },
  "auth": {
    "timeoutMs": 4000,
    "totalTimeoutMs": 6000,
    "attemptsPerMinute": 20
  },
  "chat": {
    "allowUnsignedChat": true
  },
  "client": {
    "acceptThirdPartySkins": true
  },
  "debug": {
    "logEveryAuthAttempt": false
  }
}
```

| 项 | 说明 |
| --- | --- |
| `mode.value` | `fresh`（A，新开服）/ `legacy`（B，老服后加装，复制旧档到新 UUID） |
| `mojang.tryMojangFirst` | 是否先试 Mojang 正版 |
| `mojang.sendPlayerIp` | 是否把玩家 IP 给 Mojang，只有开了 `prevent-proxy-connections` 才需要 |
| `mojang.denyWhenMojangUnreachable` | Mojang 挂掉时是否直接拒绝，建议 `true`（否则正版玩家被判成离线号，数据会分裂） |
| `skinSites.apiRoots` | 皮肤站 API 根地址，可填多个并行尝试 |
| `skinSites.requireHttps` | 只接受 https（`false` 时只额外放行 `localhost`/`127.0.0.1`） |
| `skinSites.rejectOpUuids` | 站点返回的 UUID 若在 `ops.json` 里直接拒绝 |
| `skinSites.useSiteUuidDirectly` | `true` 直接用站点 UUID；`false` 再用站点地址哈希一次（改 `false` 等于重开档） |
| `login.mode` | `SEPARATE` / `OPEN` |
| `offline.protectedNames` | 永不允许离线/皮肤站登录的名字，用来保护管理员 |
| `offline.uuidMode` | `VANILLA`（`OfflinePlayer:<原始名字>`）/ `DECORATED`（1.3.0 及更早的算法） |
| `offline.skinLookupForOffline` | 离线玩家按名字去皮肤站查一次皮肤 |
| `auth.timeoutMs` | 单次 HTTP 探测超时 |
| `auth.totalTimeoutMs` | 一次登录所有探测的总预算 |
| `auth.attemptsPerMinute` | 同一 IP 每分钟登录尝试上限，`0` = 不限 |
| `chat.allowUnsignedChat` | 仅对非正版身份放开未签名聊天 |
| `client.acceptThirdPartySkins` | 客户端装本 jar 时是否接受非 Mojang 签名的皮肤 |
| `debug.logEveryAuthAttempt` | 打印额外探测细节 |

> 1.4.0 起配置从 `config/gcauthgate-common.toml`（ForgeConfigSpec）整体改成自管 JSON，
> 旧 toml 不再读取，升级时请按上表把要改的项搬进新 JSON（不搬就是默认值）。

真正放行的登录**一定会记一条 INFO 日志**，格式
`[GCAuthgate] <名字> <- <IP> via mojang|site:<地址>|offline`，`debug` 只影响额外的探测细节。

## 聊天与 `enforce-secure-profile`

1.19+ 默认 `enforce-secure-profile=true`，要求聊天会话密钥带 Mojang 签名。离线/皮肤站玩家拿不到，
会卡两道坎：

1. 进服时校验档案公钥签名，失败即被踢，客户端提示「无效的玩家档案公钥签名」；
2. 聊天消息校验，一说话就被判验证失败。

模组只对**非正版身份**处理这两道：跳过公钥签名校验、把该连接的聊天解码器换成 `unsigned`；
正版玩家保持原样（举报所需的签名消息仍然有效）。为稳妥起见，仍建议显式设置
`enforce-secure-profile=false`。

## 安全提醒（务必看）

**离线回退本身就是一个身份漏洞。**

- `SEPARATE` 模式下，离线玩家拿到的 `.名字` 与正版身份完全隔离，冒充没有意义；
- `OPEN` 模式下，任何知道你名字的人都能进来，只适合完全信任的内部服；
- `protectedNames` 一定要填上管理员/OP 的名字，公开服再配合 `white-list=true`。

`denyWhenMojangUnreachable` 不要关：Mojang 抽风时把正版玩家当离线号，数据会分裂成两份，事后很难合。

## 部署注意

- **代理（BungeeCord / Velocity）场景不适用**：子服通常 `online-mode=false` + 转发数据，本模组的 mixin 根本不会触发。
  请只装在直连（前置）服务器上。
- 三个来源是并行的，且共享 `auth.totalTimeoutMs` 预算，离线玩家进服不会串行等十几秒。
- 同一 IP 每分钟超过 `auth.attemptsPerMinute` 次登录会被直接拒绝。
- `legacy` 模式只在**第一次**遇到某个新身份时读旧档，玩家多的大型服首次开服时会有一次扫描
  `playerdata/` 目录的开销（毫秒级，按文件数线性）。

## 实现说明（给改代码的人）

- `LoginThreadMixin` 拦截 `ServerLoginPacketListenerImpl$1#run()` 里对
  `MinecraftSessionService#hasJoinedServer` 的调用，换成 `AuthResolver.decide()`；
  返回 `handled=false` 时才交还原版，`handled=true` 且 profile 为 null 时直接拒绝并给出可读原因。
- 该 mixin 全部 `remap = false`，只依赖 authlib 的接口方法名（库类不做重映射），
  所以**既不需要 refmap，也不依赖 SRG 名字**，换 Forge 小版本不会因混淆名变化而崩。
  （踩过的坑：直接 mixin `YggdrasilMinecraftSessionService` 不生效，authlib 由 `ModuleClassLoader` 加载，不经 Mixin 转换层。
  所以客户端皮肤那一半也**不碰 authlib**，而是改 `SkinManager` 里对 `getTextures` 的那次调用。）
- `PlayerDataMigrator` 负责 B 模式复制旧档，核心方法 `migrate(playerData, stats, advancements, newId, rawName)`
  只依赖 `java.nio` 与 `NbtIo`，可以单独验证。
- `ClientSkinMixin` 在客户端把 `getTextures` 换成本地解码（`gcauthgate.client.mixins.json`，仅客户端加载）。
- `GCAuthgateMixinPlugin` 在非专用服务端返回 false，服务端那三个 mixin 不会进客户端。
- `ChatCompat` 按**字段类型**反射查找聊天解码器，避免 SRG 改名问题。

## 自己编译

需要 JDK 17 + Gradle 8.x。

```bash
gradle build
# 产物：build/libs/gcauthgate-1.4.0.jar
```

## 已验证（1.4.0，Forge 1.20.1-47.4.6，实机服务端）

| 场景 | 结果 |
| --- | --- |
| 启动 / 配置生成 | `config/gcauthgate/config.json` 自动生成，缺项按默认值补齐 |
| B 模式（`legacy`）旧档迁移 | 按名字匹配旧 `.dat` → 复制 `playerdata` + `stats` + `advancements` 到新 UUID；旧档保留 |
| B 模式重复进入 | 第二次不再迁移（幂等） |
| B 模式无旧记录 | 不迁移，按新玩家处理 |
| 皮肤站登录 | 放行，显示名 `SitePlayer.`，UUID 取站点值，`textures`（含签名）原样带出 |
| 皮肤站登录 + B 模式 | 同时完成身份判定与旧档迁移 |
| 离线登录 | 放行，显示名 `.OffPlayer`，按名字去站点查到 `textures` 并带上 |
| 站点临时不可达 | 登录不受影响，只有皮肤缺失，且负缓存 60 秒后自动重试 |
| 客户端皮肤渲染 | 需要客户端也装本 jar；本机无图形客户端，未做实机画面验证 |

## License

MIT
