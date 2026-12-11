# 更新日志 / Changelog

## v0.0.3-beta — 公开测试版 (Public Beta)

### 中文
**重点更新**
- **支持 Minecraft 26.4**：完整适配 MC **26.4**（`FormattedText.visitUnbounded`、`TextureResources` / `ExternalTextureProvider` 大字形无泄漏释放、`Screen.extractRenderState` 与 5 处 HUD/容器 Mixin 签名变更），同步升级资源包格式兼容上限。
- **Wynncraft 对话框与全局架构重做**：
  - 全新零偏移原版打字机对话框管线：完整保留彩色高亮（`<c1>` 标记）、逐字节奏与服务器说话音效同步，底部按键提示（`[SHIFT] 继续` / `[SHIFT] 确认 / [SCROLL] 切换选项` / `[SHIFT] 按住潜行键下马`）居中对齐；
  - 阵亡横幅（`YOU DIED` → 红骷髅 + **你已阵亡** + 分割线）与通用主/副标题翻译；
  - BossBar、Tab 列表、计分板侧栏、实体名牌与浮空字全面收口至**纯渲染层翻译**，不篡改客户端实体/HUD 原始数据，与 Wynntils 等辅助模组无缝兼容。
- **分服专属翻译语境 & 术语隔离（起源领域 / Wynncraft / 通用服）**：
  - 新增**起源领域（Origin Realms）专属单条/批量/出站翻译提示词与词库**，统一 `起源领域 / 起源群岛 / 领域 / 传送点 / 红宝石 / OR币 / 獾币 / 炫彩代币 / 动作 / 毛绒玩偶 / Cosmo` 等译名；
  - `orqol-zh.tsv` 与 `TermFix` 按服务器完全隔离，杜绝起源领域术语与 Wynncraft 奇幻 RPG 译名（如 `Mythic 神话`）互相串味。
- **翻译缺陷与性能修复**：
  - 修复多行浮空字与多段 Tooltip 出现“半英半中”后被 `ResultCache` / `SEQ_CACHE` 永久冻死的问题，改为译文版本号（`revision`）驱动零延迟自动补全，并补齐多人服浮空字 `onSyncedDataUpdated` 批量预取；
  - 修复模板键把 `{{0}}` 占位符内数字错改写成 `{{#}}` 的缺陷；
  - 修复缓存脏键正则误删 `4s / 4m / 4h / 4d / 4x / 4k / 4th` 等合法词条的问题，并新增后台读盘完成自动刷新渲染缓存；
  - 修复起源领域聊天可点击玩家名被误跳过导致前导冒号残留的问题；
  - 优化 `NameGuard` 玩家名快照预计算（O(1) 查询、大幅降低高人数服内存分配），复用 `Gson` 单例、批量分组部分失败不丢弃已付 token 结果，并清理残留 `System.out` 调试输出。

### English
**Highlights**
- **Minecraft 26.4 Support**: Migrated to MC **26.4** (`FormattedText.visitUnbounded`, `TextureResources` / `ExternalTextureProvider` leak-free large glyph allocation, `Screen.extractRenderState`, and 5 updated HUD/container Mixin signatures), with updated companion pack format support.
- **Wynncraft Dialogue & Render-Layer Architecture Overhaul**:
  - Rebuilt zero-drift typewriter dialogue pipeline with preserved inline colors, typing-audio cadence sync, and centered keybind prompts (`[SHIFT]` / `[SCROLL]`);
  - Added Wynncraft death screen banner (`YOU DIED` → **你已阵亡**) and general Title/Subtitle translation;
  - Migrated BossBar, Tab list, scoreboard sidebar, entity nametags, and `TextDisplay` holograms to **render-layer-only** translation for full compatibility with Wynntils and other HUD mods.
- **Per-Server Translation Context Profiles (Origin Realms / Wynncraft / Default)**:
  - Added dedicated Origin Realms single, batch, and outbound chat prompts & curated terminology;
  - Isolated `orqol-zh.tsv` and `TermFix` rules per server profile to prevent cross-server term contamination (e.g. protecting Wynncraft `Mythic` item rarity from rank-tier overrides).
- **Bug Fixes & Performance**:
  - Fixed multi-line holograms and multi-span tooltips permanently freezing in a half-translated state in `ResultCache` / `SEQ_CACHE` using revision-driven instant refresh, plus multiplayer `TextDisplay` `onSyncedDataUpdated` prefetch;
  - Fixed numeric template generator corrupting `{{0}}` placeholders into `{{#}}`;
  - Fixed `TranslationCache` false-positive key pruning on legitimate units (`4s`, `4x`, `4k`, `4th`, etc.) and added async disk-load cache invalidation;
  - Fixed Origin Realms clickable chat usernames being dropped (leaving orphan leading colons);
  - Precomputed O(1) lowercase player-name snapshots in `NameGuard`, reused a static `Gson` instance, preserved partial batch chunks on failure, and replaced remaining stdout debug prints with SLF4J logging.

---

## v0.0.2-beta — 公开测试版 (Public Beta)

