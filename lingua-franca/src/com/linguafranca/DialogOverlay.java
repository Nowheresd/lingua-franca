package com.linguafranca;

import com.linguafranca.core.Normalizer;
import com.linguafranca.dialogue.WynnDialogueInlineMaskStyle;
import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * 翻译 MC 26.3 服务端 {@link DialogScreen}（如 Origin Realms 乐谱作曲台 {@code minecraft:dialogs/composer}）：
 * <ul>
 *   <li>解码 {@code dialogs/composer} 中 5 段 PUA 映射的 ASCII 文本条（{@code text_pack} / {@code text} /
 *       {@code text_title} / {@code text_button} / {@code text_pager}），通过 {@link WynnDialogueInlineMaskStyle}
 *       零偏移掩码并用 {@code minecraft:default} 按原 {@code ascent} 与中心点重绘中文，保留全部点击热区（{@code hit_*.png}）、
 *       按钮底图、音高标签（{@code C#5..C4}）与节拍页码（{@code 1-32}）；</li>
 *   <li>在 {@link DialogScreen} 中同步翻译底部按钮（如 {@code Sign → 署名}、{@code Done → 完成}）与纯文本说明行；</li>
 *   <li>上下文专用词表隔离 {@code Sign → 署名}、{@code Fast → 快速}，不覆盖原版 {@code Sign → 告示牌} 与 {@code Fast → 流畅}。</li>
 * </ul>
 */
public final class DialogOverlay {
    private static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));
    private static final String COMPOSER_FONT_PATH = "dialogs/composer";
    private static final int VANILLA_ASCENT = 7;
    private static final int STRIP_LEN = 94; // ASCII 0x21 ('!') .. 0x7E ('~')

    private static final float MIN_KERNING_GAP_PX = -2.5f;
    private static final float SPACE_INSERT_GAP_PX = 2.0f;
    private static final float MAX_WORD_GAP_PX = 6.5f;
    private static final float MAX_GLYPH_ADVANCE = 11.0f;
    private static final int MAX_PARSE_CACHE = 32;

    /** 仅作用于 DialogScreen / 作曲台语境的专用译名，避免污染原版物品/画质术语。 */
    private static final Map<String, String> DIALOG_TERMS = Map.ofEntries(
            // 15 种 Origin Realms 乐器
            Map.entry("grand piano", "三角钢琴"),
            Map.entry("keyboard piano", "键盘钢琴"),
            Map.entry("organ", "管风琴"),
            Map.entry("guitar", "吉他"),
            Map.entry("electric guitar", "电吉他"),
            Map.entry("lute", "鲁特琴"),
            Map.entry("lyre", "里拉琴"),
            Map.entry("saxophone", "萨克斯"),
            Map.entry("tuba", "大号"),
            Map.entry("accordion", "手风琴"),
            Map.entry("drumset", "架子鼓"),
            Map.entry("drum set", "架子鼓"),
            Map.entry("violin", "小提琴"),
            Map.entry("flute", "长笛"),
            Map.entry("trumpet", "小号"),
            Map.entry("microphone", "麦克风"),
            // 作曲台控件与速度档位
            Map.entry("play", "播放"),
            Map.entry("stop", "停止"),
            Map.entry("pause", "暂停"),
            Map.entry("resume", "继续"),
            Map.entry("loop", "循环"),
            Map.entry("tempo", "速度"),
            Map.entry("very slow", "极慢"),
            Map.entry("slow", "慢速"),
            Map.entry("medium", "中速"),
            Map.entry("fast", "快速"),
            Map.entry("very fast", "极快"),
            Map.entry("octave", "八度"),
            Map.entry("clear", "清空"),
            Map.entry("undo", "撤销"),
            Map.entry("redo", "重做"),
            Map.entry("copy", "复制"),
            Map.entry("paste", "粘贴"),
            Map.entry("delete", "删除"),
            Map.entry("export", "导出"),
            Map.entry("import", "导入"),
            Map.entry("volume", "音量"),
            Map.entry("tracks", "音轨"),
            Map.entry("track", "音轨"),
            Map.entry("pages", "页数"),
            Map.entry("page", "页"),
            Map.entry("music sheet", "乐谱"),
            Map.entry("blank music sheet", "空白乐谱"),
            Map.entry("composer", "作曲台"),
            // DialogScreen 常见按钮（Sign 在此处是“署名”，不是“告示牌”）
            Map.entry("sign", "署名"),
            Map.entry("sign and close", "署名并关闭"),
            Map.entry("done", "完成"),
            Map.entry("cancel", "取消"),
            Map.entry("confirm", "确认"),
            Map.entry("save", "保存"),
            Map.entry("close", "关闭"),
            Map.entry("back", "返回"),
            Map.entry("next", "下一页"),
            Map.entry("previous", "上一页"),
            Map.entry("help", "帮助")
    );

    private static final ThreadLocal<Integer> RENDERING_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Map<FormattedCharSequence, ParsedComposer> PARSE_CACHE = new IdentityHashMap<>();

    private DialogOverlay() {
    }

    /**
     * 拦截 {@code GuiGraphicsExtractor$RenderingTextCollector.accept}。
     * 仅在当前屏幕为 {@link DialogScreen} 时工作，对其余界面几乎零开销。
     */
    public static boolean tryRenderDialogText(
            ActiveTextCollector collector,
            TextAlignment align,
            int x,
            int y,
            ActiveTextCollector.Parameters params,
            FormattedCharSequence seq
    ) {
        if (RENDERING_DEPTH.get() > 0 || collector == null || seq == null || params == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null || mc.gui == null || !(mc.gui.screen() instanceof DialogScreen<?>)) {
            return false;
        }
        LinguaConfig cfg = TextTranslator.configRef();
        if (cfg == null || !cfg.enabled || cfg.compatSafeMode || !cfg.translateTooltip
                || TextTranslator.autoTranslationSuppressed()) {
            return false;
        }
        try {
            Font font = mc.font;
            if (containsComposerFont(seq)) {
                return renderComposerLine(collector, font, align, x, y, params, seq, cfg.useDefaultFontForChinese);
            }
            return renderPlainDialogLine(collector, font, align, x, y, params, seq, cfg.useDefaultFontForChinese);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean renderComposerLine(
            ActiveTextCollector collector,
            Font font,
            TextAlignment align,
            int x,
            int y,
            ActiveTextCollector.Parameters params,
            FormattedCharSequence seq,
            boolean useDefaultFont
    ) {
        ParsedComposer parsed = getOrParse(font, seq);
        if (parsed == null || parsed.spans.isEmpty()) {
            return false;
        }
        int left = align.calculateLeft(x, font, seq);
        BitSet maskedSlots = null;
        List<OverlayDraw> draws = null;
        for (ComposerSpan span : parsed.spans) {
            String zh = translateDialogLabel(span.text);
            if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(span.text)) {
                continue;
            }
            Style drawStyle = useDefaultFont ? span.style.withFont(DEFAULT_FONT) : span.style;
            if (!span.strip.hasShadow) {
                // RenderingTextCollector 始终传 dropShadow=true；用透明阴影色还原 text.png 的扁平无阴影效果
                drawStyle = drawStyle.withShadowColor(0);
            }
            Component zhComp = Component.literal(zh).setStyle(drawStyle);
            int zhWidth = font.width(zhComp);
            float visualWidth = span.visualWidth();
            float maxAllowed = Math.max(visualWidth + 20.0f, visualWidth * 1.5f);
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
            int drawX = Math.round(left + span.minX + (visualWidth - zhWidth) * 0.5f);
            int drawY = y + (VANILLA_ASCENT - span.strip.ascent);
            draws.add(new OverlayDraw(zhComp.getVisualOrderText(), drawX, drawY));
        }
        if (draws == null || draws.isEmpty()) {
            return false;
        }

        final BitSet maskBits = maskedSlots;
        FormattedCharSequence maskedSeq = sink -> {
            int[] slot = {0};
            return seq.accept((index, style, cp) -> {
                int cur = slot[0]++;
                Style out = maskBits.get(cur) ? WynnDialogueInlineMaskStyle.mask(style) : style;
                return sink.accept(index, out, cp);
            });
        };

        RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
        try {
            collector.accept(TextAlignment.LEFT, left, y, params, maskedSeq);
            for (OverlayDraw draw : draws) {
                collector.accept(TextAlignment.LEFT, draw.x, draw.y, params, draw.seq);
            }
        } finally {
            int cur = RENDERING_DEPTH.get();
            RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
        }
        return true;
    }

    private static boolean renderPlainDialogLine(
            ActiveTextCollector collector,
            Font font,
            TextAlignment align,
            int x,
            int y,
            ActiveTextCollector.Parameters params,
            FormattedCharSequence seq,
            boolean useDefaultFont
    ) {
        StringBuilder sb = new StringBuilder();
        Style[] firstStyle = {null};
        boolean[] unsafe = {false};
        seq.accept((index, style, cp) -> {
            Style st = style == null ? Style.EMPTY : style;
            if (!isDefaultOrUnspecifiedFont(st) || isPrivateGlyph(cp)) {
                unsafe[0] = true;
                return false;
            }
            if (firstStyle[0] == null && !Character.isWhitespace(cp)) {
                firstStyle[0] = st;
            }
            sb.appendCodePoint(cp);
            return true;
        });
        if (unsafe[0] || sb.isEmpty()) {
            return false;
        }
        String raw = sb.toString();
        String trimmed = raw.trim();
        if (!isTranslatableLabel(trimmed)) {
            return false;
        }
        String zh = translateDialogLabel(trimmed);
        if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(trimmed)) {
            return false;
        }
        Style base = firstStyle[0] == null ? Style.EMPTY : firstStyle[0];
        if (useDefaultFont) {
            base = base.withFont(DEFAULT_FONT);
        }
        FormattedCharSequence zhSeq = Component.literal(zh).setStyle(base).getVisualOrderText();

        RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
        try {
            collector.accept(align, x, y, params, zhSeq);
        } finally {
            int cur = RENDERING_DEPTH.get();
            RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
        }
        return true;
    }

    static String translateDialogLabel(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String direct = DIALOG_TERMS.get(trimmed.toLowerCase(Locale.ROOT));
        if (direct != null) {
            return direct;
        }
        String local = TextTranslator.lookupLocalOnly(trimmed);
        if (local != null && !local.isBlank() && !local.equalsIgnoreCase(trimmed)) {
            return local;
        }
        return TextTranslator.translateHudSegment(trimmed);
    }

    private static ParsedComposer getOrParse(Font font, FormattedCharSequence seq) {
        if (PARSE_CACHE.containsKey(seq)) {
            return PARSE_CACHE.get(seq);
        }
        Font.Provider provider = ((WynnDialogueTextRendererAccessor) font).lingua$getGlyphsProvider();
        ParsedComposer parsed = provider == null ? null : parseComposer(seq, new LiveAdvance(provider));
        if (parsed != null && parsed.spans.isEmpty()) {
            parsed = null;
        }
        if (PARSE_CACHE.size() >= MAX_PARSE_CACHE) {
            PARSE_CACHE.clear();
        }
        PARSE_CACHE.put(seq, parsed);
        return parsed;
    }

    static boolean isComposerFont(FontDescription font) {
        if (!(font instanceof FontDescription.Resource res)) {
            return false;
        }
        Identifier id = res.id();
        return id != null && "minecraft".equals(id.getNamespace()) && COMPOSER_FONT_PATH.equals(id.getPath());
    }

    private static boolean containsComposerFont(FormattedCharSequence seq) {
        boolean[] found = {false};
        seq.accept((index, style, cp) -> {
            if (isComposerFont(style == null ? null : style.getFont())) {
                found[0] = true;
                return false;
            }
            return true;
        });
        return found[0];
    }

    private static boolean isComposerSpace(int cp) {
        return cp == ' '
                || cp == 0x200C
                || cp == 0x200B
                || cp == 0xE020
                || (cp >= 0xE030 && cp <= 0xE038)
                || (cp >= 0xE040 && cp <= 0xE048);
    }

    static TextStrip stripOf(int cp) {
        for (TextStrip strip : TextStrip.VALUES) {
            if (cp >= strip.base && cp < strip.base + STRIP_LEN) {
                return strip;
            }
        }
        return null;
    }

    static char decodeChar(TextStrip strip, int cp) {
        return (char) (0x21 + (cp - strip.base));
    }

    static ParsedComposer parseComposer(FormattedCharSequence seq, AdvanceLookup advances) {
        List<ComposerSpan> spans = new ArrayList<>();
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

            if (!isComposerFont(font)) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                return true;
            }

            if (isComposerSpace(cp) || (adv <= 0.0f && adv >= -2.0f && cp > 0x7E)) {
                return true;
            }

            TextStrip strip = stripOf(cp);
            if (strip == null || adv <= 0.0f || adv > MAX_GLYPH_ADVANCE) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                return true;
            }

            char decoded = decodeChar(strip, cp);
            SpanBuilder b = holder[0];
            if (b != null) {
                float gap = gx - b.lastEndX;
                if (b.strip != strip || gap < MIN_KERNING_GAP_PX || gap > MAX_WORD_GAP_PX) {
                    finishSpan(b, spans);
                    b = null;
                } else if (gap >= SPACE_INSERT_GAP_PX) {
                    b.text.append(' ');
                }
            }
            if (b == null) {
                b = new SpanBuilder(strip, st, gx);
                holder[0] = b;
            }
            b.text.append(decoded);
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

        if (holder[0] != null) {
            finishSpan(holder[0], spans);
        }
        return new ParsedComposer(seq, spans);
    }

    private static void finishSpan(SpanBuilder b, List<ComposerSpan> out) {
        String text = b.text.toString().trim();
        if (!isTranslatableLabel(text)) {
            return;
        }
        int[] slotArr = new int[b.slots.size()];
        for (int i = 0; i < b.slots.size(); i++) {
            slotArr[i] = b.slots.get(i);
        }
        out.add(new ComposerSpan(text, b.strip, b.style, b.minX, b.maxX, slotArr));
    }

    /** 过滤音高（C#5 / A4）、页码（1-32）、纯数字与命令网址；要求至少 3 个连续英文字母。 */
    static boolean isTranslatableLabel(String text) {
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

    private static boolean isPrivateGlyph(int cp) {
        return (cp >= 0xE000 && cp <= 0xF8FF) || cp >= 0xF0000;
    }

    enum TextStrip {
        PACK(0xE1A0, 14, true),
        BODY(0xE200, 7, false),
        TITLE(0xE280, 9, true),
        BUTTON(0xE300, 11, true),
        PAGER(0xE380, 10, true);

        static final TextStrip[] VALUES = values();
        final int base;
        final int ascent;
        final boolean hasShadow;

        TextStrip(int base, int ascent, boolean hasShadow) {
            this.base = base;
            this.ascent = ascent;
            this.hasShadow = hasShadow;
        }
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
        final TextStrip strip;
        final Style style;
        final StringBuilder text = new StringBuilder();
        final List<Integer> slots = new ArrayList<>();
        float minX;
        float maxX;
        float lastEndX;

        SpanBuilder(TextStrip strip, Style style, float startX) {
            this.strip = strip;
            this.style = style;
            this.minX = startX;
            this.maxX = startX;
            this.lastEndX = startX;
        }
    }

    record ComposerSpan(String text, TextStrip strip, Style style, float minX, float maxX, int[] slots) {
        float visualWidth() {
            float raw = Math.max(0.0f, maxX - minX);
            return strip.hasShadow ? Math.max(0.0f, raw - 1.0f) : raw;
        }
    }

    record ParsedComposer(FormattedCharSequence seq, List<ComposerSpan> spans) {
    }

    private record OverlayDraw(FormattedCharSequence seq, int x, int y) {
    }
}
