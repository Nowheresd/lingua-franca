# 更新日志 / Changelog

## v0.0.7-beta — 公开测试版 (Public Beta)

### 中文
**重点更新**
- **Origin Realms 顶部 BossBar 动态贴合胶囊框**：
  - `BossBarOverlay` 解析 `boss_bar_1/2/3.json` 的胶囊底图切字（`U+A201..U+A209`，高 14px、`0x80000000`、两端 1px 圆角切边），按中文译文实际宽度**自动收缩/扩展**每个胶囊并保留原图标、内边距、胶囊间距与整行居中；
  - 彻底解决 2 字短地名（如 `Marketplace → 市场`）左右空荡显大，以及偏长提示（如 `WASD 平移视角`）被防溢出跳过的问题；遇到含未知元素的 BossBar 时自动回退零偏移遮罩模式，绝不错位。
- **彻底修复 tooltip / 拆分节点中的 `X of Y <状态>` 翻译缺陷**：
  - 在 `TooltipTextMixin` 走的 `TextTranslator.translateSequence0(FormattedCharSequence)` 管线接入共用 `matchSplitStockLeft` / `emitMergedStockLeft` 与 `matchSplitPercent` / `emitMergedPercentGroup`；
  - 将库存/进度状态词从 `left`/`remaining` 泛化为 `sold` / `used` / `claimed` / `collected` / `completed` / `unlocked` / `owned` / `found` / `purchased` / `bought` / `earned` / `crafted` / `placed` / `caught` / `mined` / `harvested` / `available` 及独立 `X of Y → X / Y`（如 `36 of 400 left → 剩余 36 / 400`、`367 of 400 sold → 已售出 367 / 400`），保留各段原色，不误吞 `left-click` / `367 of 400 players`。
- **高歧义短词防护与词库全面脱敏刷新**：
  - `TextTranslator.lookup()` 新增 `ISOLATED_SKIP_WORDS` 与非 Wynncraft 独立全大写等级词拦截，防止本机旧缓存里残留的 `left → 左`、`in → 输入`、`and → 和`、`from → 来自` 在样式拆分时复活；
  - 清理 `data/vanilla-zh.tsv` 中语境锁死词条（移除 `Light/Thing/Flow/Fancy/Fast/Current/AFK/Full`，修正 `Combat/Normal/Never/Visibility/Limited`），扩充 `Glossary.COMPOSE_SKIP_WORDS`；
  - 起源领域社区词库升级为 **`originrealms-zh-dict-0.0.7-beta.tsv`（6,116 条唯一词条）**，剔除出站私聊、玩家对话、动态倒计时、语气词、等级词、半英半中残词与过时误译，合入最新宠物/冬季/乐谱/`WASD 平移`/`# of # left/sold`/附魔书/灵魂模板；
  - 加固 `Glossary.compose()`（禁止保留未匹配英文介词/词与属格 `'s`）及 `TranslationEngine` 缓存残词拦截（自动跳过历史 `书 of 护腿`、`灵魂 of 洞穴蜘蛛`、`左键点击 to 查看资料` 等旧脏条目）。
- **本地 UI 汉化包生成脚本版本号同步**：
  - `tools/build_ui_pack.py` 的 `pack.mcmeta` 版本号同步更新为 **`v0.0.7-beta`**（218 张 2× 贴图，对应 Origin Realms 资源包 `5cc9070e`）。

### English
**Highlights**
- **Dynamic Resizing BossBar Capsules (Origin Realms)**:
  - `BossBarOverlay` now parses `boss_bar_1/2/3.json` pill-background glyphs (`U+A201..U+A209`, 14px tall, `0x80000000`, 1px rounded end caps), shrinking or expanding each pill to fit the translated Chinese text while keeping original padding, icons, badges, inter-pill gaps, and horizontal row centering;
  - Eliminates awkward empty padding around short names (`Marketplace → 市场`) and prevents longer labels (`WASD 平移视角`) from being skipped for overflow, with automatic fallback to the zero-offset masked renderer on non-standard bars.
