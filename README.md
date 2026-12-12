# GCAuthgate（鉴权门）

让**正版玩家、皮肤站玩家、离线玩家**同时进入一台开启 `online-mode=true` 的 NeoForge 服务器。

模组在服务端接管「这个玩家到底有没有登录过」的那一次校验，三个来源**并行**探测：

1. **Mojang 正版** —— 官方 `sessionserver`，成功就用官方档案（UUID、皮肤签名属性都原样保留）；
2. **皮肤站（Yggdrasil 外置登录）** —— 每个 API 根地址的
   `/sessionserver/session/minecraft/hasJoined`，成功就用站点返回的 UUID 与 `textures` 属性（皮肤直接生效，客户端不用装皮肤 Mod）；
3. **离线** —— 前两者都失败时，按 `OfflinePlayer:<原始名字>` 生成和离线服完全一致的 UUID。

明确拒绝（受保护名字、关闭离线、Mojang 不可达且配置为拒绝）时**直接踢人并给出原因**，不再回退到原版再查一次。

## 版本

| 项 | 值 |
| --- | --- |
| 模组版本 | 1.5.0 |
| Minecraft | 26.1.2 |
| NeoForge | **26.1.2.99 及以上**（`neoforge.mods.toml` 写的是 `[26.1.2.99,)`） |
| Java | 25（26.1 起 Minecraft 本体就是 Java 25 字节码） |
| 端 | 仅服务端（客户端不用装；即使被塞进客户端 `mods/`，mixin 也不会应用，不会崩） |

1.5.0 是 26.1.2 的移植版：已按 26.1.2 的真实类结构（`ServerLoginPacketListenerImpl$1#run` 的字节码、
authlib 7.0.63 的 `hasJoinedServer`/`ProfileResult`/不可变 `PropertyMap`）逐项对齐并编译通过；
**尚未在真实 26.1.2 服务端上跑过起服联调**（见文末「移植与验证状态」）。

## 安装

1. 把 `gcauthgate-1.5.0.jar` 丢进服务端 `mods/`（NeoForge 26.1.2.99+）；
2. 确认 `server.properties`：
   - `online-mode=true`（必须，否则模组完全不参与流程）；
   - `enforce-secure-profile=false`（建议，见下方「聊天」）；
3. 启动一次，生成 `config/gcauthgate-common.toml`，按需修改后重启。

> **不需要**在服务端加 `-javaagent:authlib-injector.jar`。本模组自己完成 Yggdrasil 校验。
> 但**别和服务端的 authlib-injector agent 同时用**：两者都改 `hasJoinedServer` 这一层，会互相覆盖、重复查询。

## 登录身份模式（重点）

```toml
[login]
	mode = "SEPARATE"
	offlineNamePrefix = "."
	skinSiteNameSuffix = "."
```

| 模式 | 行为 | 适不适合公开服 |
| --- | --- | --- |
| `SEPARATE`（默认/推荐） | 非正版身份**自动打标记**：离线 `Gothen` → `.Gothen`（点在前），皮肤站 `SkinGuy` → `SkinGuy.`（点在后）。名字与正版彻底分开 | 适合 |
| `OPEN`（不管名字） | 离线玩家**直接用原名**进服。正版玩家不在时，别人可以用他的名字进来 | 只建议内部测试服 |

细节：

- 超长名字会裁剪到 16 字符，并补一段确定性短哈希，保证**不同原名不会被截成同一个身份**
  （`AAAAAAAAAAAAAAAA` → `.AAAAAAAAA_1f2k` 这类，不会和 `AAAAAAAAAAAAAAAB` 撞）；
- 标记里的非法字符会被剔除（`.` 和 `_` 保留）；两个标记都能留空，也能换成 `_` 之类；
- **离线 UUID 默认和离线服一致**（`offline.uuidMode = VANILLA`），所以改 `offlineNamePrefix` 只是改显示名，
  不会让全体离线玩家换身份、丢存档；从 1.3.0 升上来且已有存档的服，把 `uuidMode` 改成 `DECORATED` 才能接上；
- 皮肤站玩家只改显示名，UUID 沿用站点返回值（与 authlib-injector 一致，数据不会错乱）；
- `offline.protectedNames` 里的名字，**离线分支和皮肤站分支都会拦**；
- 同一个身份已经在线时，重复登录会被拒绝，不会出现两个同名玩家。

`OPEN` 模式还有个隐性坑：正版 UUID 和 `OfflinePlayer:` UUID 不是同一个，而 `usercache.json` 一个名字只能记一个 UUID，
先后登录会互相覆盖，`ban` 会出现「封了却还能进」。生产服别开。

## 玩家怎么进

