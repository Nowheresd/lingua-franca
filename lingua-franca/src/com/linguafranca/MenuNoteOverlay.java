package com.linguafranca;

import com.linguafranca.dialogue.WynnDialogueInlineMaskStyle;
import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * 解析并翻译容器界面 {@code this.title} 里通过自定义位图字体绘制的文本：
 * <ol>
 *   <li><b>侧边说明框</b>（{@code minecraft:menus/hud} 与 {@code generated:raised_fonts/<offset>/minecraft/menus/hud}
 *       内由 {@code U+A210..U+A227} {@code menus/note} 瓦片拼成的框，如商店右侧 {@code Finish Chance}）：
 *       整段合并翻译、保留行内高亮色/格式（如灰字里的亮白 {@code 3x}/{@code 3份}、{@code 2%}、{@code 4%}）、
 *       框内自动换行、必要时底部平滑延展。</li>
 *   <li><b>自定义界面标题与标签</b>（白名单内的 {@code ascii.png} 字体，如商店顶部
 *       {@code menus/store/bundle_title} + {@code bundle_title_shadow}、卡片名、拍卖行/图鉴/资料页标题、
 *       页码、附魔行等）：自动配对并同步掩码手动阴影层、保留行内高亮色与渐变色、按原槽位居中或左对齐重绘，
 *       并附带字形尺寸守卫，绝不误伤把 ASCII 映射到整屏贴图的字体（如 {@code menus/realms/*}）。</li>
 *   <li><b>日志多行正文</b>（{@code minecraft:journal_r1..r16}）：自动合并连续换行段落并按原栏宽换行。</li>
 * </ol>
 *
 * <p>所有替换均复用 {@link WynnDialogueInlineMaskStyle} 隐藏原英文（{@code x} 游标仍按原字宽推进，
 * 界面背景、按钮、货币栏与所有负空格定位 0 偏差），未命中译文时保持原样，后台翻完后下一帧自动刷新。
 */
public final class MenuNoteOverlay {
    private static final String MINECRAFT_NS = "minecraft";
    private static final String GENERATED_NS = "generated";
    private static final String HUD_PATH = "menus/hud";
    private static final String RAISED_PREFIX = "raised_fonts/";
    private static final String RAISED_MC_INFIX = "/minecraft/";
    private static final String SHADOW_SUFFIX = "_shadow";

    private static final Set<String> CENTERED_LABEL_FONTS = Set.of(
            "menus/store/bundle_title",
            "menus/store/bundle_title_shadow",
            "menus/store/bundle_name",
            "menus/store/featured_name",
            "menus/store/bundle_price",
            "menus/store/bundle_quantity",
            "menus/store/bundle_time",
            "menus/store/featured_time",
            "menus/store/item_price",
            "menus/store/orbucks_price_lower",
            "menus/store/orbucks_price_upper",
            "menus/store/ranks_price",
            "menus/auction_house/title",
            "menus/auction_house/title_large",
            "menus/auction_house/listing_page_text",
            "menus/catalog/title",
            "menus/badges/progress_text",
            "menus/page_text",
            "menus/profile/title",
            "menus/profile/status"
    );

    private static final Set<String> LEFT_LABEL_FONTS = Set.of(
            "menus/auction_house/name",
            "menus/enchanting/name",
            "menus/journal/home",
            "journal",
            "journal_r0",
            "artifact_table",
            "entity_inventory/aether",
            "mimic_inventory",
            "realm_reset",
            "stasis"
    );

    private static final String PROFILE_TITLE_PATH = "menus/profile/title";

    private static final int NOTE_BLOCK_MIN = 0xA210;
    private static final int NOTE_BLOCK_MAX = 0xA217;
    private static final int NOTE_ROW_MIN = 0xA218;
    private static final int NOTE_ROW_MAX = 0xA227;
    private static final int BOSS_BG_MIN = 0xA201;
    private static final int BOSS_BG_MAX = 0xA209;
    private static final int SPACE_GLYPH_MIN = 0xEFE0;
    private static final int SPACE_GLYPH_MAX = 0xEFFF;
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int OR_NEG_ONE = 0xC1FA;

    private static final int LINE_STEP_Y = 10;
    private static final int TEXT_HEIGHT_PX = 8;
    private static final int DEFAULT_PAD_X = 4;
    private static final int BOTTOM_PAD_PX = 4;
    private static final int MIN_WRAP_WIDTH_PX = 36;
    private static final float MERGE_RECT_TOL = 2.0f;
    private static final float WORD_SPACE_GAP_PX = 2.5f;
    private static final float EXPLICIT_SPACE_GAP_PX = 1.5f;
    private static final float NOTE_COLUMN_GAP_PX = 10.0f;
    private static final float LABEL_COLUMN_GAP_PX = 9.0f;
    private static final float MAX_ASCII_QUAD_WIDTH = 10.0f;
    private static final float MAX_ASCII_ADVANCE = 10.0f;
    private static final float MAX_ASCII_ADV_DELTA = 1.5f;
    private static final int GRADIENT_COLOR_DIST = 72;
    private static final int DEFAULT_FILL_RGB = 0x100010;
    private static final int DEFAULT_BORDER_RGB = 0x2E0057;
    private static final int DEFAULT_TITLE_RGB = 0x404040;

    private static final String LEADING_ATTACH_PUNCT =
            "，。、！？：；）】》”’」』〉％%,.!?:;)]}>";
    private static final String MULTIPLIER_ZH_UNITS =
            "xX×份个倍次件组套瓶颗只张枚本块根把名位";

    private static final int[] ASCII_ROW_PROBES = {'A', '0', 'a'};

    private static final FontDescription DEFAULT_FONT = new FontDescription.Resource(
            Identifier.withDefaultNamespace("default"));

    private static final ThreadLocal<Integer> TITLE_DEPTH = ThreadLocal.withInitial(() -> 0);

    private static volatile Component lastChecked;
    private static volatile ParsedMenuNotes lastParsed;
    private static volatile String lastDiagSignature = "";

    private MenuNoteOverlay() {
    }

    public static void enterTitle() {
        TITLE_DEPTH.set(TITLE_DEPTH.get() + 1);
    }

    public static void exitTitle() {
        int cur = TITLE_DEPTH.get();
        TITLE_DEPTH.set(cur > 1 ? cur - 1 : 0);
    }

    public static void resetTitleDepth() {
        TITLE_DEPTH.set(0);
    }

    /**
     * 在 {@code AbstractContainerScreen.extractLabels} 绘制 {@code this.title} 时尝试接管
     * 侧边说明框与白名单自定义界面标题/标签。返回 {@code true} 表示已完成绘制，调用方应取消原调用。
     */
    public static boolean tryRenderContainerTitle(GuiGraphicsExtractor gfx, Font font, Component text,
                                                  int x, int y, int color, boolean dropShadow) {
        if (TITLE_DEPTH.get() <= 0 || gfx == null || font == null || text == null) {
            return false;
        }
        if (!TextTranslator.worldTooltipEnabled() || TextTranslator.autoTranslationSuppressed()) {
            return false;
        }
        try {
            FormattedCharSequence origSeq = text.getVisualOrderText();
            ParsedMenuNotes parsed = parseCached(font, text, origSeq);
            if (parsed == null || parsed.isEmpty()) {
                return false;
            }
            return render(gfx, font, origSeq, parsed, x, y, color, dropShadow);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static ParsedMenuNotes parseCached(Font font, Component text, FormattedCharSequence seq) {
        if (text == lastChecked) {
            return lastParsed;
        }
        Font.Provider provider = ((WynnDialogueTextRendererAccessor) font).lingua$getGlyphsProvider();
        ParsedMenuNotes parsed = provider == null ? null : parse(seq, new LiveGlyphMetrics(provider));
        lastChecked = text;
        lastParsed = parsed;
        return parsed;
    }

    private static boolean render(GuiGraphicsExtractor gfx, Font font, FormattedCharSequence origSeq,
                                  ParsedMenuNotes parsed, int originX, int originY,
                                  int baseColor, boolean dropShadow) {
        BitSet maskedSlots = new BitSet();
        List<BoxExtension> extensions = new ArrayList<>();
        List<DrawLine> drawLines = new ArrayList<>();
        boolean anyTranslated = false;

        // 1. 侧边说明框（menus/hud + menus/note）
        for (NoteBox box : parsed.boxes) {
            anyTranslated |= renderParagraphGroup(
                    font, box.paragraphs, box, box.hasIcons, box.hasMultiColumn,
                    parsed.overlays, originX, originY, dropShadow, maskedSlots, extensions, drawLines);
        }

        // 2. 日志多行正文（journal_r1..r16）
        if (!parsed.journalParagraphs.isEmpty()) {
            anyTranslated |= renderParagraphGroup(
                    font, parsed.journalParagraphs, null, false, false,
                    parsed.overlays, originX, originY, dropShadow, maskedSlots, extensions, drawLines);
        }

        // 3. 独立界面标题与标签（bundle_title / bundle_name / auction_house / catalog / page_text 等）
        for (MenuLabel label : parsed.labels) {
            if (label.shadowOnly || label.baseStyle.obfuscated) {
                continue;
            }
            String trimmed = label.text.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!label.hasMissingGlyph && label.skipSingleWord && trimmed.indexOf(' ') < 0) {
                continue;
            }
            Set<String> protect = protectedTokens(trimmed);
            if (!label.hasMissingGlyph && (protect.contains(trimmed) || NameGuard.isKnownName(trimmed))) {
                continue;
            }
            String zh = TextTranslator.translateTooltipSegment(trimmed, protect);
            if (zh == null || zh.equals(trimmed)) {
                if (!label.hasMissingGlyph) {
                    continue;
                }
                zh = trimmed;
            }
            Style[] perChar = projectInlineStyles(zh, label.baseStyle, label.gradientRgb,
                    label.highlights, TextTranslator::lookupLocalOnly);
            Component fgComp = buildComponentFromStyles(zh, perChar);
            int zhWidth = font.width(fgComp);
            int origW = Math.max(1, Math.round(label.width));
            int maxAllowed = label.hasMissingGlyph
                    ? Math.max(origW + 24, Math.round(origW * 1.8f))
                    : Math.max(origW + 20, Math.round(origW * 1.4f));
            if (zhWidth > maxAllowed) {
                continue;
            }
            int localX = label.centered
                    ? Math.round(label.minX + (label.width - zhWidth) * 0.5f)
                    : Math.round(label.minX);
            if (zhWidth > origW) {
                if (Float.isFinite(label.minLeftX) && localX < Math.ceil(label.minLeftX)) {
                    localX = (int) Math.ceil(label.minLeftX);
                }
                if (Float.isFinite(label.maxRightX) && localX + zhWidth > Math.floor(label.maxRightX)) {
                    continue;
                }
            }
            int drawX = originX + localX;
            int drawY = originY + Math.round(label.y);
            boolean lineShadow = dropShadow || (label.shadows.isEmpty() && label.hasShadow);

            int lastSlot = maxSlot(label.slots);
            for (ShadowCopy sc : label.shadows) {
                lastSlot = Math.max(lastSlot, maxSlot(sc.slots));
            }
            float occLeft = localX;
            float occTop = Math.round(label.y);
            float occRight = localX + zhWidth;
            float occBottom = occTop + TEXT_HEIGHT_PX;
            for (ShadowCopy sc : label.shadows) {
                occLeft = Math.min(occLeft, localX + sc.dx);
                occTop = Math.min(occTop, Math.round(label.y) + sc.dy);
                occRight = Math.max(occRight, localX + sc.dx + zhWidth);
                occBottom = Math.max(occBottom, Math.round(label.y) + sc.dy + TEXT_HEIGHT_PX);
            }
            int drawBefore = findFirstOccludingSlot(
                    parsed.overlays, lastSlot, occLeft, occTop, occRight, occBottom);

            markSlots(maskedSlots, label.slots);
            for (ShadowCopy sc : label.shadows) {
                markSlots(maskedSlots, sc.slots);
                Style shStyle = new RunStyle(sc.color, label.baseStyle.bold, label.baseStyle.italic,
                        label.baseStyle.underlined, label.baseStyle.strikethrough, false, null).toMinecraftStyle();
                Component shComp = Component.literal(zh).setStyle(shStyle);
                drawLines.add(new DrawLine(shComp.getVisualOrderText(), drawX + sc.dx, drawY + sc.dy, false, drawBefore));
            }
            drawLines.add(new DrawLine(fgComp.getVisualOrderText(), drawX, drawY, lineShadow, drawBefore));
            anyTranslated = true;
        }

        if (TextTranslator.debugMetricsEnabled()) {
            logDebugOnce(parsed, anyTranslated);
        }
        if (!anyTranslated) {
            return false;
        }

        int alpha = (baseColor >>> 24) & 0xFF;
        if (alpha == 0) {
            alpha = 0xFF;
        }

        List<Integer> cuts = collectCutSlots(extensions, drawLines);
        if (cuts.isEmpty()) {
            // 快路径：无后续遮挡/弹窗覆盖层时保持单次绘制，零额外开销。
            gfx.text(font, sliceSequence(origSeq, maskedSlots, 0, Integer.MAX_VALUE),
                    originX, originY, baseColor, dropShadow);
            drawExtensionsForCut(gfx, extensions, Integer.MAX_VALUE, alpha);
            drawLinesForCut(gfx, font, drawLines, Integer.MAX_VALUE, baseColor);
        } else {
            // 画家顺序分层：把被后续弹窗/半透明压暗贴图覆盖的译文插回其原图层，
            // 让压暗层自然变暗（如开放世界）、不透明弹窗自然遮住（如我的家）。
            int prev = 0;
            for (int cut : cuts) {
                gfx.text(font, sliceSequence(origSeq, maskedSlots, prev, cut),
                        originX, originY, baseColor, dropShadow);
                drawExtensionsForCut(gfx, extensions, cut, alpha);
                drawLinesForCut(gfx, font, drawLines, cut, baseColor);
                prev = cut;
            }
            gfx.text(font, sliceSequence(origSeq, maskedSlots, prev, Integer.MAX_VALUE),
                    originX, originY, baseColor, dropShadow);
            drawExtensionsForCut(gfx, extensions, Integer.MAX_VALUE, alpha);
            drawLinesForCut(gfx, font, drawLines, Integer.MAX_VALUE, baseColor);
        }
        return true;
    }

    static FormattedCharSequence sliceSequence(FormattedCharSequence origSeq, BitSet maskedSlots, int lo, int hi) {
        return sink -> {
            int[] slot = {0};
            return origSeq.accept((index, style, cp) -> {
                int cur = slot[0]++;
                if (cur >= hi) {
                    return false;
                }
                Style out = (cur < lo || maskedSlots.get(cur))
                        ? WynnDialogueInlineMaskStyle.mask(style)
                        : style;
                return sink.accept(index, out, cp);
            });
        };
    }

    static int findFirstOccludingSlot(List<OverlayRect> overlays, int afterSlot,
                                      float left, float top, float right, float bottom) {
        if (overlays == null || overlays.isEmpty()) {
            return Integer.MAX_VALUE;
        }
        for (OverlayRect ov : overlays) {
            if (ov.slot <= afterSlot) {
                continue;
            }
            if (ov.right > left && ov.left < right && ov.bottom > top && ov.top < bottom) {
                return ov.slot;
            }
        }
        return Integer.MAX_VALUE;
    }

    private static List<Integer> collectCutSlots(List<BoxExtension> extensions, List<DrawLine> drawLines) {
        List<Integer> cuts = null;
        for (BoxExtension ext : extensions) {
            if (ext.drawBeforeSlot != Integer.MAX_VALUE) {
                if (cuts == null) {
                    cuts = new ArrayList<>(2);
                }
                if (!cuts.contains(ext.drawBeforeSlot)) {
                    cuts.add(ext.drawBeforeSlot);
                }
            }
        }
        for (DrawLine line : drawLines) {
            if (line.drawBeforeSlot != Integer.MAX_VALUE) {
                if (cuts == null) {
                    cuts = new ArrayList<>(2);
                }
                if (!cuts.contains(line.drawBeforeSlot)) {
                    cuts.add(line.drawBeforeSlot);
                }
            }
        }
        if (cuts == null) {
            return List.of();
        }
        cuts.sort(Integer::compareTo);
        return cuts;
    }

    private static void drawExtensionsForCut(GuiGraphicsExtractor gfx, List<BoxExtension> extensions,
                                             int cut, int alpha) {
        for (BoxExtension ext : extensions) {
            if (ext.drawBeforeSlot != cut) {
                continue;
            }
            int fillColor = (alpha << 24) | (ext.fillRgb & 0xFFFFFF);
            int borderColor = (alpha << 24) | (ext.borderRgb & 0xFFFFFF);
            if (ext.right - ext.left >= 2) {
                gfx.fill(ext.left + 1, ext.oldBottom - 1, ext.right - 1, ext.newBottom - 1, fillColor);
            }
            gfx.fill(ext.left, ext.oldBottom - 1, ext.left + 1, ext.newBottom, borderColor);
            gfx.fill(ext.right - 1, ext.oldBottom - 1, ext.right, ext.newBottom, borderColor);
            gfx.fill(ext.left, ext.newBottom - 1, ext.right, ext.newBottom, borderColor);
        }
    }

    private static void drawLinesForCut(GuiGraphicsExtractor gfx, Font font, List<DrawLine> drawLines,
                                        int cut, int baseColor) {
        for (DrawLine line : drawLines) {
            if (line.drawBeforeSlot == cut) {
                gfx.text(font, line.seq, line.x, line.y, baseColor, line.shadow);
            }
        }
    }

    private static int maxSlot(int[] slots) {
        int m = -1;
        if (slots != null) {
            for (int s : slots) {
                if (s > m) {
                    m = s;
                }
            }
        }
        return m;
    }

    private static boolean renderParagraphGroup(Font font, List<NoteParagraph> paragraphs, NoteBox box,
                                                boolean hasIcons, boolean hasMultiColumn,
                                                List<OverlayRect> overlays,
                                                int originX, int originY, boolean dropShadow,
                                                BitSet maskedSlots, List<BoxExtension> extensions,
                                                List<DrawLine> drawLines) {
        List<ResolvedPara> resolved = new ArrayList<>(paragraphs.size());
        boolean groupTranslated = false;
        boolean needsReflow = false;

        for (NoteParagraph para : paragraphs) {
            String trimmed = para.text.trim();
            String translated = null;
            if (!para.baseStyle.obfuscated && !trimmed.isEmpty()) {
                Set<String> protect = protectedTokens(trimmed);
                if (!protect.contains(trimmed) && !NameGuard.isKnownName(trimmed)) {
                    String zh = TextTranslator.translateTooltipSegment(trimmed, protect);
                    if (zh != null && !zh.equals(trimmed)) {
                        translated = zh;
                    }
                }
            }
            if (translated != null || para.hasMissingGlyph) {
                String display = translated != null ? translated : trimmed;
                groupTranslated = true;
                Style[] perChar = projectInlineStyles(display, para.baseStyle, para.gradientRgb,
                        para.highlights, TextTranslator::lookupLocalOnly);
                int wrapW = Math.max(MIN_WRAP_WIDTH_PX, para.maxWidthPx);
                List<Component> wrapped = wrapStyledText(display, perChar, wrapW, font::width);
                if (wrapped.size() > para.origLineCount) {
                    needsReflow = true;
                }
                resolved.add(new ResolvedPara(para, true, wrapped));
            } else {
                List<Component> origComps = new ArrayList<>(para.origLines.size());
                for (String origLine : para.origLines) {
                    Style[] origPerChar = projectInlineStyles(origLine, para.baseStyle, para.gradientRgb,
                            para.highlights, s -> null);
                    origComps.add(buildComponentFromStyles(origLine, origPerChar));
                }
                resolved.add(new ResolvedPara(para, false, origComps));
            }
        }

        if (!groupTranslated) {
            return false;
        }

        int groupLastSlot = box == null ? -1 : box.lastTileSlot;
        for (ResolvedPara rp : resolved) {
            groupLastSlot = Math.max(groupLastSlot, maxSlot(rp.para.slots));
        }
        int boxDrawBefore = Integer.MAX_VALUE;
        if (box != null) {
            boxDrawBefore = findFirstOccludingSlot(
                    overlays, groupLastSlot, box.left, box.top, box.right, box.bottom);
        }

        boolean canReflow = needsReflow && !hasIcons && !hasMultiColumn;
        if (!canReflow) {
            for (ResolvedPara rp : resolved) {
                if (!rp.translated) {
                    continue;
                }
                markSlots(maskedSlots, rp.para.slots);
                int localX = Math.round(rp.para.startX);
                int localY = Math.round(rp.para.startY);
                int startX = originX + localX;
                int startY = originY + localY;
                int step = rp.para.lineStepY;
                boolean lineShadow = dropShadow || rp.para.hasShadow;
                int paraBottom = localY + (rp.lines.size() - 1) * step + TEXT_HEIGHT_PX;
                int drawBefore = box != null
                        ? Math.min(boxDrawBefore, findFirstOccludingSlot(
                                overlays, groupLastSlot, box.left, box.top, box.right, Math.max(box.bottom, paraBottom + BOTTOM_PAD_PX)))
                        : findFirstOccludingSlot(
                                overlays, maxSlot(rp.para.slots), localX, localY,
                                localX + Math.max(MIN_WRAP_WIDTH_PX, rp.para.maxWidthPx), paraBottom);
                for (int i = 0; i < rp.lines.size(); i++) {
                    drawLines.add(new DrawLine(rp.lines.get(i).getVisualOrderText(),
                            startX, startY + i * step, lineShadow, drawBefore));
                }
                if (box != null) {
                    int bottom = paraBottom + BOTTOM_PAD_PX;
                    if (bottom > Math.round(box.bottom)) {
                        addExtension(extensions, originX, originY, box, bottom, drawBefore);
                    }
                }
            }
        } else {
            int cursorY = Math.round(resolved.get(0).para.startY);
            NoteParagraph prevPara = null;
            int minLocalX = Integer.MAX_VALUE;
            int maxLocalRight = Integer.MIN_VALUE;
            int minLocalY = cursorY;
            int estY = cursorY;
            for (ResolvedPara rp : resolved) {
                if (prevPara != null) {
                    int origGap = Math.round(rp.para.startY - prevPara.lastLineY);
                    estY += Math.max(0, origGap - prevPara.lineStepY);
                }
                int lx = Math.round(rp.para.startX);
                minLocalX = Math.min(minLocalX, lx);
                maxLocalRight = Math.max(maxLocalRight, lx + Math.max(MIN_WRAP_WIDTH_PX, rp.para.maxWidthPx));
                estY += rp.lines.size() * rp.para.lineStepY;
                prevPara = rp.para;
            }
            int estLastTop = estY - (prevPara == null ? LINE_STEP_Y : prevPara.lineStepY);
            int estBottom = estLastTop + TEXT_HEIGHT_PX + BOTTOM_PAD_PX;
            int drawBefore = box != null
                    ? findFirstOccludingSlot(overlays, groupLastSlot, box.left, box.top, box.right,
                            Math.max(box.bottom, estBottom))
                    : findFirstOccludingSlot(overlays, groupLastSlot, minLocalX, minLocalY,
                            maxLocalRight, estBottom);

            prevPara = null;
            for (ResolvedPara rp : resolved) {
                markSlots(maskedSlots, rp.para.slots);
                if (prevPara != null) {
                    int origGap = Math.round(rp.para.startY - prevPara.lastLineY);
                    int extraGap = Math.max(0, origGap - prevPara.lineStepY);
                    cursorY += extraGap;
                }
                int startX = originX + Math.round(rp.para.startX);
                int step = rp.para.lineStepY;
                boolean lineShadow = dropShadow || rp.para.hasShadow;
                for (Component line : rp.lines) {
                    drawLines.add(new DrawLine(line.getVisualOrderText(), startX, originY + cursorY, lineShadow, drawBefore));
                    cursorY += step;
                }
                prevPara = rp.para;
            }
            if (box != null) {
                int lastTop = cursorY - (prevPara == null ? LINE_STEP_Y : prevPara.lineStepY);
                int neededBottom = lastTop + TEXT_HEIGHT_PX + BOTTOM_PAD_PX;
                if (neededBottom > Math.round(box.bottom)) {
                    addExtension(extensions, originX, originY, box, neededBottom, drawBefore);
                }
            }
        }
        return true;
    }

    private static void addExtension(List<BoxExtension> list, int originX, int originY,
                                     NoteBox box, int neededBottomLocal, int drawBeforeSlot) {
        int left = originX + Math.round(box.left);
        int right = originX + Math.round(box.right);
        int oldBottom = originY + Math.round(box.bottom);
        int newBottom = originY + neededBottomLocal;
        if (right <= left + 1 || newBottom <= oldBottom) {
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            BoxExtension existing = list.get(i);
            if (existing.left == left && existing.right == right && existing.oldBottom == oldBottom) {
                int mergedBottom = Math.max(existing.newBottom, newBottom);
                int mergedCut = Math.min(existing.drawBeforeSlot, drawBeforeSlot);
                if (mergedBottom != existing.newBottom || mergedCut != existing.drawBeforeSlot) {
                    list.set(i, new BoxExtension(left, right, oldBottom, mergedBottom,
                            box.fillRgb, box.borderRgb, mergedCut));
                }
                return;
            }
        }
        list.add(new BoxExtension(left, right, oldBottom, newBottom, box.fillRgb, box.borderRgb, drawBeforeSlot));
    }

    private static void markSlots(BitSet bits, int[] slots) {
        for (int s : slots) {
            bits.set(s);
        }
    }

    private static Set<String> protectedTokens(String text) {
        Set<String> out = new HashSet<>();
        try {
            out.addAll(NameGuard.protectedTokens(text));
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---- 行内高亮色 / 渐变色投影 ----

    /**
     * 为译文 {@code text} 的每个 UTF-16 字符分配样式：
     * <ul>
     *   <li>若原文为平滑渐变，按可见字符均匀采样原调色板；</li>
     *   <li>若原文含行内高亮片段（如灰字里的亮白 {@code 3x}、{@code 2%}、{@code 4%} 或彩色词组），
     *       按顺序执行「精确匹配 → 本地词表/缓存匹配 → 数字+量词/单位匹配」回填原色与加粗/斜体等格式。</li>
     * </ul>
     */
    static Style[] projectInlineStyles(String text, RunStyle baseStyle, int[] gradientRgb,
                                       List<InlineSpan> highlights, Function<String, String> localLookup) {
        int n = text == null ? 0 : text.length();
        Style[] out = new Style[n];
        if (n == 0) {
            return out;
        }
        Style base = baseStyle.toMinecraftStyle();
        if (gradientRgb != null && gradientRgb.length >= 2) {
            int visCount = 0;
            for (int i = 0; i < n; ) {
                int cp = text.codePointAt(i);
                if (!Character.isWhitespace(cp)) {
                    visCount++;
                }
                i += Character.charCount(cp);
            }
            if (visCount <= 1) {
                Arrays.fill(out, base.withColor(TextColor.fromRgb(gradientRgb[0])));
            } else {
                int visIdx = 0;
                for (int i = 0; i < n; ) {
                    int cp = text.codePointAt(i);
                    int len = Character.charCount(cp);
                    Style st;
                    if (Character.isWhitespace(cp)) {
                        st = base;
                    } else {
                        float t = (float) visIdx / (float) (visCount - 1);
                        st = base.withColor(TextColor.fromRgb(samplePalette(gradientRgb, t)));
                        visIdx++;
                    }
                    for (int k = 0; k < len; k++) {
                        out[i + k] = st;
                    }
                    i += len;
                }
            }
            return out;
        }

        Arrays.fill(out, base);
        if (highlights == null || highlights.isEmpty()) {
            return out;
        }
        boolean[] claimed = new boolean[n];
        int cursor = 0;

        for (InlineSpan hl : highlights) {
            String raw = hl.text == null ? "" : hl.text.trim();
            if (raw.isEmpty() || !hasLetterOrDigit(raw)) {
                continue;
            }
            Style hlStyle = hl.style.toMinecraftStyle();

            // 1. 精确子串匹配（如 "2%"、"4%"、"3x"、"+15%"、玩家名、未翻译专有名词）
            int[] hit = findUnclaimedSubstring(text, raw, claimed, cursor, true, needsBoundary(raw));
            if (hit != null) {
                applyStyleRange(out, claimed, hit[0], hit[1], hlStyle);
                if (hit[0] >= cursor) {
                    cursor = hit[1];
                }
                continue;
            }

            // 2. 本地词表/缓存匹配（0ms、不发网络请求；适用于金色/绿色高亮词组或 "Owner:" 标签）
            if (localLookup != null && hasLatinLetter(raw)) {
                int[] localHit = matchLocalPhrase(text, raw, claimed, cursor, localLookup);
                if (localHit != null) {
                    applyStyleRange(out, claimed, localHit[0], localHit[1], hlStyle);
                    if (localHit[0] >= cursor) {
                        cursor = localHit[1];
                    }
                    continue;
                }
            }

            // 3. 数字 + 单位/量词匹配（如 "3x" → "3份"/"3倍"/"3个"，"5d" → "5天"，"2h" → "2小时"，"1,800" → "1800"）
            List<NumericToken> nums = extractNumericTokens(raw);
            for (NumericToken nt : nums) {
                int[] nh = findUnclaimedNumeric(text, nt, claimed, cursor);
                if (nh != null) {
                    applyStyleRange(out, claimed, nh[0], nh[1], hlStyle);
                    if (nh[0] >= cursor) {
                        cursor = nh[1];
                    }
                }
            }
        }
        return out;
    }

    private static int[] matchLocalPhrase(String text, String raw, boolean[] claimed, int cursor,
                                          Function<String, String> localLookup) {
        String zh = localLookup.apply(raw);
        if (zh != null && !zh.isBlank()) {
            int[] hit = findUnclaimedSubstring(text, zh.trim(), claimed, cursor, false, false);
            if (hit != null) {
                return hit;
            }
        }
        if (raw.endsWith(":") && raw.length() > 1) {
            String stripped = raw.substring(0, raw.length() - 1).trim();
            String zhPrefix = localLookup.apply(stripped);
            if (zhPrefix != null && !zhPrefix.isBlank()) {
                int[] hit = findUnclaimedSubstring(text, zhPrefix.trim(), claimed, cursor, false, false);
                if (hit != null) {
                    int end = hit[1];
                    if (end < text.length() && !claimed[end] && (text.charAt(end) == ':' || text.charAt(end) == '：')) {
                        end++;
                    }
                    return new int[]{hit[0], end};
                }
            }
        }
        return null;
    }

    private static void applyStyleRange(Style[] out, boolean[] claimed, int start, int end, Style st) {
        for (int i = start; i < end && i < out.length; i++) {
            out[i] = st;
            claimed[i] = true;
        }
    }

    private static boolean needsBoundary(String raw) {
        return raw.length() <= 4 && isAllAscii(raw);
    }

    private static boolean isAllAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 0x7E) {
                return false;
            }
        }
        return true;
    }

    private static int[] findUnclaimedSubstring(String haystack, String needle, boolean[] claimed,
                                                int startFrom, boolean ignoreAsciiCase, boolean boundary) {
        int nLen = needle.length();
        int hLen = haystack.length();
        if (nLen == 0 || nLen > hLen) {
            return null;
        }
        int clamped = Math.max(0, Math.min(startFrom, hLen));
        int[] forward = scanSubstring(haystack, needle, claimed, clamped, hLen - nLen, ignoreAsciiCase, boundary);
        if (forward != null) {
            return forward;
        }
        if (clamped > 0) {
            return scanSubstring(haystack, needle, claimed, 0, Math.min(clamped - 1, hLen - nLen), ignoreAsciiCase, boundary);
        }
        return null;
    }

    private static int[] scanSubstring(String haystack, String needle, boolean[] claimed,
                                       int from, int toInclusive, boolean ignoreAsciiCase, boolean boundary) {
        int nLen = needle.length();
        char firstNeedle = needle.charAt(0);
        char lastNeedle = needle.charAt(nLen - 1);
        for (int i = from; i <= toInclusive; i++) {
            if (!matchesAt(haystack, i, needle, ignoreAsciiCase)) {
                continue;
            }
            if (anyClaimed(claimed, i, i + nLen)) {
                continue;
            }
            if (boundary) {
                if (i > 0 && sameTokenClass(haystack.charAt(i - 1), firstNeedle)) {
                    continue;
                }
                if (i + nLen < haystack.length() && sameTokenClass(haystack.charAt(i + nLen), lastNeedle)) {
                    continue;
                }
            }
            return new int[]{i, i + nLen};
        }
        return null;
    }

    private static boolean sameTokenClass(char neighbor, char edge) {
        if (isAsciiDigit(edge) && isAsciiDigit(neighbor)) {
            return true;
        }
        return isAsciiLetter(edge) && isAsciiLetter(neighbor);
    }

    private static boolean matchesAt(String haystack, int offset, String needle, boolean ignoreAsciiCase) {
        for (int k = 0; k < needle.length(); k++) {
            char a = haystack.charAt(offset + k);
            char b = needle.charAt(k);
            if (a == b) {
                continue;
            }
            if (ignoreAsciiCase && a <= 0x7E && b <= 0x7E
                    && Character.toLowerCase(a) == Character.toLowerCase(b)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static boolean anyClaimed(boolean[] claimed, int start, int end) {
        for (int i = start; i < end; i++) {
            if (claimed[i]) {
                return true;
            }
        }
        return false;
    }

    private record NumericToken(char sign, String core, String unit) {
    }

    private static List<NumericToken> extractNumericTokens(String raw) {
        List<NumericToken> out = new ArrayList<>();
        int n = raw.length();
        int i = 0;
        while (i < n) {
            char c = raw.charAt(i);
            if (!isAsciiDigit(c)) {
                i++;
                continue;
            }
            char sign = 0;
            if (i > 0 && (raw.charAt(i - 1) == '+' || raw.charAt(i - 1) == '-')) {
                sign = raw.charAt(i - 1);
            }
            StringBuilder core = new StringBuilder();
            while (i < n) {
                char ch = raw.charAt(i);
                if (isAsciiDigit(ch)) {
                    core.append(ch);
                    i++;
                } else if (ch == ',' && i + 1 < n && isAsciiDigit(raw.charAt(i + 1))) {
                    i++; // 忽略千位逗号，兼容 "1,800" → "1800"
                } else if (ch == '.' && core.indexOf(".") < 0 && i + 1 < n && isAsciiDigit(raw.charAt(i + 1))) {
                    core.append('.');
                    i++;
                } else {
                    break;
                }
            }
            int uStart = i;
            if (i < n && (raw.charAt(i) == '%' || raw.charAt(i) == '×')) {
                i++;
            } else {
                while (i < n && isAsciiLetter(raw.charAt(i)) && (i - uStart) < 4) {
                    i++;
                }
            }
            String unit = raw.substring(uStart, i).toLowerCase(Locale.ROOT);
            out.add(new NumericToken(sign, core.toString(), unit));
        }
        return out;
    }

    private static int[] findUnclaimedNumeric(String text, NumericToken nt, boolean[] claimed, int startFrom) {
        int hLen = text.length();
        int clamped = Math.max(0, Math.min(startFrom, hLen));
        int[] forward = scanNumeric(text, nt, claimed, clamped, hLen);
        if (forward != null) {
            return forward;
        }
        if (clamped > 0) {
            return scanNumeric(text, nt, claimed, 0, clamped);
        }
        return null;
    }

    private static int[] scanNumeric(String text, NumericToken nt, boolean[] claimed, int from, int toExclusive) {
        String core = nt.core;
        int n = text.length();
        for (int i = from; i < toExclusive; i++) {
            if (!isAsciiDigit(text.charAt(i))) {
                continue;
            }
            if (i > 0 && (isAsciiDigit(text.charAt(i - 1))
                    || (text.charAt(i - 1) == '.' && i >= 2 && isAsciiDigit(text.charAt(i - 2))))) {
                continue;
            }
            int ti = i;
            int ci = 0;
            while (ti < n && ci < core.length()) {
                char tc = text.charAt(ti);
                if (tc == ',' && ti > i && ti + 1 < n && isAsciiDigit(text.charAt(ti + 1))) {
                    ti++;
                    continue;
                }
                if (tc != core.charAt(ci)) {
                    break;
                }
                ti++;
                ci++;
            }
            if (ci != core.length()) {
                continue;
            }
            // 数字右边界检查：防止 "3" 命中 "30" 或 "3.5"
            if (ti < n && (isAsciiDigit(text.charAt(ti))
                    || (text.charAt(ti) == '.' && ti + 1 < n && isAsciiDigit(text.charAt(ti + 1))))) {
                continue;
            }
            int start = i;
            if (nt.sign != 0 && start > 0 && !claimed[start - 1]) {
                char prev = text.charAt(start - 1);
                if (prev == nt.sign || (nt.sign == '+' && prev == '＋') || (nt.sign == '-' && prev == '－')) {
                    start--;
                }
            }
            int end = expandUnitRight(text, ti, nt.unit, claimed);
            if (anyClaimed(claimed, start, end)) {
                continue;
            }
            return new int[]{start, end};
        }
        return null;
    }

    private static int expandUnitRight(String text, int afterDigits, String unit, boolean[] claimed) {
        if (unit == null || unit.isEmpty() || afterDigits >= text.length()) {
            return afterDigits;
        }
        int p = afterDigits;
        if (text.charAt(p) == ' ' && p + 1 < text.length()) {
            p++;
        }
        if (p >= text.length() || claimed[p]) {
            return afterDigits;
        }
        char c = text.charAt(p);
        int matchedLen = 0;
        switch (unit) {
            case "%" -> {
                if (c == '%' || c == '％') {
                    matchedLen = 1;
                }
            }
            case "x", "×" -> {
                if (MULTIPLIER_ZH_UNITS.indexOf(c) >= 0) {
                    matchedLen = 1;
                }
            }
            case "d" -> {
                if (c == '天' || c == '日' || c == 'd' || c == 'D') {
                    matchedLen = 1;
                }
            }
            case "h", "hr", "hrs" -> {
                if (text.startsWith("小时", p)) {
                    matchedLen = 2;
                } else if (c == '时' || c == 'h' || c == 'H') {
                    matchedLen = 1;
                }
            }
            case "m", "min", "mins" -> {
                if (text.startsWith("分钟", p)) {
                    matchedLen = 2;
                } else if (c == '分' || c == 'm' || c == 'M') {
                    matchedLen = 1;
                }
            }
            case "s", "sec", "secs" -> {
                if (text.startsWith("秒钟", p)) {
                    matchedLen = 2;
                } else if (c == '秒' || c == 's' || c == 'S') {
                    matchedLen = 1;
                }
            }
            case "w" -> {
                if (text.startsWith("星期", p)) {
                    matchedLen = 2;
                } else if (c == '周' || c == 'w' || c == 'W') {
                    matchedLen = 1;
                }
            }
            case "mo" -> {
                if (text.startsWith("个月", p)) {
                    matchedLen = 2;
                } else if (c == '月') {
                    matchedLen = 1;
                }
            }
            case "y", "yr", "yrs" -> {
                if (c == '年' || c == 'y' || c == 'Y') {
                    matchedLen = 1;
                }
            }
            case "k" -> {
                if (c == 'k' || c == 'K' || c == '千') {
                    matchedLen = 1;
                }
            }
            case "lv", "lvl" -> {
                if (c == '级') {
                    matchedLen = 1;
                }
            }
            default -> {
                if (matchesAt(text, p, unit, true)
                        && (p + unit.length() >= text.length() || !isAsciiLetter(text.charAt(p + unit.length())))) {
                    matchedLen = unit.length();
                }
            }
        }
        if (matchedLen <= 0 || p + matchedLen > text.length() || anyClaimed(claimed, afterDigits, p + matchedLen)) {
            return afterDigits;
        }
        return p + matchedLen;
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean hasLatinLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (isAsciiLetter(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasLetterOrDigit(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    static Component buildComponentFromStyles(String text, Style[] perChar) {
        if (text == null || text.isEmpty()) {
            return Component.empty();
        }
        Style first = perChar.length > 0 ? perChar[0] : Style.EMPTY.withFont(DEFAULT_FONT);
        boolean allSame = true;
        for (int i = 1; i < text.length(); i++) {
            if (!Objects.equals(first, perChar[i])) {
                allSame = false;
                break;
            }
        }
        if (allSame) {
            return Component.literal(text).setStyle(first);
        }
        MutableComponent root = Component.empty();
        int i = 0;
        while (i < text.length()) {
            Style st = perChar[i];
            int j = i + 1;
            while (j < text.length() && Objects.equals(st, perChar[j])) {
                j++;
            }
            root.append(Component.literal(text.substring(i, j)).setStyle(st));
            i = j;
        }
        return root;
    }

    private static Component buildComponentFromList(StringBuilder text, List<Style> styles) {
        int len = text.length();
        if (len == 0) {
            return Component.empty();
        }
        Style first = styles.get(0);
        boolean allSame = true;
        for (int i = 1; i < len; i++) {
            if (!Objects.equals(first, styles.get(i))) {
                allSame = false;
                break;
            }
        }
        if (allSame) {
            return Component.literal(text.toString()).setStyle(first);
        }
        MutableComponent root = Component.empty();
        int i = 0;
        while (i < len) {
            Style st = styles.get(i);
            int j = i + 1;
            while (j < len && Objects.equals(st, styles.get(j))) {
                j++;
            }
            root.append(Component.literal(text.substring(i, j)).setStyle(st));
            i = j;
        }
        return root;
    }

    private static int samplePalette(int[] palette, float t) {
        if (t <= 0.0f) {
            return palette[0];
        }
        if (t >= 1.0f) {
            return palette[palette.length - 1];
        }
        float scaled = t * (palette.length - 1);
        int lo = (int) scaled;
        int hi = Math.min(palette.length - 1, lo + 1);
        float f = scaled - lo;
        int c0 = palette[lo];
        int c1 = palette[hi];
        int r = Math.round(((c0 >> 16) & 0xFF) * (1.0f - f) + ((c1 >> 16) & 0xFF) * f);
        int g = Math.round(((c0 >> 8) & 0xFF) * (1.0f - f) + ((c1 >> 8) & 0xFF) * f);
        int b = Math.round((c0 & 0xFF) * (1.0f - f) + ((c1 & 0xFF) * f));
        return (r << 16) | (g << 8) | b;
    }

    private static void logDebugOnce(ParsedMenuNotes parsed, boolean anyTranslated) {
        StringBuilder sb = new StringBuilder();
        sb.append("boxes=").append(parsed.boxes.size())
                .append(" journal=").append(parsed.journalParagraphs.size())
                .append(" labels=").append(parsed.labels.size());
        for (int i = 0; i < parsed.boxes.size(); i++) {
            NoteBox b = parsed.boxes.get(i);
            sb.append(" [B").append(i).append(':');
            for (int j = 0; j < b.paragraphs.size(); j++) {
                if (j > 0) {
                    sb.append(" | ");
                }
                NoteParagraph p = b.paragraphs.get(j);
                sb.append(p.text);
                if (!p.highlights.isEmpty()) {
                    sb.append("{hl=").append(p.highlights.size()).append('}');
                }
            }
            sb.append(']');
        }
        for (MenuLabel l : parsed.labels) {
            if (!l.shadowOnly) {
                sb.append(" [L:").append(l.text)
                        .append(l.shadows.isEmpty() ? "" : "+sh")
                        .append(l.highlights.isEmpty() ? "" : "+hl" + l.highlights.size())
                        .append(']');
            }
        }
        for (NoteParagraph jp : parsed.journalParagraphs) {
            sb.append(" [J:").append(jp.text).append(']');
        }
        String sig = sb.toString();
        if (!sig.equals(lastDiagSignature)) {
            lastDiagSignature = sig;
            LinguaFrancaTranslate.LOG.info("[lingua] menu_note translated={} {}", anyTranslated, sig);
        }
    }

    // ---- 字体分类、说明框/标题解析与中文换行（包级可见，便于离线单测） ----

    static String canonicalMinecraftFontPath(FontDescription source) {
        if (!(source instanceof FontDescription.Resource res)) {
            return null;
        }
        Identifier id = res.id();
        String ns = id.getNamespace();
        String path = id.getPath();
        if (MINECRAFT_NS.equals(ns)) {
            return path;
        }
        if (GENERATED_NS.equals(ns) && path.startsWith(RAISED_PREFIX)) {
            int infix = path.indexOf(RAISED_MC_INFIX, RAISED_PREFIX.length());
            if (infix > RAISED_PREFIX.length()) {
                return path.substring(infix + RAISED_MC_INFIX.length());
            }
        }
        return null;
    }

    static boolean isMenuHudFont(FontDescription source) {
        return HUD_PATH.equals(canonicalMinecraftFontPath(source));
    }

    static FontSpec classifyFont(FontDescription source) {
        String canon = canonicalMinecraftFontPath(source);
        if (canon == null) {
            return null;
        }
        if (HUD_PATH.equals(canon)) {
            return new FontSpec(FontRole.MENU_HUD, canon, false, false, false);
        }
        if (isNumberedPath(canon, "journal_r", 1, 16)) {
            return new FontSpec(FontRole.JOURNAL_BODY, canon, false, false, false);
        }
        if (CENTERED_LABEL_FONTS.contains(canon)) {
            boolean shadow = canon.endsWith(SHADOW_SUFFIX);
            String base = shadow ? canon.substring(0, canon.length() - SHADOW_SUFFIX.length()) : canon;
            return new FontSpec(FontRole.LABEL, base, true, shadow, PROFILE_TITLE_PATH.equals(canon));
        }
        if (LEFT_LABEL_FONTS.contains(canon)
                || isNumberedPath(canon, "enchanting_line", 1, 8)
                || isNumberedPath(canon, "row_", 1, 16)) {
            return new FontSpec(FontRole.LABEL, canon, false, false, false);
        }
        return null;
    }

    private static boolean isNumberedPath(String path, String prefix, int min, int max) {
        if (!path.startsWith(prefix)) {
            return false;
        }
        String tail = path.substring(prefix.length());
        if (tail.isEmpty() || tail.length() > 2) {
            return false;
        }
        int val = 0;
        for (int i = 0; i < tail.length(); i++) {
            char c = tail.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            val = val * 10 + (c - '0');
        }
        return val >= min && val <= max;
    }

    static ParsedMenuNotes parse(FormattedCharSequence seq, GlyphMetrics metrics) {
        if (seq == null || metrics == null) {
            return null;
        }
        List<TileRect> tiles = new ArrayList<>();
        List<RawGlyph> hudGlyphs = new ArrayList<>();
        List<RawIcon> hudIcons = new ArrayList<>();
        List<RawGlyph> journalGlyphs = new ArrayList<>();
        List<RawIcon> journalIcons = new ArrayList<>();
        Map<LabelGroupKey, LabelBucket> labelBuckets = new LinkedHashMap<>();
        List<RawIcon> labelIcons = new ArrayList<>();
        List<OverlayRect> overlays = new ArrayList<>();

        float[] pen = {0.0f};
        int[] slotCounter = {0};
        boolean[] sawSpace = {false};

        seq.accept((index, style, cp) -> {
            int slot = slotCounter[0]++;
            Style resolved = style == null ? Style.EMPTY : style;
            FontDescription fontDesc = resolved.getFont();
            boolean bold = resolved.isBold();
            float adv = metrics.rawAdvance(fontDesc, cp, bold);

            FontSpec spec = classifyFont(fontDesc);
            if (spec == null) {
                if (!isInvisibleSpace(fontDesc, cp, metrics)) {
                    recordOverlayIfLarge(overlays, slot, pen[0], adv, fontDesc, cp, metrics);
                }
                sawSpace[0] = false;
                pen[0] += adv;
                return true;
            }
            if (isInvisibleSpace(fontDesc, cp, metrics)) {
                if (cp == ' ' || cp == '\u00A0') {
                    sawSpace[0] = true;
                }
                pen[0] += adv;
                return true;
            }

            if (spec.role == FontRole.MENU_HUD) {
                if (cp >= NOTE_BLOCK_MIN && cp <= NOTE_BLOCK_MAX) {
                    sawSpace[0] = false;
                    int w = 1 << (cp - NOTE_BLOCK_MIN);
                    float top = metrics.glyphTop(fontDesc, cp);
                    float bot = metrics.glyphBottom(fontDesc, cp);
                    if (bot <= top) {
                        bot = top + 16.0f;
                    }
                    int rgb = resolved.getColor() == null ? DEFAULT_FILL_RGB : resolved.getColor().getValue();
                    tiles.add(new TileRect(slot, pen[0], top, pen[0] + w, bot, w, false, rgb));
                    pen[0] += adv;
                    return true;
                }
                if (cp >= NOTE_ROW_MIN && cp <= NOTE_ROW_MAX) {
                    sawSpace[0] = false;
                    int w = 1 << ((cp - NOTE_ROW_MIN) & 7);
                    float top = metrics.glyphTop(fontDesc, cp);
                    int rgb = resolved.getColor() == null ? DEFAULT_BORDER_RGB : resolved.getColor().getValue();
                    tiles.add(new TileRect(slot, pen[0], top, pen[0] + w, top + 1.0f, w, true, rgb));
                    pen[0] += adv;
                    return true;
                }
                if (cp >= BOSS_BG_MIN && cp <= BOSS_BG_MAX) {
                    recordOverlayIfLarge(overlays, slot, pen[0], adv, fontDesc, cp, metrics);
                    sawSpace[0] = false;
                    pen[0] += adv;
                    return true;
                }
                float top = metrics.glyphTop(fontDesc, cp);
                boolean spaceBefore = sawSpace[0];
                sawSpace[0] = false;
                if (((cp >= 0x21 && cp <= 0x7E) || isAsciiSheetSymbol(cp))
                        && isSafeAsciiGlyph(metrics, fontDesc, cp, bold, adv)) {
                    float w = adv > 0.0f ? adv : metrics.defaultAdvance(cp, bold);
                    hudGlyphs.add(makeRawGlyph(slot, cp, pen[0], top, w, resolved, spaceBefore, false));
                } else if (isMissingUnicodeText(metrics, fontDesc, cp)) {
                    float w = adv > 0.0f ? adv : 6.0f;
                    float rowTop = resolveMissingTextTop(metrics, fontDesc, top);
                    hudGlyphs.add(makeRawGlyph(slot, cp, pen[0], rowTop, w, resolved, spaceBefore, true));
                } else {
                    recordOverlayIfLarge(overlays, slot, pen[0], adv, fontDesc, cp, metrics);
                    hudIcons.add(new RawIcon(pen[0], top, Math.max(1.0f, adv - 1.0f)));
                }
                pen[0] += adv;
                return true;
            }

            // JOURNAL_BODY 或 LABEL
            float top = metrics.glyphTop(fontDesc, cp);
            boolean spaceBefore = sawSpace[0];
            sawSpace[0] = false;
            boolean isTextCp = (cp >= 0x21 && cp <= 0x7E) || isAsciiSheetSymbol(cp);
            if (isTextCp && isSafeAsciiGlyph(metrics, fontDesc, cp, bold, adv)) {
                float w = adv > 0.0f ? adv : metrics.defaultAdvance(cp, bold);
                RawGlyph rg = makeRawGlyph(slot, cp, pen[0], top, w, resolved, spaceBefore, false);
                if (spec.role == FontRole.JOURNAL_BODY) {
                    journalGlyphs.add(rg);
                } else {
                    LabelGroupKey key = new LabelGroupKey(spec.baseKey, spec.shadowFont, Math.round(top));
                    labelBuckets.computeIfAbsent(key, k -> new LabelBucket(spec)).glyphs.add(rg);
                }
            } else if (isMissingUnicodeText(metrics, fontDesc, cp)) {
                float w = adv > 0.0f ? adv : 6.0f;
                float rowTop = resolveMissingTextTop(metrics, fontDesc, top);
                RawGlyph rg = makeRawGlyph(slot, cp, pen[0], rowTop, w, resolved, spaceBefore, true);
                if (spec.role == FontRole.JOURNAL_BODY) {
                    journalGlyphs.add(rg);
                } else {
                    LabelGroupKey key = new LabelGroupKey(spec.baseKey, spec.shadowFont, Math.round(rowTop));
                    labelBuckets.computeIfAbsent(key, k -> new LabelBucket(spec)).glyphs.add(rg);
                }
            } else {
                recordOverlayIfLarge(overlays, slot, pen[0], adv, fontDesc, cp, metrics);
                float iconW = Math.max(1.0f, adv - 1.0f);
                if (spec.role == FontRole.JOURNAL_BODY) {
                    journalIcons.add(new RawIcon(pen[0], top, iconW));
                } else if (iconW <= 64.0f) {
                    labelIcons.add(new RawIcon(pen[0], top, iconW));
                }
            }
            pen[0] += adv;
            return true;
        });

        List<NoteBox> boxes = buildNoteBoxes(tiles, hudGlyphs, hudIcons);
        List<NoteParagraph> journalParagraphs = buildJournalParagraphs(journalGlyphs, journalIcons);
        List<MenuLabel> labels = buildMenuLabels(labelBuckets, labelIcons);

        if (boxes.isEmpty() && journalParagraphs.isEmpty() && labels.isEmpty()) {
            return null;
        }
        return new ParsedMenuNotes(boxes, journalParagraphs, labels, overlays);
    }

    private static void recordOverlayIfLarge(List<OverlayRect> overlays, int slot, float x, float adv,
                                             FontDescription fontDesc, int cp, GlyphMetrics metrics) {
        float gTop = metrics.glyphTop(fontDesc, cp);
        float gBot = metrics.glyphBottom(fontDesc, cp);
        float gW = Math.max(adv, metrics.glyphWidth(fontDesc, cp));
        float gH = gBot - gTop;
        if (gW >= 16.0f || gH >= 16.0f) {
            float right = x + Math.max(1.0f, gW);
            float bot = gH > 0.0f ? gBot : gTop + Math.max(16.0f, gW);
            overlays.add(new OverlayRect(slot, x, gTop, right, bot));
        }
    }

    private static RawGlyph makeRawGlyph(int slot, int cp, float x, float y, float w,
                                         Style resolved, boolean spaceBefore, boolean missingGlyph) {
        Integer shadowCol = resolved.getShadowColor();
        return new RawGlyph(
                slot,
                cp,
                x,
                y,
                w,
                resolved.getColor(),
                resolved.isBold(),
                resolved.isItalic(),
                resolved.isUnderlined(),
                resolved.isStrikethrough(),
                resolved.isObfuscated(),
                shadowCol,
                spaceBefore,
                missingGlyph);
    }

    /** 仅识别纯 ASCII 自定义字体里因客户端为 zh_cn 而缺字（SpecialGlyphs.MISSING）的真实中文/全角/标点字符。 */
    static boolean isUnicodeTextFallback(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0x3000 && cp <= 0x303F)
                || (cp >= 0xFF01 && cp <= 0xFF60)
                || (cp >= 0x2013 && cp <= 0x2027)
                || (cp >= 0x2160 && cp <= 0x217F)
                || cp == 0x00B7;
    }

    private static boolean isMissingUnicodeText(GlyphMetrics metrics, FontDescription font, int cp) {
        return isUnicodeTextFallback(cp)
                && metrics.isMissing(font, cp)
                && !metrics.isDefaultMissing(cp);
    }

    /** 缺字框固定使用 ascent=7，需借同字体的 ASCII 样本字符取回真实垂直偏移（如 menus/enchanting/name 的 ascent=-5 → top=12）。 */
    private static float resolveMissingTextTop(GlyphMetrics metrics, FontDescription font, float fallbackTop) {
        for (int probe : ASCII_ROW_PROBES) {
            if (!metrics.isMissing(font, probe) && !metrics.isEmpty(font, probe)) {
                return metrics.glyphTop(font, probe);
            }
        }
        return fallbackTop;
    }

    /** 双重守卫：即使白名单字体未来被服务器把 ASCII 改成大图贴图，也能按字宽/advance 立刻剔除。 */
    private static boolean isSafeAsciiGlyph(GlyphMetrics metrics, FontDescription font,
                                            int cp, boolean bold, float adv) {
        if (adv <= 0.0f || adv > MAX_ASCII_ADVANCE) {
            return false;
        }
        float defAdv = metrics.defaultAdvance(cp, bold);
        if (Math.abs(adv - defAdv) > MAX_ASCII_ADV_DELTA) {
            return false;
        }
        float quadW = metrics.glyphWidth(font, cp);
        return quadW <= 0.0f || quadW <= MAX_ASCII_QUAD_WIDTH;
    }

    private static List<NoteBox> buildNoteBoxes(List<TileRect> tiles, List<RawGlyph> glyphs, List<RawIcon> icons) {
        if (tiles.isEmpty() || glyphs.isEmpty()) {
            return List.of();
        }
        List<BoxCluster> clusters = clusterTiles(tiles);
        List<NoteBox> boxes = new ArrayList<>();
        for (BoxCluster c : clusters) {
            if (c.right - c.left < 20.0f || c.bottom - c.top < 12.0f) {
                continue;
            }
            List<RawGlyph> insideGlyphs = new ArrayList<>();
            for (RawGlyph g : glyphs) {
                float cx = g.x + g.w * 0.5f;
                float cy = g.y + TEXT_HEIGHT_PX * 0.5f;
                if (cx >= c.left - 1.0f && cx <= c.right + 1.0f
                        && cy >= c.top - 1.0f && cy <= c.bottom + 1.0f) {
                    insideGlyphs.add(g);
                }
            }
            if (insideGlyphs.isEmpty()) {
                continue;
            }
            List<RawIcon> insideIcons = new ArrayList<>();
            for (RawIcon ic : icons) {
                float cx = ic.x + ic.w * 0.5f;
                float cy = ic.y + TEXT_HEIGHT_PX * 0.5f;
                if (cx >= c.left - 1.0f && cx <= c.right + 1.0f
                        && cy >= c.top - 1.0f && cy <= c.bottom + 1.0f) {
                    insideIcons.add(ic);
                }
            }
            NoteBox box = buildNoteBox(c, insideGlyphs, insideIcons);
            if (box != null && !box.paragraphs.isEmpty()) {
                boxes.add(box);
            }
        }
        return boxes;
    }

    private static List<NoteParagraph> buildJournalParagraphs(List<RawGlyph> glyphs, List<RawIcon> icons) {
        if (glyphs.isEmpty()) {
            return List.of();
        }
        glyphs.sort(Comparator.comparingDouble((RawGlyph g) -> g.y)
                .thenComparingDouble(g -> g.x)
                .thenComparingInt(g -> g.slot));
        List<List<RawGlyph>> rowGroups = groupRowsByY(glyphs, 1.5f);
        List<LineSegment> segments = new ArrayList<>();
        float maxW = 0.0f;
        for (List<RawGlyph> rawRow : rowGroups) {
            rawRow.sort(Comparator.comparingDouble((RawGlyph g) -> g.x).thenComparingInt(g -> g.slot));
            List<MergedGlyph> merged = mergeFakeBold(rawRow);
            if (merged.isEmpty()) {
                continue;
            }
            float rowY = merged.get(0).y;
            List<RawIcon> rowIcons = iconsNearY(icons, rowY, 5.0f);
            List<List<MergedGlyph>> chunks = splitHorizontalChunks(merged, rowIcons, NOTE_COLUMN_GAP_PX);
            boolean isolated = !rowIcons.isEmpty() || chunks.size() > 1;
            for (List<MergedGlyph> ch : chunks) {
                LineSegment seg = buildLineSegment(ch, isolated, Float.POSITIVE_INFINITY);
                segments.add(seg);
                if (!isolated && seg.width > maxW) {
                    maxW = seg.width;
                }
            }
        }
        if (segments.isEmpty()) {
            return List.of();
        }
        float wrapW = Math.max(MIN_WRAP_WIDTH_PX, maxW);
        return mergeSegmentsIntoParagraphs(segments, wrapW, wrapW - 4.0f, Float.NaN, 0.0f);
    }

    private static List<MenuLabel> buildMenuLabels(Map<LabelGroupKey, LabelBucket> buckets, List<RawIcon> icons) {
        if (buckets.isEmpty()) {
            return List.of();
        }
        List<MenuLabel> rawLabels = new ArrayList<>();
        for (LabelBucket bucket : buckets.values()) {
            List<RawGlyph> list = bucket.glyphs;
            if (list.isEmpty()) {
                continue;
            }
            list.sort(Comparator.comparingDouble((RawGlyph g) -> g.x).thenComparingInt(g -> g.slot));
            List<MergedGlyph> merged = mergeFakeBold(list);
            if (merged.isEmpty()) {
                continue;
            }
            float rowY = merged.get(0).y;
            List<RawIcon> rowIcons = iconsNearY(icons, rowY, 5.0f);
            List<List<MergedGlyph>> chunks = splitHorizontalChunks(merged, rowIcons, LABEL_COLUMN_GAP_PX);
            for (int ci = 0; ci < chunks.size(); ci++) {
                List<MergedGlyph> ch = chunks.get(ci);
                LineSegment seg = buildLineSegment(ch, true, Float.POSITIVE_INFINITY);
                if (seg.text.isBlank()) {
                    continue;
                }
                float minLeft = Float.NEGATIVE_INFINITY;
                float maxRight = Float.POSITIVE_INFINITY;
                if (ci > 0) {
                    List<MergedGlyph> prevCh = chunks.get(ci - 1);
                    MergedGlyph pl = prevCh.get(prevCh.size() - 1);
                    minLeft = pl.x + pl.w + 2.0f;
                }
                if (ci + 1 < chunks.size()) {
                    maxRight = chunks.get(ci + 1).get(0).x - 2.0f;
                }
                for (RawIcon ic : rowIcons) {
                    float icEnd = ic.x + ic.w;
                    if (icEnd <= seg.minX + 1.0f && icEnd + 1.0f > minLeft) {
                        minLeft = icEnd + 1.0f;
                    }
                    if (ic.x >= seg.minX + seg.width - 1.0f && ic.x - 1.0f < maxRight) {
                        maxRight = ic.x - 1.0f;
                    }
                }
                int minSlot = seg.slots[0];
                for (int s : seg.slots) {
                    if (s < minSlot) {
                        minSlot = s;
                    }
                }
                List<InlineSpan> highlights = seg.gradientRgb != null
                        ? List.of()
                        : extractHighlights(seg.spans, seg.baseStyle);
                rawLabels.add(new MenuLabel(
                        bucket.spec.baseKey,
                        bucket.spec.shadowFont,
                        bucket.spec.centered,
                        bucket.spec.skipSingleWord,
                        minSlot,
                        seg.text,
                        seg.minX,
                        seg.y,
                        seg.width,
                        minLeft,
                        maxRight,
                        seg.baseStyle,
                        seg.gradientRgb,
                        highlights,
                        seg.hasShadow,
                        seg.hasMissingGlyph,
                        seg.slots,
                        new ArrayList<>()));
            }
        }
        if (rawLabels.isEmpty()) {
            return List.of();
        }

        // 配对手动阴影层（如 bundle_title_shadow + bundle_title，或同字体先画的深色 (x+1, y+1) 阴影）
        boolean[] consumedAsShadow = new boolean[rawLabels.size()];
        for (int i = 0; i < rawLabels.size(); i++) {
            MenuLabel cand = rawLabels.get(i);
            int bestTarget = -1;
            float bestDist = Float.POSITIVE_INFINITY;
            for (int j = 0; j < rawLabels.size(); j++) {
                if (i == j || consumedAsShadow[j]) {
                    continue;
                }
                MenuLabel fg = rawLabels.get(j);
                if (fg.shadowOnly || !cand.baseKey.equals(fg.baseKey) || !cand.text.equals(fg.text)) {
                    continue;
                }
                float dx = cand.minX - fg.minX;
                float dy = cand.y - fg.y;
                boolean match;
                if (cand.shadowOnly) {
                    match = Math.abs(dx) <= 2.0f && Math.abs(dy) <= 2.0f;
                } else {
                    match = cand.firstSlot < fg.firstSlot
                            && Math.abs(dx) <= 1.5f
                            && dy >= 0.5f && dy <= 1.5f
                            && luminance(cand.baseStyle.color) < luminance(fg.baseStyle.color);
                }
                if (match) {
                    float dist = Math.abs(dx) + Math.abs(dy);
                    if (dist < bestDist) {
                        bestDist = dist;
                        bestTarget = j;
                    }
                }
            }
            if (bestTarget >= 0) {
                MenuLabel fg = rawLabels.get(bestTarget);
                int dx = Math.round(cand.minX - fg.minX);
                int dy = Math.round(cand.y - fg.y);
                fg.shadows.add(new ShadowCopy(dx, dy, cand.baseStyle.color, cand.slots));
                consumedAsShadow[i] = true;
            }
        }

        List<MenuLabel> result = new ArrayList<>(rawLabels.size());
        for (int i = 0; i < rawLabels.size(); i++) {
            if (!consumedAsShadow[i]) {
                result.add(rawLabels.get(i));
            }
        }
        return result;
    }

    private static int luminance(TextColor c) {
        int rgb = c == null ? DEFAULT_TITLE_RGB : c.getValue();
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return r * 299 + g * 587 + b * 114;
    }

    private static List<List<RawGlyph>> groupRowsByY(List<RawGlyph> sortedByY, float tol) {
        List<List<RawGlyph>> rowGroups = new ArrayList<>();
        for (RawGlyph g : sortedByY) {
            if (rowGroups.isEmpty()) {
                List<RawGlyph> first = new ArrayList<>();
                first.add(g);
                rowGroups.add(first);
            } else {
                List<RawGlyph> last = rowGroups.get(rowGroups.size() - 1);
                if (Math.abs(g.y - last.get(0).y) <= tol) {
                    last.add(g);
                } else {
                    List<RawGlyph> next = new ArrayList<>();
                    next.add(g);
                    rowGroups.add(next);
                }
            }
        }
        return rowGroups;
    }

    private static List<RawIcon> iconsNearY(List<RawIcon> icons, float rowY, float tol) {
        if (icons.isEmpty()) {
            return List.of();
        }
        List<RawIcon> out = new ArrayList<>();
        for (RawIcon ic : icons) {
            if (Math.abs(ic.y - rowY) <= tol) {
                out.add(ic);
            }
        }
        return out;
    }

    private static List<List<MergedGlyph>> splitHorizontalChunks(List<MergedGlyph> merged,
                                                                 List<RawIcon> rowIcons,
                                                                 float columnGapPx) {
        List<List<MergedGlyph>> chunks = new ArrayList<>();
        List<MergedGlyph> cur = new ArrayList<>();
        for (MergedGlyph mg : merged) {
            if (!cur.isEmpty()) {
                MergedGlyph prev = cur.get(cur.size() - 1);
                float gap = mg.x - (prev.x + prev.w);
                boolean iconBetween = hasIconBetween(rowIcons, prev.x + prev.w, mg.x);
                if (iconBetween || gap >= columnGapPx) {
                    chunks.add(cur);
                    cur = new ArrayList<>();
                }
            }
            cur.add(mg);
        }
        if (!cur.isEmpty()) {
            chunks.add(cur);
        }
        return chunks;
    }

    private static List<BoxCluster> clusterTiles(List<TileRect> tiles) {
        int n = tiles.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        for (int i = 0; i < n; i++) {
            TileRect a = tiles.get(i);
            for (int j = i + 1; j < n; j++) {
                TileRect b = tiles.get(j);
                if (a.left <= b.right + MERGE_RECT_TOL
                        && b.left <= a.right + MERGE_RECT_TOL
                        && a.top <= b.bottom + MERGE_RECT_TOL
                        && b.top <= a.bottom + MERGE_RECT_TOL) {
                    union(parent, i, j);
                }
            }
        }
        Map<Integer, BoxCluster> byRoot = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            int r = find(parent, i);
            BoxCluster cluster = byRoot.computeIfAbsent(r, k -> new BoxCluster());
            cluster.add(tiles.get(i));
        }
        return new ArrayList<>(byRoot.values());
    }

    private static int find(int[] parent, int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) {
            parent[rb] = ra;
        }
    }

    private static NoteBox buildNoteBox(BoxCluster cluster, List<RawGlyph> glyphs, List<RawIcon> icons) {
        glyphs.sort(Comparator.comparingDouble((RawGlyph g) -> g.y)
                .thenComparingDouble(g -> g.x)
                .thenComparingInt(g -> g.slot));

        List<List<RawGlyph>> rowGroups = groupRowsByY(glyphs, 1.5f);
        List<LineSegment> segments = new ArrayList<>();
        boolean hasMultiColumn = false;
        float minTextX = Float.POSITIVE_INFINITY;
        float maxSingleLineWidth = 0.0f;

        for (List<RawGlyph> rawRow : rowGroups) {
            rawRow.sort(Comparator.comparingDouble((RawGlyph g) -> g.x).thenComparingInt(g -> g.slot));
            List<MergedGlyph> merged = mergeFakeBold(rawRow);
            if (merged.isEmpty()) {
                continue;
            }
            float rowY = merged.get(0).y;
            List<RawIcon> rowIcons = iconsNearY(icons, rowY, 5.0f);
            boolean hasIconOnRow = !rowIcons.isEmpty();
            List<List<MergedGlyph>> chunks = splitHorizontalChunks(merged, rowIcons, NOTE_COLUMN_GAP_PX);
            if (chunks.size() > 1 && !hasIconOnRow) {
                hasMultiColumn = true;
            }
            for (int ci = 0; ci < chunks.size(); ci++) {
                List<MergedGlyph> ch = chunks.get(ci);
                float nextObstacleX = cluster.right - DEFAULT_PAD_X;
                if (ci + 1 < chunks.size()) {
                    nextObstacleX = Math.min(nextObstacleX, chunks.get(ci + 1).get(0).x - 2.0f);
                }
                float segStart = ch.get(0).x;
                for (RawIcon ic : rowIcons) {
                    if (ic.x > segStart && ic.x - 2.0f < nextObstacleX) {
                        nextObstacleX = ic.x - 2.0f;
                    }
                }
                LineSegment seg = buildLineSegment(ch, hasIconOnRow || chunks.size() > 1, nextObstacleX);
                segments.add(seg);
                if (!seg.isolated) {
                    if (seg.minX < minTextX) {
                        minTextX = seg.minX;
                    }
                    if (seg.width > maxSingleLineWidth) {
                        maxSingleLineWidth = seg.width;
                    }
                }
            }
        }

        if (segments.isEmpty()) {
            return null;
        }

        float padLeft = Float.isFinite(minTextX) ? Math.max(2.0f, minTextX - cluster.left) : DEFAULT_PAD_X;
        float defaultInnerWidth = Math.max(maxSingleLineWidth, (cluster.right - cluster.left) - padLeft * 2.0f);
        float wrapRefWidth = Math.max(maxSingleLineWidth, defaultInnerWidth - 4.0f);

        List<NoteParagraph> paragraphs = mergeSegmentsIntoParagraphs(
                segments, defaultInnerWidth, wrapRefWidth, cluster.right, padLeft);

        return new NoteBox(
                cluster.left,
                cluster.top,
                cluster.right,
                cluster.bottom,
                cluster.fillRgb(),
                cluster.borderRgb(),
                cluster.lastSlot,
                !icons.isEmpty(),
                hasMultiColumn,
                paragraphs);
    }

    private static List<NoteParagraph> mergeSegmentsIntoParagraphs(List<LineSegment> segments,
                                                                   float defaultInnerWidth,
                                                                   float wrapRefWidth,
                                                                   float boxRight,
                                                                   float padRight) {
        List<NoteParagraph> paragraphs = new ArrayList<>();
        int i = 0;
        while (i < segments.size()) {
            LineSegment first = segments.get(i);
            if (first.isolated) {
                int maxW = Float.isFinite(first.maxRightX)
                        ? Math.max(Math.round(first.width), Math.round(first.maxRightX - first.minX))
                        : Math.round(first.width);
                paragraphs.add(toParagraph(List.of(first), maxW));
                i++;
                continue;
            }
            List<LineSegment> group = new ArrayList<>();
            group.add(first);
            int j = i + 1;
            while (j < segments.size()) {
                LineSegment prev = group.get(group.size() - 1);
                LineSegment curr = segments.get(j);
                if (!canMergeWrappedLine(prev, curr, defaultInnerWidth, wrapRefWidth)) {
                    break;
                }
                group.add(curr);
                j++;
            }
            float baseW = Float.isFinite(boxRight) ? (boxRight - first.minX - padRight) : defaultInnerWidth;
            int paraMaxW = Math.round(Math.max(maxGroupWidth(group), baseW));
            paragraphs.add(toParagraph(group, paraMaxW));
            i = j;
        }
        return paragraphs;
    }

    private static float maxGroupWidth(List<LineSegment> group) {
        float m = 0.0f;
        for (LineSegment s : group) {
            if (s.width > m) {
                m = s.width;
            }
        }
        return m;
    }

    private static boolean hasIconBetween(List<RawIcon> icons, float leftX, float rightX) {
        for (RawIcon ic : icons) {
            if (ic.x >= leftX - 2.0f && ic.x + ic.w <= rightX + 2.0f) {
                return true;
            }
        }
        return false;
    }

    private static List<MergedGlyph> mergeFakeBold(List<RawGlyph> sorted) {
        List<MergedGlyph> out = new ArrayList<>(sorted.size());
        for (RawGlyph curr : sorted) {
            if (!out.isEmpty()) {
                MergedGlyph prev = out.get(out.size() - 1);
                float dx = curr.x - prev.x;
                if (curr.cp == prev.cp
                        && sameColor(prev.color, curr.color)
                        && prev.bold == curr.bold
                        && prev.italic == curr.italic
                        && prev.underlined == curr.underlined
                        && prev.strikethrough == curr.strikethrough
                        && dx >= 0.5f && dx <= 1.2f) {
                    prev.addSlot(curr.slot);
                    prev.bold = true;
                    prev.missingGlyph |= curr.missingGlyph;
                    prev.w = Math.max(prev.w, (curr.x + curr.w) - prev.x);
                    continue;
                }
            }
            out.add(new MergedGlyph(curr));
        }
        return out;
    }

    private static LineSegment buildLineSegment(List<MergedGlyph> glyphs, boolean isolated, float maxRightX) {
        StringBuilder sb = new StringBuilder();
        List<Integer> slots = new ArrayList<>(glyphs.size());
        Set<Integer> colorsPresent = new HashSet<>();
        Map<RunStyle, Integer> styleFreq = new LinkedHashMap<>();
        List<Integer> charColors = new ArrayList<>(glyphs.size());
        List<InlineSpan> spans = new ArrayList<>();
        StringBuilder spanBuf = new StringBuilder();
        RunStyle curSpanStyle = null;

        boolean allSameColor = true;
        boolean smoothGradient = true;
        MergedGlyph first = glyphs.get(0);
        TextColor firstColor = first.color;
        TextColor prevColor = firstColor;
        MergedGlyph prev = null;
        float maxX = first.x;
        boolean anyShadow = false;
        boolean anyMissing = false;
        float firstWordWidth = -1.0f;

        for (MergedGlyph mg : glyphs) {
            RunStyle gs = mg.toRunStyle();
            boolean hadWordSpace = false;
            if (prev != null) {
                float gap = mg.x - (prev.x + prev.w);
                if (gap >= WORD_SPACE_GAP_PX || (mg.spaceBefore && gap >= EXPLICIT_SPACE_GAP_PX)) {
                    if (firstWordWidth < 0.0f) {
                        firstWordWidth = (prev.x + prev.w) - first.x;
                    }
                    sb.append(' ');
                    hadWordSpace = true;
                }
            }
            if (curSpanStyle == null) {
                curSpanStyle = gs;
            } else if (!curSpanStyle.equals(gs)) {
                if (spanBuf.length() > 0) {
                    spans.add(new InlineSpan(spanBuf.toString(), curSpanStyle));
                    spanBuf.setLength(0);
                }
                if (hadWordSpace) {
                    spans.add(new InlineSpan(" ", curSpanStyle));
                }
                curSpanStyle = gs;
            } else if (hadWordSpace) {
                spanBuf.append(' ');
            }
            sb.appendCodePoint(mg.cp);
            spanBuf.appendCodePoint(mg.cp);
            for (int s : mg.slots) {
                slots.add(s);
            }
            int rgb = rgbOf(mg.color);
            colorsPresent.add(rgb);
            charColors.add(rgb);
            styleFreq.merge(gs, 1, Integer::sum);
            if (!sameColor(firstColor, mg.color)) {
                allSameColor = false;
            }
            if (prev != null && !sameColor(prevColor, mg.color)) {
                if (colorDistance(prevColor, mg.color) > GRADIENT_COLOR_DIST) {
                    smoothGradient = false;
                }
            }
            prevColor = mg.color;
            if (mg.x + mg.w > maxX) {
                maxX = mg.x + mg.w;
            }
            if (mg.shadowColor != null && ((mg.shadowColor >>> 24) & 0xFF) > 0) {
                anyShadow = true;
            }
            if (mg.missingGlyph) {
                anyMissing = true;
            }
            prev = mg;
        }
        if (curSpanStyle != null && spanBuf.length() > 0) {
            spans.add(new InlineSpan(spanBuf.toString(), curSpanStyle));
        }

        float totalW = maxX - first.x;
        if (firstWordWidth < 0.0f) {
            firstWordWidth = totalW;
        }

        RunStyle dominantStyle = pickDominantStyle(styleFreq, first.toRunStyle());
        int[] gradientRgb = null;
        if (!allSameColor && smoothGradient && colorsPresent.size() >= 3) {
            gradientRgb = new int[charColors.size()];
            for (int k = 0; k < charColors.size(); k++) {
                gradientRgb[k] = charColors.get(k);
            }
        }

        int[] slotArr = new int[slots.size()];
        for (int k = 0; k < slots.size(); k++) {
            slotArr[k] = slots.get(k);
        }
        return new LineSegment(
                sb.toString(),
                first.x,
                first.y,
                totalW,
                firstWordWidth,
                dominantStyle,
                firstColor,
                allSameColor,
                colorsPresent,
                gradientRgb,
                spans,
                anyShadow,
                anyMissing,
                isolated,
                maxRightX,
                slotArr);
    }

    private static RunStyle pickDominantStyle(Map<RunStyle, Integer> freq, RunStyle fallback) {
        RunStyle best = fallback;
        int bestCount = -1;
        for (Map.Entry<RunStyle, Integer> e : freq.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    private static List<InlineSpan> extractHighlights(List<InlineSpan> spans, RunStyle baseStyle) {
        if (spans.size() <= 1) {
            return List.of();
        }
        List<InlineSpan> out = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        RunStyle active = null;
        for (InlineSpan sp : spans) {
            boolean isBase = sp.style.equals(baseStyle);
            boolean onlySpace = sp.text.isBlank();
            if (isBase && !onlySpace) {
                flushHighlight(out, buf, active);
                active = null;
                continue;
            }
            if (onlySpace) {
                if (active != null) {
                    buf.append(' ');
                }
                continue;
            }
            if (active == null) {
                active = sp.style;
                buf.append(sp.text);
            } else if (active.equals(sp.style)) {
                buf.append(sp.text);
            } else {
                flushHighlight(out, buf, active);
                active = sp.style;
                buf.append(sp.text);
            }
        }
        flushHighlight(out, buf, active);
        return out;
    }

    private static void flushHighlight(List<InlineSpan> out, StringBuilder buf, RunStyle style) {
        if (style == null || buf.length() == 0) {
            buf.setLength(0);
            return;
        }
        String trimmed = buf.toString().trim();
        buf.setLength(0);
        if (!trimmed.isEmpty() && hasLetterOrDigit(trimmed)) {
            out.add(new InlineSpan(trimmed, style));
        }
    }

    private static boolean canMergeWrappedLine(LineSegment prev, LineSegment curr,
                                               float innerWidth, float wrapRefWidth) {
        if (prev.isolated || curr.isolated) {
            return false;
        }
        float dy = curr.y - prev.y;
        if (dy < 8.0f || dy > 13.0f) {
            return false;
        }
        if (Math.abs(curr.minX - prev.minX) > 3.0f) {
            return false;
        }
        if (prev.baseStyle.bold != curr.baseStyle.bold
                || prev.baseStyle.italic != curr.baseStyle.italic
                || prev.baseStyle.underlined != curr.baseStyle.underlined
                || prev.baseStyle.strikethrough != curr.baseStyle.strikethrough
                || prev.baseStyle.obfuscated != curr.baseStyle.obfuscated) {
            return false;
        }
        if (prev.gradientRgb != null || curr.gradientRgb != null) {
            return false;
        }
        String pt = prev.text.trim();
        String ct = curr.text.trim();
        if (pt.isEmpty() || ct.isEmpty()) {
            return false;
        }
        if (!sharesBodyColor(prev, curr, ct)) {
            return false;
        }
        if (pt.endsWith(":") || startsWithListMarker(ct)) {
            return false;
        }
        if (endsWithSentencePunct(pt) && prev.width < innerWidth * 0.65f) {
            return false;
        }
        char firstChar = ct.charAt(0);
        if (firstChar >= 'a' && firstChar <= 'z') {
            return true;
        }
        return (prev.width + 4.0f + curr.firstWordWidth) >= (wrapRefWidth - 4.0f);
    }

    private static boolean sharesBodyColor(LineSegment prev, LineSegment curr, String currTrimmed) {
        if (sameColor(prev.baseStyle.color, curr.baseStyle.color)) {
            return true;
        }
        int prevRgb = rgbOf(prev.baseStyle.color);
        if (!curr.uniformColor && curr.colorsPresent.contains(prevRgb)) {
            char c0 = currTrimmed.charAt(0);
            if (sameColor(curr.firstColor, prev.baseStyle.color)
                    || (c0 >= 'a' && c0 <= 'z')
                    || isAsciiDigit(c0)) {
                return true;
            }
        }
        int currRgb = rgbOf(curr.baseStyle.color);
        if (!prev.uniformColor && prev.colorsPresent.contains(currRgb)) {
            char c0 = currTrimmed.charAt(0);
            return (c0 >= 'a' && c0 <= 'z') || isAsciiDigit(c0);
        }
        return false;
    }

    private static boolean startsWithListMarker(String s) {
        char c0 = s.charAt(0);
        if (c0 == '\u2219' || c0 == '\u2022' || c0 == '\u25A0' || c0 == '\u2192') {
            return true;
        }
        if ((c0 == '-' || c0 == '*' || c0 == '>') && s.length() >= 2 && s.charAt(1) == ' ') {
            return true;
        }
        return s.length() >= 3 && Character.isDigit(c0) && s.charAt(1) == '.' && s.charAt(2) == ' ';
    }

    private static boolean endsWithSentencePunct(String s) {
        char last = s.charAt(s.length() - 1);
        return last == '.' || last == '!' || last == '?';
    }

    private static NoteParagraph toParagraph(List<LineSegment> group, int maxWidthPx) {
        StringBuilder joined = new StringBuilder();
        List<String> origLines = new ArrayList<>(group.size());
        List<InlineSpan> allSpans = new ArrayList<>();
        Map<RunStyle, Integer> totalFreq = new LinkedHashMap<>();
        int totalSlots = 0;

        for (int i = 0; i < group.size(); i++) {
            LineSegment seg = group.get(i);
            String t = seg.text.trim();
            origLines.add(t);
            boolean insertSpace = i > 0 && joined.length() > 0 && !t.isEmpty()
                    && !(joined.charAt(joined.length() - 1) == '-' && t.charAt(0) >= 'a' && t.charAt(0) <= 'z');
            if (insertSpace) {
                joined.append(' ');
                if (!allSpans.isEmpty()) {
                    allSpans.add(new InlineSpan(" ", allSpans.get(allSpans.size() - 1).style));
                }
            }
            joined.append(t);
            for (InlineSpan sp : seg.spans) {
                allSpans.add(sp);
                int nonSpace = countNonSpace(sp.text);
                if (nonSpace > 0) {
                    totalFreq.merge(sp.style, nonSpace, Integer::sum);
                }
            }
            totalSlots += seg.slots.length;
        }
        int[] slots = new int[totalSlots];
        int p = 0;
        boolean anyShadow = false;
        boolean anyMissing = false;
        for (LineSegment seg : group) {
            System.arraycopy(seg.slots, 0, slots, p, seg.slots.length);
            p += seg.slots.length;
            anyShadow |= seg.hasShadow;
            anyMissing |= seg.hasMissingGlyph;
        }
        LineSegment first = group.get(0);
        LineSegment last = group.get(group.size() - 1);
        RunStyle baseStyle = pickDominantStyle(totalFreq, first.baseStyle);
        int[] gradientRgb = group.size() == 1 ? first.gradientRgb : null;
        List<InlineSpan> highlights = gradientRgb != null
                ? List.of()
                : extractHighlights(allSpans, baseStyle);

        int step = LINE_STEP_Y;
        if (group.size() >= 2) {
            int computed = Math.round((last.y - first.y) / (group.size() - 1));
            if (computed >= 8 && computed <= 14) {
                step = computed;
            }
        }
        return new NoteParagraph(
                joined.toString(),
                origLines,
                first.minX,
                first.y,
                last.y,
                group.size(),
                step,
                maxWidthPx,
                baseStyle,
                gradientRgb,
                highlights,
                anyShadow,
                anyMissing,
                slots);
    }

    private static int countNonSpace(String s) {
        int c = 0;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i))) {
                c++;
            }
        }
        return c;
    }

    // ---- 带样式的中英混排按像素换行 ----

    /** 按像素宽度对带逐字样式的中英混排文本换行，跨行时完整保留每个字符的颜色与格式。 */
    static List<Component> wrapStyledText(String text, Style[] perChar, int maxWidthPx,
                                          ComponentWidthMeasurer measurer) {
        if (text == null || text.isEmpty()) {
            return List.of(Component.empty());
        }
        Component whole = buildComponentFromStyles(text, perChar);
        if (maxWidthPx <= 0 || measurer.width(whole) <= maxWidthPx) {
            return List.of(whole);
        }
        List<WrapToken> tokens = tokenizeForWrap(text);
        List<Component> lines = new ArrayList<>();
        StringBuilder curText = new StringBuilder();
        List<Style> curStyles = new ArrayList<>();

        for (WrapToken tok : tokens) {
            if (tok.space) {
                if (curText.length() == 0) {
                    continue;
                }
                Style spStyle = perChar[tok.start];
                curText.append(' ');
                curStyles.add(spStyle);
                if (measurer.width(buildComponentFromList(curText, curStyles)) > maxWidthPx) {
                    curText.setLength(curText.length() - 1);
                    curStyles.remove(curStyles.size() - 1);
                }
                continue;
            }
            if (curText.length() == 0) {
                Component tokComp = sliceComponent(text, perChar, tok.start, tok.end);
                if (measurer.width(tokComp) <= maxWidthPx) {
                    appendSlice(curText, curStyles, text, perChar, tok.start, tok.end);
                } else {
                    appendBrokenStyledToken(lines, curText, curStyles, text, perChar, tok.start, tok.end, maxWidthPx, measurer);
                }
                continue;
            }
            int prevLen = curText.length();
            appendSlice(curText, curStyles, text, perChar, tok.start, tok.end);
            int candW = measurer.width(buildComponentFromList(curText, curStyles));
            if (candW <= maxWidthPx) {
                continue;
            }
            // 行首避头标点（最多借用 2px 右内边距）
            if (isLeadingAttachPunct(text, tok.start, tok.end) && candW <= maxWidthPx + 2) {
                continue;
            }
            truncateTo(curText, curStyles, prevLen);
            trimTrailingSpaces(curText, curStyles);
            lines.add(buildComponentFromList(curText, curStyles));
            curText.setLength(0);
            curStyles.clear();

            Component tokComp = sliceComponent(text, perChar, tok.start, tok.end);
            if (measurer.width(tokComp) <= maxWidthPx) {
                appendSlice(curText, curStyles, text, perChar, tok.start, tok.end);
            } else {
                appendBrokenStyledToken(lines, curText, curStyles, text, perChar, tok.start, tok.end, maxWidthPx, measurer);
            }
        }
        trimTrailingSpaces(curText, curStyles);
        if (curText.length() > 0 || lines.isEmpty()) {
            lines.add(buildComponentFromList(curText, curStyles));
        }
        return lines;
    }

    /** 纯文本换行包装（供离线单测直接调用）。 */
    static List<String> wrapText(String text, int maxWidthPx, WidthMeasurer measurer) {
        if (text == null || text.isEmpty()) {
            return List.of("");
        }
        Style[] plain = new Style[text.length()];
        Arrays.fill(plain, Style.EMPTY.withFont(DEFAULT_FONT));
        List<Component> comps = wrapStyledText(text, plain, maxWidthPx, c -> measurer.width(c.getString()));
        List<String> out = new ArrayList<>(comps.size());
        for (Component c : comps) {
            out.add(c.getString());
        }
        return out;
    }

    private record WrapToken(int start, int end, boolean space) {
    }

    private static List<WrapToken> tokenizeForWrap(String text) {
        List<WrapToken> out = new ArrayList<>();
        int i = 0;
        int n = text.length();
        while (i < n) {
            int cp = text.codePointAt(i);
            if (Character.isWhitespace(cp)) {
                int start = i;
                while (i < n && Character.isWhitespace(text.codePointAt(i))) {
                    i += Character.charCount(text.codePointAt(i));
                }
                out.add(new WrapToken(start, i, true));
                continue;
            }
            if (isAsciiTokenChar(cp)) {
                int start = i;
                while (i < n && isAsciiTokenChar(text.codePointAt(i))) {
                    i++;
                }
                out.add(new WrapToken(start, i, false));
                continue;
            }
            int next = i + Character.charCount(cp);
            out.add(new WrapToken(i, next, false));
            i = next;
        }
        return out;
    }

    private static Component sliceComponent(String text, Style[] perChar, int start, int end) {
        Style[] sub = Arrays.copyOfRange(perChar, start, end);
        return buildComponentFromStyles(text.substring(start, end), sub);
    }

    private static void appendSlice(StringBuilder dstText, List<Style> dstStyles,
                                    String src, Style[] perChar, int start, int end) {
        for (int i = start; i < end; i++) {
            dstText.append(src.charAt(i));
            dstStyles.add(perChar[i]);
        }
    }

    private static void truncateTo(StringBuilder dstText, List<Style> dstStyles, int newLen) {
        dstText.setLength(newLen);
        while (dstStyles.size() > newLen) {
            dstStyles.remove(dstStyles.size() - 1);
        }
    }

    private static void appendBrokenStyledToken(List<Component> lines, StringBuilder curText, List<Style> curStyles,
                                                String src, Style[] perChar, int start, int end,
                                                int maxWidthPx, ComponentWidthMeasurer measurer) {
        int i = start;
        while (i < end) {
            int next = i + Character.charCount(src.codePointAt(i));
            int prevLen = curText.length();
            appendSlice(curText, curStyles, src, perChar, i, next);
            if (prevLen > 0 && measurer.width(buildComponentFromList(curText, curStyles)) > maxWidthPx) {
                truncateTo(curText, curStyles, prevLen);
                trimTrailingSpaces(curText, curStyles);
                lines.add(buildComponentFromList(curText, curStyles));
                curText.setLength(0);
                curStyles.clear();
                appendSlice(curText, curStyles, src, perChar, i, next);
            }
            i = next;
        }
    }

    private static void trimTrailingSpaces(StringBuilder text, List<Style> styles) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == ' ') {
            end--;
        }
        truncateTo(text, styles, end);
    }

    private static boolean isAsciiTokenChar(int cp) {
        return cp > 0x20 && cp <= 0x7E;
    }

    private static boolean isLeadingAttachPunct(String text, int start, int end) {
        return end - start == 1 && LEADING_ATTACH_PUNCT.indexOf(text.charAt(start)) >= 0;
    }

    private static boolean isInvisibleSpace(FontDescription font, int cp, GlyphMetrics metrics) {
        if (cp == ' ' || cp == '\u00A0' || cp == ZERO_WIDTH_NON_JOINER || cp == OR_NEG_ONE
                || (cp >= SPACE_GLYPH_MIN && cp <= SPACE_GLYPH_MAX)) {
            return true;
        }
        return metrics.isEmpty(font, cp);
    }

    private static boolean isAsciiSheetSymbol(int cp) {
        if (cp >= 0x2500 && cp <= 0x259F) {
            return true;
        }
        return switch (cp) {
            case 0x00A3, 0x0192, 0x00AA, 0x00BA, 0x00AC, 0x00AB, 0x00BB,
                    0x2205, 0x2208, 0x2261, 0x00B1, 0x2265, 0x2264,
                    0x2320, 0x2321, 0x00F7, 0x2248, 0x00B0, 0x2219,
                    0x221A, 0x207F, 0x00B2, 0x25A0 -> true;
            default -> false;
        };
    }

    private static boolean sameColor(TextColor a, TextColor b) {
        if (a == b) {
            return true;
        }
        return a != null && b != null && a.getValue() == b.getValue();
    }

    private static int rgbOf(TextColor c) {
        return c == null ? DEFAULT_TITLE_RGB : c.getValue();
    }

    private static int colorDistance(TextColor a, TextColor b) {
        int c0 = rgbOf(a);
        int c1 = rgbOf(b);
        return Math.abs(((c0 >> 16) & 0xFF) - ((c1 >> 16) & 0xFF))
                + Math.abs(((c0 >> 8) & 0xFF) - ((c1 >> 8) & 0xFF))
                + Math.abs((c0 & 0xFF) - (c1 & 0xFF));
    }

    // ---- 数据模型 ----

    enum FontRole {
        MENU_HUD,
        JOURNAL_BODY,
        LABEL
    }

    record FontSpec(FontRole role, String baseKey, boolean centered, boolean shadowFont, boolean skipSingleWord) {
    }

    record RunStyle(
            TextColor color,
            boolean bold,
            boolean italic,
            boolean underlined,
            boolean strikethrough,
            boolean obfuscated,
            Integer shadowColor) {
        Style toMinecraftStyle() {
            Style st = Style.EMPTY
                    .withFont(DEFAULT_FONT)
                    .withBold(bold)
                    .withItalic(italic)
                    .withUnderlined(underlined)
                    .withStrikethrough(strikethrough)
                    .withObfuscated(obfuscated);
            if (color != null) {
                st = st.withColor(color);
            }
            if (shadowColor != null) {
                st = st.withShadowColor(shadowColor);
            }
            return st;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof RunStyle other)) {
                return false;
            }
            return bold == other.bold
                    && italic == other.italic
                    && underlined == other.underlined
                    && strikethrough == other.strikethrough
                    && obfuscated == other.obfuscated
                    && sameColor(color, other.color)
                    && Objects.equals(shadowColor, other.shadowColor);
        }

        @Override
        public int hashCode() {
            int rgb = color == null ? -1 : color.getValue();
            return Objects.hash(rgb, bold, italic, underlined, strikethrough, obfuscated, shadowColor);
        }
    }

    record InlineSpan(String text, RunStyle style) {
    }

    private record LabelGroupKey(String baseKey, boolean shadowFont, int roundedY) {
    }

    private static final class LabelBucket {
        final FontSpec spec;
        final List<RawGlyph> glyphs = new ArrayList<>();

        LabelBucket(FontSpec spec) {
            this.spec = spec;
        }
    }

    @FunctionalInterface
    interface WidthMeasurer {
        int width(String text);
    }

    @FunctionalInterface
    interface ComponentWidthMeasurer {
        int width(Component component);
    }

    interface GlyphMetrics {
        float rawAdvance(FontDescription font, int codePoint, boolean bold);

        boolean isEmpty(FontDescription font, int codePoint);

        float glyphTop(FontDescription font, int codePoint);

        float glyphBottom(FontDescription font, int codePoint);

        default float glyphWidth(FontDescription font, int codePoint) {
            return 0.0f;
        }

        default boolean isMissing(FontDescription font, int codePoint) {
            return false;
        }

        default boolean isDefaultMissing(int codePoint) {
            return false;
        }

        float defaultAdvance(int codePoint, boolean bold);
    }

    private record TileRect(int slot, float left, float top, float right, float bottom, int width, boolean isRow, int rgb) {
    }

    record OverlayRect(int slot, float left, float top, float right, float bottom) {
    }

    private static final class BoxCluster {
        float left = Float.POSITIVE_INFINITY;
        float top = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY;
        float bottom = Float.NEGATIVE_INFINITY;
        int lastSlot = -1;
        int bestFillArea = -1;
        int fillRgb = DEFAULT_FILL_RGB;
        boolean hasRowBorder;
        int bestBorderWidth = -1;
        int borderRgb = DEFAULT_BORDER_RGB;
        boolean hasSideBorder;
        int sideBorderRgb = DEFAULT_BORDER_RGB;

        void add(TileRect t) {
            if (t.slot > lastSlot) {
                lastSlot = t.slot;
            }
            if (t.left < left) {
                left = t.left;
            }
            if (t.top < top) {
                top = t.top;
            }
            if (t.right > right) {
                right = t.right;
            }
            if (t.bottom > bottom) {
                bottom = t.bottom;
            }
            if (t.isRow) {
                if (!hasRowBorder || t.width > bestBorderWidth) {
                    hasRowBorder = true;
                    bestBorderWidth = t.width;
                    borderRgb = t.rgb;
                }
            } else if (t.width >= 2) {
                int area = t.width * Math.max(1, Math.round(t.bottom - t.top));
                // >= 优先取后绘制（覆盖在内层）的底色瓦片，避免外框底板颜色盖过内层底色
                if (area >= bestFillArea) {
                    bestFillArea = area;
                    fillRgb = t.rgb;
                }
            } else {
                hasSideBorder = true;
                sideBorderRgb = t.rgb;
            }
        }

        int fillRgb() {
            return fillRgb;
        }

        int borderRgb() {
            return hasRowBorder ? borderRgb : (hasSideBorder ? sideBorderRgb : DEFAULT_BORDER_RGB);
        }
    }

    private record RawGlyph(
            int slot,
            int cp,
            float x,
            float y,
            float w,
            TextColor color,
            boolean bold,
            boolean italic,
            boolean underlined,
            boolean strikethrough,
            boolean obfuscated,
            Integer shadowColor,
            boolean spaceBefore,
            boolean missingGlyph) {
    }

    private static final class MergedGlyph {
        final int cp;
        final float x;
        final float y;
        float w;
        final TextColor color;
        boolean bold;
        final boolean italic;
        final boolean underlined;
        final boolean strikethrough;
        final boolean obfuscated;
        final Integer shadowColor;
        final boolean spaceBefore;
        boolean missingGlyph;
        final List<Integer> slots = new ArrayList<>(2);

        MergedGlyph(RawGlyph g) {
            this.cp = g.cp;
            this.x = g.x;
            this.y = g.y;
            this.w = g.w;
            this.color = g.color;
            this.bold = g.bold;
            this.italic = g.italic;
            this.underlined = g.underlined;
            this.strikethrough = g.strikethrough;
            this.obfuscated = g.obfuscated;
            this.shadowColor = g.shadowColor;
            this.spaceBefore = g.spaceBefore;
            this.missingGlyph = g.missingGlyph;
            this.slots.add(g.slot);
        }

        void addSlot(int s) {
            this.slots.add(s);
        }

        RunStyle toRunStyle() {
            return new RunStyle(color, bold, italic, underlined, strikethrough, obfuscated, shadowColor);
        }
    }

    private record RawIcon(float x, float y, float w) {
    }

    private record LineSegment(
            String text,
            float minX,
            float y,
            float width,
            float firstWordWidth,
            RunStyle baseStyle,
            TextColor firstColor,
            boolean uniformColor,
            Set<Integer> colorsPresent,
            int[] gradientRgb,
            List<InlineSpan> spans,
            boolean hasShadow,
            boolean hasMissingGlyph,
            boolean isolated,
            float maxRightX,
            int[] slots) {
    }

    record ShadowCopy(int dx, int dy, TextColor color, int[] slots) {
    }

    record MenuLabel(
            String baseKey,
            boolean shadowOnly,
            boolean centered,
            boolean skipSingleWord,
            int firstSlot,
            String text,
            float minX,
            float y,
            float width,
            float minLeftX,
            float maxRightX,
            RunStyle baseStyle,
            int[] gradientRgb,
            List<InlineSpan> highlights,
            boolean hasShadow,
            boolean hasMissingGlyph,
            int[] slots,
            List<ShadowCopy> shadows) {
        TextColor color() {
            return baseStyle.color;
        }
    }

    record NoteParagraph(
            String text,
            List<String> origLines,
            float startX,
            float startY,
            float lastLineY,
            int origLineCount,
            int lineStepY,
            int maxWidthPx,
            RunStyle baseStyle,
            int[] gradientRgb,
            List<InlineSpan> highlights,
            boolean hasShadow,
            boolean hasMissingGlyph,
            int[] slots) {
        TextColor color() {
            return baseStyle.color;
        }
    }

    record NoteBox(
            float left,
            float top,
            float right,
            float bottom,
            int fillRgb,
            int borderRgb,
            int lastTileSlot,
            boolean hasIcons,
            boolean hasMultiColumn,
            List<NoteParagraph> paragraphs) {
    }

    record ParsedMenuNotes(
            List<NoteBox> boxes,
            List<NoteParagraph> journalParagraphs,
            List<MenuLabel> labels,
            List<OverlayRect> overlays) {
        boolean isEmpty() {
            return boxes.isEmpty() && journalParagraphs.isEmpty() && labels.isEmpty();
        }
    }

    private record ResolvedPara(NoteParagraph para, boolean translated, List<Component> lines) {
    }

    private record BoxExtension(int left, int right, int oldBottom, int newBottom, int fillRgb, int borderRgb,
                                int drawBeforeSlot) {
    }

    private record DrawLine(FormattedCharSequence seq, int x, int y, boolean shadow, int drawBeforeSlot) {
    }

    private static final class LiveGlyphMetrics implements GlyphMetrics {
        private final Font.Provider provider;
        private final GlyphSource defaultSource;
        private final Map<FontDescription, GlyphSource> sources = new HashMap<>();

        private LiveGlyphMetrics(Font.Provider provider) {
            this.provider = provider;
            this.defaultSource = provider.glyphs(DEFAULT_FONT);
        }

        private GlyphSource source(FontDescription font) {
            FontDescription key = font == null ? DEFAULT_FONT : font;
            return sources.computeIfAbsent(key, provider::glyphs);
        }

        @Override
        public float rawAdvance(FontDescription font, int codePoint, boolean bold) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            return glyph == null ? 0.0f : glyph.info().getAdvance(bold);
        }

        @Override
        public boolean isEmpty(FontDescription font, int codePoint) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            if (glyph == null) {
                return true;
            }
            if (glyph.info() == SpecialGlyphs.MISSING) {
                return false;
            }
            return glyph.createGlyph(0.0f, 0.0f, -1, 0, Style.EMPTY, 0.0f, 0.0f) == null;
        }

        @Override
        public float glyphTop(FontDescription font, int codePoint) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            if (glyph == null) {
                return 0.0f;
            }
            TextRenderable.Styled r = glyph.createGlyph(0.0f, 0.0f, -1, 0, Style.EMPTY, 0.0f, 0.0f);
            return r == null ? 0.0f : r.top();
        }

        @Override
        public float glyphBottom(FontDescription font, int codePoint) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            if (glyph == null) {
                return 0.0f;
            }
            TextRenderable.Styled r = glyph.createGlyph(0.0f, 0.0f, -1, 0, Style.EMPTY, 0.0f, 0.0f);
            return r == null ? 0.0f : r.bottom();
        }

        @Override
        public float glyphWidth(FontDescription font, int codePoint) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            if (glyph == null) {
                return 0.0f;
            }
            TextRenderable.Styled r = glyph.createGlyph(0.0f, 0.0f, -1, 0, Style.EMPTY, 0.0f, 0.0f);
            return r == null ? 0.0f : (r.right() - r.left());
        }

        @Override
        public boolean isMissing(FontDescription font, int codePoint) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            return glyph != null && glyph.info() == SpecialGlyphs.MISSING;
        }

        @Override
        public boolean isDefaultMissing(int codePoint) {
            BakedGlyph glyph = defaultSource == null ? null : defaultSource.getGlyph(codePoint);
            return glyph == null || glyph.info() == SpecialGlyphs.MISSING;
        }

        @Override
        public float defaultAdvance(int codePoint, boolean bold) {
            BakedGlyph glyph = defaultSource == null ? null : defaultSource.getGlyph(codePoint);
            if (glyph == null || glyph.info() == SpecialGlyphs.MISSING) {
                return 6.0f;
            }
            return glyph.info().getAdvance(bold);
        }
    }
}
