# Lingua Franca · 译界

> **Public Beta `v0.0.6-beta`** · Minecraft **26.4** (Fabric) · Java **25+** · [中文教程](docs/教程.md) · [更新日志 / Changelog](docs/CHANGELOG.md) · [English](#english-overview)

<p align="center">
  <img src="docs/brand/icon-512.png" alt="Lingua Franca" width="160" />
</p>

**Beta｜本地优先的服务器实时汉化：译文自动缓存复用，支持自定义词库导入，让外服如原生般顺滑。**

---

## 核心特性

- **本地优先，不浪费 Token**：翻译过的文本自动存入本地分服缓存；**下次直接从本地读取，零网络请求、零额度消耗**。
- **不填 API Key 也能用**：支持直接导入社区/好友词库（`.tsv` / `.csv` / `.txt`），**纯本地离线汉化**；仅在遇到词库里没有的新文本或开启实时公屏聊天翻译时才调用 API（聊天翻译可随时一键关闭）。
- **自定义词条即时生效**：用户导入或手动修改的本地词条优先级**高于内置词表**；改完 `.tsv` 点一下「重新加载词表」立刻生效，无需重启。
- **分服语境 & 术语隔离**：内置 **Origin Realms（起源领域）**、**Wynncraft** 与**通用多人服**三档专属翻译提示词与词库，避免跨服串味；同步支持 Wynncraft 原版音画同步打字机对话框、阵亡横幅与纯渲染层兼容（兼容 Wynntils）。
- **全场景覆盖**：聊天（含公屏/私聊 `/msg` `/r` 及队伍/公会/领域频道出站中文→英文）、物品名与 Lore、悬停提示、木牌整牌排版翻译、浮空字（半翻译自动补全不冻死）、主/副标题、成就与右上角通知 Toast、Tab 页眉/页脚、Boss 条、容器侧栏与自定义 HUD、Wynncraft NPC 对话、Origin Realms 乐谱编辑器与宠物系统弹窗（`DialogScreen`）。
- **拖拽导入 / 一键分享**：游戏内按 **J** 打开设置，把词库文件直接**拖进游戏窗口**即可导入；导出词库时自动打开文件夹并**自动过滤私人出站聊天记录**。
- **智能保护**：全链路保护玩家 ID（覆盖骑乘/悬浮头顶名牌、Wynncraft 假 Tab UUID、驼峰/下划线/含数字 ID、离线好友头颅与聊天 `/msg` 点击事件）、命令（`/collect` 等）、网址、`@提及` 与会员等级名（`VIP` / `PRO` / `MVP` / `ELITE` / `ULTRA` / `MYTHIC`），避免误翻。

## 翻译优先级（本地优先）

```text
1. 用户导入 / 手动编辑词条（import / user / custom / manual）  ← 零 Token，最高优先级
2. 内置 & 分服专有词表（含 # 数字模板）                         ← 零 Token
3. 本地持久缓存（历史译文 + 社区词库）                           ← 零 Token
4. # 数字模板复用（如 "You earned # Coins"）                    ← 零 Token
5. 在线翻译 API（仅未命中且已填 apiKey 时触发，译后立即存本地）
```

> 聊天栏翻译在设置界面拥有独立开关（**聊天：开/关**）。若只想零成本玩游戏，可关闭聊天翻译并仅使用导入词库。

## 快速上手（3 分钟）

> 详细图文版小白指南请看 👉 **[docs/教程.md](docs/教程.md)**

1. **安装前置**：Minecraft **26.4** + **Fabric Loader ≥ 0.20.1** + **Java 25+**（建议同时安装对应版本的 Fabric API）。
2. **放入模组**：从 [Releases](https://github.com/Nowheresd/lingua-franca/releases) 下载 `lingua-franca-0.0.6-beta.jar`，放进 `.minecraft/mods/`（如有旧版请先删除）。
3. **导入词库（推荐，零耗额）**：
   - 下载 Release 附带的 `originrealms-zh-dict-0.0.6-beta.tsv`（6,208 条脱敏整理的起源领域词库，含最新宠物/冬季/乐谱术语）；
   - 进入目标服务器后按 **J** 打开设置；
   - **直接把 `.tsv` 文件拖进游戏窗口**，看到右上角提示成功即可生效！
4. **（可选）配置 API Key 自动补翻新内容**：
   - 仅导入词库即可离线汉化绝大多数固定界面与物品；
   - 如需翻译新文本或实时聊天，用记事本打开 `.minecraft/config/lingua-franca.json`，将 `apiKey` 改为你的 DeepSeek Key（支持任意 OpenAI 兼容接口），保存后重启游戏。

## 常用配置（`config/lingua-franca.json`）

| 字段 | 默认值 | 说明 |
|---|---|---|
| `enabled` | `true` | 总开关 |
| `apiKey` | `""` | 翻译 API Key（留空则纯本地词库模式，不消耗额度） |
| `baseUrl` / `model` | DeepSeek / `deepseek-chat` | 接口地址与模型（支持 OpenAI 兼容服务） |
| `translateChat` | `true` | 聊天栏实时翻译（关闭可进一步节省 Token） |
| `translateOutbound` | `true` | 出站聊天翻译（支持公屏、私聊 `/msg` `/r` 及队伍/公会/领域频道） |
| `translateTooltip` / `translateItemName` / `translateItemLore` | `true` | 物品名、Lore 与悬停提示 |
| `translateSigns` / `translateTextDisplay` / `translateAdvancements` | `true` | 木牌、浮空字与成就/通知 Toast |
| `useDefaultFontForChinese` | `true` | 中文使用默认字体（防止自定义字体缺字方块） |
| `maxCache` | `200000` | 单服本地缓存上限 |

## 从源码构建

```powershell
# Windows，需要 JDK 25+，请先在 build-mod.ps1 顶部核对 MC 26.4 与 JDK 路径
powershell -ExecutionPolicy Bypass -File .\build-mod.ps1
# 输出：dist\lingua-franca-0.0.6-beta.jar
```

---

## English Overview

**Lingua Franca** (`v0.0.6-beta`) is a **local-first, real-time English-to-Chinese Fabric client translation mod** for **Minecraft 26.4** (Java 25+).

- **Local-First & Token-Saving**: Every translated line is saved to a per-server local cache (`config/cache/translations-<scope>.tsv`) and served locally afterwards with **zero API calls**.
- **Works Offline with Dictionaries**: Leave `apiKey` empty and drag-and-drop any `.tsv` / `.csv` / `.txt` dictionary (such as the bundled **Origin Realms** 6,208-entry community pack in Releases) straight into the in-game settings screen (**J** key).
- **Per-Server Context Profiles**: Dedicated translation prompts and isolated glossaries for **Origin Realms**, **Wynncraft**, and generic multiplayer servers, plus render-layer-only HUD/entity translation compatible with Wynntils.
- **Custom Overrides & Hot Reload**: User-imported or hand-edited entries take priority over built-in glossaries. Click **重新加载词表 (Reload)** to reload edited `.tsv` files from disk without restarting.
- **Broad Coverage**: Chat (optional toggle, plus outbound Chinese→English for public chat, `/msg`/`/r` DMs, and party/guild/realm channels), item names & lore, tooltips, full-sign layout translation, text displays (with automatic partial-translation refresh), titles/subtitles, advancements & custom toasts, Tab header/footer, BossBar overlays, container notes, Wynncraft audio-synced typewriter NPC dialogues & death banner, and Origin Realms' Music Sheet composer & Pets dialogs.
- **Smart Protection**: Preserves player names (including offline friend skulls), `/commands`, URLs, `@mentions`, and uppercase rank tiers (`VIP`/`PRO`/`MVP`/`ELITE`/`ULTRA`/`MYTHIC`).

> Note: Copyrighted third-party server textures are **not** distributed in this repository or Releases.

## 鸣谢与许可 / License

- 词表与社区词库仅用于客户端本地显示翻译；
- 对话框渲染参考了社区 **Translate All in One** 的公开思路；
- Licensed under the **MIT License** — see [LICENSE](LICENSE).
