# GCAuthgate（鉴权门）

让**正版玩家、皮肤站玩家、离线玩家**同时进入一台开启 `online-mode=true` 的 Forge 服务器。

模组在服务端接管「这个玩家到底有没有登录过」的那一次校验，按顺序判定：

1. **Mojang 正版** —— 走官方 `sessionserver`，成功就用官方档案；
2. **皮肤站（Yggdrasil 外置登录）** —— 依次请求配置里每个 API 根地址的
   `/sessionserver/session/minecraft/hasJoined`，成功就用皮肤站返回的 UUID 与 `textures` 属性（皮肤直接生效，客户端不用装皮肤 Mod）；
3. **离线** —— 前两者都失败时，按 `OfflinePlayer:<名字>` 生成和离线服完全一致的 UUID。

判定失败（被拒绝）时交回原版逻辑，玩家看到的仍是 `Failed to verify username`。

## 版本

| 项 | 值 |
| --- | --- |
| 模组版本 | 1.3.0 |
| Minecraft | 1.20.1 |
| Forge | **47.3.20 及以上**（`mods.toml` 写的是 `[47.3.20,)`，47.x 全系可用） |
| Java | 17 |
| 端 | 仅服务端（客户端不用装，`displayTest=IGNORE_ALL_VERSION`，客户端缺模组不会报红） |

已在 **47.3.20** 与 **47.4.28** 两个真实服务端上分别实测通过。

## 安装

1. 把 `GCAuthgate-1.3.0-forge-1.20.1.jar` 丢进服务端 `mods/`；
2. 确认 `server.properties`：
   - `online-mode=true`（必须，否则模组不参与流程）；
   - `enforce-secure-profile=false`（建议，见下方「聊天」）；
3. 启动一次，生成 `config/gcauthgate-common.toml`，按需修改后重启。

> **不需要**在服务端加 `-javaagent:authlib-injector.jar`。本模组自己完成 Yggdrasil 校验；
> 也不影响别人继续用 authlib-injector（两者可以共存，本模组先判定）。

## 登录身份模式（重点）

```toml
[login]
	mode = "SEPARATE"
	offlineNamePrefix = "."
	skinSiteNameSuffix = "."
```

| 模式 | 行为 | 适不适合公开服 |
| --- | --- | --- |
| `SEPARATE`（默认/推荐） | 非正版身份**自动打标记**：离线 `Gothen` → `.Gothen`（点在前），皮肤站 `SkinGuy` → `SkinGuy.`（点在后）。名字和 UUID 都由打过标记的名字算出来，**与正版账号彽底隔离，绝不串号** | 适合 |
| `OPEN`（不管名字） | 离线玩家**直接用原名**进服。正版玩家不在的时候，别人可以用他的名字进来，同名时服务端会同时存在两个玩家 | 只建议内部测试服 |

细节：

- 改名后仍裁剪到 16 字符上限（离线 `SixteenCharsName` → `.SixteenCharsNam`），标记里的非法字符会被剔除（`.` 和 `_` 保留）；
- 英文句点不是 Minecraft 原版允许的用户名字符（原版只允许字母、数字、下划线），但服务端在登录后不再校验名字，实践里可用（Geyser 的 `.` 前缀同理）；个别第三方插件/命令如果自己做名字校验可能会拦，正式上线前用你的插件组合试一遍；
- 两个标记都能留空，留空就等于该类身份不改名；也能填别的内容，比如 `offlineNamePrefix = "_"`；
- 皮肤站玩家只改显示名，**UUID 仍然沿用皮肤站返回的那个**，所以数据不会错乱；想让皮肤站玩家也不改名，把 `skinSiteNameSuffix` 留空即可；
- 已有的同名玩家在线时，本次离线登录会被拒绝（避免两个同名玩家同时在线把 tab 列表和命令搞乱）；
- `protectedNames` 里的名字（OP/管理员）永远不接受离线登录，这条在两个模式下都生效。

## 玩家怎么进

- **正版玩家**：正常登录器启动，直接进。
- **皮肤站玩家**：登录器里选 LittleSkin / 自建皮肤站（本质是客户端侧的 authlib-injector 注入），
  客户端会把 `joinServer` 发给皮肤站，服务端再用同一个 serverId 去皮肤站 `hasJoined` 校验，通过后带皮肤进服。
- **离线玩家**：任何离线启动器，走第三级判定。没有皮肤（除非装皮肤 Mod）。

## 完整配置

