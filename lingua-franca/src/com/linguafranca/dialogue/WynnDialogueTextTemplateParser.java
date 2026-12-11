package com.linguafranca.dialogue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;

public final class WynnDialogueTextTemplateParser {
    private static final String NAMEPLATE_PATH = "hud/dialogue/text/nameplate";
    private static final String CONTROL_PATH = "hud/dialogue/text/control";
    private static final String OVERLAY_CONTROL_PATH = "hud/overlay/control";
    private static final String PORTRAIT_PATH = "hud/dialogue/portrait";
    private static final String BODY_PREFIX = "hud/dialogue/text/wynncraft/body_";
    private static final String CHOICE_ROOT = "hud/dialogue/text/wynncraft/choice";

    private WynnDialogueTextTemplateParser() {
    }

    public static WynnDialogueTextTemplate parse(Component text) {
        if (text == null) {
            return null;
        }

        List<WynnDialogueTextTemplate.TemplateToken> tokens = new ArrayList<>();
        boolean[] hasPortrait = {false};
        text.visitUnbounded((style, part) -> {
            appendTokens(tokens, style, part, hasPortrait);
            return Optional.empty();
        }, Style.EMPTY);

        assignControlSlotIndices(tokens);

        WynnDialogueTextTemplate.NameplateSlot nameplate = aggregateNameplate(tokens);
        List<WynnDialogueTextTemplate.BodyLineSlot> bodyLines = aggregateBodyLines(tokens);
        List<WynnDialogueTextTemplate.StyledSpan> bodySpans = aggregateBodySpans(tokens, bodyLines);
        Style baseBodyStyle = computeBaseBodyStyle(bodySpans, bodyLines);
        List<WynnDialogueTextTemplate.ChoiceSlot> choices = aggregateChoices(tokens);
        List<WynnDialogueTextTemplate.ControlSlot> controls = aggregateControls(tokens);
        if (nameplate == null && bodyLines.isEmpty() && choices.isEmpty() && controls.isEmpty()) {
            return null;
        }

        String fingerprint = fingerprint(nameplate, bodyLines, choices, controls);
        return new WynnDialogueTextTemplate(
                text, tokens, nameplate, bodyLines, bodySpans, baseBodyStyle, choices, controls, hasPortrait[0], fingerprint);
    }

    private static void appendTokens(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            Style style,
            String part,
            boolean[] hasPortrait
    ) {
        if (part == null || part.isEmpty()) {
            return;
        }
        Identifier font = resolveFont(style);
        if (font != null && PORTRAIT_PATH.equals(font.getPath())) {
            hasPortrait[0] = true;
        }
        SlotClassification classification = classify(font);
        if (classification.type() == WynnDialogueTextTemplate.SlotType.DECORATION) {
            tokens.add(new WynnDialogueTextTemplate.TemplateToken(
                    part,
                    style,
                    font,
                    classification.type(),
                    classification.index(),
                    false
            ));
            return;
        }

        if (part.indexOf('\u00a7') >= 0) {
            appendTokensWithLegacyCodes(tokens, style, part, font, classification);
            return;
        }
        appendStyledPart(tokens, style, part, font, classification);
    }

    /** 解析服务器偶尔混入文本字面量的 § 颜色/格式码（含 §x§R§R§G§G§B§B 十六进制色），绝不丢色。 */
    private static void appendTokensWithLegacyCodes(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            Style baseStyle,
            String part,
            Identifier font,
            SlotClassification classification
    ) {
        Style cur = baseStyle == null ? Style.EMPTY : baseStyle;
        StringBuilder seg = new StringBuilder();
        int n = part.length();
        for (int i = 0; i < n; ) {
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
                                appendStyledPart(tokens, cur, seg.toString(), font, classification);
                                seg.setLength(0);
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
                        appendStyledPart(tokens, cur, seg.toString(), font, classification);
                        seg.setLength(0);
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
            appendStyledPart(tokens, cur, seg.toString(), font, classification);
        }
    }

