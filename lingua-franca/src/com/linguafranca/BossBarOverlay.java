package com.linguafranca;

import com.linguafranca.dialogue.WynnDialogueInlineMaskStyle;
import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * 零偏移翻译 Origin Realms 顶部自定义 BossBar（{@code minecraft:boss_bar_1/2/3}）里的地名、
 * 玩家领域名与活动标题（例如 {@code Origin Isles} → {@code 起源群岛}、
 * {@code mayor_mayo's Realm} → {@code mayor_mayo 的领域}）。
 *
 * <p>通过 {@link WynnDialogueInlineMaskStyle} 隐藏原英文（保持 {@code x} 游标 0 偏移，
 * 黑色胶囊底图、左侧图标、{@code VISITOR} 徽章与右侧时间完全不错位），再用 {@code minecraft:default}
 * 按字体 {@code ascent} 对齐并居中重绘中文。
 */
public final class BossBarOverlay {
    private static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));
    private static final String RAISED_PREFIX = "raised_fonts/";
    private static final String RAISED_MC_INFIX = "/minecraft/";

    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int OR_NEG_ONE = 0xC1FA;
    private static final int VANILLA_ASCENT = 7;
    private static final float MAX_WORD_GAP_PX = 6.5f;
    private static final float SPACE_INSERT_GAP_PX = 2.0f;
    private static final float MAX_ASCII_ADVANCE = 10.0f;
    private static final float WIDTH_OVERFLOW_TOL_PX = 3.0f;
    private static final int MAX_PARSE_CACHE = 16;

    private static final Pattern CLOCK_LIKE =
            Pattern.compile("^\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*[AP]M)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSSESSIVE_PLACE = Pattern.compile(
            "^([A-Za-z0-9_]{3,16})(?:['\\u2019]s)\\s+(Realm|Island|Home|Plot|Shop|World)$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern POSSESSIVE_S_PLACE = Pattern.compile(
            "^([A-Za-z0-9_]{2,15}s)['\\u2019]\\s+(Realm|Island|Home|Plot|Shop|World)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final ThreadLocal<Integer> BOSSBAR_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> RENDERING_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Map<Component, ParsedBossBar> PARSE_CACHE = new IdentityHashMap<>();

    private BossBarOverlay() {
    }

    public static void enterBossBar() {
        BOSSBAR_DEPTH.set(BOSSBAR_DEPTH.get() + 1);
    }

    public static void exitBossBar() {
        int cur = BOSSBAR_DEPTH.get();
        BOSSBAR_DEPTH.set(cur > 0 ? cur - 1 : 0);
    }

    public static void resetBossBarDepth() {
        BOSSBAR_DEPTH.set(0);
    }

    public static boolean tryRenderBossBar(
            GuiGraphicsExtractor gfx,
            Font font,
            Component text,
            int x,
            int y,
            int color,
            boolean dropShadow
    ) {
        if (BOSSBAR_DEPTH.get() <= 0 || RENDERING_DEPTH.get() > 0) {
            return false;
        }
        if (gfx == null || font == null || text == null || !TextTranslator.bossBarOverlayEnabled()) {
            return false;
        }
        try {
            ParsedBossBar parsed = getOrParse(font, text);
            if (parsed == null || parsed.spans.isEmpty()) {
                return false;
            }
            BitSet maskedSlots = null;
            List<OverlayDraw> draws = null;
            for (TextSpan span : parsed.spans) {
                String zh = translateLabel(span.text);
                if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(span.text)) {
                    continue;
                }
                Style drawStyle = span.style.withFont(DEFAULT_FONT);
                Component zhComp = Component.literal(zh).setStyle(drawStyle);
                int zhWidth = font.width(zhComp);
                float spanWidth = span.width();
                if (zhWidth > spanWidth + WIDTH_OVERFLOW_TOL_PX) {
                    continue;
                }
                if (maskedSlots == null) {
                    maskedSlots = new BitSet();
                    draws = new ArrayList<>(parsed.spans.size());
                }
                for (int slot : span.slots) {
                    maskedSlots.set(slot);
                }
                int drawX = Math.round(x + span.minX + (spanWidth - zhWidth) * 0.5f);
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

    private static ParsedBossBar getOrParse(Font font, Component text) {
        if (PARSE_CACHE.containsKey(text)) {
            return PARSE_CACHE.get(text);
        }
        FormattedCharSequence seq = text.getVisualOrderText();
        if (!containsBossBarFont(seq)) {
            cachePut(text, null);
            return null;
        }
        Font.Provider provider = ((WynnDialogueTextRendererAccessor) font).lingua$getGlyphsProvider();
        ParsedBossBar parsed = provider == null ? null : parse(seq, new LiveAdvance(provider));
        if (parsed != null && parsed.spans.isEmpty()) {
            parsed = null;
        }
        cachePut(text, parsed);
        return parsed;
    }

    private static void cachePut(Component key, ParsedBossBar value) {
        if (PARSE_CACHE.size() >= MAX_PARSE_CACHE) {
            PARSE_CACHE.clear();
        }
        PARSE_CACHE.put(key, value);
    }

    /** 判断组件是否含 Origin Realms 专用 boss_bar_1/2/3 字体（若是，交由 BossBarOverlay 零偏移接管）。 */
    public static boolean containsBossBarFont(Component component) {
        if (component == null) {
            return false;
        }
        boolean[] found = {false};
        component.visitUnbounded((style, part) -> {
            if (part != null && !part.isEmpty()
                    && bossBarAscent(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return java.util.Optional.of(Boolean.TRUE);
            }
            return java.util.Optional.empty();
        }, Style.EMPTY);
        return found[0];
    }

    private static boolean containsBossBarFont(FormattedCharSequence seq) {
        boolean[] found = {false};
        seq.accept((index, style, cp) -> {
            if (bossBarAscent(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return false;
            }
            return true;
        });
        return found[0];
    }

    static int bossBarAscent(FontDescription font) {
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
            case "boss_bar_1" -> 3;
            case "boss_bar_2", "boss_bar_3" -> 5;
            default -> Integer.MIN_VALUE;
        };
        return base == Integer.MIN_VALUE ? Integer.MIN_VALUE : base + raiseOffset;
    }

    static ParsedBossBar parse(FormattedCharSequence seq, AdvanceLookup advances) {
        List<TextSpan> spans = new ArrayList<>();
        SpanBuilder cur = null;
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

            if (cp == ZERO_WIDTH_NON_JOINER || cp == OR_NEG_ONE || (adv <= 0.0f && adv >= -2.0f && cp > 0x7E)) {
                return true;
            }
            if (cp == ' ') {
                return true;
            }

            int ascent = bossBarAscent(font);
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
                    b.text.append(' ');
                }
            }
            if (b == null) {
                b = new SpanBuilder(ascent, st, gx);
                holder[0] = b;
            }
            b.text.append((char) cp);
            b.slots.add(slot);
            if (gx < b.minX) {
                b.minX = gx;
            }
            float endX = gx + adv;
            if (endX > b.maxX) {
                b.maxX = endX;
            }
            b.lastEndX = endX;
            return true;
        });

        cur = holder[0];
        if (cur != null) {
            finishSpan(cur, spans);
        }
        return new ParsedBossBar(seq, spans);
    }

    private static void finishSpan(SpanBuilder b, List<TextSpan> out) {
        String text = b.text.toString().trim();
        if (!isTranslatableLabel(text)) {
            return;
        }
        int[] slotArr = new int[b.slots.size()];
        for (int i = 0; i < b.slots.size(); i++) {
            slotArr[i] = b.slots.get(i);
        }
        out.add(new TextSpan(text, b.ascent, b.style, b.minX, b.maxX, slotArr));
    }

    static boolean isTranslatableLabel(String text) {
        if (text == null || text.length() < 3) {
            return false;
        }
        if (CLOCK_LIKE.matcher(text).matches()) {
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

    static String formatPossessivePlace(String text) {
        Matcher m = POSSESSIVE_PLACE.matcher(text);
        if (!m.matches()) {
            m = POSSESSIVE_S_PLACE.matcher(text);
            if (!m.matches()) {
                return null;
            }
        }
        String owner = m.group(1);
        String noun = switch (m.group(2).toLowerCase(Locale.ROOT)) {
            case "realm" -> "领域";
            case "island" -> "岛屿";
            case "home" -> "家园";
            case "plot" -> "地皮";
            case "shop" -> "商店";
            case "world" -> "世界";
            default -> null;
        };
        if (noun == null) {
            return null;
        }
        TextTranslator.learnPlayerName(owner);
        return owner + " 的" + noun;
    }

    private static String translateLabel(String text) {
        // 优先保护玩家领域/岛屿属格（如 LlamiLatte's Realm → LlamiLatte 的领域），防止旧缓存把玩家名翻成中文
        String possessive = formatPossessivePlace(text);
        if (possessive != null) {
            return possessive;
        }
        String local = TextTranslator.lookupLocalOnly(text);
        if (local != null && !local.isBlank() && !local.equalsIgnoreCase(text)) {
            return local;
        }
        return TextTranslator.translateHudSegment(text);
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

    private static final class SpanBuilder {
        final int ascent;
        final Style style;
        final StringBuilder text = new StringBuilder();
        final List<Integer> slots = new ArrayList<>();
        float minX;
        float maxX;
        float lastEndX;

        SpanBuilder(int ascent, Style style, float startX) {
            this.ascent = ascent;
            this.style = style;
            this.minX = startX;
            this.maxX = startX;
            this.lastEndX = startX;
        }
    }

    record TextSpan(String text, int ascent, Style style, float minX, float maxX, int[] slots) {
        float width() {
            return Math.max(0.0f, maxX - minX);
        }
    }

    record ParsedBossBar(FormattedCharSequence seq, List<TextSpan> spans) {
    }

    private record OverlayDraw(Component component, int x, int y) {
    }
}
