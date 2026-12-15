package com.linguafranca;

import com.linguafranca.core.Normalizer;
import com.linguafranca.core.TranslationEngine;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.network.chat.SignableCommand;

/**
 * 出站聊天翻译：把公屏聊天、私聊命令（/msg、/r、/w、/tell 等）及队伍/公会/领域频道命令中的中文自动翻成英文再发送。
 * 支持瞬时词表/缓存零延迟直发、并发异步按序发送（FIFO 不串序不漏翻）、256 字符协议上限与非法字符清洗。
 */
public final class OutboundChat {
    static final int MAX_PACKET_LENGTH = 256;
    private static final int MAX_PENDING = 8;

    private static final ThreadLocal<Boolean> SENDING = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Object QUEUE_LOCK = new Object();
    private static CompletableFuture<Void> queueTail = CompletableFuture.completedFuture(null);
    private static final AtomicInteger PENDING = new AtomicInteger();

    /** 公屏开头 @Player 提及（保留原 ID，避免被翻译或改动大小写）。 */
    private static final Pattern LEADING_MENTION = Pattern.compile("^(@([A-Za-z0-9_.]{2,20})\\s+)(.+)$");

    /** <cmd> <target> <message> 形式的私聊命令（支持命名空间前缀如 minecraft:msg、essentials:w）。 */
    private static final Set<String> TARGET_DM_COMMANDS = Set.of(
            "msg", "tell", "w", "whisper", "pm", "dm", "m", "t", "message",
            "privatemessage", "directmessage", "whisperto", "sendto",
            "fmsg", "friendmsg", "fm",
            "emsg", "etell", "ewhisper", "epm", "et", "em", "ew",
            "vmsg", "bmsg", "cmsg", "gmsg", "pmsg", "rmsg", "wmsg"
    );

    /** <cmd> <message> 形式的私聊回复与独立频道聊天命令。 */
    private static final Set<String> DIRECT_CHAT_COMMANDS = Set.of(
            "r", "reply", "re", "respond", "er", "ereply", "vr", "br",
            "pc", "pchat", "partychat",
            "gc", "gchat", "guildchat",
            "rc", "rchat", "realmchat",
            "ac", "achat", "allychat",
            "oc", "ochat", "officerchat",
            "tc", "tchat", "teamchat", "tm", "teammsg",
            "cc", "cchat", "clanchat",
            "nc", "nchat", "nationchat",
            "fc", "fchat", "factionchat",
            "sc", "schat", "staffchat",
            "hc", "hchat", "helpop",
            "lc", "lchat", "localchat", "local",
            "global", "globalchat", "shout", "yell",
            "trade", "tradechat", "tr",
            "say", "me", "emote", "bc", "broadcast", "announce"
    );

    /** 既可直发消息（/p 你好、/g 有人吗）又带子命令（/p chat 你好、/p invite Bob）的短群聊命令。 */
    private static final Set<String> DUAL_GROUP_COMMANDS = Set.of("p", "g", "cr", "c", "ch", "chat");

    /** 仅在显式 chat 子命令下才翻译消息体的完整群组/房间命令（如 /party chat 你好、/realm chat 欢迎）。 */
    private static final Set<String> SUBCOMMAND_GROUP_ROOTS = Set.of(
            "party", "guild", "realm", "realms", "clan", "town", "nation",
            "faction", "f", "team", "chatroom", "room"
    );

    /** 显式聊天子命令关键词。 */
    private static final Set<String> CHAT_SUBCOMMANDS = Set.of(
            "chat", "c", "say", "msg", "m", "broadcast", "bc", "shout", "announce"
    );

    /** /chat <channel> <message> 支持的频道名。 */
    private static final Set<String> CHANNEL_NAMES = Set.of(
            "all", "a", "global", "g", "local", "l", "party", "p",
            "guild", "realm", "r", "trade", "t", "tr", "shout", "s",
            "staff", "team", "ally", "officer", "help", "chatroom", "cr",
            "public", "world"
    );