    private static void appendStyledPart(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            Style style,
            String part,
            Identifier font,
            SlotClassification classification
    ) {
        StringBuilder run = new StringBuilder();
        Boolean readable = null;
        boolean masked = WynnDialogueInlineMaskStyle.isMasked(style);
        for (int offset = 0; offset < part.length();) {
            int codePoint = part.codePointAt(offset);
            boolean nextReadable = !masked && !isDecorativeGlyph(codePoint);
            if (readable != null && readable != nextReadable) {
                addRun(tokens, run, style, font, classification, readable);
                run.setLength(0);
            }
            run.appendCodePoint(codePoint);
            readable = nextReadable;
            offset += Character.charCount(codePoint);
        }
        if (!run.isEmpty()) {
            addRun(tokens, run, style, font, classification, Boolean.TRUE.equals(readable));
        }
    }

    private static void addRun(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            StringBuilder run,
            Style style,
            Identifier font,
            SlotClassification classification,
            boolean readable
    ) {
        tokens.add(new WynnDialogueTextTemplate.TemplateToken(
                run.toString(),
                style,
                font,
                classification.type(),
                classification.index(),
                readable
        ));
    }

    private static WynnDialogueTextTemplate.NameplateSlot aggregateNameplate(
            List<WynnDialogueTextTemplate.TemplateToken> tokens
    ) {
        List<Integer> indices = tokenIndices(tokens, WynnDialogueTextTemplate.SlotType.NAMEPLATE, 0);
        if (indices.isEmpty()) {
            return null;
        }
        String text = readableText(tokens, indices);
        if (text.isEmpty()) {
            return null;
        }
        return new WynnDialogueTextTemplate.NameplateSlot(indices, text, slotStyle(tokens, indices));
    }

    /**
     * 底部控制栏常同时存在多个按键提示（如 {@code [SHIFT] to confirm   [SCROLL] to choose option}）：
     * 按图标/装饰分隔把每段提示拆成独立 {@code slotIndex}，确保每条提示各自零偏移精准替换。
     */
    private static void assignControlSlotIndices(List<WynnDialogueTextTemplate.TemplateToken> tokens) {
        int slotIdx = 0;
        boolean seenReadable = false;
        for (int i = 0; i < tokens.size(); i++) {
            WynnDialogueTextTemplate.TemplateToken tok = tokens.get(i);
            if (tok.slotType() != WynnDialogueTextTemplate.SlotType.CONTROL) {
                if (seenReadable) {
                    slotIdx++;
                    seenReadable = false;
                }
                continue;
            }
            if (tok.readable()) {
                if (tok.slotIndex() != slotIdx) {
                    tokens.set(i, new WynnDialogueTextTemplate.TemplateToken(
                            tok.text(), tok.style(), tok.font(), tok.slotType(), slotIdx, true));
                }
                if (!tok.text().isBlank()) {
                    seenReadable = true;
                }
            } else if (seenReadable && containsPuaIcon(tok.text())) {
                slotIdx++;
                seenReadable = false;
            }
        }
    }