- **Generalized `X of Y <status>` Counter Merge Across Tooltip Sequences**:
  - Connected `matchSplitStockLeft` / `emitMergedStockLeft` and `matchSplitPercent` / `emitMergedPercentGroup` into `TextTranslator.translateSequence0(FormattedCharSequence)` (the `TooltipTextMixin` lane);
  - Generalized status suffixes beyond `left`/`remaining` to cover `sold`, `used`, `claimed`, `collected`, `completed`, `unlocked`, `owned`, `found`, `purchased`/`bought`, `earned`, `crafted`, `placed`, `caught`, `mined`, `harvested`, `available`, and standalone `X of Y → X / Y` (`36 of 400 left → 剩余 36 / 400`, `367 of 400 sold → 已售出 367 / 400`), preserving per-span colors without swallowing `left-click` or `367 of 400 players`.
- **Short-Word Poison Guards & Refreshed Community Dictionary**:
  - Added `ISOLATED_SKIP_WORDS` and non-Wynncraft standalone uppercase rank guards in `TextTranslator.lookup()`; cleaned context-locked entries from `data/vanilla-zh.tsv` and expanded `Glossary.COMPOSE_SKIP_WORDS`;
  - Updated the Origin Realms community dictionary to **`originrealms-zh-dict-0.0.7-beta.tsv` (6,116 unique entries)** — merged latest Pets/Winter/Composer/`WASD 平移`/`# of # left/sold`/Enchanting Books/Mob Souls templates while stripping outbound DMs, player chat, fillers, rank words, half-translated compose artifacts, and outdated mistranslations;
  - Hardened `Glossary.compose()` (rejects unmatched English words and possessive `'s`) and added a stale half-translated artifact guard in `TranslationEngine`.
- **Companion UI Pack Generator**:
  - Bumped `tools/build_ui_pack.py`'s `pack.mcmeta` label to **`v0.0.7-beta`** (218 2× textures synced to Origin Realms pack `5cc9070e`).

---

## v0.0.6-beta — 公开测试版 (Public Beta)

### 中文
**重点更新**
- **同步起源领域（Origin Realms）宠物系统、冬季更新与新弹窗**：
  - `DialogOverlay` 新增支持 **`minecraft:dialogs/pets`**（18 段无影/带影 PUA 文本条）与 **`minecraft:dialogs/kit`**（`label.png`），全面覆盖宠物列表、详情与花生宠物店（`Peanut's Pets`），并接入 `NameGuard.isOnlyName` 防止误翻玩家名；
  - 修复宠物领养确认窗 **`Price` / `价格`** 与 **`You have` / `你有`** 对不齐的问题：对 `dialogs/pets` 中非顶栏、非按钮、无阴影的表单标签改用原起点左对齐，与下方红宝石框精准齐边；顶栏、可用/禁用按钮与宠物卡片仍保持居中；
  - 新增 50+ 条起源领域专属词条与提示词术语（`坎卜斯 / 圣诞老人亚瑟 / DJ 邓肯 / 花生宠物店 / 凛冬守望者 / 冰霜天马 / 圣诞铃铛 / 宠物窝 / 玩具火车 / 熔渣洞穴` 及各宠物物种译名）。
- **乐谱作曲台（`DialogOverlay`）新增控件适配与提示修复**：
  - 支持动态匹配 **`Vol <数值>` → `音量 <数值>`**、**`Fade <数值>` → `淡出 <数值>`**（兼容 `s`/`b`/`%`）；
  - 新增 **`Fade` → 淡出**、**`Fade Off` / `No Fade` → 无淡出**、**`Fade In` → 淡入**、**`Cancel Fade` → 取消淡出**、**`Pick End` → 点选终点** 与新乐器 **`Jingle Bell` → 圣诞铃铛**；单独出现的 `Medium` 默认译为 **`中`**（仅在 `Tempo` 下译 `中速`）；
  - 补充并去重乐谱悬停与帮助说明词条（`1 note, muted → 1 个音符，已静音`、`Double-click to mute → 双击以静音`、`Fade` 操作说明分句等）。
