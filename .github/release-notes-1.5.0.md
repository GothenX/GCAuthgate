## GCAuthgate 1.5.0 · NeoForge 26.1.2

让**正版、皮肤站（LittleSkin 等 Yggdrasil 外置登录）、离线**三类玩家同时进入一台 `online-mode=true` 的 NeoForge 服务器，身份互不串号。

1.5.0 是把 1.4.0 移植到 **Minecraft 26.1.2 / NeoForge 26.1.2 / Java 25** 的版本。判定逻辑与 1.4.0 逐行一致，改的全部是「登录入口」和「档案对象」这两层平台差异。

### 为什么不是换个包名就能跑

- **authlib 7 改了这次校验的签名**：`hasJoinedServer(GameProfile, String, InetAddress) → GameProfile`
  变成 `hasJoinedServer(String 玩家名, String serverHash, InetAddress) → ProfileResult`。
  玩家名改由第一个参数直接传入，返回值多包了一层 `ProfileResult`（record，还带 `actions`），放行时要自己 `new ProfileResult(profile)` 包回去。
- **`GameProfile` 变成不可变 record**：`properties()` 返回的 `PropertyMap` 内部固定用 `ImmutableMultimap.copyOf(...)`，
  `put` / `putAll` 会直接抛 `UnsupportedOperationException`。现在先把属性攒进 `HashMultimap`，再 `new GameProfile(id, name, new PropertyMap(multimap))` 一次性构造。
- **配置换到 `ModConfigSpec`**：`ModContainer#registerConfig(Type, IConfigSpec, 文件名)`；
  配置文件仍是 `config/gcauthgate-common.toml`，**键名一个没变，旧配置可以直接拷过来用**。
- **事件总线**：`@EventBusSubscriber(modid = ...)` 取代 `@Mod.EventBusSubscriber(bus = FORGE)`。
- **聊天**：`SignedMessageChain.Decoder.unsigned(uuid)` 多了个 `BooleanSupplier`（原版传 `server::enforceSecureProfile`），非正版玩家这里传 `() -> false`。
- **26.x 起 Minecraft 运行时就是官方名**（不再混淆 / 不再 SRG），mixin 全部 `remap = false`，不需要 refmap。
- **重复登录不再自己拦**：原版 `verifyLoginAndFinishConnectionSetup` 会用 `disconnectAllPlayersWithProfile(uuid)` 自动顶号。

### 安装

1. 把 `gcauthgate-1.5.0.jar` 放进服务端 `mods/`（NeoForge 26.1.2.99+）
2. `server.properties` 保持 `online-mode=true`
3. 启动一次生成 `config/gcauthgate-common.toml`，按需修改后重启

### 要求

Minecraft 26.1.2 · NeoForge 26.1.2.99 及以上 · Java 25 · **仅服务端**安装

### 说明

jar 由本仓库的 GitHub Actions 在 Ubuntu + Temurin 25 上用 ModDevGradle 对着真实的 NeoForge 26.1.2 编译产出。
改动清单与实现细节见 [README](https://github.com/GothenX/GCAuthgate#readme)。
