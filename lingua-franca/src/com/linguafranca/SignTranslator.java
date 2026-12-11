package com.linguafranca;

import com.linguafranca.core.Normalizer;
import com.linguafranca.core.TermFix;
import com.linguafranca.core.TranslationEngine;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.SignText;

/**
 * 木牌渲染期翻译器：
 * <ul>
 *   <li>仅接管 {@link SignText#getRenderMessages}，绝不修改 {@code SignText.messages}（编辑/保存/点击命令零影响）；</li>
 *   <li>绕过原版首帧永久锁死 {@code renderMessages} 的问题，后台译完后自动切换为中文；</li>
 *   <li>将同样式连续行智能合并为整句/整段翻译（保留标题、空行、分色、商店价格、[标签]、括号备注、图标行）；</li>
 *   <li>120ms 防抖将视野内多块木牌合并成单次批量请求（如整面规则墙一次翻完）；</li>
 *   <li>采用避头尾 + 标点优先的动态规划均衡断行与垂直居中；若仍超宽（如 60px 悬挂木牌）则居中微缩不裁字。</li>
 * </ul>
 */
public final class SignTranslator {
    private static final int DEFAULT_MAX_LINE_WIDTH = 90;
    private static final float MIN_OVERFLOW_SCALE = 0.68f;
    private static final long PENDING_POLL_MS = 150L;
    private static final long STALE_BACKOFF_AFTER_MS = 12_000L;
    private static final long STALE_POLL_MS = 5_000L;
    private static final long ENQUEUE_COOLDOWN_MS = 15_000L;
    private static final long FLUSH_DELAY_MS = 120L;
    private static final int MAX_FLUSH_BATCH = 40;
    private static final int MAX_CACHE_ENTRIES = 2048;