- **彻底修复 `70 / 400 LEFT` 误译为 `70 / 400左手` 的跨节点缺陷**：
  - 在 `TextTranslator` 跨子节点合并管线新增 `matchSplitStockLeft` / `emitMergedStockLeft`，无论服务器把 `70 / 400 LEFT` 拆成 `2 / 3 / 4` 个样式子节点还是 `§` 分段，均合并为 **`剩余 70 / 400`**（保留各自原色，不误吞 `left side` / `left-click`），并补齐 `# / # left`、`#/# left`、`# left` 零消耗词库模板；
  - 将 `left`、`right`、`down`、`back`、`full`、`fast`、`fancy`、`hard`、`sent`、`done`、`none`、`auto` 加入 `Glossary.COMPOSE_SKIP_WORDS` 禁止拆词硬拼，同时从 `data/vanilla-zh.tsv` 移除纯原版主手设置项 `Left → 左手` 与 `Right → 右手`。
- **本地 UI 汉化生成脚本（`tools/build_ui_pack.py`）同步最新贴图**：
  - 同步衣橱主页底部 `Redeem / Withdraw`（**兑换 / 提取**）双按钮与公开领域顶栏右移 `?` 按钮，新增自动镜像同步全部 **26 张 `raised_fonts` 铁砧搜索变体**（保留透明输入框挖空区域）；
  - 新增 `pets/detail.png`（9 个操作按钮）、`preview_disc/background.png`（**乐器**）、`boss_bar/krampus_title.png`（**坎卜斯**），并补充起源领域全部自定义生物群系与 `santa_arthur.laugh` 字幕（总计 **218 张** 2× 贴图）。

### English
**Highlights**
- **Origin Realms Pets Update, Winter Content & New Dialog Fonts**:
  - Extended `DialogOverlay` to decode **`minecraft:dialogs/pets`** (18 plain/shadow PUA text strips) and **`minecraft:dialogs/kit`** (`label.png`), covering pet lists, details, and Peanut's Pets with `NameGuard.isOnlyName` protection;
  - Fixed horizontal alignment drift in the pet adoption dialog (`Price → 价格` vs `You have → 你有`): left-align non-shadow form labels on non-header/non-button `dialogs/pets` rows flush with the ruby boxes below while keeping titles, buttons, and pet cards centered;
  - Added 50+ curated Origin Realms entries & prompt updates (`Krampus`, `Santa Arthur`, `DJ Duncan`, `Peanut's Pets`, `Winter Warden`, `Frozen Pegasus`, `Jingle Bell`, `Scoria Caves`, `Toy Trains`, pet beds & species).
- **Music Sheet Composer Updates & Tooltip Fixes**:
  - Added dynamic matching for **`Vol <n>` → `音量 <n>`** and **`Fade <n>` → `淡出 <n>`** (incl. `s`/`b`/`%`), plus **`Fade`**, **`Fade Off` / `No Fade`**, **`Fade In`**, **`Cancel Fade`**, **`Pick End`**, and **`Jingle Bell` → 圣诞铃铛**; standalone `Medium` now defaults to **`中`** (unless under `Tempo`);
  - Added and deduplicated composer tooltip/help lines (`1 note, muted`, `Double-click to mute`, Fade instructions).
- **Fixed `70 / 400 LEFT → 70 / 400左手` Across Split Style Runs**:
  - Added `matchSplitStockLeft` / `emitMergedStockLeft` inside `TextTranslator`'s cross-sibling merge pipeline so split `<num> / <num> LEFT` and `<num> LEFT` render naturally as **`剩余 70 / 400`** with original per-span colors intact (without matching `left side` / `left-click`), plus `# / # left`, `#/# left`, and `# left` glossary templates;
  - Added 12 ambiguous vanilla option words to `Glossary.COMPOSE_SKIP_WORDS` and removed vanilla-only `options.mainHand.left` (`Left → 左手`) and `options.mainHand.right` (`Right → 右手`) from `data/vanilla-zh.tsv`.