### 中文
**重点更新**
- **本地优先 & 零浪费 Token**：译文自动落盘分服缓存，已翻译内容全部本地直出；支持**不填 API Key 纯导入词库离线使用**。
- **用户词条最高优先级 & 磁盘热重载**：手动导入或修改的词条优先于内置词表；点击「重新加载词表」会直接从磁盘重载本地词表与缓存文件，改完 `.tsv` 无需重启。
- **小白友好词库导入 / 导出**：
  - 设置页（按 **J**）支持**直接把 `.tsv` / `.csv` / `.txt` 文件拖进游戏窗口导入**（不移动原文件）；
  - 导出自动打开文件夹、生成易读文件名，并**自动排除私人出站聊天记录（`out:`）**；
  - 支持 UTF-8 BOM、注释/表头跳过与 Windows `GB18030` 编码自动回退；导入后显示新增/更新/重复/跳过明细，从 `import/` 导入的文件自动归档至 `import/已导入/`。
  - 修复设置页标题/状态文字在 MC 26.3 下因 6 位 RGB 透明不可见，以及旧版导入未落盘重启丢失的问题。
- **起源领域（Origin Realms）深度适配**：
  - 浮空 2× 方块提示、容器侧栏与弹窗 Z 轴分层遮挡修复、顶部 BossBar 零偏移覆盖、右上角通知 Toast、乐谱编辑器（`DialogScreen`）翻译；
  - **木牌翻译重做**：整牌语义合并、防首帧英文缓存锁死、中文均衡换行与超长自适应缩放；
  - 保护会员等级名（`VIP`/`PRO`/`MVP`/`ELITE`/`ULTRA`/`MYTHIC`）、离线好友头颅玩家名、命令/网址/`@提及`，并修复 `NameGuard` 误学 `settings`/`toggle` 的问题；
  - 修复商店折扣拆节点导致 `15整套服装减免%` 错位问题（现支持任意 `#% off the full outfit → 整套购买减免#%`），统一衣橱提示与术语（`按 Shift 退出衣橱`、`左键点击打开目录`、`炫彩`、`天境`、`传送点`、`OR币`）。
- **性能与代码质量优化**：
  - 预编译高频正则，消除 `TermFix` 每次缓存命中 29 次 `toLowerCase`、`Glossary.compose` 嵌套 `toLowerCase` 与并发读隐患；
  - 消除渲染线程词表命中时的无谓锁竞争与 10 秒全量落盘；
  - 修复批量预取（`prefetch`/`translateAll`）重复发请求与 `batchInflight` 泄漏，`translateMany` 优先命中本地词表/模板；
  - 移除每帧残留调试探针，修复 `KeyOpenMixin` 在 MC 26.3 下的界面检测（改用 `mc.gui.screen()` 与仅按下触发）。
- **附带词库**：Release 附带脱敏清洗后的 `originrealms-zh-dict-0.0.2-beta.tsv`（5,935 条唯一词条）。

### English
**Highlights**
- **Local-First & Token-Saving**: All translations are cached per server and served locally with zero API calls afterwards. Works **offline without an API key** once a dictionary is imported.
- **Custom Override & Hot Reload**: User-imported / hand-edited entries override built-in glossaries. The **Reload** button now reloads edited `.tsv` files directly from disk without restarting.
- **Beginner-Friendly Dictionary Import / Export**:
  - Drag-and-drop `.tsv` / `.csv` / `.txt` files straight into the settings screen (**J** key) without moving original files;
  - Auto-opens folders on export or empty import, uses readable filenames, and automatically excludes private outbound chat (`out:`) on export;
  - Handles UTF-8 BOM, headers/comments, `#` numeric templates, and `GB18030` fallback; auto-archives folder imports into `import/已导入/`.
  - Fixed invisible 6-digit RGB text on MC 26.3 config screen and missing disk flush after import.
- **Origin Realms Support & Translation Fixes**:
  - Added floating 2× tooltip overlay, modal z-layer slicing for container notes, zero-offset BossBar & advancement toast overlays, and Music Sheet composer (`DialogScreen`) translation;
  - Overhauled sign translation with whole-sign grouping, balanced CJK wrapping, and adaptive scaling;
  - Preserves uppercase rank tiers (`VIP`/`PRO`/`MVP`/`ELITE`/`ULTRA`/`MYTHIC`), offline friend skull usernames, commands/URLs/`@mentions`; fixed false `settings`/`toggle` name learning;
  - Fixed split number + `%` components (e.g. `15` + `% off the full outfit` → `整套购买减免15%`) and added `#` numeric template matching in server glossaries.
- **Performance & Code Quality**:
  - Precompiled hot-path regexes, eliminated redundant `toLowerCase` allocations in `TermFix` and `Glossary.compose`, made `Glossary` thread-safe with `ConcurrentHashMap`;
  - Removed unnecessary locking/disk writes on glossary hits, fixed duplicate batch requests and `batchInflight` leaks, and made `translateMany` local-first;
  - Removed leftover per-frame debug probes and modernized `KeyOpenMixin` for MC 26.3.
- **Community Dictionary**: Includes sanitized `originrealms-zh-dict-0.0.2-beta.tsv` (5,935 unique entries, player chat stripped).

---

## v0.0.1 — 公开测试版（Beta）

首个公开测试版本。

### 功能
- 聊天、物品名/Lore、悬停提示实时翻译
- 浮空字、木牌、实体名翻译
- 成就、Tab 列表、计分板、Boss 条、动作栏翻译
- Wynncraft NPC 对话翻译（名字 / 正文 / 选项）
- 分服缓存与分服词库，翻译结果本地复用
- 设置界面（J 键打开），可分别开关各模块
- 6 车道请求调度与异步缓存加载
