# Lingua Franca · 让外服说中文

**Beta｜本地优先的服务器实时汉化：译文自动缓存复用，支持自定义词库导入，让外服如原生般顺滑。**

> 当前版本：**Public Beta `v0.0.3-beta`** · Minecraft **26.4** (Fabric) · Java **25+**

## 亮点
- 🧠 **本地优先，不浪费 Token**：翻过一次自动存本地分服缓存，后续零消耗直出；**不填 API Key 也能导入词库离线使用**
- 📂 **拖拽导入 / 一键导出**：按 **J** 打开设置，把 `.tsv` / `.csv` / `.txt` 直接拖进游戏窗口即可；支持用户词条覆盖与磁盘热重载
- 🌐 **全场景覆盖**：聊天（可单独关闭）、物品名/Lore、悬停提示、木牌整牌排版、浮空字、成就/通知 Toast、Tab/BossBar、容器侧栏、Wynncraft NPC 对话、Origin Realms 乐谱编辑器
- 🛡️ **智能保护**：保留玩家名（含离线好友头颅）、`/命令`、网址、`@提及` 与会员等级名（`VIP`/`PRO`/`MVP`/`ELITE`/`ULTRA`/`MYTHIC`）

## 快速安装
1. 安装 **Fabric Loader ≥ 0.20.1**（Minecraft **26.4**，Java **25+**）
2. 将 `lingua-franca-0.0.3-beta.jar` 放入 `mods/` 文件夹
3. 进服按 **J** 打开设置：直接拖入词库文件即可离线生效；如需自动补翻新文本，在 `config/lingua-franca.json` 中填写 API Key（默认兼容 DeepSeek / OpenAI 格式）

## 许可证
MIT License