- **Companion UI Pack Generator (`tools/build_ui_pack.py`) Sync**:
  - Synced Wardrobe's split `Redeem / Withdraw` buttons and Public Realms' shifted `?` button; added automatic mirroring for all **26 `raised_fonts` Anvil variants** (preserving transparent input cutouts);
  - Added `pets/detail.png`, `preview_disc/background.png`, `boss_bar/krampus_title.png`, and Origin Realms biome/subtitle `zh_cn.json` entries (218 total 2× textures).

---

## v0.0.5-beta — 公开测试版 (Public Beta)

### 中文
**重点更新**
- **全面修复私聊与频道命令无法出站英文的问题**：
  - 在 `ClientPacketListenerMixin` 中新增 `sendCommand` 拦截（此前仅拦截公屏 `sendChat`），现在所有私聊命令（`/msg`、`/tell`、`/w`、`/whisper`、`/pm`、`/dm`、`/m`、`/t`、`/fmsg`、`/friend msg`、`/mail send` 及带命名空间的 `minecraft:msg`、`essentials:w` 等）与快捷回复（`/r`、`/reply`）均可自动将中文消息体翻成英文发出，并完整保留命令前缀与目标玩家 ID；
  - 同步支持队伍/公会/领域/聊天室/喊话/交易/动作等频道命令（`/p`、`/pc`、`/party chat`、`/g`、`/gc`、`/guild chat`、`/rc`、`/realm chat`、`/chat <频道>`、`/shout`、`/trade`、`/me`、`/say`、`/tm` 等），同时精准放行管理类子命令（如 `/p invite`、`/p rename`、`/g motd`、`/realm name`、`/ah`、`/home` 等），绝不误翻；
  - 新增 Brigadier `SignableCommand` 自动兜底识别：服务器若使用标准 `MessageArgument` 注册其他自定义私聊/频道命令也能自动适配，并保留 MC 26.4 原生消息签名；
  - 公屏出站同步保护开头 `@玩家名` 提及与 `!`/`#` 频道前缀，并自动学习私聊目标 ID 供 `NameGuard` 保护。
- **出站并发排队、防踢清洗与高频零延迟词表增强**：
  - 用有序异步队列（FIFO）替代原有的单 `BUSY` 锁：连续快发多条中文公屏/私聊消息时并行翻译并严格按发送顺序发出，不再出现第二条漏翻成原始中文或 `/r` 抢跑在 `/msg` 之前的问题；
  - 新增单行清洗（过滤换行符、控制字符与 `§` 格式码）、256 字符协议上限截断（按词边界裁剪）与断线连接状态校验，防止长译文或异常字符导致被服务器踢出；
  - 扩充 `OutboundGlossary` 常用私聊/回复短句并支持自动忽略末尾标点（如 `谢谢！`、`在吗？`、`不客气~`），命中即零延迟、零 Token 直发；同步完善起源领域出站术语提示词与设置界面提示。

### English
**Highlights**
- **Fixed Outbound English Translation in Private Messages & Channel Commands**:
  - Hooked `ClientPacketListener.sendCommand` alongside `sendChat` so all private-message commands (`/msg`, `/tell`, `/w`, `/whisper`, `/pm`, `/dm`, `/m`, `/t`, `/fmsg`, `/friend msg`, `/mail send`, plus namespaced forms like `minecraft:msg`) and quick replies (`/r`, `/reply`) now translate Chinese message bodies to English while preserving command prefixes and recipient handles;
  - Added full support for party/guild/realm/chatroom/shout/trade/emote commands (`/p`, `/pc`, `/party chat`, `/g`, `/gc`, `/guild chat`, `/rc`, `/realm chat`, `/chat <channel>`, `/shout`, `/trade`, `/me`, `/say`, `/tm`), while explicitly bypassing management subcommands (`/p invite`, `/p rename`, `/g motd`, `/realm name`, `/ah`, `/home`, etc.);
  - Added Brigadier `SignableCommand` fallback to automatically detect custom server commands using standard `MessageArgument` while keeping MC 26.4 message signing intact;
  - Preserved leading `@player` mentions and `!`/`#` channel sigils in public chat and taught DM targets to `NameGuard`.
