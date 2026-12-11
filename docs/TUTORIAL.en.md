# Lingua Franca User Guide (English)

> Version: **v0.0.3-beta (Public Beta)** · Minecraft **26.4** · Fabric Loader ≥ 0.20.1 · Java **25+**

**Lingua Franca** is a **local-first** client-side English-to-Chinese translation mod. Every translated line is saved locally per server and reused automatically with **zero extra API tokens**.

Choose whichever mode fits you best:
- **Mode A — Offline Dictionary (Free, 0 Tokens)**: Leave `apiKey` empty and drag-and-drop a community dictionary straight into the game window.
- **Mode B — Dictionary + Live AI Fallback**: Add a DeepSeek (or any OpenAI-compatible) API key. Cached & imported entries still cost **0 tokens**; only brand-new untranslated text (and optional live chat) calls the API once and gets saved locally.

---

## 1. Install
1. Install **Minecraft 26.4**, **Fabric Loader ≥ 0.20.1**, and **Java 25+** (Fabric API recommended).
2. Download from [GitHub Releases](https://github.com/Nowheresd/lingua-franca/releases):
   - `lingua-franca-0.0.3-beta.jar`
   - *(Optional)* `originrealms-zh-dict-0.0.2-beta.tsv` — 5,935 sanitized Origin Realms translations.
3. Put `lingua-franca-0.0.3-beta.jar` in your `mods/` folder (remove any older `lingua-franca-*.jar`).
4. Launch Minecraft.

## 2. Import a Dictionary (No Restart Needed)
> Dictionaries are stored **per server**. Join your target server (e.g. `play.originrealms.com`) first!

- **Drag & Drop (Easiest)**: Press **`J`** in-game (with no chat/menu open) to open settings, then drag `.tsv` / `.csv` / `.txt` files directly into the Minecraft window. Original files are **never** moved or deleted.
- **Button Import**: Click **导入词库 (Import)**. If `config/lingua-franca/import/` is empty, the folder opens automatically. Drop your files there and click **导入词库 (N)** again (imported files are archived to `import/已导入/`).

Supported formats (UTF-8 incl. BOM, or Windows GBK/GB18030 auto-detected):
- `.tsv`: `english<Tab>chinese`
- `.csv`: `english,chinese` (RFC-4180 quoted fields supported)
- `.txt`: `english=chinese` or `english|chinese`

## 3. *(Optional)* Configure an API Key
Edit `config/lingua-franca.json` (generated on first launch):

```json
{
  "enabled": true,
  "apiKey": "sk-your-key-here",
  "baseUrl": "https://api.deepseek.com",
  "model": "deepseek-chat",
  "translateChat": true
}
```

Save and restart. To save even more tokens, press **`J`** and toggle **聊天 (Chat)** off.

## 4. Customize & Share
- **Override any translation**: Drag in a 2-column `.tsv`/`.txt` (e.g. `Grand Piano=我的三角钢琴`) — user-imported entries take **highest priority** over built-in glossaries.
- **Hot reload hand-edits**: Edit `config/cache/translations-server-<host>.tsv` (set 3rd column to `user` to override built-in terms) and click **重新加载词表 (Reload)** in-game.
- **Export & Share**: Click **导出词库 (Export)** — creates a readable `.tsv` filename, opens the folder automatically, and skips private outbound chat entries (`out:`).

> ⚠️ Never share `config/lingua-franca.json` — it contains your private `apiKey`.