```toml
[mojang]
	tryMojangFirst = true
	# 是否把玩家 IP 一并给 Mojang，只在你开了 prevent-proxy-connections 时才需要
	sendPlayerIp = false
	# Mojang 挂掉/超时的时候是否直接拒绝登录
	# 强烈建议保持 true：否则正版玩家会被判成离线号，产生两份玩家数据
	denyWhenMojangUnreachable = true

[skinSites]
	# 按顺序尝试，任意一个校验通过就放行
	apiRoots = [
		"https://littleskin.cn/api/yggdrasil"
	]

[login]
	mode = "SEPARATE"
	offlineNamePrefix = "."
	skinSiteNameSuffix = "."

[offline]
	allowOfflineLogin = true
	# 这些名字永远不接受离线登录，用来保护管理员/OP，防止被顶号
	protectedNames = ["YourAdminName"]

[chat]
	# enforce-secure-profile=true 时，离线玩家说话会被判「聊天消息验证失败」踢掉，
	# 这里在玩家登录后把聊天解码器换成 unsigned，默认开启
	allowUnsignedChat = true

[debug]
	logEveryAuthAttempt = false
```

自建 Blessing Skin 一般填 `https://你的域名/api/yggdrasil`。可以填多个，按顺序尝试。

## 聊天与 `enforce-secure-profile`

1.19+ 默认 `enforce-secure-profile=true`，要求聊天消息带 Mojang 签名的会话密钥。离线玩家拿不到，
进服后一说话就会被判校验失败踢出去。本模组在玩家登录完成后把聊天解码器换成 `unsigned` 版本，
所以理论上不用改 `server.properties`；但为稳妥起见，仍建议显式设置 `enforce-secure-profile=false`。

## 安全提醒（务必看）

**离线回退本身就是一个身份漏洞**。

- 用 `SEPARATE` 模式时，离线玩家只能拿到 `.名字` 这类身份，冒充正版名字没有意义；
- 用 `OPEN` 模式时，任何知道你名字的人都能以这个名字进来，**只能用在你完全信任内部圈子的服**；
- 无论哪种模式，都建议同时打开 `white-list=true`，或给离线玩家配一个密码登录类模组。

`denyWhenMojangUnreachable` 不要关：Mojang 抽风时把正版玩家放成离线号，
会导致同一个人的玩家数据分裂成两份，事后很难合并。

## 实现说明（给改代码的人）

- `LoginThreadMixin` 拦截 `ServerLoginPacketListenerImpl$1#run()` 里对
  `MinecraftSessionService#hasJoinedServer` 的调用，把它换成三级判定。
  返回非空 `GameProfile` 后，加密/压缩、Forge 握手、进入游戏全部沿用原版流程，
  所以不需要重写整个 login 状态机，也不会和 FML 的登录扩展打架。
- 该 mixin 全部使用 `remap = false`，且只依赖 authlib 的接口方法名（库类不做重映射），
  因此**既不需要 refmap，也不依赖 SRG 名字**——换 Forge 小版本不会因为混淆名变化而崩。
  （踩过的坑：直接 mixin `YggdrasilMinecraftSessionService` 不生效，因为 authlib 由
  `ModuleClassLoader` 加载，不经过 Mixin 的转换层。）
- 后缀是在**返回 GameProfile 之前**改名字，并重新计算离线 UUID，因此改名后是一个全新身份，
  不会碰正版账号的 `playerdata`。
- `ChatCompat` 用反射按**字段类型**查找聊天解码器字段（而不是按名字），避免 SRG 改名问题。

## 自己编译

需要 JDK 17。

```bash
gradle build        # Gradle 8.x + JDK 17
# 产物：build/libs/gcauthgate-1.3.0.jar
```

> 仓库里没有放 gradle wrapper（二进制文件），第一次用可以自己跑一次 `gradle wrapper` 生成。
> `src/main/resources/logo.png` 是二进制图标，未随源码提交，构建时若缺失只是没有图标，不影响功能。

## 已验证

在真实 Forge 服务端（`online-mode=true`）+ 自写协议客户端上实测：

| 场景 | 47.3.20 | 47.4.28 |
| --- | --- | --- |
| 离线号（SEPARATE） | 进服，名字 `.OfflineTester`，UUID 由加点后的名字算出 | 同左（16 字符时 `.SixteenCharsNam`） |
| 离线号（OPEN） | 进服，名字保持 `OfflineTester` | 通过 |
| 皮肤站账号 | 进服，名字 `SkinGuy.`，UUID 来自皮肤站，携带 `textures` 属性 | 同左，通过 |
| 受保护名字 + 离线 | 拒绝（`Failed to verify username`） | 通过 |

## License

MIT