- **正版玩家**：正常登录器启动，直接进。
- **皮肤站玩家**：登录器里选 LittleSkin / 自建皮肤站（客户端侧 authlib-injector 注入），
  客户端把 `joinServer` 发给皮肤站，服务端再用同一个 serverId 去皮肤站 `hasJoined` 校验。
- **离线玩家**：任何离线启动器，走第三级判定。

## 完整配置

```toml
[mojang]
	tryMojangFirst = true
	# 是否把玩家 IP 一并给 Mojang，只在你开了 prevent-proxy-connections 时才需要
	sendPlayerIp = false
	# Mojang 挂掉/超时时是否直接拒绝登录，强烈建议 true
	# 关掉的话正版玩家会被判成离线号，同一个人的数据会分裂成两份
	denyWhenMojangUnreachable = true

[skinSites]
	# 并行尝试，任意一个通过且满足下面三条校验就放行
	apiRoots = [
		"https://littleskin.cn/api/yggdrasil"
	]
	# 只接受 https，防止中间人伪造「校验通过」
	requireHttps = true
	# 站点返回的 UUID 若在 ops.json 里，直接拒绝（防站点伪造管理员 UUID）
	rejectOpUuids = true
	# true = 直接采用站点 UUID（与 authlib-injector 一致）；false = 再用站点地址哈希一次
	# 改成 false 后已有皮肤站玩家会换 UUID，等于重开档，慎用
	useSiteUuidDirectly = true

[login]
	mode = "SEPARATE"
	offlineNamePrefix = "."
	skinSiteNameSuffix = "."

[offline]
	allowOfflineLogin = true
	# 这些名字绝不接受离线/皮肤站登录，用来保护管理员
	protectedNames = ["YourAdminName"]
	# VANILLA   = OfflinePlayer:<原始名字>，与离线服一致（默认）
	# DECORATED = OfflinePlayer:<装饰后名字>，1.3.0 及更早的算法
	uuidMode = "VANILLA"
	# 离线玩家按名字去皮肤站查一次皮肤，查到就把站点签好的 textures 属性带上
	# 站点里没这个号就是默认皮肤，不影响登录
	skinLookupForOffline = true

[auth]
	# 单次 HTTP 探测超时
	timeoutMs = 4000
	# 一次登录所有探测的总预算，超了就直接走离线判定
	totalTimeoutMs = 6000
	# 同一 IP 每分钟的登录尝试上限，0 = 不限（防刷接口）
	attemptsPerMinute = 20

[chat]
	# 仅对离线/皮肤站玩家放开未签名聊天，正版玩家的签名链不受影响
	allowUnsignedChat = true

[debug]
	logEveryAuthAttempt = false
```

真正放行的登录（正版 / 皮肤站 / 离线）**一定会记一条 INFO 日志**，格式
`[GCAuthgate] <名字> <- <IP> via mojang|site:<地址>|offline`，`debug` 只影响额外的探测细节。出事能查到是谁、从哪来、走的哪条路。

## 聊天与 `enforce-secure-profile`

1.19+ 默认 `enforce-secure-profile=true`，会卡在两道坎：进服时校验档案公钥签名（失败即被踢，
客户端提示「无效的玩家档案公钥签名」）；说话时再校验聊天消息签名。离线/皮肤站玩家拿不到 Mojang
签发的会话密钥，两道都过不了。模组只对**非正版身份**处理：跳过档案公钥签名校验、把该连接的聊天
解码器换成 `unsigned`；正版玩家保持原样（举报所需的签名消息仍然有效）。为稳妥起见，仍建议显式
设置 `enforce-secure-profile=false`。

## 安全提醒（务必看）

**离线回退本身就是一个身份漏洞。**

- `SEPARATE` 模式下，离线玩家拿到的 `.名字` 与正版身份完全隔离，冒充没有意义；
- `OPEN` 模式下，任何知道你名字的人都能进来，只适合完全信任的内部服；
- `protectedNames` 一定要填上管理员/OP 的名字，公开服再配合 `white-list=true`。

`denyWhenMojangUnreachable` 不要关：Mojang 抽风时把正版玩家当离线号，数据会分裂成两份，事后很难合。

## 部署注意

- **代理（BungeeCord / Velocity）场景不适用**：子服通常 `online-mode=false` + 转发数据，本模组的 mixin 根本不会触发。
  请只装在直连（前置）服务器上。
- 1.4.0 起三个来源是并行的，且共享 `auth.totalTimeoutMs` 预算，离线玩家进服不会再串行等十几秒。
- 同一 IP 每分钟超过 `auth.attemptsPerMinute` 次登录会被直接拒绝，防止有人拿服务器当跳板刷 Mojang / 皮肤站。

## 实现说明（给改代码的人）

