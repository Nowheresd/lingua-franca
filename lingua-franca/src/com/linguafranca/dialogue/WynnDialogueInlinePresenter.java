package com.linguafranca.dialogue;

import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/**
 * 将译文回填到 Wynncraft 对话组件内，通过 space.json (0xD0000 ± advance) 零偏移补偿保持整框坐标丝毫不乱。
 *
 * <p>基于 Wynncraft 实测资源包尺寸：
 * box.png = 256px（无立绘内宽 232px，含 48px 立绘内宽 180px，共 5 行 body_0..body_4）；
 * nameplate.png = 112px（内宽 98px，居中补偿）；
 * choice.png = 144px（内宽 128px）；
 * control = 底部 [SHIFT]/[SCROLL] 提示（紧贴按键图标，不插前导居中空白）。
 */
public final class WynnDialogueInlinePresenter {
    private static final int POSITIONING_GLYPH_BASE = 0xD0000;
    private static final int MIN_POSITIONING_GLYPH = 0xC0001;
    private static final int MAX_POSITIONING_GLYPH = 0xDFFFF;

    static final int BOX_BODY_WIDTH = 232;
    static final int PORTRAIT_BODY_WIDTH = 180;
    static final int NAMEPLATE_WIDTH = 98;
    static final int CHOICE_WIDTH = 128;
    static final int MAX_BODY_LINES = 5;

    private static final String LEADING_ATTACH_PUNCT =
            "，。、！？：；）】》”’」』〉％%,.!?:;)]}>…";

    private final WidthMeasurer widthMeasurer;
    private final CharacterSupport characterSupport;

    public WynnDialogueInlinePresenter(Font textRenderer) {
        this((value, style) -> textRenderer == null
                ? 0
                : textRenderer.width(Component.literal(value).setStyle(style)),
                (value, style) -> supportsText(textRenderer, value, style));
    }

    WynnDialogueInlinePresenter(WidthMeasurer widthMeasurer) {
        this(widthMeasurer, (value, style) -> true);
    }

    WynnDialogueInlinePresenter(WidthMeasurer widthMeasurer, CharacterSupport characterSupport) {
        this.widthMeasurer = widthMeasurer;
        this.characterSupport = characterSupport;
    }

    public Component render(WynnDialogueTextTemplate template, WynnDialoguePresentation presentation) {
        boolean translateOptions = presentation != null && !presentation.options().isEmpty();
        return renderResult(template, presentation, true, translateOptions).text();
    }

    WynnDialogueInlineRenderResult renderResult(
            WynnDialogueTextTemplate template,
            WynnDialoguePresentation presentation,
            boolean translateNpcName,
            boolean translateOptions
    ) {
        if (template == null) {
            return new WynnDialogueInlineRenderResult(
                    Component.empty(),
                    WynnDialogueInlineRenderResult.Outcome.REJECTED
            );
        }
        if (presentation != null && !matches(template, presentation)) {
            return new WynnDialogueInlineRenderResult(
                    Component.empty(),
                    WynnDialogueInlineRenderResult.Outcome.REJECTED
            );
        }

        Map<SlotKey, SlotAction> actions = new HashMap<>();
        planNameplate(template, presentation, translateNpcName, actions);
        planBody(template, presentation, actions);
        planChoices(template, presentation, translateOptions, actions);
        planControl(template, presentation, actions);
        return rebuild(template, actions);
    }

    private void planNameplate(
            WynnDialogueTextTemplate template,
            WynnDialoguePresentation presentation,
            boolean translateNpcName,
            Map<SlotKey, SlotAction> actions
    ) {
        if (template.nameplate() == null) {
            return;
        }
        SlotKey key = new SlotKey(WynnDialogueTextTemplate.SlotType.NAMEPLATE, 0);
        if (!translateNpcName || presentation == null) {
            actions.put(key, SlotAction.keep());
            return;
        }
        if (meaningfullyDifferent(template.npcName(), presentation.displayedNpcName())) {
            int origW = measuredWidth(template.nameplate().readableText(), template.nameplate().style());
            int budget = Math.max(origW, NAMEPLATE_WIDTH);
            String name = truncate(presentation.displayedNpcName(), template.nameplate().style(), budget);
            if (!name.isBlank() && supports(name, template.nameplate().style())) {
                actions.put(key, SlotAction.replaceCentered(name));
                return;
            }
        }
        // 未翻译好时保持原名可见，绝不隐藏为空白
        actions.put(key, SlotAction.keep());
    }

    private void planControl(
            WynnDialogueTextTemplate template,
            WynnDialoguePresentation presentation,
            Map<SlotKey, SlotAction> actions
    ) {
        if (template.controls().isEmpty() || presentation == null) {
            return;
        }
        // 独立单条覆盖控制提示（无对话框/名牌/正文、无其它 HUD 装饰且末尾无负间距回退）：
        // 省略补偿空白，让原版 Hud.extractOverlayMessage 按译文真实宽度居中；
        // 其余带定位负间距或嵌入多段 HUD/对话框底栏的控制提示：使用分组居中（leftPad 插在按键图标前，rightPad 插在译文后），
        // 既保持整段总宽度 0 偏移（不挤歪血蓝条/对话框），又让「[SHIFT] 译文」整体视觉精确居中！
        boolean standaloneUnpadded = template.nameplate() == null
                && template.bodyLines().isEmpty()
                && template.choices().isEmpty()
                && template.controls().size() == 1
                && !hasTrailingNegativeSpace(template, template.controls().getFirst())
                && !hasOtherHudDecorations(template);
        List<String> displayed = presentation.displayedControls();
        for (int i = 0; i < template.controls().size(); i++) {
            WynnDialogueTextTemplate.ControlSlot slot = template.controls().get(i);
            SlotKey key = new SlotKey(WynnDialogueTextTemplate.SlotType.CONTROL, slot.index());
            String candidate = i < displayed.size() ? displayed.get(i) : "";
            if (candidate.isBlank() && template.controls().size() == 1) {
                candidate = presentation.displayedControl();
            }
            if (meaningfullyDifferent(slot.readableText(), candidate)) {
                String ctrl = candidate.trim();
                if (!ctrl.isBlank() && supports(ctrl, slot.style())) {
                    actions.put(key, standaloneUnpadded
                            ? SlotAction.replaceControlNatural(ctrl)
                            : SlotAction.replaceControlCentered(ctrl));
                    continue;
                }
            }
            actions.put(key, SlotAction.keep());
        }
    }