    private static boolean containsPuaIcon(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0xE000 && c <= 0xF8FF) {
                return true;
            }
        }
        return false;
    }

    private static List<WynnDialogueTextTemplate.ControlSlot> aggregateControls(
            List<WynnDialogueTextTemplate.TemplateToken> tokens
    ) {
        TreeMap<Integer, List<Integer>> grouped = groupTokenIndices(tokens, WynnDialogueTextTemplate.SlotType.CONTROL);
        List<WynnDialogueTextTemplate.ControlSlot> slots = new ArrayList<>();
        grouped.forEach((index, indices) -> {
            String text = readableText(tokens, indices);
            if (!text.isEmpty()) {
                slots.add(new WynnDialogueTextTemplate.ControlSlot(
                        index,
                        indices,
                        text,
                        slotStyle(tokens, indices)
                ));
            }
        });
        return List.copyOf(slots);
    }

    private static List<WynnDialogueTextTemplate.BodyLineSlot> aggregateBodyLines(
            List<WynnDialogueTextTemplate.TemplateToken> tokens
    ) {
        TreeMap<Integer, List<Integer>> grouped = groupTokenIndices(tokens, WynnDialogueTextTemplate.SlotType.BODY);
        List<WynnDialogueTextTemplate.BodyLineSlot> slots = new ArrayList<>();
        grouped.forEach((index, indices) -> slots.add(new WynnDialogueTextTemplate.BodyLineSlot(
                index,
                indices,
                readableText(tokens, indices),
                slotStyle(tokens, indices)
        )));
        return List.copyOf(slots);
    }

    private static List<WynnDialogueTextTemplate.ChoiceSlot> aggregateChoices(
            List<WynnDialogueTextTemplate.TemplateToken> tokens
    ) {
        TreeMap<Integer, List<Integer>> grouped = groupTokenIndices(tokens, WynnDialogueTextTemplate.SlotType.CHOICE);
        List<WynnDialogueTextTemplate.ChoiceSlot> slots = new ArrayList<>();
        grouped.forEach((index, indices) -> slots.add(new WynnDialogueTextTemplate.ChoiceSlot(
                index,
                indices,
                readableText(tokens, indices),
                slotStyle(tokens, indices)
        )));
        return List.copyOf(slots);
    }

    private static TreeMap<Integer, List<Integer>> groupTokenIndices(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            WynnDialogueTextTemplate.SlotType type
    ) {
        TreeMap<Integer, List<Integer>> grouped = new TreeMap<>();
        for (int index = 0; index < tokens.size(); index++) {
            WynnDialogueTextTemplate.TemplateToken token = tokens.get(index);
            if (token.slotType() == type) {
                grouped.computeIfAbsent(token.slotIndex(), ignored -> new ArrayList<>()).add(index);
            }
        }
        return grouped;
    }

    private static List<Integer> tokenIndices(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            WynnDialogueTextTemplate.SlotType type,
            int slotIndex
    ) {
        List<Integer> indices = new ArrayList<>();
        for (int index = 0; index < tokens.size(); index++) {
            WynnDialogueTextTemplate.TemplateToken token = tokens.get(index);
            if (token.slotType() == type && token.slotIndex() == slotIndex) {
                indices.add(index);
            }
        }
        return List.copyOf(indices);
    }

    private static String readableText(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            List<Integer> indices
    ) {
        StringBuilder builder = new StringBuilder();
        for (int index : indices) {
            WynnDialogueTextTemplate.TemplateToken token = tokens.get(index);
            if (token.readable()) {
                builder.append(token.text());
            }
        }
        return WynnDialogueTextTemplate.normalize(builder.toString());
    }

    /**
     * 跨 body_0..body_4 提取连续样式片段，保留每段文字的原色/阴影/粗斜体，
     * 同时把跨行断开的同一高亮词（如青色 "the top" + "floor"）自动合并成完整一段。
     */
    private static List<WynnDialogueTextTemplate.StyledSpan> aggregateBodySpans(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            List<WynnDialogueTextTemplate.BodyLineSlot> bodyLines
    ) {
        if (bodyLines.isEmpty()) {
            return List.of();
        }
        FontDescription body0Font = new FontDescription.Resource(
                Identifier.withDefaultNamespace(BODY_PREFIX + "0"));
        List<WynnDialogueTextTemplate.StyledSpan> merged = new ArrayList<>();
        int prevLineLastCp = -1;
        for (WynnDialogueTextTemplate.BodyLineSlot line : bodyLines) {
            if (line.readableText().isBlank()) {
                continue;
            }
            List<WynnDialogueTextTemplate.StyledSpan> lineSpans = extractNormalizedLineSpans(
                    tokens, line.tokenIndices(), body0Font);
            if (lineSpans.isEmpty()) {
                continue;
            }
            int nextFirstCp = lineSpans.getFirst().text().codePointAt(0);
            if (!merged.isEmpty() && prevLineLastCp >= 0
                    && WynnDialogueTextTemplate.shouldInsertSpaceBetween(prevLineLastCp, nextFirstCp)) {
                Style prevStyle = merged.getLast().style();
                Style nextStyle = lineSpans.getFirst().style();
                Style spaceStyle = WynnDialogueTextTemplate.sameVisualStyle(prevStyle, nextStyle)
                        ? prevStyle : prevStyle;
                appendMergedSpan(merged, " ", spaceStyle);
            }
            for (WynnDialogueTextTemplate.StyledSpan span : lineSpans) {
                appendMergedSpan(merged, span.text(), span.style());
            }
            String lastText = lineSpans.getLast().text();
            prevLineLastCp = lastText.codePointBefore(lastText.length());
        }
        return List.copyOf(merged);
    }

    private static List<WynnDialogueTextTemplate.StyledSpan> extractNormalizedLineSpans(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            List<Integer> indices,
            FontDescription targetFont
    ) {
        StringBuilder rawChars = new StringBuilder();
        List<Style> rawStyles = new ArrayList<>();
        for (int idx : indices) {
            WynnDialogueTextTemplate.TemplateToken token = tokens.get(idx);
            if (!token.readable() || token.text().isEmpty()) {
                continue;
            }
            Style st = (token.style() == null ? Style.EMPTY : token.style()).withFont(targetFont);
            String txt = token.text();
            for (int i = 0; i < txt.length(); i++) {
                rawChars.append(txt.charAt(i));
                rawStyles.add(st);
            }
        }
        int start = 0;
        int end = rawChars.length();
        while (start < end && Character.isWhitespace(rawChars.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(rawChars.charAt(end - 1))) {
            end--;
        }
        if (start >= end) {
            return List.of();
        }
        List<WynnDialogueTextTemplate.StyledSpan> out = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        Style runStyle = null;
        boolean prevSpace = false;
        for (int i = start; i < end; i++) {
            char c = rawChars.charAt(i);
            if (Character.isWhitespace(c)) {
                if (prevSpace) {
                    continue;
                }
                prevSpace = true;
                c = ' ';
            } else {
                prevSpace = false;
            }
            Style st = rawStyles.get(i);
            if (runStyle == null) {
                runStyle = st;
            } else if (c != ' ' && !WynnDialogueTextTemplate.sameVisualStyle(runStyle, st)) {
                out.add(new WynnDialogueTextTemplate.StyledSpan(run.toString(), runStyle));
                run.setLength(0);
                runStyle = st;
            }
            run.append(c);
        }
        if (!run.isEmpty() && runStyle != null) {
            out.add(new WynnDialogueTextTemplate.StyledSpan(run.toString(), runStyle));
        }
        return out;
    }

    private static void appendMergedSpan(
            List<WynnDialogueTextTemplate.StyledSpan> out,
            String text,
            Style style
    ) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Style st = style == null ? Style.EMPTY : style;
        if (!out.isEmpty()) {
            WynnDialogueTextTemplate.StyledSpan last = out.getLast();
            if (WynnDialogueTextTemplate.sameVisualStyle(last.style(), st)) {
                out.set(out.size() - 1, new WynnDialogueTextTemplate.StyledSpan(last.text() + text, last.style()));
                return;
            }
        }
        out.add(new WynnDialogueTextTemplate.StyledSpan(text, st));
    }

    /**
     * 计算整段正文的主样式：
     * <ul>
     *   <li>严格保留 {@code color == null} 的默认白色，绝不偷取高亮词颜色染整句；</li>
     *   <li>若正文为默认白色与彩色专名混排（如 {@code Go to <GOLD>Detlas</GOLD>!} 即使专名更长），优先以默认白色为主样式，仅把专名作为行内高亮；</li>
     *   <li>若整段均为灰斜体旁白或绿色系统提示，则保持该原色与样式。</li>
     * </ul>
     */
    private static Style computeBaseBodyStyle(
            List<WynnDialogueTextTemplate.StyledSpan> bodySpans,
            List<WynnDialogueTextTemplate.BodyLineSlot> bodyLines
    ) {
        if (bodySpans.isEmpty()) {
            return bodyLines.isEmpty() ? Style.EMPTY : bodyLines.getFirst().style();
        }
        Map<VisualStyleKey, Integer> weights = new LinkedHashMap<>();
        Map<VisualStyleKey, Style> representative = new LinkedHashMap<>();
        VisualStyleKey bestKey = null;
        int bestWeight = -1;
        VisualStyleKey neutralWhiteKey = null;
        int neutralWhiteWeight = 0;
        int totalWeight = 0;
        VisualStyleKey firstNonEmptyKey = null;
        VisualStyleKey lastNonEmptyKey = null;

        for (WynnDialogueTextTemplate.StyledSpan span : bodySpans) {
            int w = countNonWhitespace(span.text());
            if (w <= 0) {
                continue;
            }
            totalWeight += w;
            VisualStyleKey key = VisualStyleKey.of(span.style());
            if (firstNonEmptyKey == null) {
                firstNonEmptyKey = key;
            }
            lastNonEmptyKey = key;
            representative.putIfAbsent(key, span.style());
            int total = weights.merge(key, w, Integer::sum);
            if (total > bestWeight) {
                bestWeight = total;
                bestKey = key;
            }
            if (isNeutralWhite(key) && total > neutralWhiteWeight) {
                neutralWhiteWeight = total;
                neutralWhiteKey = key;
            }
        }
        // 首尾同色包夹结构（如 灰字 "Requires " + 红字 "Supply and Delivery" + 灰字 " to use."）时，首尾包夹色必为主样式
        if (firstNonEmptyKey != null && firstNonEmptyKey.equals(lastNonEmptyKey) && weights.size() >= 2) {
            return representative.get(firstNonEmptyKey);
        }
        // 仅当句首本身就是无色/纯白正文（如 "Go to <GOLD>Detlas</GOLD>!"）时优先以白为主色；
        // 若句首本身带颜色（如灰字/红字系统提示里夹白字任务名），绝不让白字高亮反客为主把整句染白！
        if (neutralWhiteKey != null && neutralWhiteKey.equals(firstNonEmptyKey) && neutralWhiteWeight >= 3) {
            return representative.get(neutralWhiteKey);
        }
        if (bestKey != null) {
            return representative.get(bestKey);
        }
        return bodySpans.getFirst().style();
    }

    private static boolean isNeutralWhite(VisualStyleKey key) {
        if (key.italic() || key.bold()) {
            return false;
        }
        return key.color() == null || key.color().getValue() == 0xFFFFFF;
    }

    private static int countNonWhitespace(String s) {
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i))) {
                count++;
            }
        }
        return count;
    }

    /** 取该槽位占比最高的可读字符样式（严格按原色保留，默认白 color==null 绝不偷取高亮词颜色）。 */
    private static Style slotStyle(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            List<Integer> indices
    ) {
        Map<VisualStyleKey, Integer> weights = new LinkedHashMap<>();
        Map<VisualStyleKey, Style> representative = new LinkedHashMap<>();
        VisualStyleKey bestKey = null;
        int bestWeight = -1;
        Style firstReadable = null;
        for (int index : indices) {
            WynnDialogueTextTemplate.TemplateToken token = tokens.get(index);
            if (!token.readable()) {
                continue;
            }
            Style st = token.style() == null ? Style.EMPTY : token.style();
            if (firstReadable == null) {
                firstReadable = st;
            }
            int w = countNonWhitespace(token.text());
            if (w <= 0) {
                continue;
            }
            VisualStyleKey key = VisualStyleKey.of(st);
            representative.putIfAbsent(key, st);
            int total = weights.merge(key, w, Integer::sum);
            if (total > bestWeight) {
                bestWeight = total;
                bestKey = key;
            }
        }
        if (bestKey != null) {
            return representative.get(bestKey);
        }
        if (firstReadable != null) {
            return firstReadable;
        }
        return indices.isEmpty() ? Style.EMPTY : tokens.get(indices.getFirst()).style();
    }

    private record VisualStyleKey(
            net.minecraft.network.chat.TextColor color,
            Integer shadowColor,
            boolean bold,
            boolean italic,
            boolean underlined,
            boolean strikethrough,
            boolean obfuscated
    ) {
        private static VisualStyleKey of(Style st) {
            Style s = st == null ? Style.EMPTY : st;
            return new VisualStyleKey(
                    s.getColor(),
                    s.getShadowColor(),
                    s.isBold(),
                    s.isItalic(),
                    s.isUnderlined(),
                    s.isStrikethrough(),
                    s.isObfuscated()
            );
        }
    }

    private static Identifier resolveFont(Style style) {
        FontDescription font = style == null ? null : style.getFont();
        return font instanceof FontDescription.Resource fontSource ? fontSource.id() : null;
    }

    private static SlotClassification classify(Identifier font) {
        if (font == null) {
            return new SlotClassification(WynnDialogueTextTemplate.SlotType.DECORATION, -1);
        }
        String path = font.getPath();
        if (NAMEPLATE_PATH.equals(path)) {
            return new SlotClassification(WynnDialogueTextTemplate.SlotType.NAMEPLATE, 0);
        }
        if (CONTROL_PATH.equals(path) || OVERLAY_CONTROL_PATH.equals(path)) {
            return new SlotClassification(WynnDialogueTextTemplate.SlotType.CONTROL, 0);
        }
        if (path.startsWith(BODY_PREFIX)) {
            return new SlotClassification(WynnDialogueTextTemplate.SlotType.BODY, parseIndex(path, BODY_PREFIX));
        }
        if (path.startsWith(CHOICE_ROOT)) {
            return new SlotClassification(WynnDialogueTextTemplate.SlotType.CHOICE, parseChoiceIndex(path));
        }
        return new SlotClassification(WynnDialogueTextTemplate.SlotType.DECORATION, -1);
    }

    private static int parseIndex(String path, String prefix) {
        try {
            return Integer.parseInt(path.substring(prefix.length()));
        } catch (NumberFormatException exception) {
            return Integer.MAX_VALUE;
        }
    }

    private static int parseChoiceIndex(String path) {
        int start = CHOICE_ROOT.length();
        while (start < path.length() && !Character.isDigit(path.charAt(start))) {
            start++;
        }
        if (start >= path.length()) {
            return Integer.MAX_VALUE;
        }
        int end = start + 1;
        while (end < path.length() && Character.isDigit(path.charAt(end))) {
            end++;
        }
        try {
            return Integer.parseInt(path.substring(start, end));
        } catch (NumberFormatException exception) {
            return Integer.MAX_VALUE;
        }
    }

    private static boolean isDecorativeGlyph(int codePoint) {
        return codePoint > Character.MAX_VALUE
                || (codePoint >= 0xE000 && codePoint <= 0xF8FF)
                || codePoint == 0x200C;
    }

    private static String fingerprint(
            WynnDialogueTextTemplate.NameplateSlot nameplate,
            List<WynnDialogueTextTemplate.BodyLineSlot> bodyLines,
            List<WynnDialogueTextTemplate.ChoiceSlot> choices,
            List<WynnDialogueTextTemplate.ControlSlot> controls
    ) {
        StringBuilder source = new StringBuilder();
        source.append(normalizeFingerprint(nameplate == null ? "" : nameplate.readableText())).append('\n');
        for (WynnDialogueTextTemplate.BodyLineSlot line : bodyLines) {
            source.append("body:").append(line.index()).append(':')
                    .append(normalizeFingerprint(line.readableText())).append('\n');
        }
        for (WynnDialogueTextTemplate.ChoiceSlot choice : choices) {
            source.append("choice:").append(choice.index()).append(':')
                    .append(normalizeFingerprint(choice.readableText())).append('\n');
        }
        for (WynnDialogueTextTemplate.ControlSlot control : controls) {
            source.append("ctrl:").append(control.index()).append(':')
                    .append(normalizeFingerprint(control.readableText())).append('\n');
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(source.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            return source.toString();
        }
    }

    private static String normalizeFingerprint(String value) {
        return WynnDialogueTextTemplate.normalize(value).toLowerCase(Locale.ROOT);
    }

    private record SlotClassification(WynnDialogueTextTemplate.SlotType type, int index) {
    }
}
