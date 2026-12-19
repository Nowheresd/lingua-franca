package com.linguafranca;

import com.linguafranca.core.Normalizer;
import com.linguafranca.cache.ResultCache;
import com.linguafranca.core.TranslationEngine;
import com.linguafranca.text.Segmenter;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;

/** 把翻译引擎接到 Minecraft 的文本组件上。 */
public final class TextTranslator {
    private static final String PREFIX = "\u00a78[\u8bd1] \u00a77";
    private record PendingChat(ChatComponent target, String raw, NameGuard.Masked masked, String speaker) {
    }

    private static final java.util.Queue<PendingChat> CHAT_QUEUE = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final java.util.concurrent.atomic.AtomicBoolean CHAT_FLUSHER = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.regex.Pattern NAME_TOKEN = java.util.regex.Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final java.util.regex.Pattern DIGIT = java.util.regex.Pattern.compile("\\d");
    private static final java.util.regex.Pattern RANK_NAME = java.util.regex.Pattern.compile(
            "^\\[[A-Za-z0-9_+\u2605\u2606\u2726-]{1,14}\\]\\s+[A-Za-z0-9_]{3,16}$");
    private static final java.util.concurrent.ConcurrentHashMap<String, String> HIT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, String> DIALOGUE_TAGGED_HIT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> SKIP = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.regex.Pattern DIALOGUE_COLOR_PAIR = java.util.regex.Pattern.compile("<c(\\d+)>(.*?)</c\\1>", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern DIALOGUE_COLOR_TAG = java.util.regex.Pattern.compile("</?c\\d+>");

    private static final java.util.regex.Pattern SPEAKER = java.util.regex.Pattern.compile(
            "^(?:\\[[A-Za-z0-9_+\u2605\u2606\u2726-]{1,14}\\]\\s+)?(?:(?:WC|NA|EU|AS|OC)\\d+\\s+)?(?:\\d{1,3}\\s+)?([A-Za-z0-9_]{3,16})\\s*[:：]\\s*(.+)$");
    private static final java.util.regex.Pattern CHAT_CMD_PLAYER_ARG = java.util.regex.Pattern.compile(
            "(?i)^/(?:msg|tell|w|whisper|pm|dm|profile|stats|tpa|tpahere|trade|realm\\s+visit|party\\s+invite|friend\\s+add)\\s+([A-Za-z0-9_]{3,16})(?:\\s|$)");
    private static final java.util.regex.Pattern SINGLE_LINE_SPEAKER_HEAD = java.util.regex.Pattern.compile(
            "^(?:\\[[A-Za-z0-9_+\\s-]{1,12}\\]\\s+)?([A-Za-z0-9_]{3,16})$");
    private static final java.util.regex.Pattern WORLD_PLAYER_TAG = java.util.regex.Pattern.compile(
            "(?i)^\\[(?:WC|NA|EU|AS|OC)\\d+\\]\\s+([A-Za-z0-9_]{3,16})$");
    private static final java.util.Set<String> NON_SPEAKER_LABELS = java.util.Set.of(
            "quest", "reward", "rewards", "warning", "tip", "note", "info", "error", "hint",
            "notice", "system", "status", "result", "party", "guild", "trade", "bank", "shop",
            "alert", "event", "boss", "raid", "lootrun", "challenge", "objective", "objectives",
            "requires", "requirement", "requirements", "usage", "command", "commands", "location",
            "coordinates", "coords", "time", "elapsed", "remaining", "bonus", "effect", "effects",
            "ability", "spell", "item", "items", "weapon", "armor", "armour", "accessory", "class",
            "level", "combat", "profession", "damage", "health", "mana", "defense", "defence"
    );
    private static final java.util.regex.Pattern TRAILING_UI = java.util.regex.Pattern.compile(
            "(?i)\\s*(?:→|➜|»|>)?\\s*(?:menu|next|continue|close|back|previous|view|shop|leave|exit)\\s*(?:→|➜|»|>)?\\s*$");

    private static final ThreadLocal<Boolean> PREFETCH = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ThreadLocal<Boolean> SAW_PENDING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile TranslationEngine engine;
    private static volatile LinguaConfig config;
    private static volatile ChatComponent chat;

    private TextTranslator() {
    }

    static LinguaConfig configRef() {
        return config;
    }

    static TranslationEngine engineRef() {
        return engine;
    }

    public static void init(LinguaConfig cfg, TranslationEngine e) {
        startLaneMetrics();
        config = cfg;
        engine = e;
    }

    public static void setChat(ChatComponent component) {
        chat = component;
    }

    /** 物品名 / Lore / 标题 / Boss 条：逐节点重建，保留颜色。 */

    /** 标题里带图标字形时整条不动：换字会丢图标，只剩方框。 */
    public static boolean titleSafe(Component title) {
        try {
            String s = title.getString();
            if (s.length() > 120) {
                return false;
            }
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c > 0x7E) {
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 已知错译术语的窄范围兜底：只处理含“或”的文本，其它原样返回。 */
    public static Component guard(Component component) {
        if (component == null) {
            return null;
        }
        String text = component.getString();
        if (text.indexOf('\u6216') < 0) {
            return component;
        }
        String fixed = com.linguafranca.core.TermFix.apply(text);
        if (fixed.equals(text)) {
            return component;
        }
        return legacy(fixed, component.getStyle());
    }

    /** 批量兜底：tooltip 行列表术语修正 + 会员等级权益卡语境化译名。 */
    public static java.util.List<Component> guardList(java.util.List<Component> lines) {
        if (lines == null || lines.isEmpty()) {
            return lines;
        }
        java.util.List<Component> out = null;
        for (int i = 0; i < lines.size(); i++) {
            Component fixed = guard(lines.get(i));
            if (fixed != lines.get(i)) {
                if (out == null) {
                    out = new java.util.ArrayList<>(lines);
                }
                out.set(i, fixed);
            }
        }
        java.util.List<Component> base = out == null ? lines : out;
        learnPlayerCardFromTooltip(base);
        LinguaConfig cfg = config;
        if (cfg != null && cfg.enabled && !cfg.compatSafeMode && cfg.translateTooltip) {
            return rewriteRankPerkTooltip(base);
        }
        return base;
    }

    private static final java.util.regex.Pattern LEADING_ASCII_RANK_TAG = java.util.regex.Pattern.compile(
            "(?i)^\\[(?:player|vip|pro|mvp|elite|ultra|mythic|hero|champion|media|youtube|yt|twitch|guide|staff|helper|mod|admin|owner|dev|builder|(?:wc|na|eu|as|oc)\\d+)\\+?]\\s+");

    private static final Set<String> NON_PLAYER_HEAD_WORDS = Set.of(
            "rank", "ranks", "tier", "level", "badge", "badges",
            "online", "offline", "friend", "friends", "blocked", "pending", "requests", "sent", "received",
            "member", "members", "banned", "trusted", "resident", "residents", "visitor", "visitors",
            "owner", "leader", "player", "players", "head", "skull", "profile", "social", "party",
            "back", "next", "prev", "previous", "close", "exit", "leave", "menu", "page", "loading",
            "info", "help", "settings", "options", "invite", "search", "filter", "sort", "refresh", "reload",
            "none", "empty", "locked", "unlocked", "unknown", "anonymous", "all", "misc", "other",
            "home", "homes", "warp", "warps", "realm", "realms", "spawn", "world", "aether", "nether", "end",
            "store", "shop", "buy", "sell", "gift", "trade", "auction", "auctions", "bank", "vault", "mail", "inbox",
            "wardrobe", "outfit", "outfits", "finish", "finishes", "cosmetics", "emotes", "gestures",
            "balloons", "plushies", "furniture", "crate", "crates", "journal", "catalog",
            "cancel", "confirm", "accept", "decline", "deny", "yes", "no", "save", "reset", "delete", "remove",
            "edit", "rename", "public", "private", "enabled", "disabled", "active", "inactive",
            "default", "custom", "random", "claim", "collect", "reward", "rewards", "daily", "weekly",
            "events", "quests", "tasks", "skills", "stats", "leaderboard", "chat", "favorite", "favorites",
            "tools", "weapons", "armor", "food", "blocks", "items"
    );

    private static final String[] PLAYER_CARD_LORE_CUES = {
            "last online", "currently online", "online now",
            "view profile", "unfriend", "remove friend",
            "block player", "unblock player",
            "invite to party", "party invite", "kick from party",
            "edit member", "remove member", "unban player",
            "\u4e0a\u6b21\u5728\u7ebf", "\u5f53\u524d\u5728\u7ebf",
            "\u67e5\u770b\u8d44\u6599", "\u89e3\u9664\u597d\u53cb",
            "\u79fb\u51fa\u597d\u53cb", "\u5220\u9664\u597d\u53cb",
            "\u53d6\u6d88\u62c9\u9ed1", "\u62c9\u9ed1\u73a9\u5bb6",
            "\u9080\u8bf7\u7ec4\u961f", "\u8e22\u51fa\u961f\u4f0d",
            "\u7f16\u8f91\u6210\u5458", "\u79fb\u51fa\u6210\u5458",
            "\u89e3\u9664\u5c01\u7981"
    };

    private record ExtractedHandle(String token, boolean hasBadge, boolean hasAsciiRankTag) {
    }

    private static boolean isServerBadgeGlyph(int cp) {
        return (cp >= 0xE000 && cp <= 0xF8FF)
                || cp >= 0xF0000
                || (cp >= 0xA000 && cp <= 0xD7FF);
    }

    private static boolean isZeroWidthOrSpace(int cp) {
        return Character.isWhitespace(cp)
                || cp == 0x200B || cp == 0x200C || cp == 0x200D || cp == 0xFEFF;
    }

    private static boolean containsWholeWordIgnoreCase(String text, String word) {
        if (text == null || word == null || word.isEmpty() || text.length() < word.length()) {
            return false;
        }
        String h = text.toLowerCase(java.util.Locale.ROOT);
        String n = word.toLowerCase(java.util.Locale.ROOT);
        int from = 0;
        while (true) {
            int idx = h.indexOf(n, from);
            if (idx < 0) {
                return false;
            }
            int end = idx + n.length();
            boolean leftOk = idx == 0 || !(Character.isLetterOrDigit(h.charAt(idx - 1)) || h.charAt(idx - 1) == '_');
            boolean rightOk = end >= h.length() || !(Character.isLetterOrDigit(h.charAt(end)) || h.charAt(end) == '_');
            if (leftOk && rightOk) {
                return true;
            }
            from = idx + 1;
        }
    }

    private static ExtractedHandle extractSingleUsernameToken(Component title) {
        if (title == null) {
            return null;
        }
        String raw = title.getString();
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        if (raw.indexOf('\u00a7') >= 0) {
            raw = net.minecraft.ChatFormatting.stripFormatting(raw);
        }
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        int start = 0;
        int len = raw.length();
        boolean hasBadge = false;
        while (start < len) {
            int cp = raw.codePointAt(start);
            if (isZeroWidthOrSpace(cp)) {
                start += Character.charCount(cp);
            } else if (isServerBadgeGlyph(cp)) {
                hasBadge = true;
                start += Character.charCount(cp);
            } else {
                break;
            }
        }
        int end = len;
        while (end > start) {
            int cp = raw.codePointBefore(end);
            if (isZeroWidthOrSpace(cp) || isServerBadgeGlyph(cp)) {
                end -= Character.charCount(cp);
            } else {
                break;
            }
        }
        if (start >= end) {
            return null;
        }
        String core = raw.substring(start, end);
        boolean hasAsciiRankTag = false;
        java.util.regex.Matcher tagMatcher = LEADING_ASCII_RANK_TAG.matcher(core);
        if (tagMatcher.find()) {
            hasBadge = true;
            hasAsciiRankTag = true;
            core = core.substring(tagMatcher.end()).trim();
        }
        if (core.length() < 3 || core.length() > 16 || !NAME_TOKEN.matcher(core).matches()) {
            return null;
        }
        return new ExtractedHandle(core, hasBadge, hasAsciiRankTag);
    }

    static boolean learnPlayerName(String name) {
        if (NameGuard.learn(name)) {
            String t = name.trim();
            HIT.remove(t);
            HIT.remove(t.toLowerCase(java.util.Locale.ROOT));
            if (!HIT.isEmpty()) {
                HIT.keySet().removeIf(k -> containsWholeWordIgnoreCase(k, t));
            }
            RESULTS.clear();
            SEQ_CACHE.clear();
            return true;
        }
        return false;
    }

    /** 见到真实玩家实体时立刻学入 NameGuard（消除 5 秒刷新窗口与 Wynncraft 假 Tab UUID 盲区）。 */
    public static void learnPlayerEntity(net.minecraft.world.entity.player.Player player) {
        if (player == null) {
            return;
        }
        try {
            if (player.getGameProfile() != null) {
                String name = player.getGameProfile().name();
                if (NameGuard.isLikelyRealProfileName(name)) {
                    learnPlayerName(name);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 判断世界内实体名牌 / TextDisplay 是否属于玩家头顶名牌（覆盖 Origin Realms 与 Wynncraft）：
     * <ol>
     *   <li>骑乘在 {@code Player} 上的 TextDisplay / ArmorStand（如 Origin Realms {@code [PLAYER] LlamiLatte}、
     *       Wynncraft {@code [TAG] PlayerName}）直接学习玩家名并跳过翻译；</li>
     *   <li>紧贴已加载玩家头顶悬浮的非骑乘全息名牌，若含该玩家名或为单行玩家标牌也直接学习并跳过；</li>
     *   <li>独立出现的明确玩家标牌（ASCII 会员/世界号前缀、已知玩家名、或驼峰/下划线/含数字 ID）同样保护，
     *       同时确保普通 NPC/怪物名牌（如 {@code Badger}、{@code Zombie LV 17}）不受影响。</li>
     * </ol>
     */
    public static boolean shouldSkipEntityNametag(net.minecraft.world.entity.Entity entity, Component tag) {
        if (tag == null) {
            return false;
        }
        String attachedPlayer = null;
        boolean ridingPlayer = false;
        if (entity != null) {
            try {
                net.minecraft.world.entity.Entity v = entity.getVehicle();
                for (int hop = 0; hop < 4 && v != null; hop++) {
                    if (v instanceof net.minecraft.world.entity.player.Player p) {
                        ridingPlayer = true;
                        if (p.getGameProfile() != null && NameGuard.isLikelyRealProfileName(p.getGameProfile().name())) {
                            attachedPlayer = p.getGameProfile().name().trim();
                            learnPlayerName(attachedPlayer);
                        }
                        break;
                    }
                    v = v.getVehicle();
                }
                if (!ridingPlayer && (entity instanceof net.minecraft.world.entity.Display.TextDisplay
                        || entity instanceof net.minecraft.world.entity.decoration.ArmorStand)) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.level != null) {
                        double ex = entity.getX();
                        double ey = entity.getY();
                        double ez = entity.getZ();
                        for (net.minecraft.client.player.AbstractClientPlayer p : mc.level.players()) {
                            if (p == null) {
                                continue;
                            }
                            double dx = Math.abs(ex - p.getX());
                            double dz = Math.abs(ez - p.getZ());
                            double dy = ey - p.getY();
                            if (dx <= 0.75 && dz <= 0.75 && dy >= -0.3 && dy <= 3.3) {
                                if (p.getGameProfile() != null && NameGuard.isLikelyRealProfileName(p.getGameProfile().name())) {
                                    attachedPlayer = p.getGameProfile().name().trim();
                                    learnPlayerName(attachedPlayer);
                                }
                                break;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return shouldSkipNametagText(tag, attachedPlayer, ridingPlayer);
    }

    static boolean shouldSkipNametagText(Component tag, String attachedPlayer, boolean ridingPlayer) {
        if (tag == null) {
            return false;
        }
        String raw = tag.getString();
        if (raw == null || raw.isBlank()) {
            return false;
        }
        if (raw.indexOf('\u00a7') >= 0) {
            raw = net.minecraft.ChatFormatting.stripFormatting(raw);
            if (raw == null || raw.isBlank()) {
                return false;
            }
        }
        if (attachedPlayer != null && !attachedPlayer.isEmpty()) {
            learnPlayerName(attachedPlayer);
            if (containsWholeWordIgnoreCase(raw, attachedPlayer)) {
                return true;
            }
        }
        if (raw.indexOf('\n') < 0) {
            ExtractedHandle handle = extractSingleUsernameToken(tag);
            if (handle != null) {
                String tok = handle.token();
                String low = tok.toLowerCase(java.util.Locale.ROOT);
                if (!NON_PLAYER_HEAD_WORDS.contains(low)) {
                    if (ridingPlayer || handle.hasAsciiRankTag()
                            || NameGuard.isKnownName(tok)
                            || NameGuard.isLikelyHandle(tok)) {
                        learnPlayerName(tok);
                        return true;
                    }
                }
            }
            if (ridingPlayer) {
                // 骑在玩家头顶的短名牌（例如带公会标签/状态徽章的昵称）不翻，长句聊天气泡照常翻译
                String cleaned = Normalizer.clean(raw).trim();
                if (!cleaned.isEmpty() && cleaned.length() <= 24 && cleaned.indexOf(' ') < 0) {
                    return true;
                }
            }
            return false;
        }
        // 多行 TextDisplay：若挂在玩家头上且任意一行包含玩家名或玩家名牌行，先把其中玩家 ID 学入并视情况跳过
        String[] lines = raw.split("\n", -1);
        int nonBlank = 0;
        boolean hasPlayerLine = false;
        for (String line : lines) {
            String trimmed = Normalizer.clean(line).trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            nonBlank++;
            if (attachedPlayer != null && containsWholeWordIgnoreCase(trimmed, attachedPlayer)) {
                hasPlayerLine = true;
            }
            ExtractedHandle lineHandle = extractSingleUsernameToken(Component.literal(line));
            if (lineHandle != null && !NON_PLAYER_HEAD_WORDS.contains(lineHandle.token().toLowerCase(java.util.Locale.ROOT))) {
                if (ridingPlayer || lineHandle.hasAsciiRankTag()
                        || NameGuard.isKnownName(lineHandle.token())
                        || NameGuard.isLikelyHandle(lineHandle.token())) {
                    learnPlayerName(lineHandle.token());
                    hasPlayerLine = true;
                }
            }
        }
        return ridingPlayer && hasPlayerLine && nonBlank <= 3;
    }

    /** 判断 Tab 列表条目是否为玩家名行：学入真实玩家 ID 并原样保留，不翻译玩家用户名。 */
    public static boolean shouldSkipTabEntry(net.minecraft.client.multiplayer.PlayerInfo info, Component displayName) {
        String profileName = null;
        if (info != null && info.getProfile() != null) {
            profileName = info.getProfile().name();
        }
        return shouldSkipTabText(profileName, displayName);
    }

    static boolean shouldSkipTabText(String profileName, Component displayName) {
        String realProfile = NameGuard.isLikelyRealProfileName(profileName) ? profileName.trim() : null;
        if (realProfile != null) {
            learnPlayerName(realProfile);
        }
        if (displayName == null) {
            return false;
        }
        ExtractedHandle handle = extractSingleUsernameToken(displayName);
        if (handle == null) {
            if (realProfile != null) {
                String plain = Normalizer.clean(displayName.getString()).trim();
                if (!plain.isEmpty() && plain.length() <= 32 && containsWholeWordIgnoreCase(plain, realProfile)) {
                    return true;
                }
            }
            return false;
        }
        String tok = handle.token();
        if (realProfile != null && realProfile.equalsIgnoreCase(tok)) {
            return true;
        }
        if (!NON_PLAYER_HEAD_WORDS.contains(tok.toLowerCase(java.util.Locale.ROOT))
                && (handle.hasAsciiRankTag() || NameGuard.isKnownName(tok) || NameGuard.isLikelyHandle(tok))) {
            learnPlayerName(tok);
            return true;
        }
        return false;
    }

    /**
     * 判断玩家头颅的悬停名是否就是玩家 ID（如社交/好友菜单里的 {@code [PLAYER] shaofish}）：
     * 命中时自动学入 {@link NameGuard}（同步保护后续 tooltip 渲染），并跳过翻译。
     * 多词自定义装饰头颅（如 {@code Winter Crate}）与菜单词（如 {@code [VIP] Rank}）不受影响。
     */
    public static boolean shouldSkipPlayerHeadName(boolean isPlayerHead, String profileName, Component hoverName) {
        if (hoverName == null) {
            return false;
        }
        String cleanProfile = null;
        if (isPlayerHead && profileName != null) {
            String p = profileName.trim();
            if (p.length() >= 3 && p.length() <= 16
                    && NAME_TOKEN.matcher(p).matches()
                    && !p.regionMatches(true, 0, "MHF_", 0, 4)) {
                cleanProfile = p;
                String hoverStr = hoverName.getString();
                if (hoverStr != null && containsWholeWordIgnoreCase(hoverStr, cleanProfile)) {
                    learnPlayerName(cleanProfile);
                }
            }
        }
        ExtractedHandle handle = extractSingleUsernameToken(hoverName);
        if (handle == null) {
            return false;
        }
        String tok = handle.token();
        if (cleanProfile != null && cleanProfile.equalsIgnoreCase(tok)) {
            learnPlayerName(tok);
            return true;
        }
        if (isPlayerHead && handle.hasBadge()
                && !NON_PLAYER_HEAD_WORDS.contains(tok.toLowerCase(java.util.Locale.ROOT))) {
            learnPlayerName(tok);
            return true;
        }
        return handle.hasBadge() && NameGuard.isKnownName(tok);
    }

    /** 兜底：若整块 tooltip 具备玩家名片 Lore（上次在线/查看资料/解除好友等），学习首行玩家名。 */
    static void learnPlayerCardFromTooltip(java.util.List<Component> lines) {
        if (lines == null || lines.size() < 2) {
            return;
        }
        ExtractedHandle handle = extractSingleUsernameToken(lines.get(0));
        if (handle == null) {
            return;
        }
        String tok = handle.token();
        if (NON_PLAYER_HEAD_WORDS.contains(tok.toLowerCase(java.util.Locale.ROOT))) {
            return;
        }
        for (int i = 1; i < lines.size(); i++) {
            Component c = lines.get(i);
            if (c == null) {
                continue;
            }
            String lower = cleanTooltipLine(c).toLowerCase(java.util.Locale.ROOT);
            if (lower.isEmpty()) {
                continue;
            }
            for (String cue : PLAYER_CARD_LORE_CUES) {
                if (lower.contains(cue)) {
                    learnPlayerName(tok);
                    return;
                }
            }
        }
    }

    private static final java.util.regex.Pattern RANK_HOMES_ITEM = java.util.regex.Pattern.compile(
            "(?i)^(.*?)(\\d+)(\\s*(?:homes?|\u4e2a?\\s*\u5bb6\u56ed))\\s*$");
    private static final java.util.regex.Pattern RANK_AUCTIONS_ITEM = java.util.regex.Pattern.compile(
            "(?i)^(.*?)(\\d+)(\\s*(?:auctions?|listings?|\u4e2a?\\s*\u62cd\u5356))\\s*$");
    private static final java.util.regex.Pattern RANK_OUTFITS_ITEM = java.util.regex.Pattern.compile(
            "(?i)^(.*?)(\\d+)(\\s*(?:outfits?|\u5957\\s*\u670d\u88c5|\u4e2a?\\s*\u5957\u88c5))\\s*$");

    /**
     * Origin Realms 会员等级权益 tooltip（VIP/PRO/MVP/ELITE/ULTRA/MYTHIC）语境修正：
     * Homes → 传送点 / N Homes → N 个传送点、拍卖行下 N Auctions → N 个槽位、
     * Wardrobe → 服饰预设 / N Outfits → N 个槽位（仅作用于权益卡，不影响其它菜单的“衣橱/拍卖”）。
     */
    static java.util.List<Component> rewriteRankPerkTooltip(java.util.List<Component> lines) {
        if (lines == null || lines.size() < 5) {
            return lines;
        }
        String title = lines.get(0) == null ? "" : net.minecraft.ChatFormatting.stripFormatting(lines.get(0).getString());
        if (title == null) {
            return lines;
        }
        String titleLower = title.toLowerCase(java.util.Locale.ROOT);
        if (!titleLower.contains("rank") && !title.contains("\u7b49\u7ea7") && !title.contains("\u6bb5\u4f4d")) {
            return lines;
        }
        int sectionHits = 0;
        for (int i = 1; i < lines.size(); i++) {
            Component c = lines.get(i);
            if (c == null) {
                continue;
            }
            String t = cleanTooltipLine(c);
            if (isHomesHeader(t) || isAuctionHeader(t) || isWardrobeHeader(t) || isRealmHeader(t)) {
                sectionHits++;
            }
        }
        if (sectionHits < 2) {
            return lines;
        }

        // 0=NONE, 1=HOMES, 2=AUCTION, 3=WARDROBE
        int section = 0;
        java.util.List<Component> out = null;
        for (int i = 1; i < lines.size(); i++) {
            Component line = lines.get(i);
            if (line == null) {
                section = 0;
                continue;
            }
            String t = cleanTooltipLine(line);
            if (t.isEmpty()) {
                section = 0;
                continue;
            }
            Component replacement = null;
            if (isHomesHeader(t)) {
                section = 1;
                if (!"\u4f20\u9001\u70b9".equals(t)) {
                    replacement = replacePlainTooltipLine(line, "\u4f20\u9001\u70b9");
                }
            } else if (isAuctionHeader(t)) {
                section = 2;
            } else if (isWardrobeHeader(t)) {
                section = 3;
                if (!"\u670d\u9970\u9884\u8bbe".equals(t)) {
                    replacement = replacePlainTooltipLine(line, "\u670d\u9970\u9884\u8bbe");
                }
            } else if (isRealmHeader(t)) {
                section = 0;
            } else if (section == 1) {
                replacement = replaceCountUnitSuffix(line, RANK_HOMES_ITEM, " \u4e2a\u4f20\u9001\u70b9");
            } else if (section == 2) {
                replacement = replaceCountUnitSuffix(line, RANK_AUCTIONS_ITEM, " \u4e2a\u69fd\u4f4d");
            } else if (section == 3) {
                replacement = replaceCountUnitSuffix(line, RANK_OUTFITS_ITEM, " \u4e2a\u69fd\u4f4d");
            }
            if (replacement != null && replacement != line) {
                if (out == null) {
                    out = new java.util.ArrayList<>(lines);
                }
                out.set(i, replacement);
            }
        }
        return out == null ? lines : out;
    }

    private static String cleanTooltipLine(Component c) {
        String s = c.getString();
        if (s == null) {
            return "";
        }
        if (s.indexOf('\u00a7') >= 0) {
            s = net.minecraft.ChatFormatting.stripFormatting(s);
        }
        return s == null ? "" : s.trim();
    }

    private static boolean isRealmHeader(String t) {
        return t.equalsIgnoreCase("Realm") || "\u9886\u57df".equals(t);
    }

    private static boolean isHomesHeader(String t) {
        return t.equalsIgnoreCase("Homes") || "\u5bb6\u56ed".equals(t) || "\u4f20\u9001\u70b9".equals(t);
    }

    private static boolean isAuctionHeader(String t) {
        return t.equalsIgnoreCase("Auction House") || "\u62cd\u5356\u884c".equals(t);
    }

    private static boolean isWardrobeHeader(String t) {
        return t.equalsIgnoreCase("Wardrobe") || "\u8863\u6a71".equals(t) || "\u8863\u67dc".equals(t)
                || "\u670d\u9970\u9884\u8bbe".equals(t);
    }

    private static Component replacePlainTooltipLine(Component line, String zh) {
        net.minecraft.network.chat.Style[] firstStyle = {null};
        line.visitUnbounded((style, part) -> {
            if (part != null && !part.isBlank() && firstStyle[0] == null) {
                firstStyle[0] = style;
            }
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        net.minecraft.network.chat.Style base = firstStyle[0] != null ? firstStyle[0] : line.getStyle();
        return Component.literal(zh).setStyle(cjkStyle(base));
    }

    /** 保留行首项目符号/图标与数字的原始样式，仅把末尾单位片段替换为目标中文单位。 */
    private static Component replaceCountUnitSuffix(
            Component line,
            java.util.regex.Pattern pattern,
            String newSuffix
    ) {
        StringBuilder full = new StringBuilder();
        java.util.List<net.minecraft.network.chat.Style> perChar = new java.util.ArrayList<>();
        line.visitUnbounded((style, part) -> {
            if (part == null || part.isEmpty()) {
                return java.util.Optional.empty();
            }
            net.minecraft.network.chat.Style st = style == null ? net.minecraft.network.chat.Style.EMPTY : style;
            for (int i = 0; i < part.length(); i++) {
                full.append(part.charAt(i));
                perChar.add(st);
            }
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);

        String text = full.toString();
        java.util.regex.Matcher m = pattern.matcher(text);
        if (!m.matches()) {
            return null;
        }
        int suffixStart = m.start(3);
        int suffixEnd = m.end(3);
        int nonSpace = suffixStart;
        while (nonSpace < suffixEnd && Character.isWhitespace(text.charAt(nonSpace))) {
            nonSpace++;
        }
        net.minecraft.network.chat.Style suffixStyle = nonSpace < perChar.size()
                ? perChar.get(nonSpace)
                : (suffixStart > 0 ? perChar.get(suffixStart - 1) : line.getStyle());

        MutableComponent rebuilt = Component.empty();
        int i = 0;
        while (i < suffixStart) {
            net.minecraft.network.chat.Style st = perChar.get(i);
            int j = i + 1;
            while (j < suffixStart && perChar.get(j).equals(st)) {
                j++;
            }
            rebuilt.append(Component.literal(text.substring(i, j)).setStyle(st));
            i = j;
        }
        rebuilt.append(Component.literal(newSuffix).setStyle(cjkStyle(suffixStyle)));
        return rebuilt;
    }

    /** 任意 FormattedCharSequence 的窄范围术语兜底（跨样式段），无变化时原样返回。 */
    public static net.minecraft.util.FormattedCharSequence guardSequence(
            net.minecraft.util.FormattedCharSequence seq) {
        if (seq == null) {
            return null;
        }
        java.util.List<String> texts = new java.util.ArrayList<>();
        java.util.List<net.minecraft.network.chat.Style> styles = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        net.minecraft.network.chat.Style[] curStyle = new net.minecraft.network.chat.Style[1];
        seq.accept((index, style, codepoint) -> {
            if (curStyle[0] == null) {
                curStyle[0] = style;
            } else if (!curStyle[0].equals(style)) {
                texts.add(cur.toString());
                styles.add(curStyle[0]);
                cur.setLength(0);
                curStyle[0] = style;
            }
            cur.appendCodePoint(codepoint);
            return true;
        });
        if (curStyle[0] != null) {
            texts.add(cur.toString());
            styles.add(curStyle[0]);
        }
        net.minecraft.util.FormattedCharSequence fixed = termFixedSequence(texts, styles);
        return fixed == null ? seq : fixed;
    }

    private static boolean isPrivateGlyph(char c) {
        // 私用区 BMP + 代理对（补充平面私用区），以及部分服务器图标用的私用范围
        return (c >= 0xE000 && c <= 0xF8FF) || (c >= 0xD800 && c <= 0xDFFF) || c >= 0xF0000;
    }

    private static boolean hasSurrogateOrGlyph(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (isPrivateGlyph(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    private static final java.util.regex.Pattern WIDE_GAP =
            java.util.regex.Pattern.compile("[ \t]{2,}");

    /**
     * 拼版式 HUD：按“两个以上空格”分段，只翻其中像句子的片段，
     * 分隔空格和图标字形原样保留，所以版式不会被挤乱。
     */
    public static String translateSegments(String text, java.util.Set<String> protect) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (text.indexOf('\u00a7') >= 0) {
            text = net.minecraft.ChatFormatting.stripFormatting(text);
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        StringBuilder chunk = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            boolean gap = c == ' ' || c == '\t';
            if (gap) {
                int j = i;
                while (j < text.length() && (text.charAt(j) == ' ' || text.charAt(j) == '\t')) {
                    j++;
                }
                int run = j - i;
                if (run >= 2) {
                    if (chunk.length() > 0) {
                        out.append(translateChunk(chunk.toString(), protect));
                        chunk.setLength(0);
                    }
                    out.append(text, i, j);
                    i = j;
                    continue;
                }
            }
            if (c > 0x7E) {
                if (chunk.length() > 0) {
                    out.append(translateChunk(chunk.toString(), protect));
                    chunk.setLength(0);
                }
                out.append(c);
                i++;
                continue;
            }
            chunk.append(c);
            i++;
        }
        if (chunk.length() > 0) {
            out.append(translateChunk(chunk.toString(), protect));
        }
        return out.toString();
    }

    private static String translateChunk(String chunk, java.util.Set<String> protect) {
        if (chunk.isEmpty()) {
            return chunk;
        }
        int letters = 0;
        int longest = 0;
        int run = 0;
        boolean asciiOnly = true;
        for (int i = 0; i < chunk.length(); i++) {
            char c = chunk.charAt(i);
            if (c > 0x7E) {
                asciiOnly = false;
                break;
            }
            if (Character.isLetter(c)) {
                letters++;
                run++;
                longest = Math.max(longest, run);
            } else {
                run = 0;
            }
        }
        if (!asciiOnly || longest < 3) {
            return chunk;
        }
        String trimmed = chunk.trim();
        if (trimmed.isEmpty() || trimmed.length() > 80) {
            return chunk;
        }
        String zh = lookup(trimmed, protect);
        if (zh == null || zh.equals(trimmed)) {
            return chunk;
        }
        int lead = chunk.indexOf(trimmed);
        int tail = chunk.length() - lead - trimmed.length();
        StringBuilder sb = new StringBuilder(chunk.length());
        for (int i = 0; i < lead; i++) {
            sb.append(chunk.charAt(i));
        }
        sb.append(zh);
        for (int i = 0; i < tail; i++) {
            sb.append(chunk.charAt(chunk.length() - tail + i));
        }
        return sb.toString();
    }

    /**
     * 对话框/说明板这类固定宽度的文本：先逐节点翻译，再按像素宽度手动换行，
     * 否则中文没有空格，原版自动换行不会断行，就会挤成一行。
     */
    public static net.minecraft.network.chat.Component translateDialog(
            net.minecraft.network.chat.Component c, int maxWidthPx) {
        return translateComposed(c, maxWidthPx);
    }

    /**
     * 保留组件树结构：每个文字节点单独翻译并换行，图标节点原样保留，
     * 不拍平，所以图标字体和位置都不会坏。
     */
    public static net.minecraft.network.chat.Component translateComposed(
            net.minecraft.network.chat.Component c, int maxWidthPx) {
        if (c == null) {
            return null;
        }
        try {
            boolean[] changed = new boolean[1];
            var out = composedRebuild(c, maxWidthPx, java.util.Set.of(), changed);
            return changed[0] ? out : c;
        } catch (Throwable t) {
            return c;
        }
    }

    /** 把带 § 颜色代码的字符串还原成组件：代码转成样式，不再作为可见字符残留。 */
    /** 模型偶尔会在译文里自己塞 § 颜色代码，统一剥掉，避免渲染成可见的 f/7/8。 */
    private static String cleanTranslated(String s) {
        if (s == null) {
            return null;
        }
        return s.indexOf('\u00a7') < 0 ? s : net.minecraft.ChatFormatting.stripFormatting(s);
    }

    /** 兜底：把仍然残留在译文里的 § 颜色代码剥掉，避免它们变成可见的 f/7/8。 */
    /** 泄漏定位：记录仍带 § 的返回文本 + 调用栈，只在日志里打一次，不影响渲染。 */
    private static final java.util.Set<String> LEAK_SEEN =
            java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());

    private static void logLeak(String where, String text) {
        if (text == null || text.indexOf('\u00a7') < 0) {
            return;
        }
        String key = where + '|' + text;
        if (LEAK_SEEN.size() > 40 || !LEAK_SEEN.add(key)) {
            return;
        }
        StringBuilder sb = new StringBuilder("[lingua] LEAK where=").append(where)
                .append(" text=[").append(text.replace((char) 10, '|')).append("] <- ");
        StackTraceElement[] st = Thread.currentThread().getStackTrace();
        for (int i = 2; i < Math.min(st.length, 9); i++) {
            sb.append(st[i].getClassName().replace("net.minecraft.", "")).append('.')
                    .append(st[i].getMethodName()).append(" <- ");
        }
        LinguaFrancaTranslate.LOG.warn("{}", sb);
    }

    private static net.minecraft.network.chat.Component stripLegacy(
            net.minecraft.network.chat.Component c) {
        if (c == null) {
            return null;
        }
        try {
            if (c.getString().indexOf('\u00a7') < 0) {
                return c;
            }
            return deepStrip(c);
        } catch (Throwable t) {
            return c;
        }
    }

    private static net.minecraft.network.chat.MutableComponent deepStrip(
            net.minecraft.network.chat.Component c) {
        net.minecraft.network.chat.MutableComponent out;
        if (c.getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents plain) {
            out = legacy(plain.text(), c.getStyle());
        } else {
            out = c.plainCopy();
            out.setStyle(c.getStyle());
        }
        for (net.minecraft.network.chat.Component sibling : c.getSiblings()) {
            out.append(deepStrip(sibling));
        }
        return out;
    }

    private static net.minecraft.network.chat.MutableComponent legacy(
            String text, net.minecraft.network.chat.Style base) {
        net.minecraft.network.chat.Style start =
                base == null ? net.minecraft.network.chat.Style.EMPTY : base;
        if (text == null || text.isEmpty()) {
            return net.minecraft.network.chat.Component.empty().setStyle(start);
        }
        if (text.indexOf('\u00a7') < 0) {
            return net.minecraft.network.chat.Component.literal(text).setStyle(start);
        }
        net.minecraft.network.chat.MutableComponent root = net.minecraft.network.chat.Component.empty();
        net.minecraft.network.chat.Style style = start;
        StringBuilder run = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length()) {
                char code = Character.toLowerCase(text.charAt(i + 1));
                if (code == 'x' && i + 13 < text.length()) {
                    StringBuilder hex = new StringBuilder(6);
                    for (int k = i + 2; k < i + 14 && hex.length() < 6; k++) {
                        char h = text.charAt(k);
                        if (h != '\u00a7' && h != 'x' && h != 'X') hex.append(h);
                    }
                    if (hex.length() == 6) {
                        try {
                            if (run.length() > 0) {
                                root.append(net.minecraft.network.chat.Component.literal(run.toString())
                                        .setStyle(style));
                                run.setLength(0);
                            }
                            style = style.withColor(net.minecraft.network.chat.TextColor.fromRgb(
                                    Integer.parseInt(hex.toString(), 16)));
                            i += 14;
                            continue;
                        } catch (Throwable ignored) {
                            // fall through, treat as plain text
                        }
                    }
                }
                net.minecraft.network.chat.Style next = legacyStyle(style, code);
                if (next != null) {
                    if (run.length() > 0) {
                        root.append(net.minecraft.network.chat.Component.literal(run.toString()).setStyle(style));
                        run.setLength(0);
                    }
                    style = next;
                    i += 2;
                    continue;
                }
            }
            run.append(c);
            i++;
        }
        if (run.length() > 0) {
            root.append(net.minecraft.network.chat.Component.literal(run.toString()).setStyle(style));
        }
        root.setStyle(start);
        return root;
    }

    private static net.minecraft.network.chat.Style legacyStyle(
            net.minecraft.network.chat.Style style, char code) {
        net.minecraft.ChatFormatting format = net.minecraft.ChatFormatting.getByCode(code);
        if (format == null) {
            return null;
        }
        if (format == net.minecraft.ChatFormatting.RESET) {
            return net.minecraft.network.chat.Style.EMPTY;
        }
        if (format.ordinal() <= 15) { // BLACK..WHITE are the colour constants
            return style.withColor(format);
        }
        return switch (format) {
            case OBFUSCATED -> style.withObfuscated(true);
            case BOLD -> style.withBold(true);
            case STRIKETHROUGH -> style.withStrikethrough(true);
            case UNDERLINE -> style.withUnderlined(true);
            case ITALIC -> style.withItalic(true);
            default -> style;
        };
    }

    private static net.minecraft.network.chat.MutableComponent composedRebuild(
            net.minecraft.network.chat.Component c, int maxWidthPx,
            java.util.Set<String> protect, boolean[] changed) {
        var style = c.getStyle() == null ? net.minecraft.network.chat.Style.EMPTY : c.getStyle();
        net.minecraft.network.chat.MutableComponent base;
        if (c.getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents plain) {
            String source = plain.text();
            String fixed = translateSegments(source, protect);
            boolean translated = !fixed.equals(source);
            if (translated) {
                changed[0] = true;
            }
            boolean cjk = containsCjk(fixed);
            if (translated && cjk && maxWidthPx > 0) {
                fixed = wrapByWidth(fixed, maxWidthPx);
            }
            // 同一节点里可能既有图标字形又有文字：拆成多段，图标用原字体、中文用默认字体
            MutableComponent holder = Component.empty();
            holder.setStyle(style);
            int i = 0;
            while (i < fixed.length()) {
                boolean glyph = isPrivateGlyph(fixed.charAt(i));
                int j = i + 1;
                while (j < fixed.length() && isPrivateGlyph(fixed.charAt(j)) == glyph) {
                    j++;
                }
                String run = fixed.substring(i, j);
                MutableComponent part = legacy(run, style);
                if (!glyph && containsCjk(run)) {
                    part.setStyle(cjkStyle(style));
                } else {
                    part.setStyle(style);
                }
                holder.append(part);
                i = j;
            }
            base = holder;
        } else {
            base = legacy(c.getString(), style);
            base.setStyle(style);
        }
        for (net.minecraft.network.chat.Component sibling : c.getSiblings()) {
            base.append(composedRebuild(sibling, maxWidthPx, protect, changed));
        }
        return base;
    }

    /** 把译文重新排成和原文一样的行数，避免浮空字因为行数变化整体位移。 */
    public static String packToLines(String text, int targetLines, int maxWidthPx) {
        if (text == null || text.isEmpty() || targetLines <= 0) {
            return text;
        }
        String flat = text.replace((char) 10, ' ').replaceAll(" {2,}", " ").trim();
        if (flat.isEmpty()) {
            return text;
        }
        java.util.List<String> wrapped = new java.util.ArrayList<>();
        String greedy = wrapByWidth(flat, Math.max(20, maxWidthPx));
        for (String line : greedy.split("\n", -1)) {
            if (!line.isEmpty() || wrapped.isEmpty()) {
                wrapped.add(line);
            }
        }
        while (wrapped.size() > targetLines && wrapped.size() > 1) {
            int best = 0;
            for (int i = 1; i < wrapped.size(); i++) {
                if (wrapped.get(i).length() < wrapped.get(best).length()) {
                    best = i;
                }
            }
            int take = Math.min(wrapped.get(best).length(),
                    wrapped.get(best - 1 < 0 ? 0 : best - 1).length());
            if (best > 0 && take > 1) {
                wrapped.set(best - 1, wrapped.get(best - 1) + wrapped.get(best).substring(0, take / 2));
                wrapped.set(best, wrapped.get(best).substring(take / 2));
                if (wrapped.get(best).isEmpty()) {
                    wrapped.remove(best);
                }
            } else {
                break;
            }
        }
        while (wrapped.size() < targetLines) {
            int best = 0;
            for (int i = 1; i < wrapped.size(); i++) {
                if (wrapped.get(i).length() > wrapped.get(best).length()) {
                    best = i;
                }
            }
            String line = wrapped.get(best);
            if (line.length() < 2) {
                break;
            }
            int mid = line.length() / 2;
            wrapped.set(best, line.substring(0, mid));
            wrapped.add(best + 1, line.substring(mid));
        }
        return String.join(String.valueOf((char) 10), wrapped);
    }

    private static String wrapByWidth(String text, int maxWidthPx) {
        if (hasSurrogateOrGlyph(text)) {
            return text;
        }
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return text;
        }
        var font = mc.font;
        StringBuilder out = new StringBuilder(text.length() + 16);
        String[] lines = text.split("\n", -1);
        for (int li = 0; li < lines.length; li++) {
            String line = lines[li];
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < line.length(); i++) {
                char ch = line.charAt(i);
                cur.append(ch);
                if (font.width(cur.toString()) > maxWidthPx && cur.length() > 1) {
                    cur.setLength(cur.length() - 1);
                    out.append(cur).append((char) 10);
                    cur.setLength(0);
                    cur.append(ch);
                }
            }
            out.append(cur);
            if (li < lines.length - 1) {
                out.append((char) 10);
            }
        }
        return out.toString();
    }

    private static net.minecraft.network.chat.MutableComponent segmentedRebuild(
            net.minecraft.network.chat.Component c, java.util.Set<String> protect, boolean[] changed) {
        var style = c.getStyle() == null ? net.minecraft.network.chat.Style.EMPTY : c.getStyle();
        net.minecraft.network.chat.MutableComponent base;
        boolean translatedHere = false;
        if (c.getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents plain) {
            String source = plain.text();
            String fixed = translateSegments(source, protect);
            if (!fixed.equals(source)) {
                changed[0] = true;
                translatedHere = true;
            }
            base = legacy(fixed, style);
        } else {
            base = legacy(c.getString(), style);
        }
        // 翻译后含中文且不含图标时，换成带中文字形的默认字体，否则服务器自定义字体会画成方框
        if (translatedHere && containsCjk(base.getString()) && !hasPrivateGlyphs(base)) {
            base.setStyle(cjkStyle(style));
        } else {
            base.setStyle(style);
        }
        for (net.minecraft.network.chat.Component sibling : c.getSiblings()) {
            base.append(segmentedRebuild(sibling, protect, changed));
        }
        return base;
    }

    private static final java.util.List<String> OVERLAY_LINES =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private static volatile long dialogueOverlayUntil;

    /** 把译文放进屏幕浮层（多行累积，最多 4 行，9 秒后清空）。 */
    public static void setDialogueOverlay(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        synchronized (OVERLAY_LINES) {
            if (!OVERLAY_LINES.isEmpty()
                    && OVERLAY_LINES.get(OVERLAY_LINES.size() - 1).equals(text)) {
                dialogueOverlayUntil = System.currentTimeMillis() + 9_000L;
                return;
            }
            OVERLAY_LINES.add(text);
            while (OVERLAY_LINES.size() > 4) {
                OVERLAY_LINES.remove(0);
            }
        }
        dialogueOverlayUntil = System.currentTimeMillis() + 9_000L;
    }

    public static java.util.List<String> dialogueOverlayLines() {
        if (System.currentTimeMillis() > dialogueOverlayUntil) {
            synchronized (OVERLAY_LINES) {
                OVERLAY_LINES.clear();
            }
            return java.util.List.of();
        }
        synchronized (OVERLAY_LINES) {
            return new java.util.ArrayList<>(OVERLAY_LINES);
        }
    }

    public static boolean overlayModeEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && c.translateTextDisplay;
    }

    /** 文本里是否含服务器自定义图标字形（私用区），这类多用于拼版式 HUD。 */
    public static boolean hasPrivateGlyphs(net.minecraft.network.chat.Component text) {
        if (text == null) {
            return false;
        }
        try {
            String raw = text.getString();
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (isPrivateGlyph(c)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 对话（动作栏覆盖消息）翻译：只在白名单服务器启用，默认仅 wynncraft。 */
    public static boolean dialogueEnabled() {
        LinguaConfig c = config;
        if (c == null || !c.enabled || c.compatSafeMode || !c.translateTextDisplay) {
            return false;
        }
        String allow = c.tabBossServers;
        if (allow == null || allow.isBlank()) {
            return true;
        }
        String scope = ServerScope.current();
        // 明确排除：起源领域永远不走这套对话处理
        if (scope.contains("originrealms")) {
            return false;
        }
        for (String token : allow.split(",")) {
            String t = token.trim();
            if (!t.isEmpty() && scope.contains(t)) {
                return true;
            }
        }
        return false;
    }

    /** Tab 列表 / Boss 条是否在当前服务器启用。 */
    public static boolean tabBossEnabled(boolean tabList) {
        LinguaConfig c = config;
        if (c == null || !c.enabled || c.compatSafeMode) {
            return false;
        }
        if (tabList ? !c.translateTabList : !c.translateBossBar) {
            return false;
        }
        String allow = c.tabBossServers;
        if (allow == null || allow.isBlank()) {
            return true;
        }
        String scope = ServerScope.current();
        for (String token : allow.split(",")) {
            String t = token.trim();
            if (!t.isEmpty() && scope.contains(t)) {
                return true;
            }
        }
        return false;
    }

    public static boolean itemNameEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && c.translateItemName;
    }

    public static boolean itemLoreEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && c.translateItemLore;
    }

    public static boolean worldTooltipEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && !c.compatSafeMode && c.translateTooltip;
    }

    public static boolean debugMetricsEnabled() {
        LinguaConfig c = config;
        return c != null && c.debugMetrics;
    }

    public static boolean signsEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && c.translateSigns;
    }

    public static boolean advancementsEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && c.translateAdvancements;
    }

    public static boolean textDisplayEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && c.translateTextDisplay;
    }

    /** 世界内文字（木牌/浮空字/实体名）默认不替换。 */
    private static final ResultCache RESULTS = new ResultCache();

    /** 词表热更新后清掉内存结论，让新词条立刻生效。 */
    public static void invalidateCaches() {
        HIT.clear();
        DIALOGUE_TAGGED_HIT.clear();
        SKIP.clear();
        RESULTS.clear();
        SEQ_CACHE.clear();
        SignTranslator.clearCache();
        com.linguafranca.dialogue.WynnDialogueTranslator.clearRenderCache();
        TranslationEngine e = engine;
        if (e != null) {
            e.bumpRevision();
        }
    }

    private static long currentRevision() {
        TranslationEngine e = engine;
        return e == null ? 0L : e.revision();
    }

    /** 这一行是否已经有结论（译文或“无需翻译”），用于跳过每帧的批量预取。 */
    public static boolean cached(Component c) {
        return c == null || RESULTS.hasResult(c);
    }

    private static final java.util.Set<String> WARMED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 任何异常都退回原文：绝不让翻译 bug 影响别的模组或渲染。 */
    public static Component safe(Component input) {
        if (autoTranslationSuppressed()) return input;
        try {
            return translate(input);
        } catch (Throwable t) {
            return input;
        }
    }


    public static Component translate(Component input) {
        Component out = stripLegacy(translate0(input));
        if (out != null) {
            logLeak("translate", out.getString());
        }
        return out;
    }

    private static Component translate0(Component input) {
        if (autoTranslationSuppressed()) return input;

        LinguaConfig cfg = config;
        if (cfg == null || !cfg.enabled || cfg.compatSafeMode || input == null) {
            return input;
        }
        long rev = currentRevision();
        Component hit = ResultCache.replay(RESULTS.identity(input), input, rev);
        if (hit != null) {
            return stripLegacy(hit);
        }
        String key = null;
        try {
            key = cacheKey(input);
        } catch (Throwable ignored) {
        }
        if (key != null) {
            ResultCache.Entry keyEntry = RESULTS.key(key);
            Component keyHit = ResultCache.replay(keyEntry, input, rev);
            if (keyHit != null) {
                RESULTS.aliasIdentity(input, keyEntry);
                return stripLegacy(keyHit);
            }
        }
        boolean prevPending = Boolean.TRUE.equals(SAW_PENDING.get());
        SAW_PENDING.set(Boolean.FALSE);
        try {
            String fullStr = input.getString();
            java.util.Set<String> protect = NameGuard.protectedTokens(fullStr);
            java.util.Set<String> rankProtect = NameGuard.contextRankTokens(fullStr);
            if (!rankProtect.isEmpty()) {
                protect.addAll(rankProtect);
            }
            boolean[] changed = new boolean[1];
            MutableComponent out = shouldTryPercentMerge(input, fullStr)
                    ? rebuildWithPercentMerge(input, protect, changed, s -> lookup(s, protect))
                    : rebuild(input, protect, changed, null);
            Component result = changed[0] ? out : input;
            // 术语可能被拆在不同子节点里（“或”和“币”分属两段样式），按字符样式重建并替换
            try {
                result = termFixDeep(result);
            } catch (Throwable ignored) {
            }
            boolean partialPending = Boolean.TRUE.equals(SAW_PENDING.get());
            RESULTS.put(input, key, input, result, partialPending, rev);
            return stripLegacy(result);
        } catch (Throwable t) {
            return input;
        } finally {
            SAW_PENDING.set(prevPending);
        }
    }

    private static String cacheKey(Component c) {
        StringBuilder sb = new StringBuilder(64);
        sb.append(c.getString()).append('\u0000');
        net.minecraft.network.chat.Style s = c.getStyle();
        if (s != null) {
            sb.append(s.getColor() == null ? "-" : s.getColor().getValue()).append('/');
            sb.append(s.getFont() == null ? "-" : s.getFont()).append('/');
            sb.append(s.isBold()).append(s.isItalic()).append(s.isUnderlined())
                    .append(s.isStrikethrough()).append(s.isObfuscated());
        }
        return sb.toString();
    }

    /** 给 GUI 字符串用：命中译文就返回中文，否则原样返回。 */
    /** 调试用：各车道排队情况。 */
    public static String engineLaneMetrics() {
        TranslationEngine e = engine;
        return e == null ? "" : e.laneMetrics();
    }

    /** 在指定车道上执行翻译请求（对话等模块用）。 */
    public static <T> T withLane(java.util.concurrent.ExecutorService lane,
                                 java.util.function.Supplier<T> body) {
        TranslationEngine e = engine;
        if (e == null || lane == null) {
            return body.get();
        }
        java.util.concurrent.ExecutorService previous = e.currentLane();
        e.setThreadLane(lane);
        try {
            return body.get();
        } finally {
            e.setThreadLane(previous);
        }
    }

    /** 调试指标：每 30 秒打印各车道排队（debugMetrics 开启时）。 */
    private static void startLaneMetrics() {
        Thread thread = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(30_000L);
                } catch (InterruptedException interrupted) {
                    return;
                }
                try {
                    LinguaConfig c = config;
                    if (c == null || !c.debugMetrics) {
                        continue;
                    }
                    TranslationEngine e = engine;
                    if (e == null) {
                        continue;
                    }
                    LinguaFrancaTranslate.LOG.info("[lingua] lanes {}", e.laneMetrics());
                } catch (Throwable ignored) {
                }
            }
        }, "lingua-lane-metrics");
        thread.setDaemon(true);
        thread.start();
    }

    /** 悬停提示：走 tooltip 车道。 */
    public static Component safeTooltip(Component input) {
        TranslationEngine e = engine;
        return e == null ? safe(input) : withLane(e.tooltipLane(), () -> safe(input));
    }

    /** 悬停提示纯文本片段：走 tooltip 车道，命中缓存/词表返回译文，未命中异步排队并返回原文。 */
    public static String translateTooltipSegment(String text, java.util.Set<String> protect) {
        if (text == null || text.isBlank()) {
            return text;
        }
        TranslationEngine e = engine;
        return e == null
                ? translateString(text, protect)
                : withLane(e.tooltipLane(), () -> translateString(text, protect));
    }

    /** 仅查本地缓存与词表（绝不发起网络请求），用于给译文内的彩色高亮短语回填原色。 */
    public static String lookupLocalOnly(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String clean = text.indexOf('\u00a7') >= 0
                ? net.minecraft.ChatFormatting.stripFormatting(text).trim()
                : text.trim();
        if (clean.isEmpty()) {
            return null;
        }
        String memo = HIT.get(clean);
        if (memo != null) {
            return cleanTranslated(memo);
        }
        TranslationEngine e = engine;
        if (e == null || !Normalizer.hasLatinLetter(clean)) {
            return null;
        }
        TranslationEngine.Result res = e.lookupOnly(clean);
        if (res == null || res.text() == null || res.text().isBlank()) {
            return null;
        }
        String out = cleanTranslated(com.linguafranca.core.TermFix.apply(Normalizer.sanitize(res.text())));
        return (out == null || out.isBlank() || out.equals(clean)) ? null : out;
    }

    /**
     * 供 Wynncraft 对话框 NPC 名牌专用：不做在线玩家名掩码（避免在线玩家与 NPC 重名如 Alvin/Ope 导致 NPC 名不翻译）。
     */
    public static String lookupDialogueNpcLocal(String npcName) {
        if (npcName == null || npcName.isBlank()) {
            return null;
        }
        TranslationEngine e = engine;
        if (e == null || !Normalizer.hasLatinLetter(npcName) || Normalizer.isMostlyCjk(npcName) || looksLikeCommandOrUrl(npcName)) {
            return null;
        }
        TranslationEngine.Result res = e.lookupOnly(npcName);
        if (res == null || res.text() == null || res.text().isBlank()) {
            return null;
        }
        String out = cleanTranslated(com.linguafranca.core.TermFix.apply(Normalizer.sanitize(res.text())));
        return (out == null || out.isBlank() || out.equalsIgnoreCase(npcName.trim())) ? null : out;
    }

    /** 供 Wynncraft 对话框 NPC 名牌专用：在 tooltip 高优先车道排队翻译 NPC 名称（不掩码 NPC 本身）。 */
    public static void enqueueDialogueNpc(String npcName) {
        if (npcName == null || npcName.isBlank() || autoTranslationSuppressed()) {
            return;
        }
        TranslationEngine e = engine;
        if (e == null || !e.hasBackend() || !Normalizer.hasLatinLetter(npcName)
                || Normalizer.isMostlyCjk(npcName) || looksLikeCommandOrUrl(npcName)) {
            return;
        }
        withLane(e.tooltipLane(), () -> e.quickWithEnqueue(npcName));
    }

    /**
     * 供 Wynncraft 对话框专用：仅查本地词表/缓存（带玩家名与命令占位保护），绝不发起网络请求。
     */
    public static String lookupDialogueLocal(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        TranslationEngine e = engine;
        if (e == null || !Normalizer.hasLatinLetter(text) || Normalizer.isMostlyCjk(text)) {
            return null;
        }
        NameGuard.Masked masked = NameGuard.mask(text);
        if (NameGuard.isOnlyPlaceholders(masked.text())) {
            return null;
        }
        TranslationEngine.Result res = e.lookupOnly(masked.text());
        if (res == null || res.text() == null || res.text().isBlank()) {
            return null;
        }
        String rawOut = res.text();
        if (masked.hasCommandToken()
                && (!masked.allCommandTokensPresent(rawOut) || CORRUPTED_SLASH_ZH.matcher(rawOut).find())) {
            return null;
        }
        String out = cleanTranslated(com.linguafranca.core.TermFix.apply(Normalizer.sanitize(masked.restore(rawOut))));
        return (out == null || out.isBlank() || out.equalsIgnoreCase(text.trim())) ? null : out;
    }

    /**
     * 供 Wynncraft 对话框专用：在 tooltip 高优先车道上异步排队单条完整句（保留原文大小写与玩家名保护）。
     */
    public static void enqueueDialogueTranslation(String text) {
        if (text == null || text.isBlank() || autoTranslationSuppressed()) {
            return;
        }
        TranslationEngine e = engine;
        if (e == null || !e.hasBackend() || !Normalizer.hasLatinLetter(text) || Normalizer.isMostlyCjk(text)) {
            return;
        }
        NameGuard.Masked masked = NameGuard.mask(text);
        if (NameGuard.isOnlyPlaceholders(masked.text())) {
            return;
        }
        withLane(e.tooltipLane(), () -> e.quickWithEnqueue(masked.text()));
    }

    /** 对话模块查询当前是否配置了可用在线翻译后端（未配置或兼容暂停时为 false）。 */
    public static boolean hasDialogueBackend() {
        TranslationEngine e = engine;
        return !autoTranslationSuppressed() && e != null && e.hasBackend();
    }

    /**
     * 对话打字机前缀查缓存：仅匹配本地缓存中唯一的完整句，供已缓存/导入词库直接同步逐字出中文（0 token）。
     */
    public static com.linguafranca.core.TranslationCache.PrefixMatch findDialoguePrefixLocal(String prefix) {
        if (prefix == null || prefix.length() < 6) {
            return null;
        }
        TranslationEngine e = engine;
        if (e == null || !Normalizer.hasLatinLetter(prefix) || Normalizer.isMostlyCjk(prefix)) {
            return null;
        }
        com.linguafranca.core.TranslationCache cache = e.cache();
        if (cache == null) {
            return null;
        }
        NameGuard.Masked masked = NameGuard.mask(prefix);
        String lowerPrefix = Normalizer.cacheKey(Normalizer.clean(masked.text()));
        if (lowerPrefix.length() < 6) {
            return null;
        }
        com.linguafranca.core.TranslationCache.PrefixMatch hit =
                cache.findUniqueCompletePrefix(lowerPrefix, !masked.tokens().isEmpty());
        if (hit == null) {
            return null;
        }
        String restoredKey = masked.restore(hit.key());
        String restoredText = cleanTranslated(com.linguafranca.core.TermFix.apply(
                Normalizer.sanitize(masked.restore(hit.text()))));
        if (restoredText == null || restoredText.isBlank()) {
            return null;
        }
        return new com.linguafranca.core.TranslationCache.PrefixMatch(restoredKey, restoredText);
    }

    /** 读取本次运行内存里保留的带 {@code <c1>} 行内颜色标记的对话译文（不写入持久 TSV）。 */
    public static String lookupDialogueTaggedMemory(String plainEn) {
        if (plainEn == null || plainEn.isBlank()) {
            return null;
        }
        String key = Normalizer.cacheKey(Normalizer.clean(plainEn));
        return key.isEmpty() ? null : DIALOGUE_TAGGED_HIT.get(key);
    }

    /**
     * 带行内颜色标记的对话分句翻译：送 DeepSeek 保留 {@code <c1>...</c1>}，
     * 返回后把干净纯中文与高亮词对写入本地持久缓存（绝不污染 TSV），带标记版仅留内存供即刻上色。
     */
    public static void enqueueDialogueTagged(
            String plainEn,
            String taggedEn,
            java.util.List<String> highlightSources
    ) {
        if (plainEn == null || plainEn.isBlank() || taggedEn == null || taggedEn.isBlank() || autoTranslationSuppressed()) {
            return;
        }
        TranslationEngine e = engine;
        if (e == null || !e.hasBackend() || !Normalizer.hasLatinLetter(plainEn) || Normalizer.isMostlyCjk(plainEn)) {
            return;
        }
        NameGuard.Masked maskedTagged = NameGuard.mask(taggedEn);
        if (NameGuard.isOnlyPlaceholders(maskedTagged.text())) {
            return;
        }
        e.translateRawOnLane(maskedTagged.text(), e.tooltipLane()).thenAccept(rawOut -> {
            if (rawOut == null || rawOut.isBlank()) {
                return;
            }
            if (maskedTagged.hasCommandToken()
                    && (!maskedTagged.allCommandTokensPresent(rawOut) || CORRUPTED_SLASH_ZH.matcher(rawOut).find())) {
                return;
            }
            String restoredTagged = cleanTranslated(com.linguafranca.core.TermFix.apply(
                    Normalizer.sanitize(maskedTagged.restore(rawOut))));
            if (restoredTagged == null || restoredTagged.isBlank()) {
                return;
            }
            String plainZh = DIALOGUE_COLOR_TAG.matcher(restoredTagged).replaceAll("").trim();
            if (plainZh.isBlank() || plainZh.equalsIgnoreCase(plainEn.trim())) {
                return;
            }
            String rawKey = Normalizer.cacheKey(Normalizer.clean(plainEn));
            if (!rawKey.isEmpty()) {
                if (DIALOGUE_TAGGED_HIT.size() > 2048) {
                    DIALOGUE_TAGGED_HIT.clear();
                }
                DIALOGUE_TAGGED_HIT.put(rawKey, restoredTagged);
            }
            cacheDialogueFull(plainEn, plainZh);
            if (highlightSources != null && !highlightSources.isEmpty()) {
                com.linguafranca.core.TranslationCache cache = e.cache();
                if (cache != null) {
                    java.util.regex.Matcher m = DIALOGUE_COLOR_PAIR.matcher(restoredTagged);
                    while (m.find()) {
                        try {
                            int idx = Integer.parseInt(m.group(1)) - 1;
                            if (idx < 0 || idx >= highlightSources.size()) {
                                continue;
                            }
                            String hlEn = highlightSources.get(idx);
                            String hlZh = m.group(2) == null ? "" : m.group(2).trim();
                            if (hlEn == null || hlEn.trim().length() < 3 || hlZh.isEmpty() || hlZh.equalsIgnoreCase(hlEn.trim())) {
                                continue;
                            }
                            String hlKey = Normalizer.cacheKey(Normalizer.clean(hlEn));
                            if (hlKey.isEmpty()) {
                                continue;
                            }
                            com.linguafranca.core.TranslationCache.Entry prev = cache.get(hlKey);
                            if (prev == null || !com.linguafranca.core.TranslationCache.isUserOverride(prev.source())) {
                                cache.put(hlKey, hlZh, "deepseek");
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
        });
    }

    /** 把多句拼接完成的完整对话持久化写入本地缓存，下次对话直接 0 token 同步打字机命中。 */
    public static void cacheDialogueFull(String originalEn, String plainZh) {
        if (originalEn == null || originalEn.isBlank() || plainZh == null || plainZh.isBlank()) {
            return;
        }
        TranslationEngine e = engine;
        if (e == null) {
            return;
        }
        com.linguafranca.core.TranslationCache cache = e.cache();
        if (cache == null) {
            return;
        }
        String cleanZh = cleanTranslated(com.linguafranca.core.TermFix.apply(
                Normalizer.sanitize(DIALOGUE_COLOR_TAG.matcher(plainZh).replaceAll("").trim())));
        if (cleanZh == null || cleanZh.isBlank() || cleanZh.equalsIgnoreCase(originalEn.trim())) {
            return;
        }
        NameGuard.Masked masked = NameGuard.mask(originalEn);
        String key = Normalizer.cacheKey(Normalizer.clean(masked.text()));
        if (key.isEmpty()) {
            return;
        }
        String valueToStore = reapplyPlaceholders(cleanZh, masked);
        if (valueToStore == null) {
            // 占位符未能安全回填时退回原文键，绝不写坏缓存
            key = Normalizer.cacheKey(Normalizer.clean(originalEn));
            valueToStore = cleanZh;
        }
        com.linguafranca.core.TranslationCache.Entry prev = cache.get(key);
        if (prev != null && com.linguafranca.core.TranslationCache.isUserOverride(prev.source())) {
            return;
        }
        cache.put(key, valueToStore, "deepseek");
    }

    private static String reapplyPlaceholders(String zh, NameGuard.Masked masked) {
        if (masked == null || masked.tokens().isEmpty()) {
            return zh;
        }
        String out = zh;
        for (int i = 0; i < masked.tokens().size(); i++) {
            String tok = masked.tokens().get(i);
            int idx = out.indexOf(tok);
            if (idx < 0) {
                return null;
            }
            out = out.substring(0, idx) + "{{" + i + "}}" + out.substring(idx + tok.length());
        }
        return out;
    }

    /** HUD（Tab/记分板/Boss 条/动作栏）：走 hud 车道。 */
    public static Component safeHud(Component input) {
        TranslationEngine e = engine;
        return e == null ? safe(input) : withLane(e.hudLane(), () -> safe(input));
    }

    /** 顶部自定义 BossBar 零偏移覆盖开关（不依赖 tabBossServers，因仅接管 boss_bar_1/2/3 且保持 0 偏移）。 */
    public static boolean bossBarOverlayEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && !c.compatSafeMode && c.translateBossBar;
    }

    /** Tab 页眉/页脚开关：所有服务器均可安全翻译纯文本行（自动跳过 Logo 贴图与玩家名条目）。 */
    public static boolean tabHeaderFooterEnabled() {
        LinguaConfig c = config;
        return c != null && c.enabled && !c.compatSafeMode && c.translateTabList;
    }

    /**
     * 安全翻译 Tab 列表页眉/页脚：
     * - 白名单服务器（如 Wynncraft）沿用原有 {@link #safeHud(Component)}；
     * - 其它服务器逐行仅翻译使用默认字体且不含 PUA 图标的纯文本行，自动保留域名/命令（如 {@code play.originrealms.com}）
     *   与顶部贴图 Logo（如 {@code ORIGIN REALMS}），同时保留单行内数字/高亮词颜色。
     */
    public static Component safeTabHeaderFooter(Component input) {
        if (input == null) {
            return null;
        }
        if (tabBossEnabled(true)) {
            return safeHud(input);
        }
        if (!tabHeaderFooterEnabled()) {
            return input;
        }
        return translateTabHeaderFooterLines(input, TextTranslator::translateHudSegment);
    }

    /** 翻译普通默认字体的成就/通知 Toast 标题（整行合并翻译并保留行内高亮色，如黄色 /collect）。 */
    public static Component translateToastPlain(Component input) {
        if (input == null || autoTranslationSuppressed() || !advancementsEnabled()) {
            return input;
        }
        LinguaConfig cfg = config;
        if (cfg != null && cfg.compatSafeMode) {
            return input;
        }
        return translateTabHeaderFooterLines(input, TextTranslator::translateHudSegment);
    }

    private record TabPiece(String text, net.minecraft.network.chat.Style style) {
    }

    static Component translateTabHeaderFooterLines(
            Component input,
            java.util.function.Function<String, String> translator
    ) {
        if (input == null || translator == null) {
            return input;
        }
        java.util.List<java.util.List<TabPiece>> lines = new java.util.ArrayList<>();
        lines.add(new java.util.ArrayList<>());
        input.visitUnbounded((style, part) -> {
            if (part == null || part.isEmpty()) {
                return java.util.Optional.empty();
            }
            net.minecraft.network.chat.Style st = style == null ? net.minecraft.network.chat.Style.EMPTY : style;
            int start = 0;
            int nl;
            while ((nl = part.indexOf('\n', start)) >= 0) {
                if (nl > start) {
                    lines.get(lines.size() - 1).add(new TabPiece(part.substring(start, nl), st));
                }
                lines.add(new java.util.ArrayList<>());
                start = nl + 1;
            }
            if (start < part.length()) {
                lines.get(lines.size() - 1).add(new TabPiece(part.substring(start), st));
            }
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);

        boolean changed = false;
        MutableComponent out = Component.empty();
        for (int li = 0; li < lines.size(); li++) {
            if (li > 0) {
                out.append(Component.literal("\n"));
            }
            java.util.List<TabPiece> pieces = lines.get(li);
            if (pieces.isEmpty()) {
                continue;
            }
            boolean safePlain = true;
            StringBuilder lineBuf = new StringBuilder();
            for (TabPiece p : pieces) {
                if (!isDefaultOrUnspecifiedFont(p.style()) || hasSurrogateOrGlyph(p.text())) {
                    safePlain = false;
                    break;
                }
                lineBuf.append(p.text());
            }
            if (!safePlain) {
                for (TabPiece p : pieces) {
                    out.append(Component.literal(p.text()).setStyle(p.style()));
                }
                continue;
            }
            String fullLine = lineBuf.toString();
            int leadEnd = 0;
            while (leadEnd < fullLine.length() && Character.isWhitespace(fullLine.charAt(leadEnd))) {
                leadEnd++;
            }
            int tailStart = fullLine.length();
            while (tailStart > leadEnd && Character.isWhitespace(fullLine.charAt(tailStart - 1))) {
                tailStart--;
            }
            String core = fullLine.substring(leadEnd, tailStart);
            String zh = null;
            if (shouldTranslateTabLine(core)) {
                zh = translator.apply(core);
            }
            if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(core)) {
                for (TabPiece p : pieces) {
                    out.append(Component.literal(p.text()).setStyle(p.style()));
                }
                continue;
            }
            changed = true;
            String lead = fullLine.substring(0, leadEnd);
            String tail = fullLine.substring(tailStart);
            net.minecraft.network.chat.Style baseStyle = dominantTabStyle(pieces);
            if (!lead.isEmpty()) {
                out.append(Component.literal(lead).setStyle(baseStyle));
            }
            appendStyledTabLine(out, zh, baseStyle, pieces);
            if (!tail.isEmpty()) {
                out.append(Component.literal(tail).setStyle(baseStyle));
            }
        }
        return changed ? out : input;
    }

    private static boolean isDefaultOrUnspecifiedFont(net.minecraft.network.chat.Style style) {
        if (style == null) {
            return true;
        }
        net.minecraft.network.chat.FontDescription font = style.getFont();
        if (font == null || font.equals(net.minecraft.network.chat.FontDescription.DEFAULT)) {
            return true;
        }
        if (font instanceof net.minecraft.network.chat.FontDescription.Resource res) {
            net.minecraft.resources.Identifier id = res.id();
            return id == null || ("minecraft".equals(id.getNamespace()) && "default".equals(id.getPath()));
        }
        return false;
    }

    private static boolean shouldTranslateTabLine(String core) {
        if (core.length() < 3 || Normalizer.isMostlyCjk(core) || looksLikeCommandOrUrl(core)) {
            return false;
        }
        int run = 0;
        int longest = 0;
        for (int i = 0; i < core.length(); i++) {
            char c = core.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                run++;
                if (run > longest) {
                    longest = run;
                }
            } else {
                run = 0;
            }
        }
        return longest >= 3;
    }

    private static net.minecraft.network.chat.Style dominantTabStyle(java.util.List<TabPiece> pieces) {
        java.util.Map<net.minecraft.network.chat.Style, Integer> counts = new java.util.LinkedHashMap<>();
        net.minecraft.network.chat.Style best = pieces.get(0).style();
        int bestCount = -1;
        for (TabPiece p : pieces) {
            int n = p.text().trim().length();
            if (n <= 0) {
                continue;
            }
            int total = counts.merge(p.style(), n, Integer::sum);
            if (total > bestCount) {
                bestCount = total;
                best = p.style();
            }
        }
        return best;
    }

    private static void appendStyledTabLine(
            MutableComponent out,
            String zh,
            net.minecraft.network.chat.Style baseStyle,
            java.util.List<TabPiece> pieces
    ) {
        net.minecraft.network.chat.Style baseCjk = cjkStyle(baseStyle);
        net.minecraft.network.chat.Style[] perChar = new net.minecraft.network.chat.Style[zh.length()];
        java.util.Arrays.fill(perChar, baseCjk);
        int searchFrom = 0;
        for (TabPiece p : pieces) {
            if (p.style().equals(baseStyle)) {
                continue;
            }
            String token = p.text().trim();
            if (token.isEmpty()) {
                continue;
            }
            int at = zh.indexOf(token, searchFrom);
            if (at < 0) {
                at = zh.indexOf(token);
            }
            if (at >= 0) {
                net.minecraft.network.chat.Style hi = cjkStyle(p.style());
                for (int k = at; k < at + token.length() && k < perChar.length; k++) {
                    perChar[k] = hi;
                }
                searchFrom = at + token.length();
            }
        }
        int i = 0;
        while (i < zh.length()) {
            net.minecraft.network.chat.Style st = perChar[i];
            int j = i + 1;
            while (j < zh.length() && perChar[j].equals(st)) {
                j++;
            }
            out.append(Component.literal(zh.substring(i, j)).setStyle(st));
            i = j;
        }
    }

    /** HUD 纯文本片段：走 hud 车道，命中缓存/词表返回译文，未命中异步排队并返回 null。 */
    public static String translateHudSegment(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        TranslationEngine e = engine;
        if (e == null) {
            return null;
        }
        String zh = withLane(e.hudLane(), () -> lookup(text, java.util.Set.of()));
        return zh == null || zh.isBlank() || zh.equalsIgnoreCase(text) ? null : cleanTranslated(zh);
    }

    /** 世界内文本（木牌/浮空字/实体名）：走 world 车道。 */
    public static Component safeWorld(Component input) {
        TranslationEngine e = engine;
        return e == null ? safe(input) : withLane(e.worldLane(), () -> safe(input));
    }

    public static String translateString(String text) {
        return translateString(text, java.util.Set.of());
    }

    private static String translateString(String text, java.util.Set<String> protect) {
        String outText = translateString0(text, protect);
        logLeak("translateString", outText);
        return outText;
    }

    private static String translateString0(String text, java.util.Set<String> protect) {
        if (autoTranslationSuppressed()) return text;

        if (text == null || text.isBlank()) {
            return text;
        }
        String translated = lookup(text, protect == null ? java.util.Set.of() : protect);
        return cleanTranslated(translated != null ? translated : text);
    }

    /** 木牌这类多行文本：先整块批量排队，避免一行一个请求。 */
    /** 别的模组（目前是 Wynntils）打开自己的界面时，暂停自动翻译。
     *  这些模组要靠原始英文解析服务器 GUI，读到中文会解析失败；它们自己的 UI 文本走 translateUi。 */
    /** 显式调用（其它模组通过 translateUi / translateUiComponent）时跳过“像玩家名”的启发式。 */
    private static final ThreadLocal<Boolean> EXPLICIT =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static final ThreadLocal<Boolean> BYPASS =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static boolean autoTranslationSuppressed() {
        if (Boolean.TRUE.equals(BYPASS.get())) return false;
        try {
            net.minecraft.client.gui.screens.Screen screen =
                    net.minecraft.client.Minecraft.getInstance().gui.screen();
            return screen != null && screen.getClass().getName().startsWith("com.wynntils.");
        } catch (Throwable t) {
            return false;
        }
    }

    /** 别的模组显式请求翻译一个组件（保留样式）：不受“Wynntils 界面静默”影响。 */
    public static net.minecraft.network.chat.Component translateUiComponent(
            net.minecraft.network.chat.Component c) {
        if (c == null) {
            return null;
        }
        boolean previous = Boolean.TRUE.equals(BYPASS.get());
        boolean previousExplicit = Boolean.TRUE.equals(EXPLICIT.get());
        BYPASS.set(Boolean.TRUE);
        EXPLICIT.set(Boolean.TRUE);
        try {
            return stripLegacy(translate(c));
        } finally {
            BYPASS.set(previous);
            EXPLICIT.set(previousExplicit);
        }
    }

    /** 给其它客户端模组（如 Wynntils 内容手册）用的 UI 文本翻译：跳过“像玩家名”的启发式判断。
     *  命中缓存直接返回中文；未命中先返回原文并异步排队，下一帧再取回中文。 */
    public static String translateUi(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        if (text.indexOf('\u00a7') >= 0) {
            text = net.minecraft.ChatFormatting.stripFormatting(text);
        }
        TranslationEngine e = engine;
        if (e == null || !Normalizer.hasLatinLetter(text)) {
            return text;
        }
        String memo = HIT.get(text);
        if (memo != null) {
            return cleanTranslated(memo);
        }
        TranslationEngine.Result now = e.quickWithEnqueue(text.trim());
        if (now == null || now.pending() || now.text() == null || now.text().isBlank()) {
            return text;
        }
        return cleanTranslated(now.text());
    }

    /**
     * 安全批量预取（供浮空字/计分板调用）：
     * 过滤掉伤害数字、血条、纯图标、世界服玩家名标牌（如 {@code [EU19] PlayerName}）及已缓存项，
     * 并经 {@link NameGuard} 掩码保护玩家名与命令后再送入 {@code prefetch}，绝不白烧 API token。
     */
    public static void prefetchLines(java.util.List<String> texts) {
        TranslationEngine e = engine;
        if (e == null || texts == null || texts.isEmpty() || autoTranslationSuppressed()) {
            return;
        }
        java.util.List<String> filtered = filterPrefetchLines(texts, e);
        if (!filtered.isEmpty()) {
            e.prefetch(filtered);
        }
    }

    static java.util.List<String> filterPrefetchLines(java.util.List<String> texts, TranslationEngine e) {
        if (texts == null || texts.isEmpty()) {
            return java.util.List.of();
        }
        java.util.List<String> out = new java.util.ArrayList<>(texts.size());
        for (String raw : texts) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String cleaned = Normalizer.clean(raw).trim();
            if (cleaned.length() <= 2
                    || !Normalizer.hasLatinLetter(cleaned)
                    || Normalizer.isMostlyCjk(cleaned)
                    || looksLikeCommandOrUrl(cleaned)) {
                continue;
            }
            java.util.regex.Matcher worldPlayer = WORLD_PLAYER_TAG.matcher(cleaned);
            if (worldPlayer.matches()) {
                learnPlayerName(worldPlayer.group(1));
                continue;
            }
            if (longestAsciiLetterRun(cleaned) < 3) {
                continue;
            }
            if (NameGuard.isOnlyName(cleaned)
                    || NameGuard.isLikelyHandle(cleaned)
                    || RANK_NAME.matcher(cleaned).matches()) {
                continue;
            }
            if (HIT.containsKey(cleaned) || SKIP.contains(cleaned)) {
                continue;
            }
            NameGuard.Masked masked = NameGuard.mask(cleaned);
            String mText = masked.text();
            if (mText.isBlank() || NameGuard.isOnlyPlaceholders(mText) || longestAsciiLetterRun(mText) < 3) {
                continue;
            }
            if (e != null && e.lookupOnly(mText) != null) {
                continue;
            }
            out.add(mText);
        }
        return out;
    }

    private static int longestAsciiLetterRun(String s) {
        int run = 0;
        int best = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                run++;
                if (run > best) {
                    best = run;
                }
            } else {
                run = 0;
            }
        }
        return best;
    }

    /** 悬停整块提示：先合并成一次批量请求，再逐行替换。 */
    /** 把 FormattedCharSequence 翻译后重建，样式沿用原文第一个字符的样式。 */
    private record SeqCacheEntry(net.minecraft.util.FormattedCharSequence out, boolean complete, long revision, long until) {
    }

    /** tooltip 的行对象每帧都会重建，按对象缓存一次，避免重复切段和查表；半翻译条目会在新译文回包后立刻重算。 */
    private static final java.util.Map<net.minecraft.util.FormattedCharSequence, SeqCacheEntry> SEQ_CACHE =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** 兜底：把返回给渲染器的字符序列里残留的 § 代码全部剥掉（无论它来自模型还是原文）。 */
    private static net.minecraft.util.FormattedCharSequence stripSequence(
            net.minecraft.util.FormattedCharSequence seq) {
        if (seq == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        java.util.List<net.minecraft.network.chat.Style> styles = new java.util.ArrayList<>();
        seq.accept((index, style, codepoint) -> {
            sb.appendCodePoint(codepoint);
            for (int k = 0; k < Character.charCount(codepoint); k++) {
                styles.add(style);
            }
            return true;
        });
        String s = sb.toString();
        if (s.indexOf('\u00a7') < 0) {
            return seq;
        }
        java.util.List<net.minecraft.util.FormattedCharSequence> parts = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        net.minecraft.network.chat.Style curStyle = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00a7' && i + 1 < s.length()) {
                i++;
                continue;
            }
            net.minecraft.network.chat.Style style = styles.get(i);
            if (curStyle == null) {
                curStyle = style;
            } else if (!style.equals(curStyle)) {
                parts.add(net.minecraft.util.FormattedCharSequence.forward(cur.toString(), curStyle));
                cur.setLength(0);
                curStyle = style;
            }
            cur.append(c);
        }
        if (cur.length() > 0) {
            parts.add(net.minecraft.util.FormattedCharSequence.forward(cur.toString(), curStyle));
        }
        return parts.isEmpty()
                ? net.minecraft.util.FormattedCharSequence.EMPTY
                : net.minecraft.util.FormattedCharSequence.composite(parts);
    }

    public static net.minecraft.util.FormattedCharSequence translateSequence(
            net.minecraft.util.FormattedCharSequence seq) {
        if (seq == null) {
            return null;
        }
        long rev = currentRevision();
        SeqCacheEntry hit = SEQ_CACHE.get(seq);
        if (hit != null && (hit.complete()
                || (hit.revision() == rev && System.currentTimeMillis() < hit.until()))) {
            return stripSequence(hit.out());
        }
        boolean prevPending = Boolean.TRUE.equals(SAW_PENDING.get());
        SAW_PENDING.set(Boolean.FALSE);
        net.minecraft.util.FormattedCharSequence out;
        boolean partialPending;
        try {
            out = stripSequence(translateSequence0(seq));
            partialPending = Boolean.TRUE.equals(SAW_PENDING.get());
        } finally {
            SAW_PENDING.set(prevPending);
        }
        if (out != seq) {
            if (SEQ_CACHE.size() > 2048) {
                SEQ_CACHE.clear();
            }
            SEQ_CACHE.put(seq, new SeqCacheEntry(
                    out,
                    !partialPending,
                    rev,
                    partialPending ? System.currentTimeMillis() + 350L : Long.MAX_VALUE
            ));
        }
        return out;
    }

    private static net.minecraft.util.FormattedCharSequence translateSequence0(
            net.minecraft.util.FormattedCharSequence seq) {
        if (seq == null) {
            return null;
        }
        java.util.List<String> texts = new java.util.ArrayList<>();
        java.util.List<net.minecraft.network.chat.Style> styles = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        net.minecraft.network.chat.Style[] curStyle = new net.minecraft.network.chat.Style[1];
        boolean[] tooLong = new boolean[1];
        seq.accept((index, style, codepoint) -> {
            if (curStyle[0] == null) {
                curStyle[0] = style;
            } else if (!curStyle[0].equals(style)) {
                texts.add(cur.toString());
                styles.add(curStyle[0]);
                cur.setLength(0);
                curStyle[0] = style;
            }
            if (cur.length() < 400) {
                cur.appendCodePoint(codepoint);
            } else {
                tooLong[0] = true;
            }
            return true;
        });
        texts.add(cur.toString());
        styles.add(curStyle[0]);
        if (tooLong[0]) {
            return seq;
        }
        // 整行先做一次“卖家/由 xx 制作”之类标签识别，把名字保护起来再逐段翻译
        java.util.Set<String> protect = new java.util.HashSet<>();
        try {
            String joinedLine = String.join(" ", texts);
            protect.addAll(NameGuard.protectedTokens(joinedLine));
            protect.addAll(NameGuard.contextRankTokens(joinedLine));
            protect.addAll(NameGuard.knownNames());
        } catch (Throwable ignored) {
        }

        net.minecraft.util.FormattedCharSequence termFixed = termFixedSequence(texts, styles);
        if (termFixed != null) {
            return termFixed;
        }

        java.util.List<net.minecraft.util.FormattedCharSequence> parts = new java.util.ArrayList<>();
        boolean changed = false;
        StringBuilder rawJoined = new StringBuilder();
        for (String t : texts) {
            if (t != null && !t.isEmpty()) {
                rawJoined.append(t.indexOf('\u00a7') >= 0 ? net.minecraft.ChatFormatting.stripFormatting(t) : t);
            }
        }
        String rawLine = rawJoined.toString();
        boolean tryMergeSeq = texts.size() > 1
                && (rawLine.indexOf('%') >= 0 || STOCK_LEFT_HINT.matcher(rawLine).find());
        if (tryMergeSeq) {
            java.util.List<InlinePart> seqParts = new java.util.ArrayList<>();
            for (int i = 0; i < texts.size(); i++) {
                String run = texts.get(i);
                net.minecraft.network.chat.Style style = styles.get(i);
                if (run.indexOf('\u00a7') >= 0) {
                    run = net.minecraft.ChatFormatting.stripFormatting(run);
                }
                if (run.isEmpty()) {
                    continue;
                }
                if (containsCjk(run)) {
                    seqParts.add(new InlinePart(run, style, false, false, null, null));
                    continue;
                }
                int k = 0;
                while (k < run.length()) {
                    boolean ascii = run.charAt(k) <= 0x7E;
                    int j = k + 1;
                    while (j < run.length() && (run.charAt(j) <= 0x7E) == ascii) {
                        j++;
                    }
                    seqParts.add(new InlinePart(run.substring(k, j), style, false, ascii, null, null));
                    k = j;
                }
            }
            java.util.function.BiConsumer<String, net.minecraft.network.chat.Style> sink =
                    (s, st) -> parts.add(net.minecraft.util.FormattedCharSequence.forward(s, st));
            boolean[] mergedChanged = new boolean[1];
            int idx = 0;
            while (idx < seqParts.size()) {
                int pctEnd = matchSplitPercent(seqParts, idx, protect);
                if (pctEnd > idx + 1) {
                    emitMergedPercentGroup(sink, seqParts, idx, pctEnd, mergedChanged, s -> translateString(s, protect));
                    idx = pctEnd;
                    continue;
                }
                int leftEnd = matchSplitStockLeft(seqParts, idx, protect);
                if (leftEnd > idx + 1) {
                    emitMergedStockLeft(sink, seqParts, idx, leftEnd, mergedChanged);
                    idx = leftEnd;
                    continue;
                }
                InlinePart p = seqParts.get(idx);
                String piece = p.text();
                net.minecraft.network.chat.Style style = p.style();
                if (containsCjk(piece)) {
                    String fixed = com.linguafranca.core.TermFix.apply(piece);
                    if (!fixed.equals(piece)) {
                        mergedChanged[0] = true;
                        parts.add(net.minecraft.util.FormattedCharSequence.forward(fixed, style));
                    } else {
                        parts.add(net.minecraft.util.FormattedCharSequence.forward(piece, style));
                    }
                    idx++;
                    continue;
                }
                if (p.ascii()) {
                    String trimmedPiece = piece.trim();
                    if (!trimmedPiece.isEmpty()
                            && (NameGuard.isProtectedToken(protect, trimmedPiece)
                            || NameGuard.isKnownName(trimmedPiece)
                            || NameGuard.isLikelyHandle(trimmedPiece))) {
                        parts.add(net.minecraft.util.FormattedCharSequence.forward(piece, style));
                        idx++;
                        continue;
                    }
                    String zh = translateString(piece, protect);
                    if (!zh.equals(piece)) {
                        mergedChanged[0] = true;
                        parts.add(net.minecraft.util.FormattedCharSequence.forward(zh, cjkFont(style)));
                        idx++;
                        continue;
                    }
                }
                String fixed = com.linguafranca.core.TermFix.apply(piece);
                if (!fixed.equals(piece)) {
                    mergedChanged[0] = true;
                    parts.add(net.minecraft.util.FormattedCharSequence.forward(fixed, style));
                } else {
                    parts.add(net.minecraft.util.FormattedCharSequence.forward(piece, style));
                }
                idx++;
            }
            if (!mergedChanged[0]) {
                return seq;
            }
            return net.minecraft.util.FormattedCharSequence.composite(parts);
        }
        for (int i = 0; i < texts.size(); i++) {
            String run = texts.get(i);
            net.minecraft.network.chat.Style style = styles.get(i);
            if (run.indexOf('\u00a7') >= 0) {
                // 关键：不能把 §7 里的 7 当成正文送去翻译，否则译文会带回 “7/F” 前缀
                run = net.minecraft.ChatFormatting.stripFormatting(run);
            }
            if (run.isEmpty()) {
                continue;
            }
            // 已包含中文的样式段（如 ItemStackMixin 已译完的 "Cosmo 之帽"、"按 Shift 退出"）不再切出英文词二次机翻
            if (containsCjk(run)) {
                String fixed = com.linguafranca.core.TermFix.apply(run);
                if (!fixed.equals(run)) {
                    changed = true;
                    parts.add(net.minecraft.util.FormattedCharSequence.forward(fixed, style));
                } else {
                    parts.add(net.minecraft.util.FormattedCharSequence.forward(run, style));
                }
                continue;
            }
            // 同一样式内部再按 ASCII / 图标切：图标段保留原字体，文字段单独翻译
            int k = 0;
            while (k < run.length()) {
                boolean ascii = run.charAt(k) <= 0x7E;
                int j = k + 1;
                while (j < run.length() && (run.charAt(j) <= 0x7E) == ascii) {
                    j++;
                }
                String piece = run.substring(k, j);
                if (ascii) {
                    String trimmedPiece = piece.trim();
                    if (!trimmedPiece.isEmpty()
                            && (NameGuard.isProtectedToken(protect, trimmedPiece)
                            || NameGuard.isKnownName(trimmedPiece)
                            || NameGuard.isLikelyHandle(trimmedPiece))) {
                        parts.add(net.minecraft.util.FormattedCharSequence.forward(piece, style));
                        k = j;
                        continue;
                    }
                    String zh = translateString(piece, protect);
                    if (!zh.equals(piece)) {
                        changed = true;
                        parts.add(net.minecraft.util.FormattedCharSequence.forward(zh, cjkFont(style)));
                        k = j;
                        continue;
                    }
                }
                String fixed = com.linguafranca.core.TermFix.apply(piece);
                if (!fixed.equals(piece)) {
                    changed = true;
                    parts.add(net.minecraft.util.FormattedCharSequence.forward(fixed, style));
                } else {
                    parts.add(net.minecraft.util.FormattedCharSequence.forward(piece, style));
                }
                k = j;
            }
        }
        if (!changed) {
            return seq;
        }
        return net.minecraft.util.FormattedCharSequence.composite(parts);
    }

    /** tooltip 的“或币”可能被拆在两个样式片段里，按字符重建并替换，保留各段样式。 */
    private static net.minecraft.util.FormattedCharSequence termFixedSequence(
            java.util.List<String> texts, java.util.List<net.minecraft.network.chat.Style> styles) {
        StringBuilder all = new StringBuilder();
        java.util.List<net.minecraft.network.chat.Style> perChar = new java.util.ArrayList<>();
        for (int k = 0; k < texts.size(); k++) {
            String chunk = texts.get(k);
            all.append(chunk);
            for (int q = 0; q < chunk.length(); q++) {
                perChar.add(styles.get(k));
            }
        }
        String joined = all.toString();
        if (joined.indexOf('或') < 0) {
            return null;
        }
        String fixed = com.linguafranca.core.TermFix.apply(joined);
        if (fixed.equals(joined)) {
            return null;
        }
        java.util.List<net.minecraft.util.FormattedCharSequence> parts = new java.util.ArrayList<>();
        int i = 0;
        while (i < joined.length()) {
            int hit = -1;
            int hitLen = 0;
            for (String term : new String[]{"或币", "或 币"}) {
                int at = joined.indexOf(term, i);
                if (at >= 0 && (hit < 0 || at < hit)) {
                    hit = at;
                    hitLen = term.length();
                }
            }
            if (hit < 0) {
                appendStyledChars(parts, joined.substring(i), perChar, i);
                break;
            }
            if (hit > i) {
                appendStyledChars(parts, joined.substring(i, hit), perChar, i);
            }
            parts.add(net.minecraft.util.FormattedCharSequence.forward("OR币", perChar.get(hit)));
            i = hit + hitLen;
        }
        return net.minecraft.util.FormattedCharSequence.composite(parts);
    }

    private static void appendStyledChars(
            java.util.List<net.minecraft.util.FormattedCharSequence> parts, String text,
            java.util.List<net.minecraft.network.chat.Style> perChar, int start) {
        int k = 0;
        while (k < text.length()) {
            net.minecraft.network.chat.Style style = perChar.get(start + k);
            int j = k + 1;
            while (j < text.length() && perChar.get(start + j).equals(style)) {
                j++;
            }
            parts.add(net.minecraft.util.FormattedCharSequence.forward(text.substring(k, j), style));
            k = j;
        }
    }

    private static net.minecraft.network.chat.Style cjkFont(net.minecraft.network.chat.Style base) {
        if (base == null) {
            return null;
        }
        if (com.linguafranca.dialogue.WynnDialogueFontFallback.isDialogueFont(base.getFont())) {
            return base;
        }
        try {
            return base.withFont(new net.minecraft.network.chat.FontDescription.Resource(
                    net.minecraft.resources.Identifier.withDefaultNamespace("default")));
        } catch (Throwable t) {
            return base;
        }
    }

    /** 跨节点做术语替换，同时保留每个字符原本的样式（颜色/字体）。 */
    private static Component termFixDeep(Component c) {
        java.util.List<String> chunks = new java.util.ArrayList<>();
        java.util.List<net.minecraft.network.chat.Style> styles = new java.util.ArrayList<>();
        c.visitUnbounded((style, text) -> {
            chunks.add(text);
            styles.add(style);
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);

        StringBuilder joinedBuilder = new StringBuilder();
        java.util.List<net.minecraft.network.chat.Style> perChar = new java.util.ArrayList<>();
        for (int k = 0; k < chunks.size(); k++) {
            String chunk = chunks.get(k);
            joinedBuilder.append(chunk);
            for (int q = 0; q < chunk.length(); q++) {
                perChar.add(styles.get(k));
            }
        }
        String joined = joinedBuilder.toString();
        String fixed = com.linguafranca.core.TermFix.apply(joined);
        if (fixed.equals(joined)) {
            return c;
        }

        MutableComponent out = Component.empty();
        int i = 0;
        while (i < joined.length()) {
            int hit = -1;
            int hitLen = 0;
            for (String term : new String[]{"或币", "或 币"}) {
                int at = joined.indexOf(term, i);
                if (at >= 0 && (hit < 0 || at < hit)) {
                    hit = at;
                    hitLen = term.length();
                }
            }
            if (hit < 0) {
                appendStyled(out, joined.substring(i), perChar, i);
                break;
            }
            if (hit > i) {
                appendStyled(out, joined.substring(i, hit), perChar, i);
            }
            out.append(Component.literal("OR币").setStyle(perChar.get(hit)));
            i = hit + hitLen;
        }
        return out;
    }

    private static void appendStyled(MutableComponent out, String text,
                                     java.util.List<net.minecraft.network.chat.Style> perChar, int start) {
        int k = 0;
        while (k < text.length()) {
            net.minecraft.network.chat.Style style = perChar.get(start + k);
            int j = k + 1;
            while (j < text.length() && perChar.get(start + j).equals(style)) {
                j++;
            }
            out.append(Component.literal(text.substring(k, j)).setStyle(style));
            k = j;
        }
    }

    private static final java.util.regex.Pattern LEGACY_CODE =
            java.util.regex.Pattern.compile("§[0-9a-fk-orxA-FK-OR]");

    /** 把字面量里的 § 颜色码解析成样式；返回 {Style, String} 片段。 */
    private static java.util.List<Object[]> splitLegacy(
            String text, net.minecraft.network.chat.Style base) {
        java.util.List<Object[]> out = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        net.minecraft.network.chat.Style current = base;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length()) {
                char code = Character.toLowerCase(text.charAt(i + 1));
                net.minecraft.ChatFormatting fmt = net.minecraft.ChatFormatting.getByCode(code);
                if (fmt != null) {
                    if (cur.length() > 0) {
                        out.add(new Object[]{current, cur.toString()});
                        cur.setLength(0);
                    }
                    current = "klmno".indexOf(code) >= 0 ? current : base.withColor(fmt);
                    i++;
                    continue;
                }
            }
            cur.append(c);
        }
        if (cur.length() > 0) {
            out.add(new Object[]{current, cur.toString()});
        }
        return out;
    }

    /** 方括号里的内容像正常文字才翻译，星级/图标/编号原样保留。 */
    private static boolean isTranslatableBracket(String inside) {
        if (inside == null || inside.isBlank() || inside.length() > 60) {
            return false;
        }
        int run = 0;
        int longest = 0;
        for (int i = 0; i < inside.length(); i++) {
            char c = inside.charAt(i);
            if (c > 0x7E) {
                return false;
            }
            if (Character.isLetter(c)) {
                run++;
                longest = Math.max(longest, run);
            } else {
                run = 0;
            }
            boolean ok = Character.isLetterOrDigit(c) || c == ' '
                    || ".,:;!?'-+/%&()".indexOf(c) >= 0;
            if (!ok) {
                return false;
            }
        }
        return longest >= 2;
    }

    private static boolean appendLine(MutableComponent out, String line,
                                      net.minecraft.network.chat.Style style,
                                      java.util.Set<String> protect) {
        boolean any = false;
        StringBuilder outside = new StringBuilder();
        int i = 0;
        while (i < line.length()) {
            if (line.charAt(i) == '[') {
                int close = line.indexOf(']', i + 1);
                if (close > i) {
                    if (outside.length() > 0) {
                        any |= appendOutside(out, outside.toString(), style, protect);
                        outside.setLength(0);
                    }
                    String inside = line.substring(i + 1, close);
                    if (isTranslatableBracket(inside)) {
                        String zh = lookup(inside, protect);
                        if (zh != null && !zh.equals(inside)) {
                            out.append(Component.literal("[").setStyle(style));
                            out.append(Component.literal(zh).setStyle(cjkStyle(style)));
                            out.append(Component.literal("]").setStyle(style));
                            any = true;
                        } else {
                            out.append(Component.literal(line.substring(i, close + 1)).setStyle(style));
                        }
                    } else {
                        out.append(Component.literal(line.substring(i, close + 1)).setStyle(style));
                    }
                    i = close + 1;
                    continue;
                }
            }
            outside.append(line.charAt(i));
            i++;
        }
        if (outside.length() > 0) {
            any |= appendOutside(out, outside.toString(), style, protect);
        }
        return any;
    }

    private static boolean appendOutside(MutableComponent out, String text,
                                         net.minecraft.network.chat.Style style,
                                         java.util.Set<String> protect) {
        boolean any = false;
        for (String run : Segmenter.split(text)) {
            if (Segmenter.allAscii(run)) {
                String zh = lookup(run, protect);
                if (zh != null && !zh.equals(run)) {
                    out.append(Component.literal(zh).setStyle(cjkStyle(style)));
                    any = true;
                } else {
                    out.append(Component.literal(run).setStyle(style));
                }
            } else {
                out.append(Component.literal(run).setStyle(style));
            }
        }
        return any;
    }

    private static final java.util.regex.Pattern PURE_NUMBER_PART =
            java.util.regex.Pattern.compile("^ ?[+-]?\\d+(?:[.,]\\d+)?$");
    private static final java.util.regex.Pattern PURE_PERCENT_PART =
            java.util.regex.Pattern.compile("^ ?[+-]?\\d+(?:[.,]\\d+)?% ?$");
    private static final java.util.regex.Pattern STOCK_LEFT_HINT =
            java.util.regex.Pattern.compile("(?i)\\b\\d[\\d,]*(?:\\s*(?:/|out\\s+of|of)\\s*\\d[\\d,]*(?:\\s+(?:left|remaining|sold|used|claimed|collected|completed|unlocked|owned|found|purchased|bought|earned|crafted|placed|caught|mined|harvested|available))?|(?:\\s+(?:uses?|charges?|slots?|items?|days?|hours?|minutes?|seconds?))?\\s+(?:left|remaining|sold|used|claimed|collected|completed|unlocked|owned|found|purchased|bought|earned|crafted|placed|caught|mined|harvested|available))\\b");
    private static final java.util.regex.Pattern STOCK_LEFT_GROUP =
            java.util.regex.Pattern.compile("(?i)^(\\s*)(\\d[\\d,]*)(?:(\\s*(?:/|out\\s+of|of)\\s*)(\\d[\\d,]*)|(\\s+)(uses?|charges?|slots?|items?|days?|hours?|minutes?|seconds?))?(?:(\\s+)(left|remaining|sold|used|claimed|collected|completed|unlocked|owned|found|purchased|bought|earned|crafted|placed|caught|mined|harvested|available))?(\\s*)$");
    /**
     * 严禁作为孤立片段送译或命中本机旧缓存的纯英语虚词/高歧义词
     * （避免样式拆分后 "65 of 400" + " left" → "65 of 400 左"、"X " + "in" + " Y" → "输入"、"A " + "and" + " B" → "和"）。
     */
    private static final java.util.Set<String> ISOLATED_SKIP_WORDS = java.util.Set.of(
            "left", "right", "the", "and", "for", "from", "with", "into", "onto", "upon",
            "than", "then", "that", "this", "these", "those", "too", "not", "but", "yet",
            "any", "may", "can", "will", "has", "had", "was", "are", "were", "did", "does",
            "our", "his", "her", "its", "who", "whom", "whose", "per", "via", "out",
            "hmm", "ahh", "ehh", "erm", "duh", "uhh", "pff", "pfft", "aye", "kewl", "hey"
    );

    private record InlinePart(String text, net.minecraft.network.chat.Style style, boolean newline,
                              boolean ascii, Component opaque, net.minecraft.network.chat.Style inherited) {
    }

    private static boolean shouldTryPercentMerge(Component input, String fullStr) {
        if (input == null || fullStr == null) {
            return false;
        }
        boolean hasSplit = !input.getSiblings().isEmpty() || fullStr.indexOf('\u00a7') >= 0;
        if (!hasSplit) {
            return false;
        }
        return fullStr.indexOf('%') >= 0 || STOCK_LEFT_HINT.matcher(fullStr).find();
    }

    /**
     * 合并被服务器（如 MiniMessage 占位符）拆成相邻文本节点的「数字 + % 短语」（例如 "15" + "% off the full outfit"），
     * 避免把孤立的 "% off ..." 送去翻译导致语序错位（如 "15整套服装减免%"）。
     * 若数字节点有独立高亮色/粗体，译文中的对应数字会自动保留原样式。
     */
    static MutableComponent rebuildWithPercentMerge(
            Component input,
            java.util.Set<String> protect,
            boolean[] changed,
            java.util.function.Function<String, String> translator) {
        java.util.List<InlinePart> parts = new java.util.ArrayList<>();
        collectInlineParts(input, null, parts);
        MutableComponent out = Component.empty();
        int i = 0;
        int n = parts.size();
        while (i < n) {
            InlinePart p = parts.get(i);
            if (p.opaque() != null) {
                out.append(rebuild(p.opaque(), protect, changed, p.inherited()));
                i++;
                continue;
            }
            if (p.newline()) {
                out.append(Component.literal("\n").setStyle(p.style()));
                i++;
                continue;
            }
            int end = matchSplitPercent(parts, i, protect);
            if (end > i + 1) {
                emitMergedPercentGroup(out, parts, i, end, changed, translator);
                i = end;
                continue;
            }
            int leftEnd = matchSplitStockLeft(parts, i, protect);
            if (leftEnd > i + 1) {
                emitMergedStockLeft(out, parts, i, leftEnd, changed);
                i = leftEnd;
                continue;
            }
            if (p.ascii()) {
                changed[0] |= appendLineWith(out, p.text(), p.style(), translator);
            } else {
                out.append(Component.literal(p.text()).setStyle(p.style()));
            }
            i++;
        }
        return out;
    }

    private static boolean appendLineWith(
            MutableComponent out,
            String line,
            net.minecraft.network.chat.Style style,
            java.util.function.Function<String, String> translator) {
        boolean any = false;
        StringBuilder outside = new StringBuilder();
        int i = 0;
        while (i < line.length()) {
            if (line.charAt(i) == '[') {
                int close = line.indexOf(']', i + 1);
                if (close > i) {
                    if (outside.length() > 0) {
                        any |= appendPlainRun(out, outside.toString(), style, translator);
                        outside.setLength(0);
                    }
                    String inside = line.substring(i + 1, close);
                    if (isTranslatableBracket(inside)) {
                        String zh = translator.apply(inside);
                        if (zh != null && !zh.equals(inside)) {
                            out.append(Component.literal("[").setStyle(style));
                            out.append(Component.literal(zh).setStyle(cjkStyle(style)));
                            out.append(Component.literal("]").setStyle(style));
                            any = true;
                        } else {
                            out.append(Component.literal(line.substring(i, close + 1)).setStyle(style));
                        }
                    } else {
                        out.append(Component.literal(line.substring(i, close + 1)).setStyle(style));
                    }
                    i = close + 1;
                    continue;
                }
            }
            outside.append(line.charAt(i));
            i++;
        }
        if (outside.length() > 0) {
            any |= appendPlainRun(out, outside.toString(), style, translator);
        }
        return any;
    }

    private static boolean appendPlainRun(
            MutableComponent out,
            String text,
            net.minecraft.network.chat.Style style,
            java.util.function.Function<String, String> translator) {
        String zh = translator.apply(text);
        if (zh != null && !zh.equals(text)) {
            out.append(Component.literal(zh).setStyle(cjkStyle(style)));
            return true;
        }
        out.append(Component.literal(text).setStyle(style));
        return false;
    }

    private static void collectInlineParts(
            Component c,
            net.minecraft.network.chat.Style inherited,
            java.util.List<InlinePart> out) {
        net.minecraft.network.chat.Style own = c.getStyle();
        if (own == null) {
            own = net.minecraft.network.chat.Style.EMPTY;
        }
        net.minecraft.network.chat.Style effective = inherited == null ? own : own.applyTo(inherited);
        if (own.getClickEvent() != null
                || own.getHoverEvent() != null
                || own.getInsertion() != null
                || !(c.getContents() instanceof PlainTextContents plain)) {
            out.add(new InlinePart(null, effective, false, false, c, inherited));
            return;
        }
        String source = plain.text();
        if (!source.isEmpty()) {
            String[] lines = source.split("\n", -1);
            for (int li = 0; li < lines.length; li++) {
                if (li > 0) {
                    out.add(new InlinePart("\n", effective, true, true, null, null));
                }
                String line = lines[li];
                if (line.isEmpty()) {
                    continue;
                }
                for (Object[] seg : splitLegacy(line, effective)) {
                    net.minecraft.network.chat.Style st = (net.minecraft.network.chat.Style) seg[0];
                    String segText = (String) seg[1];
                    for (String run : Segmenter.split(segText)) {
                        if (!run.isEmpty()) {
                            out.add(new InlinePart(run, st, false, Segmenter.allAscii(run), null, null));
                        }
                    }
                }
            }
        }
        for (Component sibling : c.getSiblings()) {
            collectInlineParts(sibling, effective, out);
        }
    }

    private static boolean isMergeableAsciiPart(InlinePart p, java.util.Set<String> protect) {
        if (p.opaque() != null || p.newline() || !p.ascii() || p.text() == null || p.text().isEmpty()) {
            return false;
        }
        String t = p.text();
        if (t.indexOf('[') >= 0 || t.indexOf(']') >= 0) {
            return false;
        }
        if (protect != null && !protect.isEmpty()) {
            String trimmed = t.trim();
            if (!trimmed.isEmpty() && protect.contains(trimmed)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 匹配被样式/子节点拆开的库存/余量文本（如 "70 / 400 LEFT"、"65 of 400 left"、"65 out of 400 left"、"5 uses left"、"12 remaining"），
     * 避免孤立的 "LEFT" 单独命中词表/旧缓存误译为“左/左手”，并保持各段原色输出为“剩余 65 / 400”。
     */
    private static int matchSplitStockLeft(
            java.util.List<InlinePart> parts,
            int i,
            java.util.Set<String> protect) {
        int n = parts.size();
        if (i + 1 >= n) {
            return -1;
        }
        InlinePart p0 = parts.get(i);
        if (!isMergeableAsciiPart(p0, protect)) {
            return -1;
        }
        String t0 = p0.text();
        boolean hasLeadDigit = false;
        for (int k = 0; k < t0.length(); k++) {
            char c = t0.charAt(k);
            if (c == ' ') {
                continue;
            }
            hasLeadDigit = c >= '0' && c <= '9';
            break;
        }
        if (!hasLeadDigit) {
            return -1;
        }
        StringBuilder sb = new StringBuilder();
        int maxEnd = Math.min(n, i + 9);
        for (int j = i; j < maxEnd; j++) {
            InlinePart pj = parts.get(j);
            if (!isMergeableAsciiPart(pj, protect)) {
                break;
            }
            sb.append(pj.text());
            if (j == i) {
                continue;
            }
            java.util.regex.Matcher m = STOCK_LEFT_GROUP.matcher(sb);
            if (m.matches()) {
                boolean hasOf = m.group(3) != null && m.group(3).indexOf('/') < 0;
                boolean hasStatus = m.group(8) != null;
                if (!hasStatus && !hasOf) {
                    // 纯 "36 / 400" 或 "5 uses" 暂不输出，继续向后看是否紧跟 left/sold/remaining 等状态词
                    continue;
                }
                if (!hasStatus) {
                    if (j + 1 < n && isMergeableAsciiPart(parts.get(j + 1), protect)) {
                        String next = parts.get(j + 1).text();
                        if (!next.isEmpty()) {
                            char nc = next.charAt(0);
                            if (nc == '-') {
                                return -1;
                            }
                            if (Character.isLetter(nc) || Character.isWhitespace(nc)) {
                                continue;
                            }
                        }
                    }
                    return j + 1;
                }
                // 避免吞掉 "70 / 400 left-click"、"12 left side" 这类后续有词的短语
                if (j + 1 < n && isMergeableAsciiPart(parts.get(j + 1), protect)) {
                    String next = parts.get(j + 1).text();
                    if (!next.isEmpty()) {
                        char nc = next.charAt(0);
                        if (Character.isLetter(nc) || nc == '-') {
                            return -1;
                        }
                        if (nc == ' ' && m.group(9).isEmpty()) {
                            String nt = next.trim();
                            if (!nt.isEmpty() && Character.isLetter(nt.charAt(0))) {
                                return -1;
                            }
                        }
                    }
                }
                return j + 1;
            }
            if (sb.length() > 48) {
                break;
            }
        }
        return -1;
    }

    private static net.minecraft.network.chat.Style styleAtChar(
            java.util.List<InlinePart> parts,
            int start,
            int end,
            int targetIdx,
            net.minecraft.network.chat.Style fallback) {
        int pos = 0;
        for (int k = start; k < end; k++) {
            InlinePart p = parts.get(k);
            int nextPos = pos + p.text().length();
            if (targetIdx >= pos && targetIdx < nextPos) {
                return p.style();
            }
            pos = nextPos;
        }
        return fallback;
    }

    private static void emitSlice(
            java.util.function.BiConsumer<String, net.minecraft.network.chat.Style> sink,
            java.util.List<InlinePart> parts,
            int start,
            int end,
            int sliceStart,
            int sliceEnd) {
        int pos = 0;
        for (int k = start; k < end; k++) {
            InlinePart p = parts.get(k);
            String t = p.text();
            int partStart = pos;
            int partEnd = pos + t.length();
            pos = partEnd;
            int s = Math.max(partStart, sliceStart);
            int e = Math.min(partEnd, sliceEnd);
            if (s < e) {
                sink.accept(t.substring(s - partStart, e - partStart), p.style());
            }
        }
    }

    private static String translateStockUnit(String unit) {
        return switch (unit.toLowerCase(java.util.Locale.ROOT)) {
            case "use", "uses" -> "次使用";
            case "charge", "charges" -> "次充能";
            case "slot", "slots" -> "个栏位";
            case "item", "items" -> "件物品";
            case "day", "days" -> "天";
            case "hour", "hours" -> "小时";
            case "minute", "minutes" -> "分钟";
            case "second", "seconds" -> "秒";
            default -> unit;
        };
    }

    private static void emitMergedStockLeft(
            MutableComponent out,
            java.util.List<InlinePart> parts,
            int start,
            int end,
            boolean[] changed) {
        emitMergedStockLeft((s, st) -> out.append(Component.literal(s).setStyle(st)), parts, start, end, changed);
    }

    private static String translateStockStatus(String status) {
        if (status == null) {
            return null;
        }
        return switch (status.toLowerCase(java.util.Locale.ROOT)) {
            case "left", "remaining" -> "剩余 ";
            case "sold" -> "已售出 ";
            case "used" -> "已使用 ";
            case "claimed" -> "已领取 ";
            case "collected" -> "已收集 ";
            case "completed" -> "已完成 ";
            case "unlocked" -> "已解锁 ";
            case "owned" -> "已拥有 ";
            case "found" -> "已发现 ";
            case "purchased", "bought" -> "已购买 ";
            case "earned" -> "已获得 ";
            case "crafted" -> "已制作 ";
            case "placed" -> "已放置 ";
            case "caught" -> "已捕获 ";
            case "mined" -> "已挖掘 ";
            case "harvested" -> "已收获 ";
            case "available" -> "可用 ";
            default -> null;
        };
    }

    private static void emitMergedStockLeft(
            java.util.function.BiConsumer<String, net.minecraft.network.chat.Style> sink,
            java.util.List<InlinePart> parts,
            int start,
            int end,
            boolean[] changed) {
        StringBuilder sb = new StringBuilder();
        for (int k = start; k < end; k++) {
            sb.append(parts.get(k).text());
        }
        java.util.regex.Matcher m = STOCK_LEFT_GROUP.matcher(sb);
        if (!m.matches()) {
            for (int k = start; k < end; k++) {
                InlinePart p = parts.get(k);
                sink.accept(p.text(), p.style());
            }
            return;
        }
        String statusPrefix = translateStockStatus(m.group(8));
        boolean hasOf = m.group(3) != null && m.group(3).indexOf('/') < 0;
        if (statusPrefix == null && !hasOf) {
            for (int k = start; k < end; k++) {
                InlinePart p = parts.get(k);
                sink.accept(p.text(), p.style());
            }
            return;
        }
        changed[0] = true;
        String lead = m.group(1);
        String tail = m.group(9);
        net.minecraft.network.chat.Style statusStyle = m.group(8) != null
                ? styleAtChar(parts, start, end, m.start(8), parts.get(end - 1).style())
                : parts.get(end - 1).style();
        if (!lead.isEmpty()) {
            sink.accept(lead, parts.get(start).style());
        }
        if (statusPrefix != null) {
            sink.accept(statusPrefix, cjkStyle(statusStyle));
        }
        emitSlice(sink, parts, start, end, m.start(2), m.end(2));
        if (m.group(3) != null) {
            String sep = m.group(3);
            if (sep.indexOf('/') >= 0) {
                emitSlice(sink, parts, start, end, m.start(3), m.end(3));
            } else {
                int sepWordIdx = m.start(3);
                while (sepWordIdx < m.end(3) && Character.isWhitespace(sb.charAt(sepWordIdx))) {
                    sepWordIdx++;
                }
                net.minecraft.network.chat.Style sepStyle = styleAtChar(parts, start, end, sepWordIdx, statusStyle);
                sink.accept(" / ", sepStyle);
            }
            emitSlice(sink, parts, start, end, m.start(4), m.end(4));
        } else if (m.group(6) != null) {
            net.minecraft.network.chat.Style unitStyle = styleAtChar(parts, start, end, m.start(6), statusStyle);
            sink.accept(" " + translateStockUnit(m.group(6)), cjkStyle(unitStyle));
        }
        if (!tail.isEmpty()) {
            sink.accept(tail, parts.get(end - 1).style());
        }
    }

    private static int matchSplitPercent(
            java.util.List<InlinePart> parts,
            int i,
            java.util.Set<String> protect) {
        int n = parts.size();
        if (i + 1 >= n) {
            return -1;
        }
        InlinePart p0 = parts.get(i);
        if (!isMergeableAsciiPart(p0, protect)) {
            return -1;
        }
        String t0 = p0.text();
        InlinePart p1 = parts.get(i + 1);
        if (!isMergeableAsciiPart(p1, protect) || !canMergePercentStyle(p0.style(), p1.style())) {
            return -1;
        }
        String t1 = p1.text();

        // A. "15" + "% off the full outfit" 或 "15" + "%" + " off the full outfit"
        if (PURE_NUMBER_PART.matcher(t0).matches()) {
            if (t1.charAt(0) == '%' && Normalizer.hasLatinLetter(t1)) {
                return extendSameStyle(parts, i + 2, p1.style(), protect);
            }
            if (("%".equals(t1) || "% ".equals(t1)) && i + 2 < n) {
                InlinePart p2 = parts.get(i + 2);
                if (isMergeableAsciiPart(p2, protect)
                        && canMergePercentStyle(p0.style(), p2.style())
                        && startsAfterPercent(t1.endsWith(" "), p2.text(), false)) {
                    return extendSameStyle(parts, i + 3, p2.style(), protect);
                }
            }
            return -1;
        }

        // B. "15%" + " off the full outfit"（仅合并小写衔接短语或 "off ..."，避免改动 "+15%" + " Walk Speed" 属性行）
        if (PURE_PERCENT_PART.matcher(t0).matches()
                && startsAfterPercent(t0.endsWith(" "), t1, true)) {
            return extendSameStyle(parts, i + 2, p1.style(), protect);
        }

        // C. 同样式前缀末尾带数字 + "%" 开头，如 "Save 15" + "% off the full outfit"
        char last0 = t0.charAt(t0.length() - 1);
        if (last0 >= '0' && last0 <= '9'
                && t1.charAt(0) == '%'
                && sameVisualStyle(p0.style(), p1.style())) {
            int end = extendSameStyle(parts, i + 2, p1.style(), protect);
            if (Normalizer.hasLatinLetter(t0) || Normalizer.hasLatinLetter(t1) || end > i + 2) {
                return end;
            }
        }
        return -1;
    }

    private static boolean startsAfterPercent(boolean hadSpace, String next, boolean requireLowerOrOff) {
        if (next == null || next.isEmpty() || !Normalizer.hasLatinLetter(next)) {
            return false;
        }
        int idx = 0;
        if (!hadSpace) {
            if (next.charAt(0) != ' ') {
                return false;
            }
            idx = 1;
        }
        if (idx >= next.length()) {
            return false;
        }
        char first = next.charAt(idx);
        if (!((first >= 'a' && first <= 'z') || (first >= 'A' && first <= 'Z'))) {
            return false;
        }
        if (!requireLowerOrOff) {
            return true;
        }
        if (first >= 'a' && first <= 'z') {
            return true;
        }
        String rest = next.substring(idx);
        return rest.regionMatches(true, 0, "off ", 0, 4) || rest.equalsIgnoreCase("off");
    }

    private static int extendSameStyle(
            java.util.List<InlinePart> parts,
            int from,
            net.minecraft.network.chat.Style refStyle,
            java.util.Set<String> protect) {
        int j = from;
        while (j < parts.size()) {
            InlinePart next = parts.get(j);
            if (!isMergeableAsciiPart(next, protect) || !sameVisualStyle(refStyle, next.style())) {
                break;
            }
            j++;
        }
        return j;
    }

    private static void emitMergedPercentGroup(
            MutableComponent out,
            java.util.List<InlinePart> parts,
            int start,
            int end,
            boolean[] changed,
            java.util.function.Function<String, String> translator) {
        emitMergedPercentGroup((s, st) -> out.append(Component.literal(s).setStyle(st)), parts, start, end, changed, translator);
    }

    private static void emitMergedPercentGroup(
            java.util.function.BiConsumer<String, net.minecraft.network.chat.Style> sink,
            java.util.List<InlinePart> parts,
            int start,
            int end,
            boolean[] changed,
            java.util.function.Function<String, String> translator) {
        StringBuilder sb = new StringBuilder();
        net.minecraft.network.chat.Style phraseStyle = parts.get(end - 1).style();
        for (int k = start; k < end; k++) {
            String t = parts.get(k).text();
            sb.append(t);
            if (Normalizer.hasLatinLetter(t)) {
                phraseStyle = parts.get(k).style();
            }
        }
        String raw = sb.toString();
        int leadEnd = 0;
        while (leadEnd < raw.length() && raw.charAt(leadEnd) == ' ') {
            leadEnd++;
        }
        int tailStart = raw.length();
        while (tailStart > leadEnd && raw.charAt(tailStart - 1) == ' ') {
            tailStart--;
        }
        String core = raw.substring(leadEnd, tailStart);
        String zh = translator.apply(core);
        if (zh == null || zh.isBlank() || zh.equals(core)) {
            for (int k = start; k < end; k++) {
                InlinePart p = parts.get(k);
                sink.accept(p.text(), p.style());
            }
            return;
        }
        changed[0] = true;
        if (leadEnd > 0) {
            sink.accept(raw.substring(0, leadEnd), parts.get(start).style());
        }
        net.minecraft.network.chat.Style baseCjk = cjkStyle(phraseStyle);
        boolean allSame = true;
        for (int k = start; k < end; k++) {
            if (!sameVisualStyle(parts.get(k).style(), phraseStyle)) {
                allSame = false;
                break;
            }
        }
        if (allSame) {
            sink.accept(zh, baseCjk);
        } else {
            net.minecraft.network.chat.Style[] perChar = new net.minecraft.network.chat.Style[zh.length()];
            java.util.Arrays.fill(perChar, baseCjk);
            int searchFrom = 0;
            int k = start;
            while (k < end) {
                InlinePart p = parts.get(k);
                if (sameVisualStyle(p.style(), phraseStyle)) {
                    k++;
                    continue;
                }
                StringBuilder tokBuf = new StringBuilder(p.text());
                int m = k + 1;
                while (m < end && sameVisualStyle(parts.get(m).style(), p.style())) {
                    tokBuf.append(parts.get(m).text());
                    m++;
                }
                String tok = tokBuf.toString().trim();
                if (!tok.isEmpty()) {
                    int at = zh.indexOf(tok, searchFrom);
                    if (at < 0) {
                        at = zh.indexOf(tok);
                    }
                    if (at >= 0) {
                        net.minecraft.network.chat.Style hi = Segmenter.allAscii(tok) ? p.style() : cjkStyle(p.style());
                        for (int q = at; q < at + tok.length() && q < perChar.length; q++) {
                            perChar[q] = hi;
                        }
                        searchFrom = at + tok.length();
                    }
                }
                k = m;
            }
            int idx = 0;
            while (idx < zh.length()) {
                net.minecraft.network.chat.Style st = perChar[idx];
                int j = idx + 1;
                while (j < zh.length() && perChar[j].equals(st)) {
                    j++;
                }
                sink.accept(zh.substring(idx, j), st);
                idx = j;
            }
        }
        if (tailStart < raw.length()) {
            sink.accept(raw.substring(tailStart), parts.get(end - 1).style());
        }
    }

    private static boolean sameFont(net.minecraft.network.chat.Style a, net.minecraft.network.chat.Style b) {
        return java.util.Objects.equals(a.getFont(), b.getFont())
                || (isDefaultOrUnspecifiedFont(a) && isDefaultOrUnspecifiedFont(b));
    }

    private static boolean sameVisualStyle(net.minecraft.network.chat.Style a, net.minecraft.network.chat.Style b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return java.util.Objects.equals(a.getColor(), b.getColor())
                && sameFont(a, b)
                && java.util.Objects.equals(a.getShadowColor(), b.getShadowColor())
                && a.isBold() == b.isBold()
                && a.isItalic() == b.isItalic()
                && a.isUnderlined() == b.isUnderlined()
                && a.isStrikethrough() == b.isStrikethrough()
                && a.isObfuscated() == b.isObfuscated();
    }

    private static boolean canMergePercentStyle(net.minecraft.network.chat.Style a, net.minecraft.network.chat.Style b) {
        if (a == null || b == null) {
            return a == b;
        }
        return sameFont(a, b)
                && a.isStrikethrough() == b.isStrikethrough()
                && a.isObfuscated() == b.isObfuscated();
    }

    private static MutableComponent rebuild(Component c, java.util.Set<String> protect, boolean[] changed) {
        return rebuild(c, protect, changed, null);
    }

    private static MutableComponent rebuild(Component c, java.util.Set<String> protect, boolean[] changed,
                                            net.minecraft.network.chat.Style inherited) {
        // 只复制节点自己的样式，不做任何合并：父子继承交给游戏渲染器，
        // 我们绝不改写颜色/字体/格式，避免“翻译把金色变成白色”这类问题
        net.minecraft.network.chat.Style own = c.getStyle();
        if (own == null) {
            own = net.minecraft.network.chat.Style.EMPTY;
        }
        // 重建后父级可能被摊平，必须把继承来的样式（字体/颜色）合并进本节点，
        // 否则 Wynncraft 名牌里那些靠父级字体渲染的图标字形会变成空白方块
        net.minecraft.network.chat.Style effective = inherited == null
                ? own : own.applyTo(inherited);
        if (own.getClickEvent() != null) {
            // 可点击的按钮原样保留。getString() 已含 siblings，不能再 append
            return Component.literal(c.getString()).setStyle(effective);
        }
        ComponentContents contents = c.getContents();
        MutableComponent base;
        boolean translatedNode = false;
        if (contents instanceof PlainTextContents plain) {
            String source = plain.text();
            MutableComponent composed = Component.empty();
            boolean anyTranslated = false;
            // 先按换行拆行，再按 § 颜色码拆段：颜色写回样式，文字照常翻译
            String[] lines = source.split("\n", -1);
            for (int li = 0; li < lines.length; li++) {
                if (li > 0) {
                    composed.append(Component.literal("\n").setStyle(effective));
                }
                String line = lines[li];
                if (line.isEmpty()) {
                    continue;
                }
                for (Object[] seg : splitLegacy(line, effective)) {
                    anyTranslated |= appendLine(composed, (String) seg[1],
                            (net.minecraft.network.chat.Style) seg[0], protect);
                }
            }
            if (anyTranslated) {
                composed.setStyle(net.minecraft.network.chat.Style.EMPTY);
                base = composed;
                changed[0] = true;
            } else {
                base = Component.literal(source);
            }
        } else if (contents instanceof TranslatableContents translatable) {
            Object[] args = translatable.getArgs();
            Object[] mapped = new Object[args.length];
            for (int i = 0; i < args.length; i++) {
                mapped[i] = args[i] instanceof Component nested ? rebuild(nested, protect, changed, effective) : args[i];
            }
            base = Component.translatable(translatable.getKey(), mapped);
        } else {
            String source = c.getString();
            String zh = lookup(source, protect);
            if (zh != null) {
                changed[0] = true;
                translatedNode = true;
            }
            base = Component.literal(zh != null ? zh : source);
        }
        base.setStyle(translatedNode ? cjkStyle(effective) : effective);
        for (Component sibling : c.getSiblings()) {
            base.append(rebuild(sibling, protect, changed, effective));
        }
        return base;
    }

    private static final java.util.regex.Pattern URL_LIKE = java.util.regex.Pattern.compile(
            "(?i)^(?:https?://|www\\.).*|^(?:https?://)?[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.(?:com|net|org|cn|io|gg|tv|me|dev|xyz|co)(?:/\\S*)?$");
    private static final java.util.regex.Pattern PURE_COMMAND = java.util.regex.Pattern.compile(
            "^/[A-Za-z][A-Za-z0-9_:-]{0,31}(?:\\s+[a-z0-9_.:-]{1,24}){0,3}$");
    private static final java.util.regex.Pattern CORRUPTED_SLASH_ZH = java.util.regex.Pattern.compile(
            "(?:^|[\\s:\\uff1a\"'`(\\uff08\\[\\u3010])/[\\u4e00-\\u9fff]");

    /** 只有纯命令和网址保留原文；"0/5"、"HP/MP"、"wood/planks" 与带 [name] 占位符的命令照常处理（命令关键字由 NameGuard 保护）。 */
    public static boolean looksLikeCommandOrUrl(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String t = text.trim();
        return URL_LIKE.matcher(t).matches() || PURE_COMMAND.matcher(t).matches();
    }

    /** 命中就返回译文，没命中就排进后台队列，本次先返回 null（渲染原文）。 */
    private static String lookup(String source, java.util.Set<String> protect) {
        TranslationEngine e = engine;
        if (Boolean.TRUE.equals(PREFETCH.get()) || source == null || source.isBlank()) {
            return null;
        }
        // 源文本里若混入 § 颜色代码，先剥掉：否则模型会把 §7 里的 7 当正文翻出来
        if (source.indexOf('\u00a7') >= 0) {
            source = net.minecraft.ChatFormatting.stripFormatting(source);
        }
        if (source.isBlank()) {
            return null;
        }
        String trimmed = source.trim();
        // 玩家名/保护词/ID 形态/孤立高歧义虚词必须在查 HIT 内存缓存之前拦截，彻底避免旧缓存里的误翻（如 LlamiLatte → 羊驼拿铁、left → 左）复活
        if (!Boolean.TRUE.equals(EXPLICIT.get())) {
            String lowerTrim = trimmed.toLowerCase(java.util.Locale.ROOT);
            if (ISOLATED_SKIP_WORDS.contains(lowerTrim)
                    || NameGuard.isProtectedToken(protect, trimmed)
                    || NameGuard.isOnlyName(trimmed)
                    || NameGuard.isLikelyHandle(trimmed)
                    || (trimmed.charAt(0) == '[' && RANK_NAME.matcher(trimmed).matches())) {
                return null;
            }
            if (!com.linguafranca.core.TermFix.isWynncraftMode()
                    && ("ELITE".equals(trimmed) || "MYTHIC".equals(trimmed) || "ULTRA".equals(trimmed)
                    || "PRO".equals(trimmed) || "VIP".equals(trimmed) || "MVP".equals(trimmed))) {
                return null;
            }
        }
        String memo = HIT.get(source);
        if (memo != null) {
            return memo;
        }
        if (SKIP.contains(source)) {
            return null;
        }
        if (e == null || !Normalizer.hasLatinLetter(source)) {
            return null;
        }
        // 单/双字母 token（罗盘 S/NW、单位 m、快捷键）绝对不要翻
        if (trimmed.length() <= 2) {
            if (SKIP.size() < 40000) {
                SKIP.add(source);
            }
            return null;
        }
        // 只有数字/符号 + 零散单字母的 HUD 串（例如 "580 S -1670"）也不要翻：
        // 模型会把 S 当成 seconds 翻成“秒”
        int run = 0;
        int longestRun = 0;
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isLetter(trimmed.charAt(i))) {
                run++;
                longestRun = Math.max(longestRun, run);
            } else {
                run = 0;
            }
        }
        if (longestRun < 3) {
            if (SKIP.size() < 40000) {
                SKIP.add(source);
            }
            return null;
        }
        if (Normalizer.isMostlyCjk(source)
                || looksLikeCommandOrUrl(source)) {
            if (SKIP.size() < 40000) {
                SKIP.add(source);
            }
            return null;
        }
        NameGuard.Masked masked = NameGuard.mask(source);
        if (NameGuard.isOnlyPlaceholders(masked.text())) {
            if (SKIP.size() < 40000) {
                SKIP.add(source);
            }
            return null;
        }
        TranslationEngine.Result now = e.quickWithEnqueue(masked.text());
        if (now.pending()) {
            SAW_PENDING.set(Boolean.TRUE);
        }
        String rawOut = now.text();
        if (rawOut != null && masked.hasCommandToken()
                && (!masked.allCommandTokensPresent(rawOut) || CORRUPTED_SLASH_ZH.matcher(rawOut).find())) {
            return null;
        }
        String result = rawOut == null ? null
                : com.linguafranca.core.TermFix.apply(Normalizer.sanitize(masked.restore(rawOut)));
        result = cleanTranslated(result);
        if (result != null && HIT.size() < 20000) {
            HIT.put(source, result);
        }
        return result;
    }

    private static void addPrefetchCandidate(java.util.List<String> batch, String raw) {
        if (raw == null || raw.isBlank() || looksLikeCommandOrUrl(raw)) {
            return;
        }
        String cleaned = Normalizer.clean(raw).trim();
        if (cleaned.length() <= 2
                || NameGuard.isOnlyName(cleaned)
                || NameGuard.isLikelyHandle(cleaned)
                || (cleaned.charAt(0) == '[' && RANK_NAME.matcher(cleaned).matches())) {
            return;
        }
        NameGuard.Masked masked = NameGuard.mask(cleaned);
        if (!NameGuard.isOnlyPlaceholders(masked.text())) {
            batch.add(masked.text());
        }
    }

    /** 打开容器时预取整屏物品的文本，鼠标移过去时基本已经翻好；同时先学习玩家头颅/名片，绝不把离线好友名送去机翻。 */
    public static void prefetchContainer(net.minecraft.world.inventory.AbstractContainerMenu menu) {
        LinguaConfig cfg = config;
        TranslationEngine e = engine;
        if (cfg == null || e == null || !cfg.enabled || !cfg.translateTooltip || menu == null) {
            return;
        }
        java.util.List<String> batch = new java.util.ArrayList<>();
        PREFETCH.set(Boolean.TRUE);
        try {
            net.minecraft.world.entity.player.Player player = Minecraft.getInstance().player;
            for (net.minecraft.world.inventory.Slot slot : menu.slots) {
                net.minecraft.world.item.ItemStack stack = slot.getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                Component hoverName = stack.getHoverName();
                boolean isPlayerHead = stack.is(net.minecraft.world.item.Items.PLAYER_HEAD);
                String profileName = null;
                if (isPlayerHead) {
                    net.minecraft.world.item.component.ResolvableProfile profile =
                            stack.get(net.minecraft.core.component.DataComponents.PROFILE);
                    if (profile != null) {
                        profileName = profile.name().orElse(null);
                        if (profileName == null && profile.partialProfile() != null) {
                            profileName = profile.partialProfile().name();
                        }
                    }
                }
                boolean skipTitle = shouldSkipPlayerHeadName(isPlayerHead, profileName, hoverName);
                java.util.List<Component> tooltipLines = null;
                try {
                    tooltipLines = stack.getTooltipLines(net.minecraft.world.item.Item.TooltipContext.EMPTY,
                            player, net.minecraft.world.item.TooltipFlag.NORMAL);
                    learnPlayerCardFromTooltip(tooltipLines);
                } catch (Throwable ignored) {
                }
                if (!skipTitle && hoverName != null) {
                    addPrefetchCandidate(batch, hoverName.getString());
                }
                if (tooltipLines != null) {
                    for (int li = 0; li < tooltipLines.size(); li++) {
                        if (li == 0 && skipTitle) {
                            continue;
                        }
                        Component line = tooltipLines.get(li);
                        if (line != null) {
                            addPrefetchCandidate(batch, line.getString());
                        }
                    }
                }
            }
        } finally {
            PREFETCH.set(Boolean.FALSE);
        }
        e.prefetch(batch);
    }

    private static final java.util.Map<String, Long> RECENT = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean reposting;

    /** 聊天：原文保留，翻好之后在下面补一行 [译]。 */
    public static void onChat(ChatComponent target, Component message) {
        LinguaConfig cfg = config;
        TranslationEngine e = engine;
        if (reposting || cfg == null || !cfg.enabled || message == null) {
            return;
        }
        // 即使关闭聊天翻译，也从聊天组件的 ClickEvent 与发言人里学习玩家名，保护头顶名牌/拍卖行/菜单
        learnPlayersFromClickEvents(message);
        // 服务器常把换行写成字面量 "\n"，前面还夹着画头像用的生僻字，先拆行再逐行清洗
        StringBuilder plain = new StringBuilder();
        appendWithoutButtons(message, plain);
        String full = plain.toString().replace("\\n", "\n");
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String part : full.split("\n")) {
            String cleaned = Normalizer.clean(part).trim();
            if (!cleaned.isEmpty()) {
                lines.add(cleaned);
            }
        }
        ChatSplit split = parseChatSpeakerAndBody(lines);
        String speaker = split.speaker();
        if (speaker != null && !speaker.isBlank()) {
            ExtractedHandle sh = extractSingleUsernameToken(Component.literal(speaker));
            if (sh != null && !NON_SPEAKER_LABELS.contains(sh.token().toLowerCase(java.util.Locale.ROOT))) {
                learnPlayerName(sh.token());
            } else {
                learnPlayerName(speaker);
            }
        }
        if (e == null || !cfg.translateChat) {
            return;
        }
        String body = split.body();
        for (int i = 0; i < 3; i++) {
            String trimmed = TRAILING_UI.matcher(body).replaceAll("").trim();
            if (trimmed.equals(body)) {
                break;
            }
            body = trimmed;
        }
        int codeCount = 0;
        String original = message.getString();
        for (int i = 0; i < original.length(); i++) {
            if (original.charAt(i) == '\u00a7') {
                codeCount++;
            }
        }
        if (codeCount >= 4 && codeCount * 2 >= original.length()) {
            return; // 逐字符都被颜色码包起来的才是协议握手；普通彩色聊天不该被跳过
        }
        String raw = Normalizer.clean(body);
        if (raw.isBlank() || raw.length() > 256 || raw.startsWith("[译]") || !Normalizer.hasLatinLetter(raw)) {
            return;
        }
        if (raw.matches(".*(https?://|www\\.|\\b[\\w-]+\\.(com|net|org|cn|io|gg)\\b).*")) {
            return; // 网址/域名不翻
        }
        if (Normalizer.isMostlyCjk(raw) || looksLikeCommandOrUrl(raw)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (RECENT.size() > 512) {
            RECENT.clear();
        }
        Long last = RECENT.put(raw.toLowerCase(), now);
        if (last != null && now - last < 10_000L) {
            return;
        }
        if (CHAT_FLUSHER.compareAndSet(false, true)) {
            startChatFlusher();
        }
        if (CHAT_QUEUE.size() < 64) {
            CHAT_QUEUE.add(new PendingChat(target, raw, NameGuard.mask(raw), speaker));
        }
    }

    /** 遍历聊天组件中的点击事件（如 /msg <Name>、/profile <Name>），精准学习跨服/跨线发言玩家的真实 ID。 */
    static void learnPlayersFromClickEvents(Component message) {
        if (message == null) {
            return;
        }
        try {
            message.visitUnbounded((style, part) -> {
                if (style != null && style.getClickEvent() != null) {
                    net.minecraft.network.chat.ClickEvent ev = style.getClickEvent();
                    String cmd = null;
                    if (ev instanceof net.minecraft.network.chat.ClickEvent.SuggestCommand sc) {
                        cmd = sc.command();
                    } else if (ev instanceof net.minecraft.network.chat.ClickEvent.RunCommand rc) {
                        cmd = rc.command();
                    }
                    if (cmd != null && !cmd.isEmpty()) {
                        java.util.regex.Matcher m = CHAT_CMD_PLAYER_ARG.matcher(cmd.trim());
                        if (m.find()) {
                            String cand = m.group(1);
                            if (NameGuard.isLikelyRealProfileName(cand)) {
                                learnPlayerName(cand);
                            }
                        }
                    }
                }
                return java.util.Optional.empty();
            }, net.minecraft.network.chat.Style.EMPTY);
        } catch (Throwable ignored) {
        }
    }

    static boolean isUnchangedChatEcho(String raw, String translated) {
        if (translated == null || translated.isBlank()) {
            return true;
        }
        if (raw == null) {
            return false;
        }
        String a = stripLeadingColon(raw).replaceAll("\\s+", " ").trim();
        String b = stripLeadingColon(translated).replaceAll("\\s+", " ").trim();
        return b.isEmpty() || a.equalsIgnoreCase(b);
    }

    private static String stripLeadingColon(String s) {
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ':' || c == '\uff1a' || c == ' ') {
                i++;
            } else {
                break;
            }
        }
        return s.substring(i);
    }

