> **Public Beta `v0.0.2-beta`** · Minecraft **26.3** (Fabric Loader ≥ 0.20.1) · Java **25+**

## 🇨🇳 更新说明（简体中文）

**Beta｜本地优先的服务器实时汉化：译文自动缓存复用，支持自定义词库导入，让外服如原生般顺滑。**

### 本次更新
- **本地优先，不浪费 Token**：已翻译文本自动按服存本地，后续直接读取零消耗；**不填 API Key 也能导入词库离线使用**（聊天栏翻译可在设置里单独开关）。
- **自定义词条优先 & 热重载**：手动导入/修改的词条优先于内置词表；点 **「重新加载词表」** 即可从磁盘重载本地 `.tsv`，无需重启。
- **小白友好词库导入 / 导出**：按 **J** 打开设置，支持**直接拖入 `.tsv` / `.csv` / `.txt` 文件导入**（兼容 UTF-8 / GBK，保留原文件）；导出自动打开文件夹并跳过私人出站聊天（`out:`）；修复旧版设置页文字透明与导入未落盘问题。
- **起源领域（Origin Realms）适配与修复**：
  - 支持浮空 2× 方块提示、容器侧栏（修复弹窗遮挡）、BossBar 零偏移覆盖、右上角通知 Toast、乐谱编辑器（`DialogScreen`）；
  - 重做木牌翻译（整牌合并、均衡换行、自适应缩放）；
  - 保护玩家名（含离线好友头颅）、`/命令`、网址、`@提及` 与会员等级名（`VIP`/`PRO`/`MVP`/`ELITE`/`ULTRA`/`MYTHIC`）；
  - 修复商店折扣拆节点错位（`#% off the full outfit` → `整套购买减免#%`），统一衣橱提示（`按 Shift 退出衣橱`、`左键点击打开目录`）与常用术语。
- **性能与代码质量**：预编译高频正则、消除 `TermFix` / `Glossary` 冗余 `toLowerCase` 与并发读隐患、减少词表命中锁竞争与多余落盘、修复批量预取重复请求与在途泄漏、清理每帧调试日志并修复 26.3 `J` 键界面检测。

### 下载文件
| 文件 | 说明 |
|---|---|
| `lingua-franca-0.0.2-beta.jar` | 模组本体，放入 `.minecraft/mods/`（请先删除旧版 jar） |
| `originrealms-zh-dict-0.0.2-beta.tsv` | **起源领域（Origin Realms）社区词库**（5,935 条唯一词条，已脱敏剔除私人/玩家聊天） |

### 3 步快速使用
1. 将 `lingua-franca-0.0.2-beta.jar` 放入 `mods/` 后启动 Minecraft 26.3。
2. 进入服务器，按 **J** 打开设置，**直接把 `originrealms-zh-dict-0.0.2-beta.tsv` 拖进游戏窗口**即可生效（零成本）。
3. *(可选)* 如需自动补翻新内容/聊天，在 `config/lingua-franca.json` 中填入 DeepSeek（或 OpenAI 兼容）`apiKey` 并重启。详细小白指南见 [docs/教程.md](https://github.com/Nowheresd/lingua-franca/blob/main/docs/%E6%95%99%E7%A8%8B.md)。

---

## 🇺🇸 Release Notes (English)

**Local-first real-time English-to-Chinese Fabric client translation mod for Minecraft 26.3.**

### What's New
- **Local-First & Zero Wasted Tokens**: Translations are cached per server and served locally afterwards. Works **completely offline without an API key** using imported dictionaries (chat translation can be toggled off anytime).
- **Custom Overrides & Hot Reload**: User-imported / hand-edited entries override built-in glossaries. The **Reload** button reloads edited `.tsv` files straight from disk without restarting.
- **Easier Dictionary Import / Export**: Press **J** and **drag-and-drop `.tsv` / `.csv` / `.txt` files** into the game window (UTF-8 / GBK auto-detection, preserves original files). Export auto-opens the folder and excludes private outbound chat (`out:`). Fixed invisible MC 26.3 config text and missing disk flush after import.
- **Origin Realms Support & Fixes**: Added 2× floating tooltip, modal z-layer slicing, BossBar & toast overlays, Music Sheet composer translation, overhauled full-sign layout translation, rank tier (`VIP`–`MYTHIC`) & offline player-head name protection, and fixed split number + `%` components (e.g. `15% off the full outfit`).
- **Performance & Reliability**: Precompiled hot-path regexes, eliminated redundant `toLowerCase` allocations, made `Glossary` thread-safe, removed unnecessary locking/disk writes on glossary hits, fixed duplicate batch requests and inflight leaks, removed leftover per-frame debug probes, and updated `KeyOpenMixin` for MC 26.3.

### Assets
- **`lingua-franca-0.0.2-beta.jar`** — Place in `.minecraft/mods/` (remove older versions first).
- **`originrealms-zh-dict-0.0.2-beta.tsv`** — Sanitized Origin Realms community dictionary (5,935 unique entries, private & player chat removed). Drag and drop into the **J** settings screen in-game.

> *Note: Third-party copyrighted server UI textures are not included in this release.*
