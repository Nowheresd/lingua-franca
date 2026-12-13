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
import java.util.Set;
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
 * 翻译 MC 26.4 服务端 {@link DialogScreen}（如 Origin Realms 乐谱作曲台 {@code minecraft:dialogs/composer}）：
 * <ul>
 *   <li>解码 {@code dialogs/composer} 中 5 段 PUA 映射的 ASCII 文本条（{@code text_pack} / {@code text} /
 *       {@code text_title} / {@code text_button} / {@code text_pager}），通过 {@link WynnDialogueInlineMaskStyle}
 *       零偏移掩码并用 {@code minecraft:default} 按原 {@code ascent} 与中心点重绘中文，保留全部点击热区（{@code hit_*.png}）、
 *       按钮底图、音高标签（{@code C#5..C4}）与节拍页码（{@code 1-32}）；</li>
 *   <li>{@code dialogs/composer} 内仅按严格白名单 {@code DIALOG_TERMS} 翻译已确认的乐器标题与控件按钮，
 *       绝不把架子鼓组件行标签（{@code Splash / Crash / Hi-Hat / F. Tom / R. Tom / Snare / Kick}）、
 *       采样/音效名称或玩家曲目名丢给通用缓存或机器翻译，避免错译与撑爆窄列；</li>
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
            Map.entry("acoustic guitar", "木吉他"),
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
            Map.entry("otamatone", "电音蝌蚪"),
            Map.entry("otomatone", "电音蝌蚪"),
            Map.entry("dj booth", "打碟台"),
            // 作曲台控件、速度与音符长度档位
            Map.entry("play", "播放"),
            Map.entry("playing", "播放中"),
            Map.entry("stop", "停止"),
            Map.entry("stopped", "已停止"),
            Map.entry("pause", "暂停"),
            Map.entry("paused", "已暂停"),
            Map.entry("resume", "继续"),
            Map.entry("continue", "继续"),
            Map.entry("loop", "循环"),
            Map.entry("loading", "加载中"),
            Map.entry("saving", "保存中"),
            Map.entry("saved", "已保存"),
            Map.entry("tempo", "速度"),
            Map.entry("very slow", "极慢"),
            Map.entry("slow", "慢速"),
            Map.entry("medium", "中等"),
            Map.entry("normal", "正常"),
            Map.entry("fast", "快速"),
            Map.entry("very fast", "极快"),
            Map.entry("slower", "更慢"),
            Map.entry("faster", "更快"),
            Map.entry("octave", "八度"),
            Map.entry("range", "音域"),
            Map.entry("range: low", "音域：低"),
            Map.entry("range: high", "音域：高"),
            Map.entry("range: mid", "音域：中"),
            Map.entry("range: medium", "音域：中"),
            Map.entry("range: auto", "音域：自动"),
            Map.entry("voice: low", "人声：低"),
            Map.entry("voice: high", "人声：高"),
            Map.entry("voice: male", "人声：男"),
            Map.entry("voice: female", "人声：女"),
            Map.entry("note length", "音符长度"),
            Map.entry("quick", "极短"),
            Map.entry("very short", "极短"),
            Map.entry("short", "短"),
            Map.entry("long", "长"),
            Map.entry("very long", "极长"),
            Map.entry("extra long", "超长"),
            Map.entry("clear", "清空"),
            Map.entry("clear page", "清空本页"),
            Map.entry("clear all", "全部清空"),
            Map.entry("clear track", "清空音轨"),
            Map.entry("mute", "静音"),
            Map.entry("unmute", "取消静音"),
            Map.entry("muted", "已静音"),
            Map.entry("undo", "撤销"),
            Map.entry("redo", "重做"),
            Map.entry("copy", "复制"),
            Map.entry("copy notes", "复制音符"),
            Map.entry("paste", "粘贴"),
            Map.entry("delete", "删除"),
            Map.entry("reset", "重置"),
            Map.entry("export", "导出"),
            Map.entry("import", "导入"),
            Map.entry("volume", "音量"),
            Map.entry("tracks", "音轨"),
            Map.entry("track", "音轨"),
            Map.entry("pages", "页数"),
            Map.entry("page", "页"),
            Map.entry("add page", "添加页"),
            Map.entry("remove page", "删除页"),
            Map.entry("delete page", "删除页"),
            Map.entry("preview", "试听"),
            Map.entry("settings", "设置"),
            Map.entry("instruments", "乐器"),
            Map.entry("instrument", "乐器"),
            Map.entry("transpose", "移调"),
            Map.entry("shift up", "升调"),
            Map.entry("shift down", "降调"),
            Map.entry("metronome", "节拍器"),
            Map.entry("music sheet", "乐谱"),
            Map.entry("blank music sheet", "空白乐谱"),
            Map.entry("songbook", "歌本"),
            Map.entry("composer", "作曲台"),
            Map.entry("dj turntable", "打碟机"),
            Map.entry("turntable", "打碟机"),
            Map.entry("soundboard", "音效板"),
            // DialogScreen / 已署名乐谱与歌本常见按钮（Sign 在此处是“署名”，不是“告示牌”）
            Map.entry("sign", "署名"),
            Map.entry("signed by", "署名作者"),
            Map.entry("unsign", "取消署名"),
            Map.entry("sign and close", "署名并关闭"),
            Map.entry("sign sheet", "签署乐谱"),
            Map.entry("sign music sheet", "签署乐谱"),
            Map.entry("song title", "歌曲标题"),
            Map.entry("sheet title", "乐谱标题"),
            Map.entry("enter title", "输入标题"),
            Map.entry("report", "举报"),
            Map.entry("reported", "已举报"),
            Map.entry("report sheet", "举报乐谱"),
            Map.entry("report music sheet", "举报乐谱"),
            Map.entry("submit", "提交"),
            Map.entry("submitted", "已提交"),
            Map.entry("read only", "只读"),
            Map.entry("read-only", "只读"),
            Map.entry("clone", "复制"),
            Map.entry("play all", "全部播放"),
            Map.entry("stop all", "全部停止"),
            Map.entry("shuffle", "随机播放"),
            Map.entry("repeat", "重复播放"),
            Map.entry("add", "添加"),
            Map.entry("remove", "移除"),
            Map.entry("move up", "上移"),
            Map.entry("move down", "下移"),
            Map.entry("select", "选择"),
            Map.entry("selected", "已选择"),
            Map.entry("no songs", "暂无曲目"),
            Map.entry("add song", "添加曲目"),
            Map.entry("remove song", "移除曲目"),
            Map.entry("packs", "音源包"),
            Map.entry("pack", "音源包"),
            Map.entry("samples", "采样"),
            Map.entry("clips", "片段"),
            Map.entry("record", "录制"),
            Map.entry("recording", "录制中"),
            Map.entry("library", "曲库"),
            Map.entry("done", "完成"),
            Map.entry("cancel", "取消"),
            Map.entry("discard", "放弃"),
            Map.entry("confirm", "确认"),
            Map.entry("sure", "确定"),
            Map.entry("are you sure", "确定吗"),
            Map.entry("save", "保存"),
            Map.entry("close", "关闭"),
            Map.entry("back", "返回"),
            Map.entry("next", "下一页"),
            Map.entry("previous", "上一页"),
            Map.entry("rename", "重命名"),
            Map.entry("duplicate", "复制"),
            Map.entry("title", "标题"),
            Map.entry("author", "作者"),
            Map.entry("help", "帮助")
    );

    /** 打击乐/音序器行标签：即便以纯文本独立出现在 DialogScreen 中也保持原英文，绝不机翻成“水花/崩溃/陷阱/踢出”。 */
    private static final Set<String> COMPOSER_PROTECTED_LABELS = Set.of(
            "splash", "crash", "hi-hat", "hihat", "hi hat",
            "f. tom", "r. tom", "floor tom", "rack tom", "tom",
            "snare", "kick", "ride", "rim", "rimshot",
            "clap", "cowbell", "shaker", "cymbal", "percussion"
    );

    private static final ThreadLocal<Integer> RENDERING_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Map<FormattedCharSequence, ParsedComposer> PARSE_CACHE = new IdentityHashMap<>();
    /** 追踪当前帧作曲台右侧控件标题位置，以区分 Note Length 下的 Medium（中）与 Tempo 下的 Medium（中速）。 */
    private static final float SECTION_MAX_DX = 32.0f;
    private static final int SECTION_MIN_DY = 4;
    private static final int SECTION_MAX_DY = 36;
    private static int lastComposerDrawY = Integer.MIN_VALUE;
    private static float lastNoteLengthCenterX = Float.NaN;
    private static int lastNoteLengthY = Integer.MIN_VALUE;
    private static float lastTempoCenterX = Float.NaN;
    private static int lastTempoY = Integer.MIN_VALUE;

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
            int drawY = y + (VANILLA_ASCENT - span.strip.ascent);
            float spanCenterX = left + (span.minX + span.maxX) * 0.5f;
            updateSectionFrame(drawY);
            recordSectionHeader(span.text, spanCenterX, drawY);
            String zh = translateComposerLabel(span.text, sectionContext(spanCenterX, drawY));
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

    private static void updateSectionFrame(int drawY) {
        if (lastComposerDrawY != Integer.MIN_VALUE && drawY < lastComposerDrawY - 24) {
            lastNoteLengthCenterX = Float.NaN;
            lastNoteLengthY = Integer.MIN_VALUE;
            lastTempoCenterX = Float.NaN;
            lastTempoY = Integer.MIN_VALUE;
        }
        lastComposerDrawY = drawY;
    }

    static void recordSectionHeader(String text, float centerX, int drawY) {
        if (text == null) {
            return;
        }
        String lower = text.trim().toLowerCase(Locale.ROOT);
        if ("note length".equals(lower)) {
            lastNoteLengthCenterX = centerX;
            lastNoteLengthY = drawY;
        } else if ("tempo".equals(lower)) {
            lastTempoCenterX = centerX;
            lastTempoY = drawY;
        }
    }

    static String sectionContext(float centerX, int drawY) {
        int dyNote = Integer.MAX_VALUE;
        if (!Float.isNaN(lastNoteLengthCenterX) && Math.abs(centerX - lastNoteLengthCenterX) <= SECTION_MAX_DX) {
            int dy = drawY - lastNoteLengthY;
            if (dy >= SECTION_MIN_DY && dy <= SECTION_MAX_DY) {
                dyNote = dy;
            }
        }
        int dyTempo = Integer.MAX_VALUE;
        if (!Float.isNaN(lastTempoCenterX) && Math.abs(centerX - lastTempoCenterX) <= SECTION_MAX_DX) {
            int dy = drawY - lastTempoY;
            if (dy >= SECTION_MIN_DY && dy <= SECTION_MAX_DY) {
                dyTempo = dy;
            }
        }
        if (dyNote == Integer.MAX_VALUE && dyTempo == Integer.MAX_VALUE) {
            return null;
        }
        return dyTempo < dyNote ? "tempo" : "note length";
    }

    /**
     * 作曲台 PUA 文本条专用严格白名单译法：仅翻译已确认的乐器标题与控件按钮，
     * 不走本地通用缓存或机器翻译，从而彻底保护鼓组行标签（Splash / Crash / Hi-Hat / F. Tom / R. Tom / Snare / Kick）、
     * 音高/人声/DJ 采样标签与玩家自拟曲目名。
     */
    static String translateComposerLabel(String text) {
        return translateComposerLabel(text, null);
    }

    static String translateComposerLabel(String text, String section) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if ("medium".equals(lower)) {
            if ("note length".equals(section)) {
                return "中";
            }
            if ("tempo".equals(section)) {
                return "中速";
            }
            return "中等";
        }
        return lookupDialogTerm(lower);
    }

    /** 查白名单词条，并兼容按钮动态后缀标点（如 Confirm? → 确认？、Playing... → 播放中…）。 */
    private static String lookupDialogTerm(String lower) {
        String exact = DIALOG_TERMS.get(lower);
        if (exact != null) {
            return exact;
        }
        int len = lower.length();
        if (len > 3 && lower.endsWith("...")) {
            String base = DIALOG_TERMS.get(lower.substring(0, len - 3).trim());
            return base == null ? null : base + "…";
        }
        if (len > 1) {
            char last = lower.charAt(len - 1);
            if (last == '?' || last == '!') {
                String base = DIALOG_TERMS.get(lower.substring(0, len - 1).trim());
                if (base != null) {
                    return base + (last == '?' ? "？" : "！");
                }
            }
        }
        return null;
    }

    static String translateDialogLabel(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (COMPOSER_PROTECTED_LABELS.contains(lower)) {
            return null;
        }
        String direct = lookupDialogTerm(lower);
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
