package com.linguafranca.dialogue;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

public record WynnDialogueTextTemplate(
        Component originalText,
        List<TemplateToken> tokens,
        NameplateSlot nameplate,
        List<BodyLineSlot> bodyLines,
        List<StyledSpan> bodySpans,
        Style baseBodyStyle,
        List<ChoiceSlot> choices,
        List<ControlSlot> controls,
        boolean hasPortrait,
        String sourceFingerprint
) {
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    public WynnDialogueTextTemplate {
        tokens = tokens == null ? List.of() : List.copyOf(tokens);
        bodyLines = bodyLines == null ? List.of() : List.copyOf(bodyLines);
        bodySpans = bodySpans == null ? List.of() : List.copyOf(bodySpans);
        baseBodyStyle = baseBodyStyle == null ? Style.EMPTY : baseBodyStyle;
        choices = choices == null ? List.of() : List.copyOf(choices);
        controls = controls == null ? List.of() : List.copyOf(controls);
        sourceFingerprint = sourceFingerprint == null ? "" : sourceFingerprint;
    }

    /** 比较两段样式在视觉表现上是否等价（忽略 body_0/body_1 等行号字体差异）。 */
    public static boolean sameVisualStyle(Style a, Style b) {
        Style sa = a == null ? Style.EMPTY : a;
        Style sb = b == null ? Style.EMPTY : b;
        return Objects.equals(sa.getColor(), sb.getColor())
                && Objects.equals(sa.getShadowColor(), sb.getShadowColor())
                && sa.isBold() == sb.isBold()
                && sa.isItalic() == sb.isItalic()
                && sa.isUnderlined() == sb.isUnderlined()
                && sa.isStrikethrough() == sb.isStrikethrough()
                && sa.isObfuscated() == sb.isObfuscated();
    }

    public boolean matched() {
        return nameplate != null || !bodyLines.isEmpty() || !choices.isEmpty() || !controls.isEmpty();
    }

    public String npcName() {
        return nameplate == null ? "" : nameplate.readableText();
    }

    public String controlText() {
        if (controls.isEmpty()) {
            return "";
        }
        if (controls.size() == 1) {
            return controls.getFirst().readableText();
        }
        return String.join(" | ", controls.stream().map(ControlSlot::readableText).toList());
    }

    public String dialogue() {
        StringBuilder dialogue = new StringBuilder();
        for (BodyLineSlot bodyLine : bodyLines) {
            String line = bodyLine.readableText();
            if (line.isBlank()) {
                continue;
            }
            appendLine(dialogue, line);
        }
        return dialogue.toString();
    }

    public String optionsText() {
        return String.join("\n", choices.stream()
                .map(ChoiceSlot::readableText)
                .filter(value -> !value.isBlank())
                .toList());
    }

    private static void appendLine(StringBuilder builder, String line) {
        String normalized = normalize(line);
        if (normalized.isBlank()) {
            return;
        }
        if (!builder.isEmpty() && shouldInsertSpace(builder, normalized)) {
            builder.append(' ');
        }
        builder.append(normalized);
    }

    static boolean shouldInsertSpaceBetween(int previousCodePoint, int nextCodePoint) {
        return !isCjk(previousCodePoint)
                && !isCjk(nextCodePoint)
                && !Character.isWhitespace(previousCodePoint)
                && !Character.isWhitespace(nextCodePoint);
    }

    private static boolean shouldInsertSpace(StringBuilder builder, String next) {
        int previousCodePoint = builder.codePointBefore(builder.length());
        int nextCodePoint = next.codePointAt(0);
        return shouldInsertSpaceBetween(previousCodePoint, nextCodePoint);
    }

    private static boolean isCjk(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }

    static String normalize(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? "" : MULTI_SPACE.matcher(trimmed).replaceAll(" ");
    }

    public enum SlotType {
        DECORATION,
        NAMEPLATE,
        BODY,
        CHOICE,
        CONTROL
    }

    public record TemplateToken(
            String text,
            Style style,
            Identifier font,
            SlotType slotType,
            int slotIndex,
            boolean readable
    ) {
        public TemplateToken {
            text = text == null ? "" : text;
            style = style == null ? Style.EMPTY : style;
            slotType = slotType == null ? SlotType.DECORATION : slotType;
        }
    }

    public record NameplateSlot(List<Integer> tokenIndices, String readableText, Style style) {
        public NameplateSlot {
            tokenIndices = tokenIndices == null ? List.of() : List.copyOf(tokenIndices);
            readableText = normalize(readableText);
            style = style == null ? Style.EMPTY : style;
        }
    }

    public record BodyLineSlot(int index, List<Integer> tokenIndices, String readableText, Style style) {
        public BodyLineSlot {
            tokenIndices = tokenIndices == null ? List.of() : List.copyOf(tokenIndices);
            readableText = normalize(readableText);
            style = style == null ? Style.EMPTY : style;
        }
    }

    public record ChoiceSlot(int index, List<Integer> tokenIndices, String readableText, Style style) {
        public ChoiceSlot {
            tokenIndices = tokenIndices == null ? List.of() : List.copyOf(tokenIndices);
            readableText = normalize(readableText);
            style = style == null ? Style.EMPTY : style;
        }
    }

    public record StyledSpan(String text, Style style) {
        public StyledSpan {
            text = text == null ? "" : text;
            style = style == null ? Style.EMPTY : style;
        }
    }

    public record ControlSlot(int index, List<Integer> tokenIndices, String readableText, Style style) {
        public ControlSlot {
            tokenIndices = tokenIndices == null ? List.of() : List.copyOf(tokenIndices);
            readableText = normalize(readableText);
            style = style == null ? Style.EMPTY : style;
        }
    }
}
