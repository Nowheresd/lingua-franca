package com.linguafranca;

import com.linguafranca.core.Normalizer;
import com.linguafranca.dialogue.DialogueFonts;
import com.linguafranca.dialogue.WynnDialogueFontFallback;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;

/**
 * 翻译屏幕中央大标题与副标题（{@code Hud.extractTitle}）：
 * <ul>
 *   <li>瞬时替换：仅在 {@code extractTitle} 绘制期间替换，绘制完毕立即恢复原字段，绝不影响 Wynntils 等模组对标题包的解析；</li>
 *   <li>Wynncraft 阵亡横幅（{@code minecraft:screen/static} 的 {@code \uE003}，即红骷髅 + 位图字 YOU DIED + 分割线）：
 *       按原坐标与淡入淡出透明度重绘同款像素红骷髅、加粗「你已阵亡」及红色分割线；</li>
 *   <li>阵亡副标题（如 {@code NAOHUAH'S NONSENSE WAS ENDED BY ZOMBIE}）及各类副本/任务/跑图/领地横幅：
 *       保留 {@code language/five} / {@code language/wynncraft} 等原字体与行内颜色（CJK 经 {@link WynnDialogueFontFallback} 透明回退），
 *       同时自动跳过 {@link BlockTooltipOverlay}、屏幕过渡/闪屏图与含负间距定位的多层画布。</li>
 * </ul>
 */