    record ChatSplit(String speaker, String body) {
    }

    /**
     * 拆分聊天发言人与正文：
     * <ul>
     *   <li>多行消息只有首行是单个合法玩家 ID（不含空格，或 {@code [等级] 玩家ID}）时才判为发言人，
     *       绝不把 Wynncraft 多词系统标题（如 {@code Quest Updated}、{@code New Discovery}）当成玩家名吞掉；</li>
     *   <li>单行支持普通 {@code Name: msg} 与 Wynncraft 世界/等级前缀 {@code NA6 15 staymaker: msg}，
     *       同时避开常见系统标签词（如 {@code Quest:}、{@code Tip:}、{@code Party:}）。</li>
     * </ul>
     */
    static ChatSplit parseChatSpeakerAndBody(java.util.List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return new ChatSplit(null, "");
        }
        if (lines.size() >= 2) {
            String first = lines.get(0).trim();
            java.util.regex.Matcher head = SINGLE_LINE_SPEAKER_HEAD.matcher(first);
            if (head.matches()) {
                String handle = head.group(1);
                if (!NON_SPEAKER_LABELS.contains(handle.toLowerCase(java.util.Locale.ROOT))) {
                    return new ChatSplit(first, stripOrphanLeadingSeparator(String.join(" ", lines.subList(1, lines.size()))));
                }
            }
        }
        String joined = String.join(" ", lines);
        java.util.regex.Matcher m = SPEAKER.matcher(joined);
        if (m.matches()) {
            String handle = m.group(1);
            if (!NON_SPEAKER_LABELS.contains(handle.toLowerCase(java.util.Locale.ROOT))) {
                return new ChatSplit(handle, stripOrphanLeadingSeparator(m.group(2)));
            }
        }
        return new ChatSplit(null, stripOrphanLeadingSeparator(joined));
    }

    /** 兜底剥离孤立前导冒号/分隔符（例如前置图标发言人被清洗后残留的 ": selling ..."）。 */
    private static String stripOrphanLeadingSeparator(String body) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        int i = 0;
        int n = body.length();
        while (i < n) {
            char c = body.charAt(i);
            if (c == ' ' || c == ':' || c == '\uFF1A' || c == '\u00BB' || c == '\u203A') {
                i++;
            } else {
                break;
            }
        }
        return i == 0 ? body : body.substring(i).trim();
    }

    /** 译文必须用带中文字形的字体，否则服务器自定义字体会把中文画成方框；已接入透明中文回退的 Wynncraft 字体则原样保留。 */
    private static net.minecraft.network.chat.Style cjkStyle(net.minecraft.network.chat.Style style) {
        LinguaConfig cfg = config;
        if (cfg == null || !cfg.useDefaultFontForChinese || style == null) {
            return style;
        }
        if (com.linguafranca.dialogue.WynnDialogueFontFallback.isDialogueFont(style.getFont())) {
            return style;
        }
        // 注意：withFont(null) 只是“未指定”，渲染时仍会继承父组件的自定义字体，
        // 必须显式指定 minecraft:default，才会真的用带中文字形的那套字体
        try {
            return style.withFont(new net.minecraft.network.chat.FontDescription.Resource(
                    net.minecraft.resources.Identifier.withDefaultNamespace("default")));
        } catch (Throwable ignored) {
            return style;
        }
    }

    /** 拼接聊天文本时仅跳过中括号点击按钮（如 [ACCEPT]/[DENY]），保留可点击玩家名与句中链接。 */
    static void appendWithoutButtons(Component c, StringBuilder sb) {
        if (c == null) {
            return;
        }
        boolean skipSelf = isClickableActionButton(c);
        if (!skipSelf) {
            if (c.getContents() instanceof PlainTextContents plain) {
                sb.append(plain.text());
            } else if (c.getContents() instanceof TranslatableContents translatable) {
                if (translatable.getArgs().length == 0) {
                    sb.append(c.getString());
                } else {
                    for (Object arg : translatable.getArgs()) {
                        if (arg instanceof Component nested) {
                            if (!sb.isEmpty() && !Character.isWhitespace(sb.charAt(sb.length() - 1))) {
                                sb.append(' ');
                            }
                            appendWithoutButtons(nested, sb);
                        }
                    }
                }
            } else {
                sb.append(c.getString());
            }
        }
        for (Component sibling : c.getSiblings()) {
            appendWithoutButtons(sibling, sb);
        }
    }

    private static boolean isClickableActionButton(Component c) {
        if (c.getStyle().getClickEvent() == null) {
            return false;
        }
        String selfText = null;
        if (c.getContents() instanceof PlainTextContents plain) {
            selfText = plain.text();
        } else if (c.getSiblings().isEmpty()) {
            selfText = c.getString();
        }
        if (selfText == null) {
            return false;
        }
        String clean = Normalizer.clean(selfText).trim();
        if (clean.isEmpty()) {
            return true;
        }
        return clean.length() <= 28
                && ((clean.startsWith("[") && clean.endsWith("]"))
                || (clean.startsWith("\u3010") && clean.endsWith("\u3011")));
    }

    /** 每 400ms 攒一批聊天，合并成一次请求：省系统提示词，也省请求数。 */
    private static void startChatFlusher() {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(400L);
                } catch (InterruptedException e) {
                    return;
                }
                java.util.List<PendingChat> batch = new java.util.ArrayList<>();
                PendingChat p;
                while (batch.size() < 20 && (p = CHAT_QUEUE.poll()) != null) {
                    batch.add(p);
                }
                if (batch.isEmpty()) {
                    continue;
                }
                try {
                    java.util.List<String> texts = new java.util.ArrayList<>(batch.size());
                    for (PendingChat pc : batch) {
                        texts.add(pc.masked().text());
                    }
                    java.util.Map<String, String> done = engine.translateMany(texts).get(15, java.util.concurrent.TimeUnit.SECONDS);
                    Minecraft mc = Minecraft.getInstance();
                    if (mc == null) {
                        continue;
                    }
                    for (PendingChat pc : batch) {
                        String zh = done.get(pc.masked().text());
                        if (zh == null) {
                            continue;
                        }
                        String out = com.linguafranca.core.TermFix.apply(
                                Normalizer.sanitize(pc.masked().restore(zh)))
                                .replace('\n', ' ').replaceAll("\\s+", " ").trim();
                        if (isUnchangedChatEcho(pc.raw(), out)) {
                            continue;
                        }
                        if (pc.speaker() != null) {
                            out = pc.speaker() + ": " + out;
                        }
                        final String finalOut = out;
                        mc.execute(() -> post(pc.target(), finalOut));
                    }
                } catch (Exception ignored) {
                }
            }
        }, "lingua-chat-batch");
        t.setDaemon(true);
        t.start();
    }

    private static void post(ChatComponent target, String zh) {
        String safe = Normalizer.sanitize(zh);
        if (safe.isBlank()) {
            return;
        }
        reposting = true;
        try {
            target.addClientSystemMessage(Component.literal(PREFIX + safe));
        } finally {
            reposting = false;
        }
    }

}