    /** 带子命令+目标玩家的私信/邮件命令（/mail send <player> <msg>、/friend msg <player> <msg>）。 */
    private static final Set<String> MAIL_COMMANDS = Set.of("mail", "email", "pmail", "cmail");
    private static final Set<String> MAIL_SEND_SUBCOMMANDS = Set.of("send", "write");
    private static final Set<String> FRIEND_COMMANDS = Set.of("friend", "friends");
    private static final Set<String> FRIEND_MSG_SUBCOMMANDS = Set.of("msg", "m", "tell", "w", "whisper", "message", "pm", "dm");

    /** 群组/频道管理类子命令，命中时绝不误翻（例如 /g motd 欢迎、/p rename 战队、/chat join 房间）。 */
    private static final Set<String> MANAGEMENT_SUBCOMMANDS = Set.of(
            "invite", "inv", "add", "kick", "remove", "rm", "leave", "quit",
            "disband", "delete", "del", "create", "new", "join", "accept",
            "deny", "decline", "list", "info", "who", "members", "online",
            "promote", "demote", "leader", "owner", "transfer", "warp", "tp",
            "teleport", "summon", "mute", "unmute", "ban", "unban", "ignore",
            "unignore", "open", "close", "public", "private", "lock", "unlock",
            "toggle", "setting", "settings", "config", "help", "rename", "name",
            "tag", "prefix", "motd", "desc", "description", "rank", "setrank",
            "ally", "enemy", "war", "claim", "unclaim", "home", "sethome",
            "bank", "deposit", "withdraw", "log", "logs", "stats", "top",
            "level", "xp", "shop", "store", "poll", "quest", "raid", "menu",
            "gui", "clear", "color", "colour", "channel", "channels", "filter",
            "password", "pass", "pw", "pin", "unpin", "focus", "switch", "set"
    );

    public record Split(String prefix, String body, String target) {
    }

    private record Token(int start, int end, String text) {
    }

    private OutboundChat() {
    }

    /** 兼容旧调用入口，转发到 {@link #handleChat}。 */
    public static boolean handle(ClientPacketListener listener, String message) {
        return handleChat(listener, message);
    }

    /** 拦截公屏/粘性频道的普通聊天发送（{@code ClientPacketListener.sendChat}）。 */
    public static boolean handleChat(ClientPacketListener listener, String message) {
        if (Boolean.TRUE.equals(SENDING.get()) || message == null) {
            return false;
        }
        LinguaConfig cfg = TextTranslator.configRef();
        TranslationEngine engine = TextTranslator.engineRef();
        if (cfg == null || engine == null || !cfg.enabled || !cfg.translateOutbound) {
            return false;
        }
        Split split = splitChat(message);
        if (split == null || !Normalizer.hasCjk(split.body())) {
            return false;
        }
        learnTargetIfPlayer(split.target());
        return dispatch(listener, engine, false, split.prefix(), split.body());
    }

    /** 拦截私聊与频道聊天命令（{@code ClientPacketListener.sendCommand}）。 */
    public static boolean handleCommand(ClientPacketListener listener, String command) {
        if (Boolean.TRUE.equals(SENDING.get()) || command == null) {
            return false;
        }
        LinguaConfig cfg = TextTranslator.configRef();
        TranslationEngine engine = TextTranslator.engineRef();
        if (cfg == null || engine == null || !cfg.enabled || !cfg.translateOutbound) {
            return false;
        }
        Split split = splitCommandWithListener(listener, command);
        if (split == null || !Normalizer.hasCjk(split.body())) {
            return false;
        }
        learnTargetIfPlayer(split.target());
        return dispatch(listener, engine, true, split.prefix(), split.body());
    }