public final class TitleOverlay {
    private static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));
    private static final String SCREEN_STATIC_PATH = "screen/static";
    private static final char DEATH_BANNER_GLYPH = '\uE003';
    private static final int DEFAULT_DEATH_RED = 0xFF3E3E;
    private static final String[] DEATH_TITLE_CHARS = {"你", "已", "阵", "亡"};

    private static final int MIN_POSITIONING_GLYPH = 0xC0001;
    private static final int POSITIONING_GLYPH_BASE = 0xD0000;
    private static final int MAX_POSITIONING_GLYPH = 0xDFFFF;

    /**
     * 与 Wynncraft {@code screen/static/death.png} (80x64, ascent=24) 完全一致的像素矩形：
     * 每项为 {x1, y1, x2, y2}（半开区间，位于 4x 标题坐标系，中心 x=0，图顶 y=-27）。
     */
    private static final int[][] DEATH_SKULL_AND_DIVIDER_RECTS = {
            // 10x10 像素骷髅（rows 0..9 -> y = -27..-18）
            {-2, -27, 2, -26},
            {-4, -26, 4, -25},
            {-5, -25, 5, -23},
            {-5, -23, -3, -22}, {-1, -23, 1, -22}, {3, -23, 5, -22},
            {-5, -22, -4, -21}, {-1, -22, 1, -21}, {4, -22, 5, -21},
            {-5, -21, -3, -20}, {-1, -21, 1, -20}, {3, -21, 5, -20},
            {-4, -20, -1, -19}, {1, -20, 4, -19},
            {-3, -19, 3, -18},
            {-3, -18, -2, -17}, {-1, -18, 1, -17}, {2, -18, 3, -17},
            // +---.---+ 水平分割线（rows 24..26 -> y = -3..-1）
            {-39, -3, -38, -2}, {38, -3, 39, -2},
            {-40, -2, -38, -1}, {-37, -2, -2, -1}, {-1, -2, 1, -1}, {2, -2, 37, -1}, {38, -2, 40, -1},
            {-39, -1, -38, 0}, {-1, -1, 1, 0}, {38, -1, 39, 0}
    };

    private static final ThreadLocal<Integer> TITLE_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> RENDERING_DEPTH = ThreadLocal.withInitial(() -> 0);

    private static volatile Component lastRawTitle;
    private static volatile String lastTitleZh;
    private static volatile Component lastBuiltTitle;

    private static volatile Component lastRawSub;
    private static volatile String lastSubZh;
    private static volatile Component lastBuiltSub;

    private TitleOverlay() {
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

    public static boolean enabled() {
        LinguaConfig cfg = TextTranslator.configRef();
        return cfg != null && cfg.enabled && !cfg.compatSafeMode
                && cfg.translateBossBar && !TextTranslator.autoTranslationSuppressed();
    }

    /** 是否为 Wynncraft 阵亡大标题图（{@code minecraft:screen/static} 的 {@code \uE003}）。 */
    public static boolean isWynnDeathTitle(Component title) {
        return extractDeathTitleColor(title) != null;
    }

    /**
     * 在 {@code Hud.extractTitle} 绘制主标题（ordinal=0，4x 缩放）时接管 Wynncraft 阵亡横幅，
     * 重绘同款红骷髅 + 加粗「你已阵亡」 + 红色分割线，保留淡入淡出透明度与原配色。
     */
    public static boolean tryRenderDeathTitle(GuiGraphicsExtractor gfx, Font font, Component text, int color) {
        if (TITLE_DEPTH.get() <= 0 || RENDERING_DEPTH.get() > 0) {
            return false;
        }
        if (gfx == null || font == null || text == null || !enabled()) {
            return false;
        }
        Integer rgbObj = extractDeathTitleColor(text);
        if (rgbObj == null) {
            return false;
        }
        int alpha = (color >>> 24) & 0xFF;
        if (alpha < 4) {
            return true;
        }
        int rgb = rgbObj;
        int mainArgb = (alpha << 24) | rgb;
        int shadowRgb = (((rgb >> 16) & 0xFF) >> 2) << 16
                | (((rgb >> 8) & 0xFF) >> 2) << 8
                | ((rgb & 0xFF) >> 2);
        int shadowArgb = (alpha << 24) | shadowRgb;
        int whiteWithAlpha = (alpha << 24) | 0x00FFFFFF;

        RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
        try {
            // 1. 像素阴影层（右下偏移 1px）+ 主色层（骷髅与分割线）
            for (int[] rect : DEATH_SKULL_AND_DIVIDER_RECTS) {
                gfx.fill(rect[0] + 1, rect[1] + 1, rect[2] + 1, rect[3] + 1, shadowArgb);
            }
            for (int[] rect : DEATH_SKULL_AND_DIVIDER_RECTS) {
                gfx.fill(rect[0], rect[1], rect[2], rect[3], mainArgb);
            }
            // 2. 中间加粗「你已阵亡」（带原版阴影与 1px 字距，居中嵌在骷髅与分割线之间）
            Style titleStyle = Style.EMPTY
                    .withFont(DEFAULT_FONT)
                    .withBold(true)
                    .withColor(TextColor.fromRgb(rgb));
            Component[] glyphs = new Component[DEATH_TITLE_CHARS.length];
            int[] widths = new int[DEATH_TITLE_CHARS.length];
            int gap = 1;
            int totalW = gap * (DEATH_TITLE_CHARS.length - 1);
            for (int i = 0; i < DEATH_TITLE_CHARS.length; i++) {
                glyphs[i] = Component.literal(DEATH_TITLE_CHARS[i]).setStyle(titleStyle);
                widths[i] = font.width(glyphs[i]);
                totalW += widths[i];
            }
            int drawX = -totalW / 2;
            int drawY = -13;
            for (int i = 0; i < glyphs.length; i++) {
                gfx.text(font, glyphs[i], drawX, drawY, whiteWithAlpha, true);
                drawX += widths[i] + gap;
            }
        } finally {
            int cur = RENDERING_DEPTH.get();
            RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
        }
        return true;
    }

    /** 翻译屏幕中央大标题组件（自动跳过阵亡位图与非文本自定义画布）。 */
    public static Component translateTitleComponent(Component title) {
        if (title == null || !enabled() || isWynnDeathTitle(title)) {
            return title;
        }
        return translateCached(title, true);
    }

    /** 翻译屏幕中央副标题组件（自动跳过 Origin Realms 方块提示框与非文本自定义画布）。 */
    public static Component translateSubtitleComponent(Component subtitle) {
        if (subtitle == null || !enabled() || BlockTooltipOverlay.containsTooltipFont(subtitle)) {
            return subtitle;
        }
        return translateCached(subtitle, false);
    }

    private static Component translateCached(Component input, boolean isTitle) {
        StringBuilder sig = new StringBuilder();
        Component out = translateBannerComponent(
                input,
                text -> {
                    String zh = TextTranslator.translateHudSegment(text);
                    if (zh != null && !zh.isBlank()) {
                        sig.append(zh).append('\u0000');
                    }
                    return zh;
                },
                TextTranslator::lookupLocalOnly
        );
        if (out == input) {
            return input;
        }
        String builtKey = sig.toString();
        if (isTitle) {
            if (input == lastRawTitle && builtKey.equals(lastTitleZh) && lastBuiltTitle != null) {
                return lastBuiltTitle;
            }
            lastRawTitle = input;
            lastTitleZh = builtKey;
            lastBuiltTitle = out;
        } else {
            if (input == lastRawSub && builtKey.equals(lastSubZh) && lastBuiltSub != null) {
                return lastBuiltSub;
            }
            lastRawSub = input;
            lastSubZh = builtKey;
            lastBuiltSub = out;
        }
        return out;
    }

    /** 若组件仅包含 Wynncraft 阵亡位图 {@code \uE003}（及空白/不可见占位），返回其 RGB 配色；否则返回 {@code null}。 */
    static Integer extractDeathTitleColor(Component title) {
        if (title == null) {
            return null;
        }
        boolean[] sawDeathGlyph = {false};
        boolean[] invalid = {false};
        int[] colorRgb = {DEFAULT_DEATH_RED};
        boolean[] hasExplicitColor = {false};

        title.visitUnbounded((style, part) -> {
            if (part == null || part.isEmpty()) {
                return Optional.empty();
            }
            Style st = style == null ? Style.EMPTY : style;
            String fontPath = fontPathOf(st.getFont());
            boolean isScreenStatic = SCREEN_STATIC_PATH.equals(fontPath);
            for (int off = 0; off < part.length();) {
                int cp = part.codePointAt(off);
                off += Character.charCount(cp);
                if (cp == DEATH_BANNER_GLYPH && isScreenStatic) {
                    sawDeathGlyph[0] = true;
                    if (!hasExplicitColor[0] && st.getColor() != null) {
                        int rgb = st.getColor().getValue() & 0xFFFFFF;
                        if (rgb != 0xFFFFFF) {
                            colorRgb[0] = rgb;
                            hasExplicitColor[0] = true;
                        }
                    }
                } else if (Character.isWhitespace(cp) || cp == 0x200B || cp == 0x200C || cp == 0xFEFF
                        || (cp >= MIN_POSITIONING_GLYPH && cp <= MAX_POSITIONING_GLYPH)
                        || (isScreenStatic && cp == 0xE000)) {
                    // 空白/零宽/定位占位允许存在
                } else {
                    invalid[0] = true;
                    return Optional.of(Boolean.TRUE);
                }
            }
            return Optional.empty();
        }, Style.EMPTY);

        return (sawDeathGlyph[0] && !invalid[0]) ? colorRgb[0] : null;
    }

    /**
     * 核心横幅翻译（包级可见，供离线单测直接验证）：
     * <ul>
     *   <li>保留前导/尾随图标字形与原字体（含 {@code language/five}、{@code language/wynncraft} 等）；</li>
     *   <li>遇到负间距定位字形、{@code screen/static}、{@code hud/...} 或方块提示框字体立即原样放行；</li>
     *   <li>支持行内多色高亮映射（如 {@code §7Time Elapsed: §e01:23}、{@code §cNAOHUAH§7'S ... BY §cZOMBIE}）。</li>
     * </ul>
     */
    static Component translateBannerComponent(
            Component input,
            Function<String, String> translator,
            Function<String, String> localLookup
    ) {
        if (input == null || translator == null) {
            return input;
        }
        if (DialogueFonts.hasDialogueFont(input) || BlockTooltipOverlay.containsTooltipFont(input)) {
            return input;
        }
        List<BannerPiece> pieces = new ArrayList<>();
        boolean[] abort = {false};

        input.visitUnbounded((style, part) -> {
            if (part == null || part.isEmpty()) {
                return Optional.empty();
            }
            Style st = style == null ? Style.EMPTY : style;
            if (isUnsafeBannerFont(st.getFont())) {
                abort[0] = true;
                return Optional.of(Boolean.TRUE);
            }
            if (part.indexOf('\u00a7') >= 0) {
                appendLegacyPieces(pieces, st, part, abort);
            } else {
                appendRawPieces(pieces, st, part, abort);
            }
            return abort[0] ? Optional.of(Boolean.TRUE) : Optional.empty();
        }, Style.EMPTY);

        if (abort[0] || pieces.isEmpty()) {
            return input;
        }

        boolean changed = false;
        MutableComponent out = Component.empty();
        int i = 0;
        while (i < pieces.size()) {
            BannerPiece p = pieces.get(i);
            if (!p.readable) {
                out.append(Component.literal(p.text).setStyle(p.style));
                i++;
                continue;
            }
            int start = i;
            StringBuilder rawBuf = new StringBuilder();
            while (i < pieces.size() && pieces.get(i).readable) {
                rawBuf.append(pieces.get(i).text);
                i++;
            }
            List<BannerPiece> group = pieces.subList(start, i);
            String full = rawBuf.toString();
            int leadEnd = 0;
            while (leadEnd < full.length() && Character.isWhitespace(full.charAt(leadEnd))) {
                leadEnd++;
            }
            int tailStart = full.length();
            while (tailStart > leadEnd && Character.isWhitespace(full.charAt(tailStart - 1))) {
                tailStart--;
            }
            String core = full.substring(leadEnd, tailStart);
            String zh = shouldTranslateBannerText(core) ? translator.apply(core) : null;
            if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(core)) {
                for (BannerPiece gp : group) {
                    out.append(Component.literal(gp.text).setStyle(gp.style));
                }
                continue;
            }
            changed = true;
            String lead = full.substring(0, leadEnd);
            String tail = full.substring(tailStart);
            Style baseStyle = dominantStyle(group);
            if (!lead.isEmpty()) {
                out.append(Component.literal(lead).setStyle(baseStyle));
            }
            out.append(buildStyledSegment(zh, baseStyle, group, localLookup));
            if (!tail.isEmpty()) {
                out.append(Component.literal(tail).setStyle(baseStyle));
            }
        }
        return changed ? out : input;
    }

    private static void appendLegacyPieces(List<BannerPiece> out, Style baseStyle, String part, boolean[] abort) {
        Style cur = baseStyle == null ? Style.EMPTY : baseStyle;
        StringBuilder seg = new StringBuilder();
        int n = part.length();
        for (int i = 0; i < n;) {
            char c = part.charAt(i);
            if (c == '\u00a7' && i + 1 < n) {
                char code = Character.toLowerCase(part.charAt(i + 1));
                if (code == 'x' && i + 13 < n) {
                    StringBuilder hex = new StringBuilder(6);
                    for (int k = i + 2; k < i + 14 && hex.length() < 6; k++) {
                        char h = part.charAt(k);
                        if (h != '\u00a7' && h != 'x' && h != 'X') {
                            hex.append(h);
                        }
                    }
                    if (hex.length() == 6) {
                        try {
                            int rgb = Integer.parseInt(hex.toString(), 16);
                            if (!seg.isEmpty()) {
                                appendRawPieces(out, cur, seg.toString(), abort);
                                seg.setLength(0);
                                if (abort[0]) {
                                    return;
                                }
                            }
                            cur = cur.withColor(TextColor.fromRgb(rgb))
                                    .withBold(false).withItalic(false).withUnderlined(false)
                                    .withStrikethrough(false).withObfuscated(false);
                            i += 14;
                            continue;
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                ChatFormatting fmt = ChatFormatting.getByCode(code);
                if (fmt != null) {
                    if (!seg.isEmpty()) {
                        appendRawPieces(out, cur, seg.toString(), abort);
                        seg.setLength(0);
                        if (abort[0]) {
                            return;
                        }
                    }
                    if (fmt == ChatFormatting.RESET) {
                        cur = baseStyle == null ? Style.EMPTY : baseStyle;
                    } else if (fmt == ChatFormatting.BOLD || fmt == ChatFormatting.ITALIC
                            || fmt == ChatFormatting.UNDERLINE || fmt == ChatFormatting.STRIKETHROUGH
                            || fmt == ChatFormatting.OBFUSCATED) {
                        cur = cur.applyLegacyFormat(fmt);
                    } else {
                        cur = cur.withColor(fmt)
                                .withBold(false).withItalic(false).withUnderlined(false)
                                .withStrikethrough(false).withObfuscated(false);
                    }
                    i += 2;
                    continue;
                }
            }
            seg.append(c);
            i++;
        }
        if (!seg.isEmpty()) {
            appendRawPieces(out, cur, seg.toString(), abort);
        }
    }

    private static void appendRawPieces(List<BannerPiece> out, Style style, String part, boolean[] abort) {
        boolean fontAllowedForText = isAllowedTextFont(style.getFont());
        StringBuilder run = new StringBuilder();
        Boolean readable = null;
        for (int off = 0; off < part.length();) {
            int cp = part.codePointAt(off);
            off += Character.charCount(cp);
            if (cp == '\n' || cp == '\r') {
                if (!run.isEmpty()) {
                    out.add(new BannerPiece(run.toString(), style, Boolean.TRUE.equals(readable)));
                    run.setLength(0);
                    readable = null;
                }
                out.add(new BannerPiece(String.valueOf((char) cp), style, false));
                continue;
            }
            // 大幅负间距回退（<-4px）说明该标题是坐标拼图画布，绝不改宽；-1..-4px 属于图标拼缝字距，原样保留
            if (cp >= MIN_POSITIONING_GLYPH && cp < POSITIONING_GLYPH_BASE - 4) {
                abort[0] = true;
                return;
            }
            boolean isGraphic = cp > Character.MAX_VALUE
                    || (cp >= 0xE000 && cp <= 0xF8FF)
                    || cp == 0x200B || cp == 0x200C || cp == 0x200D || cp == 0xFEFF;
            if (!isGraphic && !Character.isWhitespace(cp) && !fontAllowedForText) {
                abort[0] = true;
                return;
            }
            boolean nextReadable = !isGraphic && fontAllowedForText;
            if (readable != null && readable != nextReadable) {
                out.add(new BannerPiece(run.toString(), style, readable));
                run.setLength(0);
            }
            run.appendCodePoint(cp);
            readable = nextReadable;
        }
        if (!run.isEmpty()) {
            out.add(new BannerPiece(run.toString(), style, Boolean.TRUE.equals(readable)));
        }
    }

    private static boolean isUnsafeBannerFont(FontDescription font) {
        if (!(font instanceof FontDescription.Resource res)) {
            return false;
        }
        Identifier id = res.id();
        if (id == null) {
            return false;
        }
        String path = id.getPath();
        return path.startsWith("screen/")
                || path.startsWith("hud/")
                || "overlay".equals(path);
    }

    private static boolean isAllowedTextFont(FontDescription font) {
        if (font == null || font.equals(FontDescription.DEFAULT)) {
            return true;
        }
        if (!(font instanceof FontDescription.Resource res)) {
            return false;
        }
        Identifier id = res.id();
        if (id == null) {
            return true;
        }
        if (!"minecraft".equals(id.getNamespace())) {
            return false;
        }
        String path = id.getPath();
        return path.isEmpty()
                || "default".equals(path)
                || "uniform".equals(path)
                || WynnDialogueFontFallback.isWynnTextFontPath(path);
    }

    private static String fontPathOf(FontDescription font) {
        if (font instanceof FontDescription.Resource res && res.id() != null) {
            return res.id().getPath();
        }
        return "";
    }

    private static boolean shouldTranslateBannerText(String core) {
        if (core == null || core.length() < 3 || Normalizer.isMostlyCjk(core)) {
            return false;
        }
        if (TextTranslator.looksLikeCommandOrUrl(core)) {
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

    private static Style dominantStyle(List<BannerPiece> group) {
        Map<Style, Integer> counts = new LinkedHashMap<>();
        Style best = group.getFirst().style;
        int bestCount = -1;
        for (BannerPiece p : group) {
            int n = countNonWhitespace(p.text);
            if (n <= 0) {
                continue;
            }
            Style key = visualKey(p.style);
            int total = counts.merge(key, n, Integer::sum);
            if (total > bestCount) {
                bestCount = total;
                best = p.style;
            }
        }
        return best;
    }

    private static int countNonWhitespace(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i))) {
                n++;
            }
        }
        return n;
    }

    private static Component buildStyledSegment(
            String zh,
            Style baseStyle,
            List<BannerPiece> group,
            Function<String, String> localLookup
    ) {
        Style safeBase = baseStyle == null ? Style.EMPTY : baseStyle;
        if (zh == null || zh.isEmpty() || group.size() <= 1) {
            return Component.literal(zh == null ? "" : zh).setStyle(safeBase);
        }
        Style[] perChar = new Style[zh.length()];
        Arrays.fill(perChar, safeBase);
        String zhLower = zh.toLowerCase(Locale.ROOT);
        int searchFrom = 0;
        for (BannerPiece p : group) {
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
                Style hi = p.style;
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

    private record BannerPiece(String text, Style style, boolean readable) {
    }
}