- `LoginThreadMixin` 拦截 `ServerLoginPacketListenerImpl$1#run()` 里对
  `MinecraftSessionService#hasJoinedServer(String, String, InetAddress)` 的调用，换成 `AuthResolver.decide()`；
  返回 `handled=false` 时才交还原版，`handled=true` 且 profile 为 null 时直接拒绝并给出可读原因。
- **26.1.2 的关键变化**：authlib 7 把这次校验改成了
  `hasJoinedServer(玩家名, serverHash, InetAddress) -> ProfileResult`（旧版是 `GameProfile -> GameProfile`），
  玩家名由参数直接传入，返回值外面多包了一层 `ProfileResult`（record，额外的 `actions` 我们不管）。
  放行时要自己 `new ProfileResult(profile)` 包回去。
- **authlib 7 的 `GameProfile` 是不可变 record**：`properties()` 返回的 `PropertyMap` 内部固定用
  `ImmutableMultimap.copyOf(...)`，`put`/`putAll` 会直接 `UnsupportedOperationException`。
  所以属性必须先在 `HashMultimap` 里攒好，再 `new GameProfile(id, name, new PropertyMap(multimap))` 一次性构造。
- 26.x 起 Minecraft 运行时就是官方名（不再混淆/SRG），mixin 全部 `remap = false`，不需要 refmap。
- `GCAuthgateMixinPlugin` 在非专用服务端返回 false（`FMLEnvironment.getDist()`），jar 被误装到客户端不会崩。
- `ChatCompat` 按**字段类型**反射查找聊天解码器；26.1.2 的 `Decoder.unsigned(UUID, BooleanSupplier)` 多了个
  `server::enforceSecureProfile` 参数，非正版玩家这里传 `() -> false`。
- 重复登录不再自己拦：26.x 原版在 `verifyLoginAndFinishConnectionSetup` 里用
  `disconnectAllPlayersWithProfile(uuid)` 自动顶号，配置里也不再有相关开关。

## 自己编译

需要 **JDK 25** + Gradle 8.10+（用 ModDevGradle 2.0）。

```bash
gradle build
# 产物：build/libs/gcauthgate-1.5.0.jar
```

> 构建会从 `maven.neoforged.net` 拉 NeoForge 26.1.2 的 userdev 与 NeoForm 反编译产物（首次约 1~2 GB 依赖）。
> 仓库没放 gradle wrapper（二进制），可以自己 `gradle wrapper` 生成一次。
> `src/main/resources/logo.png` 是二进制图标，未随源码提交，缺失只是没图标，不影响功能。

## 从 1.3.0 升级

- 离线 UUID 默认按 `VANILLA` 算（`OfflinePlayer:<原始名字>`）。**如果 1.3.0 时期已经有离线玩家存档**，
  把 `offline.uuidMode` 设成 `DECORATED`，否则他们的身份会变、存档接不上；
- 皮肤站 UUID 仍然沿用站点返回值，不需要动；
- 1.3.0 没有 `[auth]` 段，新版首次启动会补上默认值。

## 移植与验证状态（1.5.0）

| 项 | 状态 |
| --- | --- |
| GitHub Actions 编译（NeoForge 26.1.2 userdev，JDK 25） | 通过，产出 `gcauthgate-1.5.0.jar`，无编译错误 |
| 登录 mixin 注入点核对 | `ServerLoginPacketListenerImpl$1#run` 里确实存在 `MinecraftSessionService.hasJoinedServer(String,String,InetAddress)ProfileResult`，描述符逐字对上 |
| 公钥签名绕过 mixin 核对 | 对照 26.1.2 真实 `server.jar`：`handleChatSessionUpdate`、`resetPlayerChatState`、`RemoteChatSession.Data`/`sessionId()`、`ProfilePublicKey` 构造器逐一对上 |
| NeoForge API 核对 | `@Mod`/`ModContainer#registerConfig`/`ModConfigSpec`/`@EventBusSubscriber`/`ServerLifecycleHooks#getCurrentServer` 全部对着 l10n_26.1.x 源码核对过签名 |
| 名字装饰 / 短哈希 / 离线 UUID | 单元自测通过（`.Gothen`、`Steve.`、`AAAAAAAAAA_gbox`、`OfflinePlayer:` 一致） |
| 皮肤站档案解析（authlib 7 不可变属性） | 解析 + 属性复制自测通过 |
| 真实 26.1.2 服务端起服联调 | **未做**（本机网络到 `maven.neoforged.net` 被挡，拉不到 NeoForge 运行库） |

1.4.0 时期在 47.3.20 / 47.4.28 两个真实 Forge 服务端上的联调结论（离线号、皮肤站号、受保护名字拒绝）依然成立，
因为 `AuthResolver` 的判定逻辑与 1.4.0 逐行一致，只有「调用入口」和「档案对象构造」换了写法。

## License

MIT