    /** 拆分公屏消息，保护开头的 @玩家名 提及或单字符频道前缀（! / #，后不接数字）。 */
    static Split splitChat(String rawMessage) {
        if (rawMessage == null) {
            return null;
        }
        String trimmed = rawMessage.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("/")) {
            return null;
        }
        Matcher m = LEADING_MENTION.matcher(trimmed);
        if (m.matches()) {
            String prefix = m.group(1);
            String target = m.group(2);
            String body = m.group(3).trim();
            if (!body.isEmpty()) {
                return new Split(prefix, body, target);
            }
        }
        char first = trimmed.charAt(0);
        if ((first == '!' || first == '#') && trimmed.length() >= 2) {
            char next = trimmed.charAt(1);
            // 跳过 !! / ## 与 #1 这类编号，仅保护常见全局/频道单字符前缀
            if (next != first && !Character.isDigit(next)) {
                int bodyStart = skipSpaces(trimmed, 1);
                if (bodyStart < trimmed.length()) {
                    String prefix = trimmed.substring(0, bodyStart);
                    String body = trimmed.substring(bodyStart).trim();
                    if (!body.isEmpty()) {
                        return new Split(prefix, body, null);
                    }
                }
            }
        }
        return new Split("", trimmed, null);
    }

    /** 结合静态命令规则与 Brigadier {@link SignableCommand} 自动识别私聊与频道命令。 */
    static Split splitCommandWithListener(ClientPacketListener listener, String rawCommand) {
        Split matched = splitCommand(rawCommand);
        if (matched != null) {
            return matched;
        }
        if (listener == null || rawCommand == null || rawCommand.isBlank() || !Normalizer.hasCjk(rawCommand)) {
            return null;
        }
        return splitViaSignableCommand(listener, rawCommand);
    }

    /** 纯静态命令解析（不依赖 Minecraft 运行时，便于离线单测）。 */
    static Split splitCommand(String rawCommand) {
        if (rawCommand == null) {
            return null;
        }
        String s = rawCommand.stripTrailing();
        int len = s.length();
        int scanStart = skipSpaces(s, 0);
        if (scanStart >= len) {
            return null;
        }
        if (s.charAt(scanStart) == '/') {
            scanStart++;
        }
        Token t0 = nextToken(s, scanStart);
        if (t0 == null) {
            return null;
        }
        int after0 = skipSpaces(s, t0.end());
        if (after0 >= len) {
            return null;
        }
        String cmd = stripNamespace(t0.text()).toLowerCase(Locale.ROOT);
        if (cmd.isEmpty()) {
            return null;
        }

        // 1. <cmd> <target> <message>：私聊命令（/msg、/w、/tell、/whisper、/pm、/dm 等）
        if (TARGET_DM_COMMANDS.contains(cmd)) {
            Token t1 = nextToken(s, after0);
            if (t1 == null || Normalizer.hasCjk(t1.text())) {
                return null;
            }
            int bodyStart = skipSpaces(s, t1.end());
            if (bodyStart >= len) {
                return null;
            }
            return new Split(s.substring(0, bodyStart), s.substring(bodyStart).trim(), t1.text());
        }

        // 2. <cmd> <message>：私聊回复（/r、/reply）与独立频道聊天命令（/pc、/gc、/rc、/shout、/say、/me 等）
        if (DIRECT_CHAT_COMMANDS.contains(cmd)) {
            return new Split(s.substring(0, after0), s.substring(after0).trim(), null);
        }

        // 3. 短群聊/频道命令（/p、/g、/cr、/c、/ch、/chat）
        if (DUAL_GROUP_COMMANDS.contains(cmd)) {
            Token t1 = nextToken(s, after0);
            if (t1 == null) {
                return null;
            }
            String sub = t1.text().toLowerCase(Locale.ROOT);
            int after1 = skipSpaces(s, t1.end());
            boolean isChatSub = CHAT_SUBCOMMANDS.contains(sub);
            boolean isChannelSub = ("c".equals(cmd) || "ch".equals(cmd) || "chat".equals(cmd))
                    && CHANNEL_NAMES.contains(sub);
            if ((isChatSub || isChannelSub) && after1 < len) {
                return new Split(s.substring(0, after1), s.substring(after1).trim(), null);
            }
            if (MANAGEMENT_SUBCOMMANDS.contains(sub) || isChatSub || isChannelSub) {
                return null;
            }
            return new Split(s.substring(0, after0), s.substring(after0).trim(), null);
        }

        // 4. 完整群组/房间命令（仅显式 chat 子命令，如 /party chat ...、/guild chat ...、/realm chat ...）
        if (SUBCOMMAND_GROUP_ROOTS.contains(cmd)) {
            Token t1 = nextToken(s, after0);
            if (t1 == null) {
                return null;
            }
            String sub = t1.text().toLowerCase(Locale.ROOT);
            if (!CHAT_SUBCOMMANDS.contains(sub)) {
                return null;
            }
            int after1 = skipSpaces(s, t1.end());
            if (after1 >= len) {
                return null;
            }
            return new Split(s.substring(0, after1), s.substring(after1).trim(), null);
        }

        // 5. 邮件/好友私信命令（/mail send <player> <message>、/friend msg <player> <message>）
        if (MAIL_COMMANDS.contains(cmd) || FRIEND_COMMANDS.contains(cmd)) {
            Token t1 = nextToken(s, after0);
            Set<String> allowedSubs = MAIL_COMMANDS.contains(cmd) ? MAIL_SEND_SUBCOMMANDS : FRIEND_MSG_SUBCOMMANDS;
            if (t1 == null || !allowedSubs.contains(t1.text().toLowerCase(Locale.ROOT))) {
                return null;
            }
            int after1 = skipSpaces(s, t1.end());
            Token t2 = nextToken(s, after1);
            if (t2 == null || Normalizer.hasCjk(t2.text())) {
                return null;
            }
            int bodyStart = skipSpaces(s, t2.end());
            if (bodyStart >= len) {
                return null;
            }
            return new Split(s.substring(0, bodyStart), s.substring(bodyStart).trim(), t2.text());
        }

        return null;
    }

    /**
     * 利用服务器同步到客户端的 Brigadier 命令树（{@link SignableCommand}）作为兜底：
     * 若未知自定义命令包含唯一可签名消息参数（MessageArgument），自动精准拆出前缀与消息体。
     */
    private static Split splitViaSignableCommand(ClientPacketListener listener, String rawCommand) {
        try {
            SuggestionBox box = listener.commandSuggestions();
            SuggestionContext ctx = listener.getSuggestionsProvider();
            if (box == null || ctx == null) {
                return null;
            }
            String trimmed = rawCommand.stripTrailing();
            SignableCommand<?> signables = box.parse(trimmed, ctx).signables();
            if (signables == null || signables.arguments().size() != 1) {
                return null;
            }
            String argVal = signables.arguments().get(0).value();
            if (argVal == null || argVal.isBlank() || !Normalizer.hasCjk(argVal)) {
                return null;
            }
            if (!trimmed.endsWith(argVal)) {
                return null;
            }
            int bodyStart = trimmed.length() - argVal.length();
            if (bodyStart <= 0 || !Character.isWhitespace(trimmed.charAt(bodyStart - 1))) {
                return null;
            }
            return new Split(trimmed.substring(0, bodyStart), argVal.trim(), null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 清洗译文中的换行/控制符/§ 并限制总长度 <= 256，防止协议超长或非法字符被服务器踢出。 */
    static String buildPayload(String prefix, String translated, String fallbackBody) {
        String safePrefix = prefix == null ? "" : prefix;
        int maxBody = MAX_PACKET_LENGTH - safePrefix.length();
        if (maxBody <= 0) {
            return null;
        }
        String clean = sanitizeText(translated);
        if (clean.isEmpty()) {
            clean = sanitizeText(fallbackBody);
        }
        if (clean.isEmpty()) {
            return null;
        }
        if (clean.length() > maxBody) {
            clean = truncateCleanly(clean, maxBody);
        }
        if (clean.isEmpty()) {
            return null;
        }
        return safePrefix + clean;
    }

    static String sanitizeText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        boolean lastSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                    lastSpace = true;
                }
                continue;
            }
            if (c == '\u00A7') {
                if (i + 1 < raw.length()) {
                    i++; // 同时跳过颜色/格式码字符（如 §a、§l）
                }
                continue;
            }
            if (c < 32 || c == 127) {
                continue;
            }
            if (c == ' ') {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                    lastSpace = true;
                }
                continue;
            }
            sb.append(c);
            lastSpace = false;
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') {
            end--;
        }
        return end == sb.length() ? sb.toString() : sb.substring(0, end);
    }

    private static String truncateCleanly(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return text;
        }
        String cut = text.substring(0, maxLen);
        int lastSpace = cut.lastIndexOf(' ');
        if (lastSpace >= (maxLen * 3) / 4) {
            cut = cut.substring(0, lastSpace);
        }
        return cut.trim();
    }

    private static boolean dispatch(
            ClientPacketListener listener,
            TranslationEngine engine,
            boolean isCommand,
            String prefix,
            String body
    ) {
        String instant = lookupInstant(engine, body);
        if (instant != null && PENDING.get() == 0) {
            String payload = buildPayload(prefix, instant, body);
            if (payload == null) {
                return false;
            }
            send(listener, isCommand, payload);
            return true;
        }

        if (PENDING.get() >= MAX_PENDING) {
            return false;
        }
        PENDING.incrementAndGet();

        CompletableFuture<String> translationFuture;
        if (instant != null) {
            translationFuture = CompletableFuture.completedFuture(instant);
        } else {
            try {
                translationFuture = engine.translateOutbound(body)
                        .orTimeout(8, TimeUnit.SECONDS)
                        .exceptionally(err -> null);
            } catch (Throwable t) {
                PENDING.decrementAndGet();
                return false;
            }
        }

        final CompletableFuture<Void> prev;
        final CompletableFuture<Void> myTurn = new CompletableFuture<>();
        synchronized (QUEUE_LOCK) {
            prev = queueTail;
            queueTail = myTurn;
        }

        prev.handle((v, e) -> (Void) null)
                .thenCombine(translationFuture, (ignored, translated) -> translated)
                .whenComplete((translated, err) -> {
                    String payload = buildPayload(prefix, translated, body);
                    Runnable deliver = () -> {
                        try {
                            if (payload != null && isConnectionActive(listener)) {
                                send(listener, isCommand, payload);
                            }
                        } finally {
                            PENDING.decrementAndGet();
                            myTurn.complete(null);
                        }
                    };
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null) {
                        mc.execute(deliver);
                    } else {
                        deliver.run();
                    }
                });
        return true;
    }

    private static String lookupInstant(TranslationEngine engine, String body) {
        String quick = OutboundGlossary.lookup(body);
        if (quick != null) {
            return quick;
        }
        return engine == null ? null : engine.cachedOutbound(body);
    }

    private static boolean isConnectionActive(ClientPacketListener listener) {
        if (listener == null) {
            return false;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getConnection() != listener) {
                return false;
            }
            return listener.isAcceptingMessages();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void send(ClientPacketListener listener, boolean isCommand, String payload) {
        SENDING.set(Boolean.TRUE);
        try {
            if (isCommand) {
                listener.sendCommand(payload);
            } else {
                listener.sendChat(payload);
            }
        } finally {
            SENDING.set(Boolean.FALSE);
        }
    }

    private static void learnTargetIfPlayer(String target) {
        if (target == null || target.isEmpty() || target.startsWith("@")) {
            return;
        }
        String candidate = target.startsWith(".") ? target.substring(1) : target;
        if (NameGuard.isLikelyRealProfileName(candidate)) {
            TextTranslator.learnPlayerName(candidate);
        }
    }

    private static String stripNamespace(String token) {
        int colon = token.lastIndexOf(':');
        return colon >= 0 && colon + 1 < token.length() ? token.substring(colon + 1) : token;
    }

    private static int skipSpaces(String s, int from) {
        int i = from;
        int len = s.length();
        while (i < len && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static Token nextToken(String s, int from) {
        int start = skipSpaces(s, from);
        int len = s.length();
        if (start >= len) {
            return null;
        }
        int end = start;
        while (end < len && !Character.isWhitespace(s.charAt(end))) {
            end++;
        }
        return new Token(start, end, s.substring(start, end));
    }
}
