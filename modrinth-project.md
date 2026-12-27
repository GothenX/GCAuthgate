# Modrinth 发布资料（GCAuthgate）

## 项目基本信息

| 字段 | 值 |
| --- | --- |
| Project name | GCAuthgate |
| Slug | gcauthgate |
| Summary（≤256 字符） | 让正版、皮肤站（LittleSkin 等 Yggdrasil 外置登录）和离线玩家同时进一台 online-mode=true 的 Forge 服务器，身份互不串号。 |
| Project type | Mod |
| License | MIT |
| Source / Issues / Wiki | https://github.com/GothenX/GCAuthgate |
| Client side | Unsupported（要求客户端不装） |
| Server side | Required |

分类建议：`utility`、`management`（管理/工具类）
Loader：Forge　Game version：1.20.1

## 版本信息

| 字段 | 值 |
| --- | --- |
| 文件名 | GCAuthgate-1.4.0-forge-1.20.1.jar |
| Version number | 1.4.0 |
| Version title | 1.4.0 — 安全加固（并发探测 / 身份校验 / 存档兼容） |
| Release channel | Release |
| Loaders | Forge |
| Game versions | 1.20.1 |

## 项目正文（英文，Modrinth 主页面用）

GCAuthgate lets a single **online-mode=true** Forge server accept three kinds of
players at the same time:

1. **Premium** – verified against Mojang `sessionserver` as usual.
2. **Yggdrasil / skin site** – LittleSkin, Blessing Skin or any authlib-injector
   compatible server. The `textures` property is passed through, so skins work
   without any client mod.
3. **Offline** – fallback, with `OfflinePlayer:<name>` UUIDs identical to a
   normal offline server.

If all three fail, vanilla behaviour is preserved and the player still sees
`Failed to verify username`.

### Why not just turn online-mode off?

Because then premium UUIDs disappear and every admin command, whitelist entry
and player-data folder keyed on real UUIDs breaks. GCAuthgate keeps premium
accounts untouched and only decorates the non-premium ones.

### Identity separation

`login.mode = SEPARATE` (default) marks non-premium identities:

* offline player `Steve` → `.Steve`
* skin-site player `Steve` → `Steve.`

The name is shortened to 16 characters, and the decorated name is a completely
different identity both by name and by UUID, so an offline player can never
inherit a premium account's data — even when the names collide.

`login.mode = OPEN` instead lets offline players keep their exact name, which is
convenient for private testing servers but means anyone can use anyone's name
while that person is offline. `protectedNames` always blocks offline logins for
the names you list, so your admins cannot be impersonated.

### Chat

`enforce-secure-profile=true` normally kicks offline players as soon as they
talk. GCAuthgate swaps the connection's chat decoder for an unsigned one after
login, so they can chat normally. Setting `enforce-secure-profile=false` is
still recommended.

### Server modes (fresh / legacy)

`config/gcauthgate/config.json` -> `mode.value`:

* `fresh` (A, default) — the mod is installed on a brand-new server.
* `legacy` (B) — the mod is added to a server that already has players. On a
  player's first join, their old `playerdata` / `stats` / `advancements` are
  **copied** from the old UUID to the new one; the old files are left untouched,
  so you can always roll back. Matching is by the `Name` field inside the old
  `.dat`, case-insensitive, and each identity is migrated at most once.

### Skins

Since 1.20.1 the client hard-codes `requireSecure=true` in `SkinManager`: authlib
only accepts textures properties **signed by Mojang**, and `TextureUrlChecker`
only allows `*.minecraft.net` / `*.mojang.com` texture URLs. Anything else is
discarded and the client falls back to the default skin — except for the local
account itself, which is why skin-site skins used to be "visible only to me".

GCAuthgate handles both halves:

* server side — the site's `textures` property is forwarded to the `ServerPlayer`
  byte-for-byte, signature included;
* client side (install the same jar) — a `SkinManager` hook decodes the property
  locally instead of asking the session service, skipping the signature and
  domain checks (http/https only). Premium skins take the same path and look
  exactly as before.

With both ends installed, third-party skins are visible to everyone. Without the
client half nothing breaks — it just falls back to default skins. Launchers that
already ship authlib-injector (LittleSkin's own launcher) don't need the client
jar.

### Configuration

`config/gcauthgate/config.json`

```json
{
  "mode": { "value": "fresh" },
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
    "protectedNames": ["YourAdminName"],
    "uuidMode": "VANILLA",
    "skinLookupForOffline": true
  },
  "auth": {
    "timeoutMs": 4000,
    "totalTimeoutMs": 6000,
    "attemptsPerMinute": 20
  },
  "chat": { "allowUnsignedChat": true },
  "client": { "acceptThirdPartySkins": true },
  "debug": { "logEveryAuthAttempt": false }
}
```


Keep `denyWhenMojangUnreachable = true`: if Mojang is down and premium players
are treated as offline, their data silently splits into two accounts.

### 1.4.0 — what changed

A hardening pass driven by a public code review:

* skin-site results must pass three checks before being trusted — returned name must match the
  requested one, the api root must be https, and its UUID must not belong to an OP
  (`useSiteUuidDirectly = false` additionally namespaces UUIDs per skin site)
* long names that get cut to 16 chars now carry a deterministic short hash, so two different
  players can never collapse into one identity
* offline UUIDs are decoupled from the display prefix (`offline.uuidMode`, `VANILLA` by default),
  so editing `offlineNamePrefix` no longer reshuffles every offline player's data
* decisions are tri-state: an explicit denial now returns immediately instead of falling through
  to a second vanilla lookup (which also silently bypassed `allowOfflineLogin = false`)
* the three sources are probed in parallel under one `auth.totalTimeoutMs` budget, with a per-IP
  `auth.attemptsPerMinute` cap
* unsigned chat is only enabled for offline / skin-site players; premium players keep their
  signed chat chain
* config failures now fail closed and log an error instead of silently relaxing the gate
* a `MixinConfigPlugin` keeps the jar inert on clients

### Requirements

* Minecraft 1.20.1, **any Forge build for 1.20.1** (the mods.toml dependency is `*`, no version gate)
* Java 17
* Server side only — do **not** install it on clients
* `online-mode=true` is required, otherwise the mod is bypassed entirely
* No need for `authlib-injector` on the server; it can coexist if you already use it

### Tested

Real dedicated servers on Forge 47.3.20 and 47.4.28, driven by a hand-written
protocol client: offline login (`.OfflineTester`), offline login in OPEN mode,
skin-site login (`SkinGuy.` with the site's UUID and textures property), and
protected-name rejection.

---

## 中文正文（可作为中文说明书，或放在 GitHub README）

让正版、皮肤站、离线三种玩家同处一台 `online-mode=true` 的 Forge 服务器。

- 正版：走 Mojang sessionserver
- 皮肤站：LittleSkin / Blessing Skin 等，皮肤属性原样下发
- 离线：`OfflinePlayer:` UUID，与离线服一致

`SEPARATE`（默认）下离线玩家为 `.Steve`、皮肤站玩家为 `Steve.`，名字与 UUID
都与正版彻底分开，不会串号；`OPEN` 下离线玩家保持原名，适合内部测试服。
配合 `protectedNames` 可保证管理员名字无法被离线顶号。