    private static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));

    private static final Pattern DECORATIVE_LINE =
            Pattern.compile("^[\\s\\-_=*~•·▪▸►◄◂<>|/\\\\+.#,;:!?()\\[\\]{}\"']+$");
    private static final Pattern BRACKET_TAG_LINE =
            Pattern.compile("^\\[[^\\]\\n]{1,20}\\]$");
    private static final Pattern LIST_OR_ARROW_START = Pattern.compile(
            "^(?:[-*•·▪▸►→←↑↓]\\s+|\\d+[.)]\\s+).*");
    private static final Pattern SHOP_KEY_VALUE_LINE = Pattern.compile(
            "(?i)^(?:B\\s*\\d+\\s*[:/]\\s*S\\s*\\d+|(?:buy|sell|price|cost|owner|author|seller|by)\\s*[:：]\\s*\\S+.*|(?:buy|sell)\\s+\\$?\\d+.*)$");
    private static final Pattern CORRUPTED_SLASH_ZH = Pattern.compile(
            "(?:^|[\\s:\\uff1a\"'`(\\uff08\\[\\u3010])/[\\u4e00-\\u9fff]");

    private static final String NO_LINE_START =
            "，。、！？：；）】》”’」』〉％%,.!?:;)]}>~…";
    private static final String NO_LINE_END =
            "（【《“‘「『〈([{";
    private static final String STRONG_BREAK_END = "。！？；：.!?;:";
    private static final String MEDIUM_BREAK_END = "，、,)）】》”’」』";

    private static final Map<SignText, SignEntry> CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Queue<String> PENDING_QUEUE = new ConcurrentLinkedQueue<>();
    private static final Map<String, Long> ENQUEUED_AT = new ConcurrentHashMap<>();
    private static final AtomicBoolean FLUSHER_STARTED = new AtomicBoolean();
    private static volatile long cacheEpoch = 0L;

    private static final class RenderCtx {
        Font font;
        int maxWidth = DEFAULT_MAX_LINE_WIDTH;
        float pendingScale = 1.0f;
        boolean scaledPushed = false;
        boolean active = false;
    }

    private static final ThreadLocal<RenderCtx> CTX = ThreadLocal.withInitial(RenderCtx::new);

    private SignTranslator() {
    }

    public static void clearCache() {
        cacheEpoch++;
        CACHE.clear();
        ENQUEUED_AT.clear();
    }

    public static void enterSign(Font font, int maxTextLineWidth) {
        RenderCtx ctx = CTX.get();
        ctx.font = font;
        ctx.maxWidth = maxTextLineWidth > 0 ? maxTextLineWidth : DEFAULT_MAX_LINE_WIDTH;
        ctx.pendingScale = 1.0f;
        ctx.scaledPushed = false;
        ctx.active = true;
    }

    public static float consumePendingScale() {
        RenderCtx ctx = CTX.get();
        float s = ctx.pendingScale;
        ctx.pendingScale = 1.0f;
        return s;
    }

    public static void markScaledPushed() {
        CTX.get().scaledPushed = true;
    }

    public static boolean consumeScaledPushed() {
        RenderCtx ctx = CTX.get();
        boolean pushed = ctx.scaledPushed;
        ctx.scaledPushed = false;
        return pushed;
    }

    public static void exitSign() {
        RenderCtx ctx = CTX.get();
        ctx.font = null;
        ctx.maxWidth = DEFAULT_MAX_LINE_WIDTH;
        ctx.pendingScale = 1.0f;
        ctx.scaledPushed = false;
        ctx.active = false;
    }

    /**
     * 为 {@link SignText#getRenderMessages} 返回翻译并均衡换行后的 4 行序列；
     * 若未启用、无需翻译或仍在等待后台结果，返回 {@code null} 以沿用原版渲染。
     */
    public static FormattedCharSequence[] getTranslatedRenderMessages(
            SignText signText,
            boolean filtered,
            List<Component> rawMessages,
            java.util.function.Function<Component, FormattedCharSequence> converter
    ) {
        if (signText == null || rawMessages == null || rawMessages.isEmpty()
                || !TextTranslator.signsEnabled() || TextTranslator.autoTranslationSuppressed()) {
            return null;
        }
        LinguaConfig cfg = TextTranslator.configRef();
        TranslationEngine engine = TextTranslator.engineRef();
        if (cfg == null || engine == null || cfg.compatSafeMode) {
            return null;
        }
        RenderCtx ctx = CTX.get();
        int maxWidth = ctx.active ? ctx.maxWidth : DEFAULT_MAX_LINE_WIDTH;
        Font font = ctx.font;
        if (font == null) {
            Minecraft mc = Minecraft.getInstance();
            font = mc == null ? null : mc.font;
        }
        if (font == null) {
            return null;
        }

        long epoch = cacheEpoch;
        SignEntry entry = CACHE.get(signText);
        if (entry != null && entry.matches(epoch, filtered, maxWidth)) {
            if (entry.state == State.SKIP) {
                return null;
            }
            if (entry.state == State.READY) {
                ctx.pendingScale = entry.scale;
                return entry.rendered;
            }
            long now = System.currentTimeMillis();
            if (now < entry.nextCheckAt) {
                if (entry.rendered != null) {
                    ctx.pendingScale = entry.scale;
                }
                return entry.rendered;
            }
            return evaluateEntry(signText, entry, rawMessages, converter, engine, font, cfg.useDefaultFontForChinese, ctx, now);
        }

        List<LineGroup> groups = groupLines(rawMessages);
        List<GroupTask> tasks = new ArrayList<>();
        for (LineGroup g : groups) {
            if (!shouldTranslateText(g.joinedText)) {
                continue;
            }
            NameGuard.Masked masked = NameGuard.mask(g.joinedText);
            if (NameGuard.isOnlyPlaceholders(masked.text())) {
                continue;
            }
            tasks.add(new GroupTask(g, masked));
        }

        long now = System.currentTimeMillis();
        if (tasks.isEmpty()) {
            putCache(signText, SignEntry.skip(epoch, filtered, maxWidth));
            return null;
        }
        SignEntry fresh = new SignEntry(epoch, filtered, maxWidth, tasks, now);
        putCache(signText, fresh);
        return evaluateEntry(signText, fresh, rawMessages, converter, engine, font, cfg.useDefaultFontForChinese, ctx, now);
    }

    private static FormattedCharSequence[] evaluateEntry(
            SignText signText,
            SignEntry entry,
            List<Component> rawMessages,
            java.util.function.Function<Component, FormattedCharSequence> converter,
            TranslationEngine engine,
            Font font,
            boolean useDefaultFont,
            RenderCtx ctx,
            long now
    ) {
        boolean allResolved = true;
        boolean anyChanged = false;
        boolean newlyResolved = false;

        for (GroupTask task : entry.tasks) {
            if (task.resolved) {
                if (task.translated != null) {
                    anyChanged = true;
                }
                continue;
            }
            String hit = lookupLocal(engine, task.masked);
            if (hit != null) {
                String clean = cleanResult(task.group.joinedText, task.masked, hit);
                task.resolved = true;
                task.translated = clean;
                newlyResolved = true;
                if (clean != null) {
                    anyChanged = true;
                }
            } else {
                allResolved = false;
                enqueueBatched(task.masked.text(), now);
            }
        }

        if (newlyResolved && anyChanged) {
            final Font f = font;
            LayoutResult layout = buildRenderedLines(
                    rawMessages, converter, entry.tasks, entry.maxWidth, useDefaultFont,
                    (s, st) -> f.width(Component.literal(s).setStyle(st)));
            entry.rendered = layout.lines;
            entry.scale = layout.scale;
        }

        if (allResolved) {
            entry.state = anyChanged ? State.READY : State.SKIP;
            entry.nextCheckAt = Long.MAX_VALUE;
        } else {
            entry.state = State.PENDING;
            long age = now - entry.createdAt;
            entry.nextCheckAt = now + (age >= STALE_BACKOFF_AFTER_MS ? STALE_POLL_MS : PENDING_POLL_MS);
        }
        if (entry.rendered != null) {
            ctx.pendingScale = entry.scale;
        }
        return entry.rendered;
    }

    private static String lookupLocal(TranslationEngine engine, NameGuard.Masked masked) {
        TranslationEngine.Result res = engine.lookupOnly(masked.text());
        if (res == null || res.text() == null || res.text().isBlank()) {
            return null;
        }
        return res.text();
    }

    private static String cleanResult(String original, NameGuard.Masked masked, String rawOut) {
        if (rawOut == null || rawOut.isBlank()) {
            return null;
        }
        if (masked.hasCommandToken()
                && (!masked.allCommandTokensPresent(rawOut) || CORRUPTED_SLASH_ZH.matcher(rawOut).find())) {
            return null;
        }
        String restored = TermFix.apply(Normalizer.sanitize(masked.restore(rawOut)));
        if (restored == null) {
            return null;
        }
        if (restored.indexOf('\u00a7') >= 0) {
            restored = ChatFormatting.stripFormatting(restored);
        }
        restored = restored == null ? "" : restored.replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (restored.isEmpty() || restored.equalsIgnoreCase(original.trim())) {
            return null;
        }
        return restored;
    }

    private static void enqueueBatched(String maskedText, long now) {
        if (maskedText == null || maskedText.isBlank()) {
            return;
        }
        if (ENQUEUED_AT.size() > 4096) {
            ENQUEUED_AT.clear();
        }
        Long prev = ENQUEUED_AT.get(maskedText);
        if (prev != null && now - prev < ENQUEUE_COOLDOWN_MS) {
            return;
        }
        ENQUEUED_AT.put(maskedText, now);
        PENDING_QUEUE.add(maskedText);
        if (FLUSHER_STARTED.compareAndSet(false, true)) {
            startFlusher();
        }
    }

    private static void startFlusher() {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(FLUSH_DELAY_MS);
                } catch (InterruptedException e) {
                    return;
                }
                if (PENDING_QUEUE.isEmpty()) {
                    continue;
                }
                TranslationEngine e = TextTranslator.engineRef();
                if (e == null) {
                    PENDING_QUEUE.clear();
                    continue;
                }
                LinkedHashSet<String> batch = new LinkedHashSet<>();
                String item;
                while (batch.size() < MAX_FLUSH_BATCH && (item = PENDING_QUEUE.poll()) != null) {
                    batch.add(item);
                }
                if (!batch.isEmpty()) {
                    try {
                        e.translateAll(batch);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "lingua-sign-batch");
        t.setDaemon(true);
        t.start();
    }

    private static void putCache(SignText key, SignEntry entry) {
        if (CACHE.size() >= MAX_CACHE_ENTRIES) {
            CACHE.clear();
        }
        CACHE.put(key, entry);
    }

    // ---- 智能行分组 ----

    static List<LineGroup> groupLines(List<Component> rawLines) {
        int n = rawLines.size();
        LineInfo[] infos = new LineInfo[n];
        for (int i = 0; i < n; i++) {
            infos[i] = inspectLine(rawLines.get(i));
        }

        List<LineGroup> groups = new ArrayList<>();
        int i = 0;
        while (i < n) {
            LineInfo first = infos[i];
            if (first.blank || first.untranslatable) {
                i++;
                continue;
            }
            if (first.standalone) {
                groups.add(buildGroup(infos, i, i));
                i++;
                continue;
            }
            int end = i;
            boolean openParen = countUnclosedParens(first.trimmed) > 0;
            while (end + 1 < n && !infos[end].endsGroup) {
                LineInfo next = infos[end + 1];
                if (next.blank || next.untranslatable || next.standalone) {
                    break;
                }
                if (next.startsNewGroup) {
                    break;
                }
                if (next.trimmed.startsWith("(") && !openParen) {
                    break;
                }
                if (!sameVisualStyle(first.baseStyle, next.baseStyle)) {
                    break;
                }
                end++;
                openParen = (countUnclosedParens(next.trimmed) + (openParen ? 1 : 0)) > 0;
            }
            groups.add(buildGroup(infos, i, end));
            i = end + 1;
        }
        return groups;
    }

    private static LineGroup buildGroup(LineInfo[] infos, int startRow, int endRow) {
        StringBuilder joined = new StringBuilder();
        List<StyledPiece> pieces = new ArrayList<>();
        for (int r = startRow; r <= endRow; r++) {
            LineInfo info = infos[r];
            if (r > startRow && joined.length() > 0 && !info.trimmed.isEmpty()) {
                char last = joined.charAt(joined.length() - 1);
                boolean softHyphen = last == '-'
                        && joined.length() >= 2
                        && Character.isLowerCase(joined.charAt(joined.length() - 2))
                        && Character.isLowerCase(info.trimmed.charAt(0));
                if (softHyphen) {
                    joined.setLength(joined.length() - 1);
                } else {
                    joined.append(' ');
                }
            }
            joined.append(info.trimmed);
            pieces.addAll(info.pieces);
        }
        Style base = dominantStyle(pieces, infos[startRow].baseStyle);
        return new LineGroup(startRow, endRow, joined.toString(), base, pieces);
    }

    private static LineInfo inspectLine(Component comp) {
        if (comp == null) {
            return LineInfo.BLANK;
        }
        List<StyledPiece> pieces = new ArrayList<>();
        boolean[] unsafe = {false};
        comp.visitUnbounded((style, part) -> {
            if (part == null || part.isEmpty()) {
                return Optional.empty();
            }
            Style st = style == null ? Style.EMPTY : style;
            if (st.getClickEvent() != null || !isDefaultOrUnspecifiedFont(st)) {
                unsafe[0] = true;
                return Optional.of(Boolean.TRUE);
            }
            for (int k = 0; k < part.length(); k++) {
                char c = part.charAt(k);
                if (isPrivateOrServerGlyph(c)) {
                    unsafe[0] = true;
                    return Optional.of(Boolean.TRUE);
                }
            }
            appendParsedLegacy(pieces, part, st);
            return Optional.empty();
        }, Style.EMPTY);

        if (unsafe[0]) {
            return LineInfo.UNTRANSLATABLE;
        }
        StringBuilder raw = new StringBuilder();
        for (StyledPiece p : pieces) {
            raw.append(p.text);
        }
        String trimmed = raw.toString().replaceAll("\\s+", " ").trim();
        if (trimmed.isEmpty()) {
            return LineInfo.BLANK;
        }
        if (DECORATIVE_LINE.matcher(trimmed).matches()
                || Normalizer.isMostlyCjk(trimmed)) {
            return LineInfo.UNTRANSLATABLE;
        }
        Style base = dominantStyle(pieces, comp.getStyle() == null ? Style.EMPTY : comp.getStyle());
        boolean standalone = BRACKET_TAG_LINE.matcher(trimmed).matches()
                || (trimmed.length() <= 24 && SHOP_KEY_VALUE_LINE.matcher(trimmed).matches());
        boolean startsNew = LIST_OR_ARROW_START.matcher(trimmed).matches();
        boolean endsGroup = (trimmed.endsWith(":") && trimmed.length() <= 16)
                || (trimmed.endsWith(")") && !trimmed.contains("("));
        return new LineInfo(false, false, standalone, startsNew, endsGroup, trimmed, base, pieces);
    }

    private static void appendParsedLegacy(List<StyledPiece> out, String text, Style start) {
        if (text.indexOf('\u00a7') < 0) {
            out.add(new StyledPiece(text, start));
            return;
        }
        Style cur = start;
        StringBuilder buf = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length()) {
                char code = Character.toLowerCase(text.charAt(i + 1));
                ChatFormatting fmt = ChatFormatting.getByCode(code);
                if (fmt != null) {
                    if (buf.length() > 0) {
                        out.add(new StyledPiece(buf.toString(), cur));
                        buf.setLength(0);
                    }
                    if (fmt == ChatFormatting.RESET) {
                        cur = Style.EMPTY;
                    } else if (fmt.ordinal() <= 15) {
                        cur = cur.withColor(fmt);
                    } else {
                        cur = switch (fmt) {
                            case BOLD -> cur.withBold(true);
                            case ITALIC -> cur.withItalic(true);
                            case UNDERLINE -> cur.withUnderlined(true);
                            case STRIKETHROUGH -> cur.withStrikethrough(true);
                            case OBFUSCATED -> cur.withObfuscated(true);
                            default -> cur;
                        };
                    }
                    i += 2;
                    continue;
                }
            }
            buf.append(c);
            i++;
        }
        if (buf.length() > 0) {
            out.add(new StyledPiece(buf.toString(), cur));
        }
    }

    private static int countUnclosedParens(String s) {
        int d = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') d++;
            else if (c == ')') d--;
        }
        return d;
    }

    static boolean shouldTranslateText(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        if (t.length() < 3 || Normalizer.isMostlyCjk(t) || TextTranslator.looksLikeCommandOrUrl(t)) {
            return false;
        }
        if (NameGuard.isOnlyName(t)) {
            return false;
        }
        int run = 0;
        int longest = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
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

    // ---- 布局与均衡断行 ----

    @FunctionalInterface
    interface StyledWidthFn {
        int width(String text, Style style);
    }

    static LayoutResult buildRenderedLines(
            List<Component> rawMessages,
            java.util.function.Function<Component, FormattedCharSequence> converter,
            List<GroupTask> tasks,
            int maxWidthPx,
            boolean useDefaultFont,
            StyledWidthFn widthFn
    ) {
        int totalRows = rawMessages.size();
        FormattedCharSequence[] out = new FormattedCharSequence[totalRows];
        boolean[] occupied = new boolean[totalRows];
        for (int i = 0; i < totalRows; i++) {
            Component c = rawMessages.get(i);
            if (c == null) {
                out[i] = FormattedCharSequence.EMPTY;
                occupied[i] = false;
            } else {
                out[i] = converter != null ? converter.apply(c) : c.getVisualOrderText();
                occupied[i] = !c.getString().isBlank();
            }
        }

        // 先清空即将被译文替换的组行
        for (GroupTask task : tasks) {
            if (task.translated != null) {
                for (int r = task.group.startRow; r <= task.group.endRow && r < totalRows; r++) {
                    occupied[r] = false;
                    out[r] = FormattedCharSequence.EMPTY;
                }
            }
        }

        int worstLineWidth = maxWidthPx;
        for (GroupTask task : tasks) {
            if (task.translated == null) {
                continue;
            }
            String zh = task.translated.trim();
            if (zh.isEmpty()) {
                continue;
            }
            LineGroup g = task.group;
            Style measureStyle = applyCjkFont(g.baseStyle, useDefaultFont);
            ToIntFunction<String> lineWidthFn = s -> widthFn.width(s, measureStyle);
            int ownStart = g.startRow;
            int ownEnd = Math.min(totalRows - 1, g.endRow);
            int ownRows = ownEnd - ownStart + 1;

            // 先尝试在本组原有行数内按 maxWidthPx 排版；若放不下，再借用紧邻的空白行
            int expandStart = ownStart;
            int expandEnd = ownEnd;
            while (expandEnd + 1 < totalRows && !occupied[expandEnd + 1]) {
                expandEnd++;
            }
            while (expandStart - 1 >= 0 && !occupied[expandStart - 1]) {
                expandStart--;
            }

            WrapResult wrapped = wrapBalanced(zh, ownRows, maxWidthPx, lineWidthFn);
            int slotStart = ownStart;
            int slotEnd = ownEnd;
            if (wrapped.maxLineWidth > maxWidthPx && (expandEnd - expandStart + 1) > ownRows) {
                int maxAvail = expandEnd - expandStart + 1;
                WrapResult expanded = wrapBalanced(zh, maxAvail, maxWidthPx, lineWidthFn);
                if (expanded.maxLineWidth < wrapped.maxLineWidth) {
                    wrapped = expanded;
                    int needed = wrapped.lines.size();
                    // 尽量贴近原起止行扩展（优先向下借空行，再向上借空行）
                    slotStart = ownStart;
                    slotEnd = Math.min(expandEnd, slotStart + needed - 1);
                    if (slotEnd - slotStart + 1 < needed) {
                        slotStart = Math.max(expandStart, slotEnd - needed + 1);
                    }
                }
            }

            worstLineWidth = Math.max(worstLineWidth, wrapped.maxLineWidth);
            Style[] perChar = projectInlineStyles(
                    zh, g.baseStyle, g.pieces, useDefaultFont, TextTranslator::lookupLocalOnly);

            int avail = slotEnd - slotStart + 1;
            int lineCount = Math.min(avail, wrapped.lines.size());
            int topOffset = (avail - lineCount) / 2;
            for (int li = 0; li < lineCount; li++) {
                WrappedLine wl = wrapped.lines.get(li);
                int targetRow = slotStart + topOffset + li;
                out[targetRow] = buildSliceSequence(zh, perChar, wl.start, wl.end);
                occupied[targetRow] = true;
            }
        }

        float scale = 1.0f;
        if (worstLineWidth > maxWidthPx && maxWidthPx > 0) {
            scale = Math.max(MIN_OVERFLOW_SCALE, (float) maxWidthPx / worstLineWidth);
        }
        return new LayoutResult(out, scale);
    }

    static WrapResult wrapBalanced(String text, int maxRows, int maxWidthPx, ToIntFunction<String> widthFn) {
        String s = text == null ? "" : text.trim();
        if (s.isEmpty() || maxRows <= 0) {
            return new WrapResult(List.of(), 0);
        }
        int totalW = widthFn.applyAsInt(s);
        if (maxRows == 1 || totalW <= maxWidthPx) {
            return new WrapResult(List.of(new WrappedLine(s, 0, s.length(), totalW)), totalW);
        }

        List<Token> tokens = tokenizeForWrap(s);
        if (tokens.size() <= 1) {
            return new WrapResult(List.of(new WrappedLine(s, 0, s.length(), totalW)), totalW);
        }

        // 在 maxWidthPx 内，按最少行数 2..maxRows 尝试动态规划均衡断行
        for (int rows = 2; rows <= maxRows; rows++) {
            WrapResult candidate = solveDp(s, tokens, rows, maxWidthPx, totalW, widthFn);
            if (candidate != null) {
                return candidate;
            }
        }

        // 即使 maxRows 行也超过 maxWidthPx：二分搜索最小可行行宽，绝不截断文字
        int lo = maxWidthPx + 1;
        int hi = Math.max(lo, totalW);
        WrapResult best = null;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            WrapResult cand = solveDp(s, tokens, maxRows, mid, totalW, widthFn);
            if (cand != null) {
                best = cand;
                hi = mid - 1;
            } else {
                lo = mid + 1;
            }
        }
        if (best != null) {
            return best;
        }
        return new WrapResult(List.of(new WrappedLine(s, 0, s.length(), totalW)), totalW);
    }

    private static WrapResult solveDp(
            String s,
            List<Token> tokens,
            int targetRows,
            int limitW,
            int totalW,
            ToIntFunction<String> widthFn
    ) {
        int n = tokens.size();
        if (targetRows > n) {
            return null;
        }
        int[][] lineW = new int[n][n];
        for (int i = 0; i < n; i++) {
            int start = tokens.get(i).start;
            for (int j = i; j < n; j++) {
                int end = tokens.get(j).end;
                int w = widthFn.applyAsInt(s.substring(start, end));
                lineW[i][j] = w;
                if (w > limitW) {
                    for (int k = j + 1; k < n; k++) {
                        lineW[i][k] = limitW + 1;
                    }
                    break;
                }
            }
        }

        double avg = (double) totalW / targetRows;
        double inf = 1e18;
        double[][] dp = new double[targetRows + 1][n + 1];
        int[][] prev = new int[targetRows + 1][n + 1];
        for (double[] row : dp) {
            Arrays.fill(row, inf);
        }
        dp[0][0] = 0.0;

        for (int r = 1; r <= targetRows; r++) {
            for (int end = r; end <= n; end++) {
                for (int start = r - 1; start < end; start++) {
                    if (dp[r - 1][start] >= inf * 0.5) {
                        continue;
                    }
                    int w = lineW[start][end - 1];
                    if (w > limitW) {
                        continue;
                    }
                    double diff = w - avg;
                    double cost = diff * diff;
                    // 惩罚单字孤行
                    if (targetRows > 1 && w <= 12 && (tokens.get(end - 1).end - tokens.get(start).start) <= 1) {
                        cost += 1200.0;
                    }
                    // 非末行优先在句末标点或逗号处断行
                    if (r < targetRows) {
                        char lastCh = s.charAt(tokens.get(end - 1).end - 1);
                        if (STRONG_BREAK_END.indexOf(lastCh) >= 0) {
                            cost -= 600.0;
                        } else if (MEDIUM_BREAK_END.indexOf(lastCh) >= 0) {
                            cost -= 200.0;
                        }
                    }
                    double cand = dp[r - 1][start] + cost;
                    if (cand < dp[r][end]) {
                        dp[r][end] = cand;
                        prev[r][end] = start;
                    }
                }
            }
        }

        if (dp[targetRows][n] >= inf * 0.5) {
            return null;
        }
        WrappedLine[] res = new WrappedLine[targetRows];
        int cur = n;
        int maxW = 0;
        for (int r = targetRows; r >= 1; r--) {
            int st = prev[r][cur];
            int charStart = tokens.get(st).start;
            int charEnd = tokens.get(cur - 1).end;
            int w = lineW[st][cur - 1];
            maxW = Math.max(maxW, w);
            res[r - 1] = new WrappedLine(s.substring(charStart, charEnd), charStart, charEnd, w);
            cur = st;
        }
        return new WrapResult(Arrays.asList(res), maxW);
    }

    private static List<Token> tokenizeForWrap(String s) {
        List<Token> raw = new ArrayList<>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '/' && i + 1 < n && isAsciiWordChar(s.charAt(i + 1))) {
                int j = i + 2;
                while (j < n && (isAsciiWordChar(s.charAt(j)) || s.charAt(j) == ':' || s.charAt(j) == '-')) {
                    j++;
                }
                raw.add(new Token(i, j));
                i = j;
                continue;
            }
            if (isAsciiWordChar(c)) {
                int j = i + 1;
                while (j < n) {
                    char nc = s.charAt(j);
                    if (isAsciiWordChar(nc) || nc == '-' || nc == '+' || nc == '%') {
                        j++;
                    } else if ((nc == '.' || nc == ',' || nc == '\'' || nc == '\u2019' || nc == ':')
                            && j + 1 < n && isAsciiWordChar(s.charAt(j + 1))) {
                        j++;
                    } else {
                        break;
                    }
                }
                raw.add(new Token(i, j));
                i = j;
                continue;
            }
            int next = i + Character.charCount(s.codePointAt(i));
            raw.add(new Token(i, next));
            i = next;
        }

        // 避头尾：行尾禁则标点（如“（”）向后吸附，行首禁则标点（如“，。！”）向前吸附
        List<Token> mergedOpen = new ArrayList<>(raw.size());
        for (int k = 0; k < raw.size(); k++) {
            Token t = raw.get(k);
            if (t.end - t.start == 1 && NO_LINE_END.indexOf(s.charAt(t.start)) >= 0
                    && k + 1 < raw.size() && raw.get(k + 1).start == t.end) {
                Token nxt = raw.get(++k);
                mergedOpen.add(new Token(t.start, nxt.end));
            } else {
                mergedOpen.add(t);
            }
        }
        List<Token> out = new ArrayList<>(mergedOpen.size());
        for (Token t : mergedOpen) {
            if (!out.isEmpty() && t.end - t.start == 1
                    && NO_LINE_START.indexOf(s.charAt(t.start)) >= 0) {
                Token prev = out.get(out.size() - 1);
                if (prev.end == t.start) {
                    out.set(out.size() - 1, new Token(prev.start, t.end));
                    continue;
                }
            }
            out.add(t);
        }
        return out;
    }

    private static boolean isAsciiWordChar(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                || (c >= '0' && c <= '9') || c == '_';
    }

    // ---- 样式回填 ----

    private static Style[] projectInlineStyles(
            String zh,
            Style baseStyle,
            List<StyledPiece> pieces,
            boolean useDefaultFont,
            java.util.function.Function<String, String> localLookup
    ) {
        Style safeBase = baseStyle == null ? Style.EMPTY : baseStyle;
        Style baseCjk = applyCjkFont(safeBase, useDefaultFont);
        Style[] perChar = new Style[zh.length()];
        Arrays.fill(perChar, baseCjk);
        if (pieces == null || pieces.size() <= 1) {
            return perChar;
        }
        String zhLower = zh.toLowerCase(Locale.ROOT);
        int searchFrom = 0;
        for (StyledPiece p : pieces) {
            if (sameVisualStyle(p.style, safeBase)) {
                continue;
            }
            String token = p.text.trim();
            if (token.isEmpty()) {
                continue;
            }
            int matchLen = token.length();
            int at = zh.indexOf(token, searchFrom);
            if (at < 0) {
                at = zh.indexOf(token);
            }
            if (at < 0 && token.length() >= 2) {
                String tl = token.toLowerCase(Locale.ROOT);
                at = zhLower.indexOf(tl, searchFrom);
                if (at < 0) {
                    at = zhLower.indexOf(tl);
                }
            }
            if (at < 0 && localLookup != null) {
                String tokZh = localLookup.apply(token);
                if (tokZh != null && !tokZh.isBlank()) {
                    String clean = tokZh.trim();
                    at = zh.indexOf(clean, searchFrom);
                    if (at < 0) {
                        at = zh.indexOf(clean);
                    }
                    if (at >= 0) {
                        matchLen = clean.length();
                    }
                }
            }
            if (at >= 0) {
                Style hi = applyCjkFont(p.style, useDefaultFont);
                for (int k = at; k < at + matchLen && k < perChar.length; k++) {
                    perChar[k] = hi;
                }
                searchFrom = at + matchLen;
            }
        }
        return perChar;
    }

    private static FormattedCharSequence buildSliceSequence(String text, Style[] perChar, int start, int end) {
        if (start >= end || start < 0 || end > text.length()) {
            return FormattedCharSequence.EMPTY;
        }
        MutableComponent comp = Component.empty();
        int i = start;
        while (i < end) {
            Style st = perChar[i];
            int j = i + 1;
            while (j < end && perChar[j].equals(st)) {
                j++;
            }
            comp.append(Component.literal(text.substring(i, j)).setStyle(st));
            i = j;
        }
        return comp.getVisualOrderText();
    }

    private static Style applyCjkFont(Style st, boolean useDefaultFont) {
        if (!useDefaultFont || st == null) {
            return st == null ? Style.EMPTY : st;
        }
        return st.withFont(DEFAULT_FONT);
    }

    private static boolean isDefaultOrUnspecifiedFont(Style style) {
        FontDescription font = style.getFont();
        if (font == null || font.equals(FontDescription.DEFAULT)) {
            return true;
        }
        if (font instanceof FontDescription.Resource res) {
            Identifier id = res.id();
            return id == null || ("minecraft".equals(id.getNamespace()) && "default".equals(id.getPath()));
        }
        return false;
    }

    private static boolean isPrivateOrServerGlyph(char c) {
        return (c >= 0xE000 && c <= 0xF8FF) || (c >= 0xD800 && c <= 0xDFFF);
    }

    private static boolean sameVisualStyle(Style a, Style b) {
        Style sa = a == null ? Style.EMPTY : a;
        Style sb = b == null ? Style.EMPTY : b;
        TextColor ca = sa.getColor();
        TextColor cb = sb.getColor();
        return Objects.equals(ca, cb)
                && sa.isBold() == sb.isBold()
                && sa.isItalic() == sb.isItalic()
                && sa.isUnderlined() == sb.isUnderlined()
                && sa.isStrikethrough() == sb.isStrikethrough()
                && sa.isObfuscated() == sb.isObfuscated();
    }

    private static Style dominantStyle(List<StyledPiece> pieces, Style fallback) {
        if (pieces == null || pieces.isEmpty()) {
            return fallback == null ? Style.EMPTY : fallback;
        }
        Map<Style, Integer> counts = new LinkedHashMap<>();
        Style best = fallback == null ? Style.EMPTY : fallback;
        int bestCount = -1;
        for (StyledPiece p : pieces) {
            int n = p.text.trim().length();
            if (n <= 0) {
                continue;
            }
            Style key = Style.EMPTY
                    .withColor(p.style.getColor())
                    .withBold(p.style.isBold())
                    .withItalic(p.style.isItalic())
                    .withUnderlined(p.style.isUnderlined())
                    .withStrikethrough(p.style.isStrikethrough())
                    .withObfuscated(p.style.isObfuscated());
            int total = counts.merge(key, n, Integer::sum);
            if (total > bestCount) {
                bestCount = total;
                best = p.style;
            }
        }
        return best;
    }

    // ---- 数据结构 ----

    private enum State {
        PENDING, READY, SKIP
    }

    record StyledPiece(String text, Style style) {
    }

    private record LineInfo(
            boolean blank,
            boolean untranslatable,
            boolean standalone,
            boolean startsNewGroup,
            boolean endsGroup,
            String trimmed,
            Style baseStyle,
            List<StyledPiece> pieces
    ) {
        static final LineInfo BLANK =
                new LineInfo(true, false, false, false, false, "", Style.EMPTY, List.of());
        static final LineInfo UNTRANSLATABLE =
                new LineInfo(false, true, false, false, false, "", Style.EMPTY, List.of());
    }

    record LineGroup(int startRow, int endRow, String joinedText, Style baseStyle, List<StyledPiece> pieces) {
    }

    static final class GroupTask {
        final LineGroup group;
        final NameGuard.Masked masked;
        boolean resolved;
        String translated;

        GroupTask(LineGroup group, NameGuard.Masked masked) {
            this.group = group;
            this.masked = masked;
        }
    }

    private static final class SignEntry {
        final long epoch;
        final boolean filtered;
        final int maxWidth;
        final List<GroupTask> tasks;
        final long createdAt;
        State state = State.PENDING;
        long nextCheckAt = 0L;
        FormattedCharSequence[] rendered;
        float scale = 1.0f;

        SignEntry(long epoch, boolean filtered, int maxWidth, List<GroupTask> tasks, long createdAt) {
            this.epoch = epoch;
            this.filtered = filtered;
            this.maxWidth = maxWidth;
            this.tasks = tasks;
            this.createdAt = createdAt;
        }

        static SignEntry skip(long epoch, boolean filtered, int maxWidth) {
            SignEntry e = new SignEntry(epoch, filtered, maxWidth, List.of(), 0L);
            e.state = State.SKIP;
            e.nextCheckAt = Long.MAX_VALUE;
            return e;
        }

        boolean matches(long ep, boolean filt, int mw) {
            return this.epoch == ep && this.filtered == filt && this.maxWidth == mw;
        }
    }

    private record Token(int start, int end) {
    }

    record WrappedLine(String text, int start, int end, int width) {
    }

    record WrapResult(List<WrappedLine> lines, int maxLineWidth) {
    }

    record LayoutResult(FormattedCharSequence[] lines, float scale) {
    }
}