- **Ordered Async Queue, Packet Sanitization & Expanded Instant Glossary**:
  - Replaced the single `BUSY` boolean with a FIFO ordered async queue so rapid consecutive messages translate in parallel and send strictly in order (preventing dropped Chinese messages or `/r` overtaking `/msg`);
  - Added outbound payload sanitization (stripping newlines, control chars, and `§` codes), word-aware 256-character protocol cap enforcement, and connection liveness checks before dispatch;
  - Expanded `OutboundGlossary` with common DM/reply phrases and trailing punctuation tolerance for zero-latency, zero-token replies, and refined Origin Realms outbound prompt terms.

---

## v0.0.4-beta — 公开测试版 (Public Beta)

### 中文
**重点更新**
- **跨服玩家用户名保护全面重构（起源领域 + Wynncraft）**：
  - 拦截挂在玩家身上或紧贴玩家头顶的 `TextDisplay` / `ArmorStand` 名牌（彻底修复 `[PLAYER] LlamiLatte → 羊驼拿铁`、`[WC12] 玩家名` 等头顶误翻，且不误伤 NPC/怪物与聊天气泡）；
  - `NameGuard` 同步采集 `mc.level.players()` 世界实体与 Tab 显示名（打通 Wynncraft 假 Tab UUID 盲区），在线/视野人数变动即时刷新；新增驼峰玩家 ID 识别（零误伤英文游戏术语）；
  - 玩家名保护前置到内存/磁盘缓存之前，自动绕过旧缓存误翻；补齐容器预取玩家头颅过滤、聊天 `/msg` 点击事件与发言人自动学习、Tab 玩家行与领域 BossBar 属格保护。
- **起源领域（Origin Realms）专属术语语境升级（376 条专属词条）**：
  - 统一世界观、NPC 与原创生物译名（`Cosmo 外观店 / 0R-Bit / 老獾 / 法布里克 / 套索匪徒 / 怨灵之肋 / 重力矿 / 滑翔云 / 文物博物馆 / 遗物 / 背饰 / 种植箱 / 尖塔 / 连签 / 本月最佳领域 / 炫彩 / 虹彩 / 探险者套装 / 锈蚀之帽`），按服隔离不串味；
  - 区分抽奖主题 `Crate`（补给箱，35 款主题箱与 UI 贴图完全对齐）与木箱/果蔬箱家具（`带框木箱 / 加固木箱 / 辣椒箱 / 玉米箱`）、商店 `Bundle`（礼包）与植物捆（`茎秆捆 / 干竹捆`）、武器 `Skin`（`繁花弓皮肤` 等）；
  - 同步适配起源领域 `2026-12-12` 更新：洒水器/种植箱方块悬浮提示（`缺水 / 灌溉 7x7 区域 / 生长进度：/ 加满`）与 4 把新文物重锤（`日曜恩典重锤 / 高堡重锤 / 粗制重锤 / 导雷重锤 / 沉重核心`）；
  - 根源修复 `Glossary.compose()` 用 `No / Old / On / Off` 等短 UI 词硬拼导致 `No Water → 否水`、`Old Bone → 旧版骨头` 的问题，并修复 `TextTranslator.translateSequence0` 对已含中文样式段漏过 `TermFix` 纠偏的问题。
- **乐谱作曲台（`DialogOverlay`）深度优化**：
  - 作曲台改用严格白名单，完整保留架子鼓鼓件名（`Splash / Crash / Hi-Hat / F. Tom / R. Tom / Snare / Kick`）、音高与采样名原英文；
  - 按上方控件标题自动区分 `Medium`：`音符长度` 下译 **`中`**（`极短 / 短 / 中 / 长`），`速度` 下译 **`中速`**（`慢速 / 中速 / 快速`），并补齐麦克风音域切换（`Range: Low/High → 音域：低/高`）及已署名乐谱控件（`Signed by → 署名：`、`Report → 举报`）；
  - 支持动态标点按钮（`Confirm? → 确认？`、`Playing... → 播放中…`），并修正乐谱悬停提示（`Notes: #/# → 音符：#/#`、`# notes → # 个音符`、`Copy Notes → 复制音符`）。
