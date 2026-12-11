package com.linguafranca;

import com.linguafranca.core.Normalizer;
import com.linguafranca.dialogue.WynnDialogueInlineMaskStyle;
import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * 零偏移翻译 Origin Realms 右上角自定义通知弹窗（{@code originrealms:toast}，
 * 使用 {@code minecraft:toast_1}（ascent=18, dy=-11）与 {@code minecraft:toast_2}（ascent=6, dy=+1）
 * 配合 {@code \uE008} (-23px) 及 {@code \uEFF0..\uEFF7} 负间距排版）。
 *
 * <p>通过 {@link WynnDialogueInlineMaskStyle} 隐藏原英文并保持游标 0 偏移，
 * 再用 {@code minecraft:default} 按原行 {@code ascent} 与起始 {@code x} 重绘中文，
 * 同时保留行内彩色高亮（例如灰色 {@code "Use /collect to access"} 中的黄色 {@code "/collect"}）。
 */
public final class ToastOverlay {
    private static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));
    private static final String RAISED_PREFIX = "raised_fonts/";
    private static final String RAISED_MC_INFIX = "/minecraft/";

    private static final int VANILLA_ASCENT = 7;
    private static final int TOAST_1_ASCENT = 18;
    private static final int TOAST_2_ASCENT = 6;
    private static final int ZERO_WIDTH_SPACE = 0x200B;
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int TOAST_NEG_ONE = 0xEFF0;
    private static final int OR_NEG_ONE = 0xC1FA;

    private static final float MAX_WORD_GAP_PX = 6.5f;
    private static final float SPACE_INSERT_GAP_PX = 2.0f;
    private static final float MAX_ASCII_ADVANCE = 10.0f;
    private static final float WIDTH_OVERFLOW_TOL_PX = 8.0f;
    private static final int TOAST_RIGHT_EDGE_PX = 153;
    private static final int MAX_PARSE_CACHE = 8;

    private static final ThreadLocal<Integer> TOAST_LINE_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> TOAST_HEADER_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> RENDERING_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Map<FormattedCharSequence, ParsedToast> PARSE_CACHE = new IdentityHashMap<>();

    private ToastOverlay() {
    }

    public static void enterToastLine() {
        TOAST_LINE_DEPTH.set(TOAST_LINE_DEPTH.get() + 1);
    }

    public static void exitToastLine() {
        int cur = TOAST_LINE_DEPTH.get();
        TOAST_LINE_DEPTH.set(cur > 0 ? cur - 1 : 0);
    }

    public static void enterToastHeader() {
        TOAST_HEADER_DEPTH.set(TOAST_HEADER_DEPTH.get() + 1);
    }

    public static void exitToastHeader() {
        int cur = TOAST_HEADER_DEPTH.get();
        TOAST_HEADER_DEPTH.set(cur > 0 ? cur - 1 : 0);
    }

    public static void resetToastDepth() {
        TOAST_LINE_DEPTH.set(0);
        TOAST_HEADER_DEPTH.set(0);
    }

    /** 是否包含 Origin Realms 自定义 toast_1 / toast_2 字体（若是，则绕过 AdvancementMixin 朴素改字体）。 */
    public static boolean containsToastFont(Component component) {
        if (component == null) {
            return false;
        }
        boolean[] found = {false};
        component.visitUnbounded((style, part) -> {
            if (part != null && !part.isEmpty()
                    && toastAscent(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return Optional.of(Boolean.TRUE);
            }
            return Optional.empty();
        }, Style.EMPTY);
        return found[0];
    }

    /** 弹窗构造瞬间立即预取整行译文（第 0ms 入队 hudLane，减少 5 秒弹窗内的英文停留）。 */
    public static void prefetchToast(AdvancementHolder holder) {
        if (holder == null || !enabled()) {
            return;
        }
        try {
            DisplayInfo display = holder.value().display().orElse(null);
            if (display == null) {
                return;
            }
            Component title = display.title();
            if (title != null) {
                if (containsToastFont(title)) {
                    for (String line : extractPrefetchLines(title)) {
                        TextTranslator.translateHudSegment(line);
                    }
                } else {
                    TextTranslator.translateToastPlain(title);
                }
            }
            Component typeName = display.type().getDisplayName();
            if (typeName != null) {
                String raw = typeName.getString();
                if (raw != null && !raw.isBlank()) {
                    TextTranslator.safeHud(typeName);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 翻译成就弹窗副标题（如 Badge Complete! / Badge Progress!）。 */
    public static Component translateHeader(Component header) {
        if (TOAST_HEADER_DEPTH.get() <= 0 || RENDERING_DEPTH.get() > 0 || header == null || !enabled()) {
            return header;
        }
        try {
            String raw = header.getString();
            if (raw == null || raw.isBlank()) {
                return header;
            }
            return TextTranslator.safeHud(header);
        } catch (Throwable ignored) {
            return header;
        }
    }

    /** 在 AdvancementToast.extractRenderState 绘制 FormattedCharSequence 时接管 toast_1/toast_2 文本。 */
    public static boolean tryRenderToastLine(
            GuiGraphicsExtractor gfx,
            Font font,
            FormattedCharSequence seq,
            int x,
            int y,
            int color,
            boolean dropShadow
    ) {
        if (TOAST_LINE_DEPTH.get() <= 0 || RENDERING_DEPTH.get() > 0) {
            return false;
        }
        if (gfx == null || font == null || seq == null || !enabled()) {
            return false;
        }
        try {
            ParsedToast parsed = getOrParse(font, seq);
            if (parsed == null || parsed.spans.isEmpty()) {
                return false;
            }
            BitSet maskedSlots = null;
            List<OverlayDraw> draws = null;
            for (ToastSpan span : parsed.spans) {
                String zh = TextTranslator.translateHudSegment(span.text);
                if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(span.text)) {
                    continue;
                }
                Component zhComp = buildStyledComponent(
                        zh, span.baseStyle, span.runs, TextTranslator::lookupLocalOnly);
                int drawX = Math.round(x + span.minX);
                int zhWidth = font.width(zhComp);
                float roomToEdge = Math.max(0, TOAST_RIGHT_EDGE_PX - drawX);
                float maxAllowed = Math.max(span.width() + WIDTH_OVERFLOW_TOL_PX, roomToEdge);
                if (zhWidth > maxAllowed) {
                    continue;
                }
                if (maskedSlots == null) {
                    maskedSlots = new BitSet();
                    draws = new ArrayList<>(parsed.spans.size());
                }
                for (int slot : span.slots) {
                    maskedSlots.set(slot);
                }
                int drawY = y + (VANILLA_ASCENT - span.ascent);
                draws.add(new OverlayDraw(zhComp, drawX, drawY));
            }
            if (draws == null || draws.isEmpty()) {
                return false;
            }

            final FormattedCharSequence origSeq = parsed.seq;
            final BitSet maskBits = maskedSlots;
            FormattedCharSequence maskedSeq = sink -> {
                int[] slot = {0};
                return origSeq.accept((index, style, cp) -> {
                    int cur = slot[0]++;
                    Style out = maskBits.get(cur) ? WynnDialogueInlineMaskStyle.mask(style) : style;
                    return sink.accept(index, out, cp);
                });
            };

            RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
            try {
                gfx.text(font, maskedSeq, x, y, color, dropShadow);
                for (OverlayDraw draw : draws) {
                    gfx.text(font, draw.component, draw.x, draw.y, color, dropShadow);
                }
            } finally {
                int cur = RENDERING_DEPTH.get();
                RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean enabled() {
        LinguaConfig cfg = TextTranslator.configRef();
        return cfg != null && cfg.enabled && !cfg.compatSafeMode
                && cfg.translateAdvancements && !TextTranslator.autoTranslationSuppressed();
    }

    private static ParsedToast getOrParse(Font font, FormattedCharSequence seq) {
        if (PARSE_CACHE.containsKey(seq)) {
            return PARSE_CACHE.get(seq);
        }
        if (!containsToastFont(seq)) {
            cachePut(seq, null);
            return null;
        }
        Font.Provider provider = ((WynnDialogueTextRendererAccessor) font).lingua$getGlyphsProvider();
        ParsedToast parsed = provider == null ? null : parse(seq, new LiveAdvance(provider));
        if (parsed != null && parsed.spans.isEmpty()) {
            parsed = null;
        }
        cachePut(seq, parsed);
        return parsed;
    }

    private static void cachePut(FormattedCharSequence key, ParsedToast value) {
        if (PARSE_CACHE.size() >= MAX_PARSE_CACHE) {
            PARSE_CACHE.clear();
        }
        PARSE_CACHE.put(key, value);
    }

    private static boolean containsToastFont(FormattedCharSequence seq) {
        boolean[] found = {false};
        seq.accept((index, style, cp) -> {
            if (toastAscent(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return false;
            }
            return true;
        });
        return found[0];
    }

    static int toastAscent(FontDescription font) {
        if (!(font instanceof FontDescription.Resource res)) {
            return Integer.MIN_VALUE;
        }
        Identifier id = res.id();
        if (id == null) {
            return Integer.MIN_VALUE;
        }
        String ns = id.getNamespace();
        String path = id.getPath();
        int raiseOffset = 0;
        if ("generated".equals(ns) && path.startsWith(RAISED_PREFIX)) {
            int infix = path.indexOf(RAISED_MC_INFIX, RAISED_PREFIX.length());
            if (infix < 0) {
                return Integer.MIN_VALUE;
            }
            try {
                raiseOffset = Integer.parseInt(path.substring(RAISED_PREFIX.length(), infix));
            } catch (NumberFormatException ignored) {
                return Integer.MIN_VALUE;
            }
            path = path.substring(infix + RAISED_MC_INFIX.length());
        } else if (!"minecraft".equals(ns)) {
            return Integer.MIN_VALUE;
        }
        int base = switch (path) {
            case "toast_1" -> TOAST_1_ASCENT;
            case "toast_2" -> TOAST_2_ASCENT;
            default -> Integer.MIN_VALUE;
        };
        return base == Integer.MIN_VALUE ? Integer.MIN_VALUE : base + raiseOffset;
    }

    static List<String> extractPrefetchLines(Component title) {
        List<String> out = new ArrayList<>(2);
        if (title == null) {
            return out;
        }
        int[] curAscent = {Integer.MIN_VALUE};
        StringBuilder cur = new StringBuilder();
        title.visitUnbounded((style, part) -> {
            if (part == null || part.isEmpty()) {
                return Optional.empty();
            }
            int ascent = toastAscent(style == null ? null : style.getFont());
            int i = 0;
            while (i < part.length()) {
                int cp = part.codePointAt(i);
                i += Character.charCount(cp);
                if (cp == '\n') {
                    flushPrefetch(cur, out);
                    curAscent[0] = Integer.MIN_VALUE;
                    continue;
                }
                if (cp == ZERO_WIDTH_NON_JOINER || cp == ZERO_WIDTH_SPACE
                        || cp == TOAST_NEG_ONE || cp == OR_NEG_ONE) {
                    continue;
                }
                if (ascent != Integer.MIN_VALUE && cp >= 0x20 && cp <= 0x7E) {
                    if (curAscent[0] != ascent) {
                        flushPrefetch(cur, out);
                        curAscent[0] = ascent;
                    }
                    if (cp == ' ') {
                        if (cur.length() > 0 && cur.charAt(cur.length() - 1) != ' ') {
                            cur.append(' ');
                        }
                    } else {
                        cur.append((char) cp);
                    }
                } else {
                    flushPrefetch(cur, out);
                    curAscent[0] = Integer.MIN_VALUE;
                }
            }
            return Optional.empty();
        }, Style.EMPTY);
        flushPrefetch(cur, out);
        return out;
    }

    private static void flushPrefetch(StringBuilder cur, List<String> out) {
        if (cur.length() == 0) {
            return;
        }
        String text = cur.toString().trim();
        cur.setLength(0);
        if (isTranslatableToastLine(text)) {
            out.add(text);
        }
    }

    static ParsedToast parse(FormattedCharSequence seq, AdvanceLookup advances) {
        List<ToastSpan> spans = new ArrayList<>(2);
        float[] cursorX = {0.0f};
        int[] slotIdx = {0};
        SpanBuilder[] holder = {null};

        seq.accept((index, style, cp) -> {
            int slot = slotIdx[0]++;
            Style st = style == null ? Style.EMPTY : style;
            FontDescription font = st.getFont();
            boolean bold = st.isBold();
            float adv = advances.advance(font, cp, bold);
            float gx = cursorX[0];
            cursorX[0] = gx + adv;

            if (cp == ZERO_WIDTH_NON_JOINER || cp == ZERO_WIDTH_SPACE
                    || cp == TOAST_NEG_ONE || cp == OR_NEG_ONE
                    || (adv <= 0.0f && adv >= -2.0f && cp > 0x7E)) {
                return true;
            }
            if (cp == ' ') {
                return true;
            }

            int ascent = toastAscent(font);
            boolean isAsciiText = ascent != Integer.MIN_VALUE
                    && cp >= 0x21 && cp <= 0x7E
                    && adv > 0.0f && adv <= MAX_ASCII_ADVANCE;

            if (!isAsciiText) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                return true;
            }

            SpanBuilder b = holder[0];
            if (b != null) {
                float gap = gx - b.lastEndX;
                if (b.ascent != ascent || gap < -2.0f || gap > MAX_WORD_GAP_PX) {
                    finishSpan(b, spans);
                    b = null;
                } else if (gap >= SPACE_INSERT_GAP_PX) {
                    b.appendSpace();
                }
            }
            if (b == null) {
                b = new SpanBuilder(ascent, gx);
                holder[0] = b;
            }
            b.appendChar((char) cp, st, slot, gx, gx + adv);
            return true;
        });

        if (holder[0] != null) {
            finishSpan(holder[0], spans);
        }
        return new ParsedToast(seq, spans);
    }

    private static void finishSpan(SpanBuilder b, List<ToastSpan> out) {
        String text = b.text.toString().trim();
        if (!isTranslatableToastLine(text)) {
            return;
        }
        List<StyleRun> runs = b.buildRuns();
        Style baseStyle = dominantStyle(runs);
        int[] slotArr = new int[b.slots.size()];
        for (int i = 0; i < b.slots.size(); i++) {
            slotArr[i] = b.slots.get(i);
        }
        out.add(new ToastSpan(text, b.ascent, baseStyle, runs, b.minX, b.maxX, slotArr));
    }

    static boolean isTranslatableToastLine(String text) {
        if (text == null || text.length() < 3 || Normalizer.isMostlyCjk(text)) {
            return false;
        }
        if (TextTranslator.looksLikeCommandOrUrl(text)) {
            return false;
        }
        int run = 0;
        int longest = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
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

    private static Style dominantStyle(List<StyleRun> runs) {
        if (runs.isEmpty()) {
            return Style.EMPTY;
        }
        Style nonCmd = dominantStyleFiltered(runs, true);
        return nonCmd != null ? nonCmd : dominantStyleFiltered(runs, false);
    }

    private static Style dominantStyleFiltered(List<StyleRun> runs, boolean skipCommands) {
        Map<Style, Integer> counts = new LinkedHashMap<>();
        Style best = null;
        int bestCount = -1;
        for (StyleRun r : runs) {
            String t = r.text.trim();
            if (t.isEmpty() || (skipCommands && t.startsWith("/"))) {
                continue;
            }
            Style key = visualKey(r.style);
            int total = counts.merge(key, t.length(), Integer::sum);
            if (total > bestCount) {
                bestCount = total;
                best = r.style;
            }
        }
        return best;
    }

    static Component buildStyledComponent(
            String zh,
            Style baseStyle,
            List<StyleRun> runs,
            Function<String, String> localLookup
    ) {
        Style safeBase = baseStyle == null ? Style.EMPTY : baseStyle;
        Style baseDefault = safeBase.withFont(DEFAULT_FONT);
        if (zh == null || zh.isEmpty() || runs == null || runs.size() <= 1) {
            return Component.literal(zh == null ? "" : zh).setStyle(baseDefault);
        }
        Style[] perChar = new Style[zh.length()];
        Arrays.fill(perChar, baseDefault);
        String zhLower = zh.toLowerCase(Locale.ROOT);
        int searchFrom = 0;
        for (StyleRun r : runs) {
            if (sameVisualStyle(r.style, safeBase)) {
                continue;
            }
            String token = r.text.trim();
            if (token.isEmpty()) {
                continue;
            }
            int matchLen = token.length();
            int at = zh.indexOf(token, searchFrom);
            if (at < 0) {
                at = zh.indexOf(token);
            }
            if (at < 0 && token.length() >= 2) {
                String tokLower = token.toLowerCase(Locale.ROOT);
                at = zhLower.indexOf(tokLower, searchFrom);
                if (at < 0) {
                    at = zhLower.indexOf(tokLower);
                }
            }
            if (at < 0 && localLookup != null) {
                String tokZh = localLookup.apply(token);
                if (tokZh != null && !tokZh.isBlank()) {
                    String cleanTokZh = tokZh.trim();
                    at = zh.indexOf(cleanTokZh, searchFrom);
                    if (at < 0) {
                        at = zh.indexOf(cleanTokZh);
                    }
                    if (at >= 0) {
                        matchLen = cleanTokZh.length();
                    }
                }
            }
            if (at >= 0) {
                Style hi = r.style.withFont(DEFAULT_FONT);
                for (int k = at; k < at + matchLen && k < perChar.length; k++) {
                    perChar[k] = hi;
                }
                searchFrom = at + matchLen;
            }
        }
        MutableComponent out = Component.empty();
        int i = 0;
        while (i < zh.length()) {
            Style st = perChar[i];
            int j = i + 1;
            while (j < zh.length() && perChar[j].equals(st)) {
                j++;
            }
            out.append(Component.literal(zh.substring(i, j)).setStyle(st));
            i = j;
        }
        return out;
    }

    private static boolean sameVisualStyle(Style a, Style b) {
        Style sa = a == null ? Style.EMPTY : a;
        Style sb = b == null ? Style.EMPTY : b;
        return Objects.equals(sa.getColor(), sb.getColor())
                && sa.isBold() == sb.isBold()
                && sa.isItalic() == sb.isItalic()
                && sa.isUnderlined() == sb.isUnderlined()
                && sa.isStrikethrough() == sb.isStrikethrough()
                && sa.isObfuscated() == sb.isObfuscated();
    }

    private static Style visualKey(Style st) {
        Style s = st == null ? Style.EMPTY : st;
        return Style.EMPTY
                .withColor(s.getColor())
                .withBold(s.isBold())
                .withItalic(s.isItalic())
                .withUnderlined(s.isUnderlined())
                .withStrikethrough(s.isStrikethrough())
                .withObfuscated(s.isObfuscated());
    }

    interface AdvanceLookup {
        float advance(FontDescription font, int codePoint, boolean bold);
    }

    private static final class LiveAdvance implements AdvanceLookup {
        private final Font.Provider provider;
        private final Map<FontDescription, GlyphSource> sources = new HashMap<>();

        private LiveAdvance(Font.Provider provider) {
            this.provider = provider;
        }

        @Override
        public float advance(FontDescription font, int codePoint, boolean bold) {
            FontDescription key = font == null ? DEFAULT_FONT : font;
            GlyphSource src = sources.computeIfAbsent(key, provider::glyphs);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            return glyph == null ? 0.0f : glyph.info().getAdvance(bold);
        }
    }

    private static final class RunBuilder {
        final Style style;
        final StringBuilder text = new StringBuilder();

        RunBuilder(Style style) {
            this.style = style;
        }
    }

    private static final class SpanBuilder {
        final int ascent;
        final StringBuilder text = new StringBuilder();
        final List<RunBuilder> runs = new ArrayList<>(3);
        final List<Integer> slots = new ArrayList<>();
        boolean pendingSpace;
        float minX;
        float maxX;
        float lastEndX;

        SpanBuilder(int ascent, float startX) {
            this.ascent = ascent;
            this.minX = startX;
            this.maxX = startX;
            this.lastEndX = startX;
        }

        void appendSpace() {
            if (text.length() > 0 && text.charAt(text.length() - 1) != ' ') {
                text.append(' ');
                pendingSpace = true;
            }
        }

        void appendChar(char ch, Style style, int slot, float gx, float endX) {
            text.append(ch);
            slots.add(slot);
            RunBuilder last = runs.isEmpty() ? null : runs.get(runs.size() - 1);
            if (last != null && sameVisualStyle(last.style, style)) {
                if (pendingSpace) {
                    last.text.append(' ');
                }
                last.text.append(ch);
            } else {
                RunBuilder next = new RunBuilder(style);
                next.text.append(ch);
                runs.add(next);
            }
            pendingSpace = false;
            if (gx < minX) {
                minX = gx;
            }
            if (endX > maxX) {
                maxX = endX;
            }
            lastEndX = endX;
        }

        List<StyleRun> buildRuns() {
            List<StyleRun> out = new ArrayList<>(runs.size());
            for (RunBuilder r : runs) {
                String t = r.text.toString().trim();
                if (!t.isEmpty()) {
                    out.add(new StyleRun(t, r.style));
                }
            }
            return out;
        }
    }

    record StyleRun(String text, Style style) {
    }

    record ToastSpan(
            String text,
            int ascent,
            Style baseStyle,
            List<StyleRun> runs,
            float minX,
            float maxX,
            int[] slots
    ) {
        float width() {
            return Math.max(0.0f, maxX - minX);
        }
    }

    record ParsedToast(FormattedCharSequence seq, List<ToastSpan> spans) {
    }

    private record OverlayDraw(Component component, int x, int y) {
    }
}