    private static boolean hasOtherHudDecorations(WynnDialogueTextTemplate template) {
        for (WynnDialogueTextTemplate.TemplateToken token : template.tokens()) {
            if (token.slotType() == WynnDialogueTextTemplate.SlotType.DECORATION
                    && !isControlCompanionFont(token.font())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isControlCompanionFont(Identifier font) {
        if (font == null) {
            return true;
        }
        String path = font.getPath();
        return "space".equals(path)
                || "default".equals(path)
                || "keybind".equals(path)
                || "banner/keybind".equals(path)
                || "hud/overlay/control".equals(path)
                || "hud/overlay/matte".equals(path)
                || "hud/dialogue/text/control".equals(path);
    }

    private boolean hasTrailingNegativeSpace(
            WynnDialogueTextTemplate template,
            WynnDialogueTextTemplate.ControlSlot slot
    ) {
        if (slot.tokenIndices().isEmpty()) {
            return false;
        }
        List<WynnDialogueTextTemplate.TemplateToken> tokens = template.tokens();
        int lastReadableIdx = -1;
        for (int idx : slot.tokenIndices()) {
            if (idx >= 0 && idx < tokens.size() && tokens.get(idx).readable()) {
                lastReadableIdx = Math.max(lastReadableIdx, idx);
            }
        }
        if (lastReadableIdx < 0) {
            return false;
        }
        for (int i = lastReadableIdx + 1; i < tokens.size(); i++) {
            String txt = tokens.get(i).text();
            for (int off = 0; off < txt.length();) {
                int cp = txt.codePointAt(off);
                off += Character.charCount(cp);
                if (cp >= MIN_POSITIONING_GLYPH && cp < POSITIONING_GLYPH_BASE) {
                    return true;
                }
            }
        }
        return false;
    }

    private void planBody(
            WynnDialogueTextTemplate template,
            WynnDialoguePresentation presentation,
            Map<SlotKey, SlotAction> actions
    ) {
        List<WynnDialogueTextTemplate.BodyLineSlot> writableLines = template.bodyLines().stream()
                .filter(line -> !line.readableText().isBlank())
                .toList();
        if (presentation != null && presentation.bodyOverrideActive() && !writableLines.isEmpty()) {
            List<WynnDialogueTextTemplate.StyledSpan> spans = presentation.displayedBodySpans();
            if (spans.isEmpty()) {
                for (WynnDialogueTextTemplate.BodyLineSlot slot : writableLines) {
                    actions.put(
                            new SlotKey(WynnDialogueTextTemplate.SlotType.BODY, slot.index()),
                            SlotAction.replaceStyled(List.of())
                    );
                }
                return;
            }
            Style baseStyle = template.baseBodyStyle();
            int maxOrigW = 0;
            for (WynnDialogueTextTemplate.BodyLineSlot line : writableLines) {
                maxOrigW = Math.max(maxOrigW, measuredWidth(line.readableText(), line.style()));
            }
            int boxWidth = template.hasPortrait() ? PORTRAIT_BODY_WIDTH : BOX_BODY_WIDTH;
            int wrapWidth = Math.max(maxOrigW, boxWidth);
            int maxSlots = Math.max(writableLines.size(), MAX_BODY_LINES);
            List<List<WynnDialogueTextTemplate.StyledSpan>> wrapped =
                    wrapStyledCjkLines(spans, baseStyle, wrapWidth, maxSlots);

            boolean supported = !wrapped.isEmpty();
            for (int i = 0; supported && i < wrapped.size(); i++) {
                int targetLineIndex = i < writableLines.size()
                        ? writableLines.get(i).index()
                        : writableLines.getLast().index() + (i - writableLines.size() + 1);
                FontDescription lineFont = bodyLineFont(targetLineIndex);
                for (WynnDialogueTextTemplate.StyledSpan run : wrapped.get(i)) {
                    if (!supports(run.text(), run.style().withFont(lineFont))) {
                        supported = false;
                        break;
                    }
                }
            }
            if (supported) {
                int existing = writableLines.size();
                if (wrapped.size() <= existing) {
                    for (int i = 0; i < existing; i++) {
                        WynnDialogueTextTemplate.BodyLineSlot slot = writableLines.get(i);
                        actions.put(
                                new SlotKey(WynnDialogueTextTemplate.SlotType.BODY, slot.index()),
                                SlotAction.replaceStyled(i < wrapped.size() ? wrapped.get(i) : List.of())
                        );
                    }
                } else {
                    for (int i = 0; i < existing - 1; i++) {
                        WynnDialogueTextTemplate.BodyLineSlot slot = writableLines.get(i);
                        actions.put(
                                new SlotKey(WynnDialogueTextTemplate.SlotType.BODY, slot.index()),
                                SlotAction.replaceStyled(wrapped.get(i))
                        );
                    }
                    WynnDialogueTextTemplate.BodyLineSlot lastSlot = writableLines.get(existing - 1);
                    List<List<WynnDialogueTextTemplate.StyledSpan>> overflow =
                            wrapped.subList(existing - 1, wrapped.size());
                    actions.put(
                            new SlotKey(WynnDialogueTextTemplate.SlotType.BODY, lastSlot.index()),
                            SlotAction.replaceMultiLineStyled(lastSlot.index(), overflow, baseStyle)
                    );
                }
                return;
            }
        }
        // 未覆盖（离线/超时回退）或不支持字形时保留原文可见
        for (WynnDialogueTextTemplate.BodyLineSlot line : template.bodyLines()) {
            actions.put(new SlotKey(WynnDialogueTextTemplate.SlotType.BODY, line.index()), SlotAction.keep());
        }
    }

    private void planChoices(
            WynnDialogueTextTemplate template,
            WynnDialoguePresentation presentation,
            boolean translateOptions,
            Map<SlotKey, SlotAction> actions
    ) {
        Map<Integer, WynnDialoguePresentation.OptionPresentation> optionsByIndex = new HashMap<>();
        if (presentation != null) {
            for (WynnDialoguePresentation.OptionPresentation option : presentation.options()) {
                optionsByIndex.put(option.index(), option);
            }
        }
        for (WynnDialogueTextTemplate.ChoiceSlot choice : template.choices()) {
            SlotKey key = new SlotKey(WynnDialogueTextTemplate.SlotType.CHOICE, choice.index());
            if (!translateOptions) {
                actions.put(key, SlotAction.keep());
                continue;
            }
            WynnDialoguePresentation.OptionPresentation option = optionsByIndex.get(choice.index());
            if (option != null
                    && !option.pending()
                    && meaningfullyDifferent(choice.readableText(), option.displayedText())) {
                int origW = measuredWidth(choice.readableText(), choice.style());
                int budget = Math.max(origW, CHOICE_WIDTH);
                String replacement = truncate(option.displayedText(), choice.style(), budget);
                if (!replacement.isBlank() && supports(replacement, choice.style())) {
                    actions.put(key, SlotAction.replace(replacement));
                    continue;
                }
            }
            actions.put(key, SlotAction.keep());
        }
    }

    private WynnDialogueInlineRenderResult rebuild(
            WynnDialogueTextTemplate template,
            Map<SlotKey, SlotAction> actions
    ) {
        MutableComponent rebuilt = Component.empty();
        Set<SlotKey> inserted = new HashSet<>();
        Set<SlotKey> rejected = new HashSet<>();
        Map<SlotKey, Integer> originalWidths = originalWidths(template);
        Map<SlotKey, String> leadingSpaces = leadingSpaces(template);

        // 预计算居中控制提示的左/右补偿：把 leftPad 插到按键图标（如 [SHIFT]/[SCROLL]）之前，
        // rightPad 插到中文译文之后，既让图标+译文整体视觉居中，又保证总 advance 与原文分毫不差（0 偏移）。
        Map<Integer, List<PadInsertion>> preTokenLeftPads = new HashMap<>();
        Map<SlotKey, AdvanceCompensation> controlSelfLeftPads = new HashMap<>();
        Map<SlotKey, AdvanceCompensation> controlRightPads = new HashMap<>();
        List<WynnDialogueTextTemplate.TemplateToken> tokens = template.tokens();
        for (WynnDialogueTextTemplate.ControlSlot slot : template.controls()) {
            SlotKey key = new SlotKey(WynnDialogueTextTemplate.SlotType.CONTROL, slot.index());
            SlotAction action = actions.get(key);
            if (action == null || action.type() != SlotActionType.REPLACE_CONTROL_CENTERED) {
                continue;
            }
            int firstReadableIdx = firstReadableTokenIndex(tokens, slot.tokenIndices());
            if (firstReadableIdx < 0) {
                continue;
            }
            String emitText = leadingSpaces.getOrDefault(key, "") + action.text();
            Style emitStyle = slotEmitStyle(template, key, tokens.get(firstReadableIdx).style());
            int origW = originalWidths.getOrDefault(key, 0);
            int newW = emitText.isEmpty() ? 0 : measuredWidth(emitText, emitStyle);
            int diff = origW - newW;
            int leftPad = diff / 2;
            int rightPad = diff - leftPad;
            AdvanceCompensation leftComp = advanceCompensation(leftPad, emitStyle);
            AdvanceCompensation rightComp = advanceCompensation(rightPad, emitStyle);
            if (leftComp == null || rightComp == null) {
                continue;
            }
            ControlAnchor anchor = findControlIconAnchor(tokens, firstReadableIdx);
            if (!leftComp.text().isEmpty()) {
                if (anchor.tokenIndex() < firstReadableIdx) {
                    preTokenLeftPads.computeIfAbsent(anchor.tokenIndex(), ignored -> new ArrayList<>())
                            .add(new PadInsertion(anchor.charOffset(), leftComp));
                } else {
                    controlSelfLeftPads.put(key, leftComp);
                }
            }
            controlRightPads.put(key, rightComp);
        }

        boolean translated = false;
        boolean masked = false;

        for (int tokenIndex = 0; tokenIndex < tokens.size(); tokenIndex++) {
            WynnDialogueTextTemplate.TemplateToken token = tokens.get(tokenIndex);
            SlotKey key = new SlotKey(token.slotType(), token.slotIndex());
            SlotAction action = actions.getOrDefault(key, SlotAction.keep());
            if (!token.readable() || action.type() == SlotActionType.KEEP) {
                List<PadInsertion> pads = preTokenLeftPads.get(tokenIndex);
                if (pads == null || pads.isEmpty()) {
                    rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                } else {
                    appendTokenWithPadInsertions(rebuilt, token, pads);
                }
                continue;
            }
            if (action.type() == SlotActionType.REPLACE
                    || action.type() == SlotActionType.REPLACE_CENTERED
                    || action.type() == SlotActionType.REPLACE_CONTROL
                    || action.type() == SlotActionType.REPLACE_CONTROL_CENTERED
                    || action.type() == SlotActionType.REPLACE_CONTROL_NATURAL) {
                if (rejected.contains(key)) {
                    rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                    continue;
                }
                if (inserted.add(key)) {
                    boolean isControl = action.type() == SlotActionType.REPLACE_CONTROL
                            || action.type() == SlotActionType.REPLACE_CONTROL_CENTERED
                            || action.type() == SlotActionType.REPLACE_CONTROL_NATURAL;
                    String emitText = isControl
                            ? leadingSpaces.getOrDefault(key, "") + action.text()
                            : action.text();
                    Style emitStyle = slotEmitStyle(template, key, token.style());
                    if (action.type() == SlotActionType.REPLACE_CONTROL_NATURAL) {
                        if (!emitText.isEmpty()) {
                            rebuilt.append(Component.literal(emitText).setStyle(emitStyle));
                            translated = true;
                        }
                        continue;
                    }
                    if (action.type() == SlotActionType.REPLACE_CONTROL_CENTERED
                            && controlRightPads.containsKey(key)) {
                        AdvanceCompensation selfLeft = controlSelfLeftPads.get(key);
                        AdvanceCompensation rightComp = controlRightPads.get(key);
                        if (selfLeft != null && !selfLeft.text().isEmpty()) {
                            rebuilt.append(Component.literal(selfLeft.text()).setStyle(selfLeft.style()));
                        }
                        if (!emitText.isEmpty()) {
                            rebuilt.append(Component.literal(emitText).setStyle(emitStyle));
                            translated = true;
                        }
                        if (rightComp != null && !rightComp.text().isEmpty()) {
                            rebuilt.append(Component.literal(rightComp.text()).setStyle(rightComp.style()));
                        }
                        continue;
                    }
                    int origW = originalWidths.getOrDefault(key, 0);
                    int newW = emitText.isEmpty() ? 0 : measuredWidth(emitText, emitStyle);
                    int diff = origW - newW;

                    if (action.type() == SlotActionType.REPLACE_CENTERED) {
                        int leftPad = diff / 2;
                        int rightPad = diff - leftPad;
                        AdvanceCompensation leftComp = advanceCompensation(leftPad, emitStyle);
                        AdvanceCompensation rightComp = advanceCompensation(rightPad, emitStyle);
                        if (leftComp == null || rightComp == null) {
                            rejected.add(key);
                            rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                            continue;
                        }
                        if (!leftComp.text().isEmpty()) {
                            rebuilt.append(Component.literal(leftComp.text()).setStyle(leftComp.style()));
                        }
                        if (!emitText.isEmpty()) {
                            rebuilt.append(Component.literal(emitText).setStyle(emitStyle));
                            translated = true;
                        }
                        if (!rightComp.text().isEmpty()) {
                            rebuilt.append(Component.literal(rightComp.text()).setStyle(rightComp.style()));
                        }
                    } else {
                        AdvanceCompensation comp = advanceCompensation(diff, emitStyle);
                        if (comp == null) {
                            rejected.add(key);
                            rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                            continue;
                        }
                        if (!emitText.isEmpty()) {
                            rebuilt.append(Component.literal(emitText).setStyle(emitStyle));
                            translated = true;
                        }
                        if (!comp.text().isEmpty()) {
                            rebuilt.append(Component.literal(comp.text()).setStyle(comp.style()));
                        }
                    }
                }
                continue;
            }
            if (action.type() == SlotActionType.REPLACE_STYLED) {
                if (rejected.contains(key)) {
                    rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                    continue;
                }
                if (inserted.add(key)) {
                    Style slotFontStyle = slotEmitStyle(template, key, token.style());
                    FontDescription slotFont = slotFontStyle.getFont();
                    int origW = originalWidths.getOrDefault(key, 0);
                    List<WynnDialogueTextTemplate.StyledSpan> runs = action.styledRuns();
                    int newW = 0;
                    for (WynnDialogueTextTemplate.StyledSpan run : runs) {
                        if (!run.text().isEmpty()) {
                            Style runStyle = slotFont == null ? run.style() : run.style().withFont(slotFont);
                            newW += measuredWidth(run.text(), runStyle);
                        }
                    }
                    AdvanceCompensation comp = advanceCompensation(origW - newW, slotFontStyle);
                    if (comp == null) {
                        rejected.add(key);
                        rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                        continue;
                    }
                    for (WynnDialogueTextTemplate.StyledSpan run : runs) {
                        if (!run.text().isEmpty()) {
                            Style runStyle = slotFont == null ? run.style() : run.style().withFont(slotFont);
                            rebuilt.append(Component.literal(run.text()).setStyle(runStyle));
                        }
                    }
                    if (!comp.text().isEmpty()) {
                        rebuilt.append(Component.literal(comp.text()).setStyle(comp.style()));
                    }
                    translated = true;
                }
                continue;
            }
            if (action.type() == SlotActionType.REPLACE_MULTILINE_STYLED) {
                if (rejected.contains(key)) {
                    rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                    continue;
                }
                if (inserted.add(key)) {
                    int origW = originalWidths.getOrDefault(key, 0);
                    List<Component> pieces = buildOverflowStyledLinePieces(
                            action.baseLineIndex(), action.styledMultiLines(), action.baseStyle(), origW);
                    if (pieces == null) {
                        rejected.add(key);
                        rebuilt.append(Component.literal(token.text()).setStyle(token.style()));
                        continue;
                    }
                    for (Component piece : pieces) {
                        rebuilt.append(piece);
                    }
                    translated = true;
                }
                continue;
            }
            // MASK fallback
            rebuilt.append(Component.literal(token.text()).setStyle(WynnDialogueInlineMaskStyle.mask(token.style())));
            masked = true;
        }

        WynnDialogueInlineRenderResult.Outcome outcome = translated
                ? WynnDialogueInlineRenderResult.Outcome.TRANSLATED
                : masked
                ? WynnDialogueInlineRenderResult.Outcome.MASKED
                : WynnDialogueInlineRenderResult.Outcome.ORIGINAL;
        return new WynnDialogueInlineRenderResult(rebuilt, outcome);
    }

    /**
     * 在单行槽位内输出多行彩色中文：每输出一行用负间距精确回退到行首 X，最后补足到 origW（0 偏移）。
     */
    private List<Component> buildOverflowStyledLinePieces(
            int startLineIndex,
            List<List<WynnDialogueTextTemplate.StyledSpan>> lines,
            Style baseStyle,
            int origW
    ) {
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        List<Component> out = new ArrayList<>(lines.size() * 3);
        int lastW = 0;
        for (int i = 0; i < lines.size(); i++) {
            List<WynnDialogueTextTemplate.StyledSpan> lineRuns = lines.get(i);
            FontDescription lineFont = bodyLineFont(startLineIndex + i);
            Style lineBaseStyle = bodyLineStyle(baseStyle, startLineIndex + i);
            int w = 0;
            for (WynnDialogueTextTemplate.StyledSpan run : lineRuns) {
                if (!run.text().isEmpty()) {
                    Style runStyle = run.style().withFont(lineFont);
                    w += measuredWidth(run.text(), runStyle);
                    out.add(Component.literal(run.text()).setStyle(runStyle));
                }
            }
            if (i < lines.size() - 1) {
                AdvanceCompensation rewind = advanceCompensation(-w, lineBaseStyle);
                if (rewind == null) {
                    return null;
                }
                if (!rewind.text().isEmpty()) {
                    out.add(Component.literal(rewind.text()).setStyle(rewind.style()));
                }
            } else {
                lastW = w;
            }
        }
        AdvanceCompensation tail = advanceCompensation(origW - lastW, bodyLineStyle(baseStyle, startLineIndex));
        if (tail == null) {
            return null;
        }
        if (!tail.text().isEmpty()) {
            out.add(Component.literal(tail.text()).setStyle(tail.style()));
        }
        return out;
    }

    private static Style slotEmitStyle(WynnDialogueTextTemplate template, SlotKey key, Style fallback) {
        if (key.slotType() == WynnDialogueTextTemplate.SlotType.NAMEPLATE && template.nameplate() != null) {
            return template.nameplate().style();
        }
        if (key.slotType() == WynnDialogueTextTemplate.SlotType.CONTROL) {
            for (WynnDialogueTextTemplate.ControlSlot s : template.controls()) {
                if (s.index() == key.slotIndex()) {
                    return s.style();
                }
            }
        }
        if (key.slotType() == WynnDialogueTextTemplate.SlotType.BODY) {
            for (WynnDialogueTextTemplate.BodyLineSlot s : template.bodyLines()) {
                if (s.index() == key.slotIndex()) {
                    return s.style();
                }
            }
        }
        if (key.slotType() == WynnDialogueTextTemplate.SlotType.CHOICE) {
            for (WynnDialogueTextTemplate.ChoiceSlot s : template.choices()) {
                if (s.index() == key.slotIndex()) {
                    return s.style();
                }
            }
        }
        return fallback;
    }

    private static FontDescription bodyLineFont(int lineIndex) {
        int clamped = Math.max(0, Math.min(MAX_BODY_LINES - 1, lineIndex));
        return new FontDescription.Resource(
                Identifier.withDefaultNamespace("hud/dialogue/text/wynncraft/body_" + clamped));
    }

    private static Style bodyLineStyle(Style base, int lineIndex) {
        return (base == null ? Style.EMPTY : base).withFont(bodyLineFont(lineIndex));
    }

    private Map<SlotKey, Integer> originalWidths(WynnDialogueTextTemplate template) {
        Map<SlotKey, Integer> widths = new HashMap<>();
        for (WynnDialogueTextTemplate.TemplateToken token : template.tokens()) {
            if (!token.readable()) {
                continue;
            }
            SlotKey key = new SlotKey(token.slotType(), token.slotIndex());
            widths.merge(key, measuredWidth(token.text(), token.style()), Integer::sum);
        }
        return widths;
    }

    private static Map<SlotKey, String> leadingSpaces(WynnDialogueTextTemplate template) {
        Map<SlotKey, String> spaces = new HashMap<>();
        for (WynnDialogueTextTemplate.TemplateToken token : template.tokens()) {
            if (!token.readable()) {
                continue;
            }
            SlotKey key = new SlotKey(token.slotType(), token.slotIndex());
            if (!spaces.containsKey(key)) {
                String t = token.text();
                int i = 0;
                while (i < t.length() && t.charAt(i) == ' ') {
                    i++;
                }
                spaces.put(key, i > 0 ? t.substring(0, i) : "");
            }
        }
        return spaces;
    }

    private AdvanceCompensation advanceCompensation(int advance, Style sourceStyle) {
        if (advance == 0) {
            return new AdvanceCompensation("", Style.EMPTY);
        }
        int codePoint = POSITIONING_GLYPH_BASE + advance;
        if (codePoint < MIN_POSITIONING_GLYPH || codePoint > MAX_POSITIONING_GLYPH) {
            return null;
        }
        Style resolvedSourceStyle = sourceStyle == null ? Style.EMPTY : sourceStyle;
        Style compensationStyle = resolvedSourceStyle.getFont() == null
                ? Style.EMPTY
                : Style.EMPTY.withFont(resolvedSourceStyle.getFont());
        String text = new String(Character.toChars(codePoint));
        if (!supports(text, compensationStyle) || measuredWidth(text, compensationStyle) != advance) {
            return null;
        }
        return new AdvanceCompensation(text, compensationStyle);
    }

    /** 彩色分段中文禁则 + 英文单词感知换行（完整保留每段颜色/阴影/粗斜体，最多 maxLines 行）。 */
    List<List<WynnDialogueTextTemplate.StyledSpan>> wrapStyledCjkLines(
            List<WynnDialogueTextTemplate.StyledSpan> spans,
            Style baseStyle,
            int maxWidth,
            int maxLines
    ) {
        if (spans == null || spans.isEmpty() || maxWidth <= 0 || maxLines <= 0) {
            return List.of();
        }
        StringBuilder flat = new StringBuilder();
        List<Style> charStyles = new ArrayList<>();
        Style fallback = baseStyle == null ? Style.EMPTY : baseStyle;
        for (WynnDialogueTextTemplate.StyledSpan span : spans) {
            if (span == null || span.text().isEmpty()) {
                continue;
            }
            Style st = span.style() == null ? fallback : span.style();
            String t = span.text();
            for (int i = 0; i < t.length(); i++) {
                flat.append(t.charAt(i));
                charStyles.add(st);
            }
        }
        int start = 0;
        int end = flat.length();
        while (start < end && Character.isWhitespace(flat.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(flat.charAt(end - 1))) {
            end--;
        }
        if (start >= end) {
            return List.of();
        }
        String text = flat.toString();
        FontDescription body0Font = bodyLineFont(0);
        List<List<WynnDialogueTextTemplate.StyledSpan>> result = new ArrayList<>();
        int pos = start;
        for (int lineIdx = 0; lineIdx < maxLines && pos < end; lineIdx++) {
            while (pos < end && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
            if (pos >= end) {
                break;
            }
            if (measureStyledRange(text, charStyles, pos, end, body0Font) <= maxWidth) {
                result.add(buildStyledRange(text, charStyles, pos, end));
                pos = end;
                break;
            }
            if (lineIdx == maxLines - 1) {
                result.add(truncateStyledRange(text, charStyles, pos, end, fallback, body0Font, maxWidth));
                pos = end;
                break;
            }
            int cut = findStyledLineBreak(text, charStyles, pos, end, body0Font, maxWidth);
            int trimmedEnd = cut;
            while (trimmedEnd > pos && Character.isWhitespace(text.charAt(trimmedEnd - 1))) {
                trimmedEnd--;
            }
            if (trimmedEnd > pos) {
                result.add(buildStyledRange(text, charStyles, pos, trimmedEnd));
            }
            pos = cut;
        }
        return List.copyOf(result);
    }

    private int findStyledLineBreak(
            String text,
            List<Style> charStyles,
            int start,
            int end,
            FontDescription lineFont,
            int maxWidth
    ) {
        int acceptedEnd = start;
        int lastSafeBreak = -1;
        for (int offset = start; offset < end;) {
            int cp = text.codePointAt(offset);
            int next = offset + Character.charCount(cp);
            if (measureStyledRange(text, charStyles, start, next, lineFont) > maxWidth) {
                break;
            }
            acceptedEnd = next;
            if (next < end) {
                int nextCp = text.codePointAt(next);
                boolean nextIsAttachPunct = nextCp <= 0xFFFF && LEADING_ATTACH_PUNCT.indexOf((char) nextCp) >= 0;
                if (!nextIsAttachPunct) {
                    if (Character.isWhitespace(cp)) {
                        lastSafeBreak = offset;
                    } else if (isCjkOrCjkPunct(cp) || !isAsciiWord(cp) || !isAsciiWord(nextCp)) {
                        lastSafeBreak = next;
                    }
                }
            }
            offset = next;
        }
        if (acceptedEnd <= start) {
            return start + Character.charCount(text.codePointAt(start));
        }
        return lastSafeBreak > start ? lastSafeBreak : acceptedEnd;
    }

    private List<WynnDialogueTextTemplate.StyledSpan> truncateStyledRange(
            String text,
            List<Style> charStyles,
            int start,
            int end,
            Style fallbackStyle,
            FontDescription lineFont,
            int maxWidth
    ) {
        Style ellStyle = fallbackStyle.withFont(lineFont);
        String ellipsis = supports("\u2026", ellStyle) ? "\u2026" : supports("...", ellStyle) ? "..." : "";
        int ellW = ellipsis.isEmpty() ? 0 : measuredWidth(ellipsis, ellStyle);
        if (ellW > maxWidth) {
            return List.of();
        }
        int acceptedEnd = start;
        for (int offset = start; offset < end;) {
            int next = offset + Character.charCount(text.codePointAt(offset));
            if (measureStyledRange(text, charStyles, start, next, lineFont) + ellW > maxWidth) {
                break;
            }
            acceptedEnd = next;
            offset = next;
        }
        int trimmedEnd = acceptedEnd;
        while (trimmedEnd > start && Character.isWhitespace(text.charAt(trimmedEnd - 1))) {
            trimmedEnd--;
        }
        List<WynnDialogueTextTemplate.StyledSpan> out = new ArrayList<>(
                buildStyledRange(text, charStyles, start, trimmedEnd));
        if (!ellipsis.isEmpty()) {
            Style tailStyle = trimmedEnd > start ? charStyles.get(trimmedEnd - 1) : fallbackStyle;
            if (!out.isEmpty() && WynnDialogueTextTemplate.sameVisualStyle(out.getLast().style(), tailStyle)) {
                WynnDialogueTextTemplate.StyledSpan last = out.getLast();
                out.set(out.size() - 1, new WynnDialogueTextTemplate.StyledSpan(last.text() + ellipsis, last.style()));
            } else {
                out.add(new WynnDialogueTextTemplate.StyledSpan(ellipsis, tailStyle));
            }
        }
        return List.copyOf(out);
    }

    private int measureStyledRange(
            String text,
            List<Style> charStyles,
            int start,
            int end,
            FontDescription lineFont
    ) {
        int total = 0;
        int i = start;
        while (i < end) {
            Style st = charStyles.get(i);
            int j = i + 1;
            while (j < end && WynnDialogueTextTemplate.sameVisualStyle(st, charStyles.get(j))) {
                j++;
            }
            Style runStyle = lineFont == null ? st : st.withFont(lineFont);
            total += measuredWidth(text.substring(i, j), runStyle);
            i = j;
        }
        return total;
    }

    private static List<WynnDialogueTextTemplate.StyledSpan> buildStyledRange(
            String text,
            List<Style> charStyles,
            int start,
            int end
    ) {
        List<WynnDialogueTextTemplate.StyledSpan> out = new ArrayList<>();
        int i = start;
        while (i < end) {
            Style st = charStyles.get(i);
            int j = i + 1;
            while (j < end && WynnDialogueTextTemplate.sameVisualStyle(st, charStyles.get(j))) {
                j++;
            }
            out.add(new WynnDialogueTextTemplate.StyledSpan(text.substring(i, j), st));
            i = j;
        }
        return List.copyOf(out);
    }

    /** 中文禁则 + 英文单词感知换行（最多 maxLines 行，最后一行超长才截断加省略号）。 */
    List<String> wrapCjkLines(String value, Style style, int maxWidth, int maxLines) {
        if (value == null || value.isBlank() || maxWidth <= 0 || maxLines <= 0) {
            return List.of();
        }
        Style st = style == null ? Style.EMPTY : style;
        List<List<WynnDialogueTextTemplate.StyledSpan>> styled = wrapStyledCjkLines(
                List.of(new WynnDialogueTextTemplate.StyledSpan(value, st)), st, maxWidth, maxLines);
        List<String> out = new ArrayList<>(styled.size());
        for (List<WynnDialogueTextTemplate.StyledSpan> line : styled) {
            StringBuilder sb = new StringBuilder();
            for (WynnDialogueTextTemplate.StyledSpan span : line) {
                sb.append(span.text());
            }
            out.add(sb.toString());
        }
        return List.copyOf(out);
    }

    private static boolean isAsciiWord(int cp) {
        return (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z')
                || (cp >= '0' && cp <= '9') || cp == '\'' || cp == '-';
    }

    private static boolean isCjkOrCjkPunct(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0x3000 && cp <= 0x303F)
                || (cp >= 0xFF00 && cp <= 0xFFEF);
    }

    private String truncate(String value, Style style, int maxWidth) {
        if (value == null || value.isBlank() || maxWidth <= 0) {
            return "";
        }
        String normalized = value.trim();
        if (measuredWidth(normalized, style) <= maxWidth) {
            return normalized;
        }
        String ellipsis = supports("\u2026", style) ? "\u2026" : supports("...", style) ? "..." : "";
        if (ellipsis.isEmpty() || measuredWidth(ellipsis, style) > maxWidth) {
            return "";
        }
        int acceptedEnd = 0;
        for (int offset = 0; offset < normalized.length();) {
            int next = offset + Character.charCount(normalized.codePointAt(offset));
            if (measuredWidth(normalized.substring(0, next) + ellipsis, style) > maxWidth) {
                break;
            }
            acceptedEnd = next;
            offset = next;
        }
        return normalized.substring(0, acceptedEnd).stripTrailing() + ellipsis;
    }

    private int measuredWidth(String value, Style style) {
        return widthMeasurer.width(value == null ? "" : value, style == null ? Style.EMPTY : style);
    }

    private boolean supports(String value, Style style) {
        return characterSupport.supports(value == null ? "" : value, style == null ? Style.EMPTY : style);
    }

    static boolean supportsText(Font textRenderer, String value, Style style) {
        if (value == null || value.isBlank()) {
            return true;
        }
        if (textRenderer == null) {
            return false;
        }
        WynnDialogueTextRendererAccessor accessor = (WynnDialogueTextRendererAccessor) textRenderer;
        return WynnDialogueFontFallback.supports(
                accessor.lingua$getGlyphsProvider(),
                value,
                style
        );
    }

    static boolean matches(WynnDialogueTextTemplate template, WynnDialoguePresentation presentation) {
        if (!normalizedEquals(template.npcName(), presentation.originalNpcName())) {
            return false;
        }
        if (!normalizedEquals(template.dialogue(), presentation.originalDialogue())) {
            return false;
        }
        List<String> templateOptions = template.choices().stream()
                .map(WynnDialogueTextTemplate.ChoiceSlot::readableText)
                .filter(v -> !v.isBlank())
                .map(WynnDialogueTextTemplate::normalize)
                .toList();
        List<String> presentationOptions = presentation.options().stream()
                .map(WynnDialoguePresentation.OptionPresentation::originalText)
                .filter(v -> !v.isBlank())
                .map(WynnDialogueTextTemplate::normalize)
                .toList();
        return templateOptions.equals(presentationOptions);
    }

    private static boolean meaningfullyDifferent(String original, String displayed) {
        String normalizedOriginal = WynnDialogueTextTemplate.normalize(original);
        String normalizedDisplayed = WynnDialogueTextTemplate.normalize(displayed);
        return !normalizedDisplayed.isBlank() && !normalizedOriginal.equals(normalizedDisplayed);
    }

    private static boolean normalizedEquals(String left, String right) {
        return WynnDialogueTextTemplate.normalize(left).equals(WynnDialogueTextTemplate.normalize(right));
    }

    @FunctionalInterface
    interface WidthMeasurer {
        int width(String value, Style style);
    }

    @FunctionalInterface
    interface CharacterSupport {
        boolean supports(String value, Style style);
    }

    private static int firstReadableTokenIndex(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            List<Integer> indices
    ) {
        int first = Integer.MAX_VALUE;
        for (int idx : indices) {
            if (idx >= 0 && idx < tokens.size() && tokens.get(idx).readable() && idx < first) {
                first = idx;
            }
        }
        return first == Integer.MAX_VALUE ? -1 : first;
    }

    /**
     * 反向定位紧贴控制提示文本之前的按键图标起点（如 {@code [SHIFT]} 的 {@code \uF003..\uF103} 或 {@code \uE000}），
     * 遇到大幅定位跳格（如 {@code -70px} 居中回退）或其它 HUD 字体立即停止。
     */
    private static ControlAnchor findControlIconAnchor(
            List<WynnDialogueTextTemplate.TemplateToken> tokens,
            int firstReadableIdx
    ) {
        ControlAnchor anchor = new ControlAnchor(firstReadableIdx, 0);
        for (int j = firstReadableIdx - 1; j >= 0; j--) {
            WynnDialogueTextTemplate.TemplateToken tok = tokens.get(j);
            if (tok.readable()) {
                break;
            }
            if (tok.slotType() != WynnDialogueTextTemplate.SlotType.CONTROL
                    && !isControlCompanionFont(tok.font())) {
                break;
            }
            String txt = tok.text();
            String fontPath = tok.font() == null ? "" : tok.font().getPath();
            boolean isOverlayControl = "hud/overlay/control".equals(fontPath) || "hud/overlay/matte".equals(fontPath);
            boolean stop = false;
            for (int off = txt.length(); off > 0;) {
                int cp = txt.codePointBefore(off);
                int charStart = off - Character.charCount(cp);
                if (isControlKeycapGlyph(cp, isOverlayControl)) {
                    anchor = new ControlAnchor(j, charStart);
                } else if (cp >= MIN_POSITIONING_GLYPH && cp <= MAX_POSITIONING_GLYPH) {
                    int adv = cp - POSITIONING_GLYPH_BASE;
                    if (adv < -4 || adv > 12) {
                        stop = true;
                        break;
                    }
                } else if (cp == 0x200C || Character.isWhitespace(cp)) {
                    // 零宽连接符或空格，继续回溯寻找按键图标
                } else {
                    stop = true;
                    break;
                }
                off = charStart;
            }
            if (stop) {
                break;
            }
        }
        return anchor;
    }

    private static boolean isControlKeycapGlyph(int cp, boolean isOverlayControl) {
        if (isOverlayControl) {
            // hud/overlay/control 引用 keybind.json（\uF000..\uF1FF），仅跳过 screen/transition 的 \uE000..\uE01F
            return cp >= 0xE020 && cp <= 0xF8FF;
        }
        return cp >= 0xE000 && cp <= 0xF8FF;
    }

    private static void appendTokenWithPadInsertions(
            MutableComponent rebuilt,
            WynnDialogueTextTemplate.TemplateToken token,
            List<PadInsertion> pads
    ) {
        List<PadInsertion> sorted = pads.size() <= 1
                ? pads
                : pads.stream().sorted(java.util.Comparator.comparingInt(PadInsertion::charOffset)).toList();
        String txt = token.text();
        int cursor = 0;
        for (PadInsertion ins : sorted) {
            int pos = Math.max(cursor, Math.min(txt.length(), ins.charOffset()));
            if (pos > cursor) {
                rebuilt.append(Component.literal(txt.substring(cursor, pos)).setStyle(token.style()));
            }
            if (!ins.comp().text().isEmpty()) {
                rebuilt.append(Component.literal(ins.comp().text()).setStyle(ins.comp().style()));
            }
            cursor = pos;
        }
        if (cursor < txt.length()) {
            rebuilt.append(Component.literal(txt.substring(cursor)).setStyle(token.style()));
        }
    }

    private enum SlotActionType {
        KEEP,
        REPLACE,
        REPLACE_CENTERED,
        REPLACE_CONTROL,
        REPLACE_CONTROL_CENTERED,
        REPLACE_CONTROL_NATURAL,
        REPLACE_STYLED,
        REPLACE_MULTILINE_STYLED,
        MASK
    }

    private record ControlAnchor(int tokenIndex, int charOffset) {
    }

    private record PadInsertion(int charOffset, AdvanceCompensation comp) {
    }

    private record SlotKey(WynnDialogueTextTemplate.SlotType slotType, int slotIndex) {
    }

    private record SlotAction(
            SlotActionType type,
            String text,
            int baseLineIndex,
            List<WynnDialogueTextTemplate.StyledSpan> styledRuns,
            List<List<WynnDialogueTextTemplate.StyledSpan>> styledMultiLines,
            Style baseStyle
    ) {
        private static SlotAction keep() {
            return new SlotAction(SlotActionType.KEEP, "", 0, List.of(), List.of(), Style.EMPTY);
        }

        private static SlotAction replace(String text) {
            return new SlotAction(SlotActionType.REPLACE, text == null ? "" : text, 0, List.of(), List.of(), Style.EMPTY);
        }

        private static SlotAction replaceCentered(String text) {
            return new SlotAction(SlotActionType.REPLACE_CENTERED, text == null ? "" : text, 0, List.of(), List.of(), Style.EMPTY);
        }

        private static SlotAction replaceControl(String text) {
            return new SlotAction(SlotActionType.REPLACE_CONTROL, text == null ? "" : text, 0, List.of(), List.of(), Style.EMPTY);
        }

        private static SlotAction replaceControlCentered(String text) {
            return new SlotAction(SlotActionType.REPLACE_CONTROL_CENTERED, text == null ? "" : text, 0, List.of(), List.of(), Style.EMPTY);
        }

        private static SlotAction replaceControlNatural(String text) {
            return new SlotAction(SlotActionType.REPLACE_CONTROL_NATURAL, text == null ? "" : text, 0, List.of(), List.of(), Style.EMPTY);
        }

        private static SlotAction replaceStyled(List<WynnDialogueTextTemplate.StyledSpan> runs) {
            return new SlotAction(SlotActionType.REPLACE_STYLED, "", 0,
                    runs == null ? List.of() : List.copyOf(runs), List.of(), Style.EMPTY);
        }

        private static SlotAction replaceMultiLineStyled(
                int baseLineIndex,
                List<List<WynnDialogueTextTemplate.StyledSpan>> lines,
                Style baseStyle
        ) {
            return new SlotAction(SlotActionType.REPLACE_MULTILINE_STYLED, "", baseLineIndex,
                    List.of(), List.copyOf(lines), baseStyle == null ? Style.EMPTY : baseStyle);
        }
    }

    private record AdvanceCompensation(String text, Style style) {
    }
}