- **界面排版与本地 UI 汉化生成脚本同步**：
  - 修复拍卖行「我的拍卖」弹窗标题居中对齐；
  - `tools/build_ui_pack.py` 扩展至 189 张 2× 贴图（同步 `2026-12-12` 官方菜单格底色更新、新增行内多色排版与 `custom_ui/toasts.png` 全部 6 条系统弹窗贴图汉化、修复商店顶栏居中与「传送点」统一，并移除 45 张内联小徽章贴图还原清晰原版像素标签）。

### English
**Highlights**
- **Cross-Server Player Username Protection Overhaul (Origin Realms & Wynncraft)**:
  - Skip and learn player-attached overhead `TextDisplay` / `ArmorStand` nametags (fixing `[PLAYER] LlamiLatte` and Wynncraft `[WC12]` player tags without affecting NPCs, mobs, or chat bubbles);
  - Expanded `NameGuard` to scan loaded `mc.level.players()` entities and Tab display names (bridging Wynncraft's fake-UUID Tab grid), with instant refresh on player-count changes and zero-false-positive CamelCase handle detection;
  - Checked player-name guards *before* memory/disk cache lookups so previously poisoned cache entries are bypassed automatically, plus player-head filtering in `prefetchContainer`, chat `/msg` `ClickEvent` & speaker learning, Tab player-row protection, and BossBar possessive owner learning.
- **Origin Realms Dedicated Terminology & 2026-12-12 Content Sync (376 Curated Entries)**:
  - Unified Origin Realms lore, NPC, mob, and gameplay terminology (`Adventurer Outfit → 探险者套装`, `Rusty's Hat → 锈蚀之帽`, etc.) with strict per-server isolation from Wynncraft;
  - Distinguished cosmetic Crates vs wooden/produce furniture crates, store Bundles vs plant bundles, and weapon Skins; aligned all 35 themed crate names;
  - Added full support for newly enabled Sprinkler & Planter Box block tooltips (`No Water → 缺水`, `Waters a 7x7 area → 灌溉 7x7 区域`, `Growth:`, `refill`) and the new Artifact Maces (`Sun's Grace / Highblock / Crude / Conductor Mace`, `Heavy Core`);
  - Fixed `Glossary.compose()` root cause that stitched short GUI words (`No`, `Old`, `On`, `Off`, etc.) into broken compounds like `No Water → 否水` and `Old Bone → 旧版骨头`, and applied `TermFix` to already-CJK styled runs in `TextTranslator.translateSequence0`.
- **Music Sheet Composer (`DialogOverlay`) Fixes**:
  - Switched composer PUA spans to a strict whitelist so drum-part labels (`Splash`, `Crash`, `Hi-Hat`, `F. Tom`, `R. Tom`, `Snare`, `Kick`), notes, and sample names stay crisp in English;
  - Context-aware `Medium` translation (`中` under `Note Length` alongside `Quick → 极短`, vs `中速` under `Tempo`), plus Microphone `Range: Low/High`, signed sheet `Signed by` / `Report`, dynamic punctuated buttons (`Confirm? → 确认？`), and fixed music-sheet tooltip terms (`Notes: #/#`, `# notes`, `Copy Notes`).
- **UI Alignment & Local Companion Pack Generator (`tools/build_ui_pack.py`)**:
  - Fixed centered title alignment on Auction House modals (`My Auctions`);
  - Updated `tools/build_ui_pack.py` to 189 full-scale 2× textures synced with Origin Realms' `2026-12-12` opaque slot update, added inline multi-color spans and 2× Chinese translation for all 6 notification banners in `custom_ui/toasts.png`, fixed topbar centering, unified `Homes → 传送点`, and removed 45 downscaled inline pixel-art badges so native English tags stay crisp.

---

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
