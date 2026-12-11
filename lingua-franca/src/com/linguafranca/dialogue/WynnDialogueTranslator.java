package com.linguafranca.dialogue;

import com.linguafranca.TextTranslator;
import com.linguafranca.core.Normalizer;
import com.linguafranca.core.TranslationCache;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/**
 * Wynncraft NPC 对话框实时翻译控制器（v2 原生打字机 + 行内原色保真引擎）：
 * <ul>
 *   <li><b>模式 1（已缓存/词库命中）</b>：打字第 ~8 字符即唯一前缀命中本地完整句，纯中文随 Wynncraft 节奏同步逐字打出，零英文闪现、零 API 消耗；</li>
 *   <li><b>模式 2（全新未缓存对话）</b>：多路并行分句流式翻译（句末标点、省略号 {@code ...}、分号、长句从句逗号一完立即并行发请求），译文到达后以平滑打字机（~32ms/字）逐字吐出；等待首句期间显示柔和的 {@code 正在翻译…} 提示，绝不出现令人困惑的空白点或英文墙；</li>
 *   <li><b>行内原色保真</b>：完整保留白字/灰斜体/青色地名/金色任务名等行内颜色与阴影，通过 {@code <c1>...</c1>} 标记与本地词对回填还原，且写入本地 TSV 仍保持 100% 干净纯文本；</li>
 *   <li><b>多段控制栏与 NPC 名统一</b>：支持 {@code [SHIFT] 确认  [SCROLL] 切换选项} 多提示零偏移替换，NPC 名牌不受在线玩家重名掩码干扰并自动补译残余英文词。</li>
 * </ul>
 */
public final class WynnDialogueTranslator {
    static final long TYPEWRITER_SETTLE_MS = 190L;
    static final long SENTENCE_SETTLE_MS = 140L;
    static final long PAUSE_SETTLE_MS = 280L;
    /** Mode 2 服务器仍在发声打字时的节奏（约 30ms/字，贴合 Wynncraft 20TPS 音效节拍）。 */
    static final long TYPEWRITER_CHAR_MS = 30L;
    static final long TYPEWRITER_FAST_MS = 20L;
    static final long TYPEWRITER_PUNCT_PAUSE_MS = 24L;
    /** Mode 1 前缀初锁补齐节奏（16ms/字，2~3 帧内追平服务器当前字数，随后 1:1 跟随音效拍点）。 */
    static final long MODE1_CATCHUP_CHAR_MS = 16L;
    /** 音效结束后新到达译文的流畅扫入节奏（避开 60fps 16ms 帧周期混叠，20 字内 <= 240ms 顺滑扫完）。 */
    static final long POST_AUDIO_FAST_CHAR_MS = 12L;
    static final long POST_AUDIO_CHAR_MS = 15L;
    static final long WAIT_GRACE_BLANK_MS = 450L;
    static final long WAIT_DOT_PERIOD_MS = 320L;
    static final long WAIT_AFTER_REQ_TIMEOUT_MS = 3800L;
    static final long WAIT_FALLBACK_MS = 5500L;
    static final long OFFLINE_GRACE_MS = 250L;
    static final int MIN_CLAUSE_LENGTH = 4;
    static final int MIN_ELLIPSIS_CLAUSE_LENGTH = 8;
    static final int MIN_SOFT_CLAUSE_LENGTH = 14;
    static final int MIN_CONJ_COMMA_CLAUSE_LENGTH = 18;
    static final int MIN_COMMA_CLAUSE_LENGTH = 22;
    private static final TextColor WAIT_HINT_COLOR = TextColor.fromRgb(0xB8A896);

    private static final Pattern COLOR_TAG_PAIR = Pattern.compile("<c(\\d+)>(.*?)</c\\1>", Pattern.DOTALL);
    private static final Pattern COLOR_TAG_ANY = Pattern.compile("</?c\\d+>");
    private static final Pattern LEADING_ARTICLE = Pattern.compile("(?i)^(?:the|a|an|my|your|this|that)\\s+");
    private static final Pattern CLAUSE_CONJUNCTION = Pattern.compile(
            "(?i)^(?:but|and|so|when|because|while|though|although|which|if|before|after|unless|until|since|then|yet|however|otherwise)\\b");
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "of", "and", "or", "to", "in", "on", "at", "for", "with", "by", "from", "into", "is", "are"
    );
    private static final Set<String> ABBREVIATIONS = Set.of(
            "mr.", "mrs.", "ms.", "dr.", "st.", "jr.", "sr.", "prof.",
            "capt.", "sgt.", "lt.", "gen.", "adm.", "col.", "rev.", "vs.", "etc.", "e.g.", "i.e."
    );

    private static final Map<String, String> CONTROL_PHRASES = Map.ofEntries(
            Map.entry("to continue", "继续"),
            Map.entry("to skip", "跳过"),
            Map.entry("hold to skip", "长按跳过"),
            Map.entry("to select", "选择"),
            Map.entry("to confirm", "确认"),
            Map.entry("to choose option", "切换选项"),
            Map.entry("to choose an option", "切换选项"),
            Map.entry("to select option", "切换选项"),
            Map.entry("to select an option", "切换选项"),
            Map.entry("to pick option", "切换选项"),
            Map.entry("to change option", "切换选项"),
            Map.entry("to scroll", "切换选项"),
            Map.entry("to navigate", "切换选项"),
            Map.entry("scroll to select", "滚轮选择"),
            Map.entry("scroll to choose", "切换选项"),
            Map.entry("to close", "关闭"),
            Map.entry("to exit", "退出"),
            Map.entry("to leave", "离开"),
            Map.entry("to talk", "对话"),
            Map.entry("to interact", "交互"),
            Map.entry("to proceed", "继续"),
            Map.entry("to advance", "继续"),
            Map.entry("to speed up", "加速"),
            Map.entry("to finish", "完成"),
            Map.entry("to cancel", "取消"),
            Map.entry("to go back", "返回"),
            Map.entry("to back", "返回"),
            Map.entry("to return", "返回"),
            Map.entry("hold crouch to dismount", "按住潜行键下马"),
            Map.entry("crouch to dismount", "按潜行键下马"),
            Map.entry("hold shift to dismount", "按住 Shift 下马"),
            Map.entry("press shift to dismount", "按 Shift 下马"),
            Map.entry("hold to dismount", "长按下马"),
            Map.entry("to dismount", "下马"),
            Map.entry("dismount", "下马"),
            Map.entry("waiting...", "请稍候…"),
            Map.entry("waiting", "请稍候")
    );

    private static final Session DEFAULT_SESSION = new Session(
            TextTranslator::lookupDialogueLocal,
            TextTranslator::enqueueDialogueTranslation,
            TextTranslator::lookupDialogueNpcLocal,
            TextTranslator::enqueueDialogueNpc,
            TextTranslator::findDialoguePrefixLocal,
            TextTranslator::lookupDialogueTaggedMemory,
            TextTranslator::enqueueDialogueTagged,
            TextTranslator::cacheDialogueFull,
            TextTranslator::hasDialogueBackend,
            System::currentTimeMillis
    );

    private WynnDialogueTranslator() {
    }

    /** 收到新 overlayMessage 包时调用：记录模板并推进打字机状态机。 */
    public static void observe(Component raw) {
        DEFAULT_SESSION.observe(raw);
    }

    /** 清空对话会话与渲染缓存（退出对话框或重载词表时调用）。 */
    public static void clearSession() {
        DEFAULT_SESSION.clear();
    }

    /** 仅清空渲染组件缓存（词表重载时保留当前对话状态，下一帧按新译文重绘）。 */
    public static void clearRenderCache() {
        DEFAULT_SESSION.clearRenderCache();
    }

    /** 在 {@code Hud.extractOverlayMessage} 渲染阶段调用：按当前已就绪的本地/异步译文返回应绘制的组件。 */
    public static Component resolveForRender(Component raw, Font font) {
        if (raw == null || font == null) {
            return raw;
        }
        return DEFAULT_SESSION.resolveForRender(raw, new WynnDialogueInlinePresenter(font));
    }

    /** 兼容旧调用点。 */
    public static Component transform(Component original) {
        if (original == null) {
            return null;
        }
        observe(original);
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return original;
        }
        return resolveForRender(original, mc.font);
    }

    /** 翻译底部控制提示（如 "to confirm" -> "确认"、"to choose option" -> "切换选项"），全本地零 token。 */
    static String translateControlLocal(String controlText) {
        return translateControlLocal(controlText, null);
    }

    static String translateControlLocal(String controlText, LocalLookup fallbackLookup) {
        if (controlText == null || controlText.isBlank()) {
            return "";
        }
        String norm = WynnDialogueTextTemplate.normalize(controlText).toLowerCase(Locale.ROOT);
        String direct = CONTROL_PHRASES.get(norm);
        if (direct != null) {
            return direct;
        }
        if (norm.startsWith("press shift ")) {
            String tail = CONTROL_PHRASES.get(norm.substring("press shift ".length()));
            if (tail != null) {
                return "按 Shift " + tail;
            }
        }
        if (norm.startsWith("shift ")) {
            String tail = CONTROL_PHRASES.get(norm.substring("shift ".length()));
            if (tail != null) {
                return "Shift " + tail;
            }
        }
        if (norm.startsWith("press ")) {
            String tail = CONTROL_PHRASES.get(norm.substring("press ".length()));
            if (tail != null) {
                return tail;
            }
        }
        if (fallbackLookup != null) {
            String zh = fallbackLookup.lookup(controlText);
            if (zh != null && !zh.isBlank()) {
                return zh;
            }
        }
        return controlText;
    }

    /**
     * 润色 NPC 名牌译文：若旧缓存里残余了未翻的英文人名（如 "市长 alvin"），
     * 优先用本地词表/缓存的该词中文译名补齐（如 "alvin" -> "阿尔文" => "市长阿尔文"），
     * 否则至少恢复原文首字母大写（如 "fenor队长" -> "Fenor队长"）。
     */
    static String polishNpcName(String originalNpc, String translatedNpc, LocalLookup npcLookup) {
        if (originalNpc == null || originalNpc.isBlank() || translatedNpc == null || translatedNpc.isBlank()) {
            return translatedNpc == null ? "" : translatedNpc;
        }
        String out = translatedNpc;
        String[] words = originalNpc.split("[^A-Za-z]+");
        for (String w : words) {
            if (w.length() < 3) {
                continue;
            }
            String replacement = null;
            if (npcLookup != null) {
                String zhWord = npcLookup.lookup(w);
                if (zhWord != null && !zhWord.isBlank()
                        && Normalizer.hasCjk(zhWord) && !Normalizer.hasLatinLetter(zhWord)) {
                    replacement = zhWord.trim();
                }
            }
            if (replacement == null && Character.isUpperCase(w.charAt(0))) {
                replacement = w;
            }
            if (replacement == null) {
                continue;
            }
            out = replaceAsciiWordIgnoreCase(out, w, replacement);
        }
        return tightenCjkSpaces(out);
    }

    private static String replaceAsciiWordIgnoreCase(String text, String word, String replacement) {
        String lowerText = text.toLowerCase(Locale.ROOT);
        String lowerWord = word.toLowerCase(Locale.ROOT);
        int idx = lowerText.indexOf(lowerWord);
        if (idx < 0) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length() + 8);
        int cursor = 0;
        while (idx >= 0) {
            int end = idx + lowerWord.length();
            boolean leftOk = idx == 0 || !isAsciiLetter(text.charAt(idx - 1));
            boolean rightOk = end == text.length() || !isAsciiLetter(text.charAt(end));
            if (leftOk && rightOk) {
                sb.append(text, cursor, idx).append(replacement);
                cursor = end;
            }
            idx = lowerText.indexOf(lowerWord, end);
        }
        sb.append(text, cursor, text.length());
        return sb.toString();
    }

    private static String tightenCjkSpaces(String s) {
        if (s == null || s.indexOf(' ') < 0) {
            return s == null ? "" : s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' && !sb.isEmpty() && i + 1 < s.length()
                    && Normalizer.isCjk(sb.charAt(sb.length() - 1))
                    && Normalizer.isCjk(s.charAt(i + 1))) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }

    static String restoreNameCapitalization(String originalNpc, String translatedNpc) {
        return polishNpcName(originalNpc, translatedNpc, null);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    static boolean looksCompleteSentence(String text) {
        if (text == null || text.length() < 3) {
            return false;
        }
        char last = text.charAt(text.length() - 1);
        return last == '.' || last == '!' || last == '?' || last == '"'
                || last == '\u201D' || last == '\u2026' || last == ')' || last == ']';
    }

    private static boolean endsCleanSentence(String text) {
        if (text == null || text.length() < 12) {
            return false;
        }
        char last = text.charAt(text.length() - 1);
        if (last != '.' && last != '!' && last != '?') {
            return false;
        }
        if (last == '.' && text.charAt(text.length() - 2) == '.') {
            return false;
        }
        return !endsWithAbbreviation(text, text.length() - 1);
    }

    private static boolean endsWithPausePunct(String text) {
        if (text == null || text.length() < 2) {
            return false;
        }
        char last = text.charAt(text.length() - 1);
        return last == ',' || last == '-' || last == ':' || last == ';'
                || last == '\u2026'
                || (last == '.' && text.charAt(text.length() - 2) == '.');
    }

    private static boolean endsWithAbbreviation(String text, int dotIdx) {
        if (dotIdx <= 0 || text.charAt(dotIdx) != '.') {
            return false;
        }
        int start = dotIdx - 1;
        while (start > 0 && (isAsciiLetter(text.charAt(start - 1)) || text.charAt(start - 1) == '.')) {
            start--;
        }
        String word = text.substring(start, dotIdx + 1).toLowerCase(Locale.ROOT);
        return ABBREVIATIONS.contains(word);
    }

    static String stripColorTags(String text) {
        if (text == null || text.isEmpty() || text.indexOf('<') < 0) {
            return text == null ? "" : text;
        }
        return COLOR_TAG_ANY.matcher(text).replaceAll("");
    }

    record HighlightSpec(int id, String sourceText, Style style, boolean complete, double startRatio, double endRatio) {
    }

    record ColorApplyResult(List<WynnDialogueTextTemplate.StyledSpan> spans, boolean allCompleteMatched) {
    }

    record TaggedText(String plainText, String taggedText, List<HighlightSpec> highlights) {
        List<String> highlightSources() {
            if (highlights.isEmpty()) {
                return List.of();
            }
            List<String> out = new ArrayList<>(highlights.size());
            for (HighlightSpec h : highlights) {
                out.add(h.sourceText());
            }
            return List.copyOf(out);
        }
    }

    record StyledClause(
            String plainText,
            String taggedText,
            List<HighlightSpec> highlights,
            boolean complete
    ) {
        String cacheKey() {
            return Normalizer.cacheKey(Normalizer.clean(plainText));
        }

        List<String> highlightSources() {
            if (highlights.isEmpty()) {
                return List.of();
            }
            List<String> out = new ArrayList<>(highlights.size());
            for (HighlightSpec h : highlights) {
                out.add(h.sourceText());
            }
            return List.copyOf(out);
        }
    }

    /** 把一段彩色样式文本构建成带 {@code <c1>...</c1>} 标记的原文与高亮清单。 */
    static TaggedText buildTaggedFromSpans(
            List<WynnDialogueTextTemplate.StyledSpan> spans,
            Style baseStyle,
            boolean tailSpanComplete
    ) {
        if (spans == null || spans.isEmpty()) {
            return new TaggedText("", "", List.of());
        }
        StringBuilder plain = new StringBuilder();
        StringBuilder tagged = new StringBuilder();
        List<HighlightSpec> highlights = new ArrayList<>();
        Style base = baseStyle == null ? Style.EMPTY : baseStyle;
        int totalLen = 0;
        for (WynnDialogueTextTemplate.StyledSpan span : spans) {
            if (span != null) {
                totalLen += span.text().length();
            }
        }
        int safeTotal = Math.max(1, totalLen);
        int pos = 0;
        for (int i = 0; i < spans.size(); i++) {
            WynnDialogueTextTemplate.StyledSpan span = spans.get(i);
            String txt = span.text();
            if (txt.isEmpty()) {
                continue;
            }
            int spanStart = pos;
            pos += txt.length();
            plain.append(txt);
            if (WynnDialogueTextTemplate.sameVisualStyle(span.style(), base) || txt.isBlank()) {
                tagged.append(txt);
                continue;
            }
            int s = 0;
            int e = txt.length();
            while (s < e && Character.isWhitespace(txt.charAt(s))) {
                s++;
            }
            while (e > s && Character.isWhitespace(txt.charAt(e - 1))) {
                e--;
            }
            if (s >= e) {
                tagged.append(txt);
                continue;
            }
            String core = txt.substring(s, e);
            int id = highlights.size() + 1;
            boolean spanComplete = tailSpanComplete || (i < spans.size() - 1);
            double startRatio = (spanStart + s) / (double) safeTotal;
            double endRatio = (spanStart + e) / (double) safeTotal;
            highlights.add(new HighlightSpec(id, core, span.style(), spanComplete, startRatio, endRatio));
            tagged.append(txt, 0, s)
                    .append("<c").append(id).append('>')
                    .append(core)
                    .append("</c").append(id).append('>')
                    .append(txt, e, txt.length());
        }
        return new TaggedText(plain.toString(), tagged.toString(), List.copyOf(highlights));
    }

    /** 按完整句边界把正文切分为若干已完结分句 + 1 个末尾活跃分句（完整保留每字原色）。 */
    static List<StyledClause> splitStyledClauses(
            List<WynnDialogueTextTemplate.StyledSpan> bodySpans,
            Style baseStyle,
            boolean tailSettled
    ) {
        if (bodySpans == null || bodySpans.isEmpty()) {
            return List.of();
        }
        StringBuilder flat = new StringBuilder();
        List<Style> styles = new ArrayList<>();
        Style base = baseStyle == null ? Style.EMPTY : baseStyle;
        for (WynnDialogueTextTemplate.StyledSpan span : bodySpans) {
            if (span == null || span.text().isEmpty()) {
                continue;
            }
            Style st = span.style() == null ? base : span.style();
            String t = span.text();
            for (int i = 0; i < t.length(); i++) {
                flat.append(t.charAt(i));
                styles.add(st);
            }
        }
        String text = flat.toString();
        int len = text.length();
        List<StyledClause> clauses = new ArrayList<>();
        int clauseStart = 0;
        while (clauseStart < len && Character.isWhitespace(text.charAt(clauseStart))) {
            clauseStart++;
        }
        for (int i = clauseStart; i < len; i++) {
            char c = text.charAt(i);
            int breakEnd = -1;
            int minClause = MIN_CLAUSE_LENGTH;

            if (c == '!' || c == '?') {
                breakEnd = i + 1;
            } else if (c == '\u2026') {
                breakEnd = i + 1;
                minClause = MIN_ELLIPSIS_CLAUSE_LENGTH;
            } else if (c == '.') {
                if (i + 2 < len && text.charAt(i + 1) == '.' && text.charAt(i + 2) == '.') {
                    // 省略号 "..." 结束点（如 "...ploys soon... but I can't..."），提前拆句加速首字出现
                    int ellEnd = i + 3;
                    while (ellEnd < len && text.charAt(ellEnd) == '.') {
                        ellEnd++;
                    }
                    breakEnd = ellEnd;
                    minClause = MIN_ELLIPSIS_CLAUSE_LENGTH;
                } else if ((i > 0 && text.charAt(i - 1) == '.') || (i + 1 < len && text.charAt(i + 1) == '.')) {
                    continue;
                } else if (i > 0 && i + 1 < len && Character.isDigit(text.charAt(i - 1)) && Character.isDigit(text.charAt(i + 1))) {
                    continue;
                } else if (endsWithAbbreviation(text, i)) {
                    continue;
                } else {
                    breakEnd = i + 1;
                }
            } else if (c == ';') {
                breakEnd = i + 1;
                minClause = MIN_SOFT_CLAUSE_LENGTH;
            } else if ((c == '-' || c == '\u2014') && i > clauseStart && Character.isWhitespace(text.charAt(i - 1))) {
                breakEnd = i + 1;
                minClause = MIN_SOFT_CLAUSE_LENGTH;
            } else if (c == ',' && (i + 1 - clauseStart) >= MIN_CONJ_COMMA_CLAUSE_LENGTH) {
                int clauseLen = i + 1 - clauseStart;
                int peek = i + 1;
                while (peek < len && Character.isWhitespace(text.charAt(peek))) {
                    peek++;
                }
                if (clauseLen >= MIN_COMMA_CLAUSE_LENGTH
                        || (peek < len && CLAUSE_CONJUNCTION.matcher(text.substring(peek)).find())) {
                    breakEnd = i + 1;
                    minClause = clauseLen >= MIN_COMMA_CLAUSE_LENGTH
                            ? MIN_COMMA_CLAUSE_LENGTH
                            : MIN_CONJ_COMMA_CLAUSE_LENGTH;
                }
            }

            if (breakEnd < 0) {
                continue;
            }
            int endIdx = breakEnd;
            while (endIdx < len) {
                char close = text.charAt(endIdx);
                if (close == '"' || close == '\u201D' || close == '\'' || close == '\u2019'
                        || close == ')' || close == ']') {
                    endIdx++;
                } else {
                    break;
                }
            }
            if (endIdx - clauseStart < minClause) {
                if (breakEnd > i + 1) {
                    i = breakEnd - 1;
                }
                continue;
            }
            if (endIdx >= len || !Character.isWhitespace(text.charAt(endIdx))) {
                if (breakEnd > i + 1) {
                    i = breakEnd - 1;
                }
                continue;
            }
            int nextStart = endIdx;
            while (nextStart < len && Character.isWhitespace(text.charAt(nextStart))) {
                nextStart++;
            }
            if (nextStart >= len) {
                continue;
            }
            List<WynnDialogueTextTemplate.StyledSpan> sliceSpans = sliceCharStyles(text, styles, clauseStart, endIdx);
            TaggedText tagged = buildTaggedFromSpans(sliceSpans, base, true);
            clauses.add(new StyledClause(tagged.plainText(), tagged.taggedText(), tagged.highlights(), true));
            clauseStart = nextStart;
            i = nextStart - 1;
        }
        int tailEnd = len;
        while (tailEnd > clauseStart && Character.isWhitespace(text.charAt(tailEnd - 1))) {
            tailEnd--;
        }
        if (tailEnd > clauseStart) {
            List<WynnDialogueTextTemplate.StyledSpan> tailSpans = sliceCharStyles(text, styles, clauseStart, tailEnd);
            TaggedText tagged = buildTaggedFromSpans(tailSpans, base, tailSettled);
            clauses.add(new StyledClause(tagged.plainText(), tagged.taggedText(), tagged.highlights(), false));
        }
        return List.copyOf(clauses);
    }

    private static List<WynnDialogueTextTemplate.StyledSpan> sliceCharStyles(
            String text,
            List<Style> styles,
            int start,
            int end
    ) {
        List<WynnDialogueTextTemplate.StyledSpan> out = new ArrayList<>();
        int i = start;
        while (i < end) {
            Style st = styles.get(i);
            int j = i + 1;
            while (j < end && WynnDialogueTextTemplate.sameVisualStyle(st, styles.get(j))) {
                j++;
            }
            out.add(new WynnDialogueTextTemplate.StyledSpan(text.substring(i, j), st));
            i = j;
        }
        return out;
    }

    /**
     * 把译文还原成与原版一致的彩色分段：
     * <ul>
     *   <li>若译文含 {@code <c1>...</c1>} 标签，直接按编号套回原版高亮样式并剥净标签；</li>
     *   <li>若译文为本地缓存纯中文，依次尝试原文精确匹配、本地词典/缓存短语匹配（自动去冠词），必要时异步补查一次短语以点亮高亮色。</li>
     * </ul>
     */
    static ColorApplyResult applyInlineColorsDetailed(
            String zh,
            Style baseStyle,
            List<HighlightSpec> highlights,
            LocalLookup localLookup,
            Enqueuer enqueuer,
            boolean hasBackend,
            Set<String> requestedHighlights
    ) {
        if (zh == null || zh.isEmpty()) {
            return new ColorApplyResult(List.of(), true);
        }
        Style base = baseStyle == null ? Style.EMPTY : baseStyle;
        if (highlights == null || highlights.isEmpty()) {
            String clean = stripColorTags(zh);
            return new ColorApplyResult(
                    clean.isEmpty() ? List.of() : List.of(new WynnDialogueTextTemplate.StyledSpan(clean, base)),
                    true
            );
        }

        // 路径 A：包含成对 <cN>...</cN> 标签（新鲜 API 译文或内存记忆，100% 精准着色）
        if (zh.contains("<c") && zh.contains("</c")) {
            Matcher m = COLOR_TAG_PAIR.matcher(zh);
            List<WynnDialogueTextTemplate.StyledSpan> out = new ArrayList<>();
            int cursor = 0;
            boolean matchedAny = false;
            while (m.find()) {
                matchedAny = true;
                if (m.start() > cursor) {
                    appendMerged(out, stripColorTags(zh.substring(cursor, m.start())), base);
                }
                Style spanStyle = base;
                try {
                    int id = Integer.parseInt(m.group(1));
                    if (id >= 1 && id <= highlights.size()) {
                        spanStyle = highlights.get(id - 1).style();
                    }
                } catch (NumberFormatException ignored) {
                }
                appendMerged(out, stripColorTags(m.group(2)), spanStyle);
                cursor = m.end();
            }
            if (matchedAny) {
                if (cursor < zh.length()) {
                    appendMerged(out, stripColorTags(zh.substring(cursor)), base);
                }
                if (!out.isEmpty()) {
                    return new ColorApplyResult(List.copyOf(out), true);
                }
            }
        }

        // 路径 B：纯中文（本地缓存 / 导入词库 / 模式 1 前缀命中）
        String plain = stripColorTags(zh);
        if (plain.isEmpty()) {
            return new ColorApplyResult(List.of(), true);
        }
        int n = plain.length();
        Style[] perChar = new Style[n];
        Arrays.fill(perChar, base);
        boolean[] used = new boolean[n];
        int searchFrom = 0;
        boolean allCompleteMatched = true;

        for (HighlightSpec hl : highlights) {
            String core = trimOuterPunct(hl.sourceText());
            if (core.isEmpty()) {
                continue;
            }
            List<String> candidates = new ArrayList<>(6);
            if (hl.sourceText().length() >= 2) {
                candidates.add(hl.sourceText());
            }
            if (!core.equals(hl.sourceText()) && core.length() >= 2) {
                candidates.add(core);
            }
            if (localLookup != null) {
                addLookupCandidates(candidates, localLookup.lookup(hl.sourceText()));
                if (!core.equals(hl.sourceText())) {
                    addLookupCandidates(candidates, localLookup.lookup(core));
                }
                String strippedArt = LEADING_ARTICLE.matcher(core).replaceFirst("").trim();
                if (!strippedArt.isEmpty() && !strippedArt.equalsIgnoreCase(core)) {
                    addLookupCandidates(candidates, localLookup.lookup(strippedArt));
                }
            }

            // 1. 精确短语匹配
            int[] found = findFirstCandidate(plain, used, candidates, searchFrom);
            // 2. 多词锚点匹配（如 "Supply"->"补给" + "Delivery"->"运送" 命中 "补给和运送"）
            if (found == null && localLookup != null) {
                found = findWordAnchorSpan(plain, used, core, localLookup, searchFrom);
            }
            // 3. 汉字重叠模糊窗口匹配（如 "补给与配送" 命中同位置的 "补给和运送"）
            if (found == null) {
                found = findFuzzyCjkWindow(plain, used, candidates, hl.startRatio(), hl.endRatio());
            }

            if (found != null) {
                for (int i = found[0]; i < found[1]; i++) {
                    perChar[i] = hl.style();
                    used[i] = true;
                }
                searchFrom = found[1];
            } else {
                if (hl.complete()) {
                    allCompleteMatched = false;
                }
                if (hl.complete() && hasBackend && enqueuer != null
                        && Normalizer.hasLatinLetter(core) && core.length() >= 3) {
                    String reqKey = Normalizer.cacheKey(Normalizer.clean(core));
                    if (!reqKey.isEmpty() && (requestedHighlights == null || requestedHighlights.add(reqKey))) {
                        enqueuer.enqueue(core);
                    }
                }
            }
        }
        return new ColorApplyResult(mergePerCharStyles(plain, perChar), allCompleteMatched);
    }

    static List<WynnDialogueTextTemplate.StyledSpan> applyInlineColors(
            String zh,
            Style baseStyle,
            List<HighlightSpec> highlights,
            LocalLookup localLookup,
            Enqueuer enqueuer,
            boolean hasBackend,
            Set<String> requestedHighlights
    ) {
        return applyInlineColorsDetailed(
                zh, baseStyle, highlights, localLookup, enqueuer, hasBackend, requestedHighlights).spans();
    }

    /** 拆分英文内容词各自查本地译名，若 2 个及以上词在译文中紧密出现则合成高亮区间（如 Supply+Delivery -> 补给和运送）。 */
    private static int[] findWordAnchorSpan(
            String plain,
            boolean[] used,
            String englishCore,
            LocalLookup localLookup,
            int preferFrom
    ) {
        String[] rawWords = englishCore.split("[^A-Za-z0-9']+");
        List<String> wordZh = new ArrayList<>();
        for (String w : rawWords) {
            if (w.length() < 3 || STOP_WORDS.contains(w.toLowerCase(Locale.ROOT))) {
                continue;
            }
            String zh = localLookup.lookup(w);
            if (zh != null && !zh.isBlank()) {
                String clean = trimOuterPunct(stripColorTags(zh));
                if (!clean.isEmpty() && Normalizer.hasCjk(clean)) {
                    wordZh.add(clean);
                }
            }
        }
        if (wordZh.size() < 2) {
            return null;
        }
        int firstStart = -1;
        int lastEnd = -1;
        int matchedWords = 0;
        int sumWordLen = 0;
        int cursor = preferFrom;
        String lowerPlain = plain.toLowerCase(Locale.ROOT);
        for (String w : wordZh) {
            int idx = findUnusedMatch(lowerPlain, used, w.toLowerCase(Locale.ROOT), cursor);
            if (idx < 0 && cursor > 0) {
                idx = findUnusedMatch(lowerPlain, used, w.toLowerCase(Locale.ROOT), 0);
            }
            if (idx >= 0) {
                if (firstStart < 0 || idx < firstStart) {
                    firstStart = idx;
                }
                lastEnd = Math.max(lastEnd, idx + w.length());
                cursor = idx + w.length();
                matchedWords++;
                sumWordLen += w.length();
            }
        }
        if (matchedWords >= 2 && firstStart >= 0 && lastEnd > firstStart
                && (lastEnd - firstStart) <= sumWordLen + 4) {
            for (int i = firstStart; i < lastEnd; i++) {
                if (used[i]) {
                    return null;
                }
            }
            return new int[]{firstStart, lastEnd};
        }
        return null;
    }

    /** 按汉字字符重叠度 + 英文相对位置查找最相近的中文高亮区间（解决同义词微差如“补给与配送”vs“补给和运送”）。 */
    private static int[] findFuzzyCjkWindow(
            String plain,
            boolean[] used,
            List<String> candidates,
            double startRatio,
            double endRatio
    ) {
        int plainLen = plain.length();
        double targetCenter = ((startRatio + endRatio) * 0.5) * plainLen;
        int[] best = null;
        double bestScore = 0.0;

        for (String cand : candidates) {
            if (cand == null || cand.length() < 2 || !Normalizer.hasCjk(cand)) {
                continue;
            }
            Set<Character> candChars = new HashSet<>();
            for (int i = 0; i < cand.length(); i++) {
                char c = cand.charAt(i);
                if (Normalizer.isCjk(c)) {
                    candChars.add(c);
                }
            }
            if (candChars.size() < 2) {
                continue;
            }
            int minW = Math.max(2, cand.length() - 1);
            int maxW = Math.min(plainLen, cand.length() + 2);
            for (int w = minW; w <= maxW; w++) {
                for (int s = 0; s + w <= plainLen; s++) {
                    int e = s + w;
                    if (isTrimPunct(plain.charAt(s)) || isTrimPunct(plain.charAt(e - 1))) {
                        continue;
                    }
                    boolean blocked = false;
                    int winCjk = 0;
                    Set<Character> seenShared = null;
                    for (int k = s; k < e; k++) {
                        if (used[k]) {
                            blocked = true;
                            break;
                        }
                        char ch = plain.charAt(k);
                        if (Normalizer.isCjk(ch)) {
                            winCjk++;
                            if (candChars.contains(ch)) {
                                if (seenShared == null) {
                                    seenShared = new HashSet<>();
                                }
                                seenShared.add(ch);
                            }
                        }
                    }
                    if (blocked || seenShared == null || seenShared.size() < 2) {
                        continue;
                    }
                    double overlap = seenShared.size() / (double) Math.max(candChars.size(), winCjk);
                    if (overlap < 0.50) {
                        continue;
                    }
                    double centerDist = Math.abs(((s + e) * 0.5) - targetCenter) / Math.max(1.0, plainLen);
                    double score = overlap - centerDist * 0.15;
                    if (score > bestScore) {
                        bestScore = score;
                        best = new int[]{s, e};
                    }
                }
            }
        }
        return best;
    }

    private static void addLookupCandidates(List<String> out, String zh) {
        if (zh == null || zh.isBlank()) {
            return;
        }
        String clean = stripColorTags(zh).trim();
        if (!clean.isEmpty() && !out.contains(clean)) {
            out.add(clean);
        }
        String trimmed = trimOuterPunct(clean);
        if (!trimmed.isEmpty() && !trimmed.equals(clean) && !out.contains(trimmed)) {
            out.add(trimmed);
        }
    }

    private static int[] findFirstCandidate(String plain, boolean[] used, List<String> candidates, int preferFrom) {
        String lowerPlain = plain.toLowerCase(Locale.ROOT);
        for (String cand : candidates) {
            if (cand == null || cand.isEmpty() || cand.length() > plain.length()) {
                continue;
            }
            String lowerCand = cand.toLowerCase(Locale.ROOT);
            int idx = findUnusedMatch(lowerPlain, used, lowerCand, preferFrom);
            if (idx < 0 && preferFrom > 0) {
                idx = findUnusedMatch(lowerPlain, used, lowerCand, 0);
            }
            if (idx >= 0) {
                return new int[]{idx, idx + cand.length()};
            }
        }
        return null;
    }

    private static int findUnusedMatch(String lowerPlain, boolean[] used, String lowerCand, int from) {
        int idx = lowerPlain.indexOf(lowerCand, from);
        while (idx >= 0) {
            int end = idx + lowerCand.length();
            boolean overlap = false;
            for (int i = idx; i < end; i++) {
                if (used[i]) {
                    overlap = true;
                    break;
                }
            }
            if (!overlap) {
                return idx;
            }
            idx = lowerPlain.indexOf(lowerCand, idx + 1);
        }
        return -1;
    }

    private static String trimOuterPunct(String s) {
        if (s == null) {
            return "";
        }
        int start = 0;
        int end = s.length();
        while (start < end && isTrimPunct(s.charAt(start))) {
            start++;
        }
        while (end > start && isTrimPunct(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end).trim();
    }

    private static boolean isTrimPunct(char c) {
        return Character.isWhitespace(c) || ".,!?;:\"'()[]{}，。！？；：“”‘’（）【】…".indexOf(c) >= 0;
    }

    private static void appendMerged(List<WynnDialogueTextTemplate.StyledSpan> out, String text, Style style) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Style st = style == null ? Style.EMPTY : style;
        if (!out.isEmpty() && WynnDialogueTextTemplate.sameVisualStyle(out.getLast().style(), st)) {
            WynnDialogueTextTemplate.StyledSpan last = out.getLast();
            out.set(out.size() - 1, new WynnDialogueTextTemplate.StyledSpan(last.text() + text, last.style()));
            return;
        }
        out.add(new WynnDialogueTextTemplate.StyledSpan(text, st));
    }

    private static List<WynnDialogueTextTemplate.StyledSpan> mergePerCharStyles(String text, Style[] styles) {
        List<WynnDialogueTextTemplate.StyledSpan> out = new ArrayList<>();
        int i = 0;
        int n = text.length();
        while (i < n) {
            Style st = styles[i];
            int j = i + 1;
            while (j < n && WynnDialogueTextTemplate.sameVisualStyle(st, styles[j])) {
                j++;
            }
            out.add(new WynnDialogueTextTemplate.StyledSpan(text.substring(i, j), st));
            i = j;
        }
        return List.copyOf(out);
    }

    static int codePointCount(List<WynnDialogueTextTemplate.StyledSpan> spans) {
        int total = 0;
        for (WynnDialogueTextTemplate.StyledSpan span : spans) {
            if (span != null && !span.text().isEmpty()) {
                total += span.text().codePointCount(0, span.text().length());
            }
        }
        return total;
    }

    static String plainTextOf(List<WynnDialogueTextTemplate.StyledSpan> spans) {
        StringBuilder sb = new StringBuilder();
        for (WynnDialogueTextTemplate.StyledSpan span : spans) {
            if (span != null && !span.text().isEmpty()) {
                sb.append(span.text());
            }
        }
        return sb.toString();
    }

    /** 按代码点数裁剪彩色分段（逐字打字机揭示期间完整保留每字颜色）。 */
    static List<WynnDialogueTextTemplate.StyledSpan> sliceStyledSpans(
            List<WynnDialogueTextTemplate.StyledSpan> spans,
            int maxCodePoints
    ) {
        if (spans == null || spans.isEmpty() || maxCodePoints <= 0) {
            return List.of();
        }
        List<WynnDialogueTextTemplate.StyledSpan> out = new ArrayList<>(spans.size());
        int remaining = maxCodePoints;
        for (WynnDialogueTextTemplate.StyledSpan span : spans) {
            if (remaining <= 0) {
                break;
            }
            String txt = span.text();
            if (txt.isEmpty()) {
                continue;
            }
            int cpCount = txt.codePointCount(0, txt.length());
            if (cpCount <= remaining) {
                out.add(span);
                remaining -= cpCount;
            } else {
                int cutOffset = txt.offsetByCodePoints(0, remaining);
                out.add(new WynnDialogueTextTemplate.StyledSpan(txt.substring(0, cutOffset), span.style()));
                remaining = 0;
            }
        }
        return List.copyOf(out);
    }

    private static int commonCodePointPrefix(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int ia = 0;
        int ib = 0;
        int count = 0;
        while (ia < a.length() && ib < b.length()) {
            int ca = a.codePointAt(ia);
            int cb = b.codePointAt(ib);
            if (ca != cb) {
                break;
            }
            ia += Character.charCount(ca);
            ib += Character.charCount(cb);
            count++;
        }
        return count;
    }

    @FunctionalInterface
    interface LocalLookup {
        String lookup(String text);
    }

    @FunctionalInterface
    interface Enqueuer {
        void enqueue(String text);
    }

    @FunctionalInterface
    interface PrefixLookup {
        TranslationCache.PrefixMatch find(String prefix);
    }

    @FunctionalInterface
    interface TaggedLookup {
        String lookupTagged(String plainEn);
    }

    @FunctionalInterface
    interface TaggedEnqueuer {
        void enqueueTagged(String plainEn, String taggedEn, List<String> highlightSources);
    }

    @FunctionalInterface
    interface FullCacher {
        void save(String originalEn, String plainZh);
    }

    @FunctionalInterface
    interface Clock {
        long nowMs();
    }

    /** 可离线单测的对话状态机（线程安全，渲染线程高频调用零多余分配）。 */
    static final class Session {
        private final LocalLookup localLookup;
        private final Enqueuer enqueuer;
        private final LocalLookup npcLookup;
        private final Enqueuer npcEnqueuer;
        private final PrefixLookup prefixLookup;
        private final TaggedLookup taggedLookup;
        private final TaggedEnqueuer taggedEnqueuer;
        private final FullCacher fullCacher;
        private final BooleanSupplier backendAvailable;
        private final Clock clock;

        private Component lastObservedRaw;
        private WynnDialogueTextTemplate lastTemplate;

        private String lastNpc = "";
        private String npcRequestedFor = "";

        private String lastBody = "";
        private long pageStartMs = 0L;
        private long lastBodyChangeMs = 0L;
        private long firstRequestMs = 0L;
        private boolean bodyGrowing = false;
        private boolean everGrew = false;
        private boolean fastForwarded = false;

        // Mode 1: 本地完整句前缀锁定
        private TranslationCache.PrefixMatch lockedPrefix;
        private String lastPrefixCheckedBody = "";

        // Mode 2: 逐分句请求去重 + 整句回写标记
        private final Set<String> requestedClauses = new HashSet<>();
        private final Set<String> requestedHighlights = new HashSet<>();
        private final Set<String> requestedTaggedUpgrades = new HashSet<>();
        private boolean fullSentenceCached = false;

        // 中文打字机揭示状态
        private int revealedChars = 0;
        private long lastRevealMs = 0L;
        private String lastTargetPlainZh = "";

        private List<String> lastChoices = List.of();
        private final Set<String> choicesRequested = new HashSet<>();
        private final Set<String> controlsRequested = new HashSet<>();

        // O(1) 渲染缓存
        private Component cachedRaw;
        private String cachedNpcDisp;
        private boolean cachedBodyOverride;
        private List<WynnDialogueTextTemplate.StyledSpan> cachedBodySpans;
        private List<String> cachedChoicesDisp;
        private List<String> cachedControlsDisp;
        private Component cachedRendered;

        Session(LocalLookup localLookup, Enqueuer enqueuer, Clock clock) {
            this(
                    localLookup,
                    enqueuer,
                    localLookup,
                    enqueuer,
                    prefix -> null,
                    plain -> null,
                    (plain, tagged, hl) -> enqueuer.enqueue(plain),
                    (en, zh) -> {},
                    () -> true,
                    clock
            );
        }

        Session(
                LocalLookup localLookup,
                Enqueuer enqueuer,
                PrefixLookup prefixLookup,
                TaggedLookup taggedLookup,
                TaggedEnqueuer taggedEnqueuer,
                FullCacher fullCacher,
                BooleanSupplier backendAvailable,
                Clock clock
        ) {
            this(localLookup, enqueuer, localLookup, enqueuer,
                    prefixLookup, taggedLookup, taggedEnqueuer, fullCacher, backendAvailable, clock);
        }

        Session(
                LocalLookup localLookup,
                Enqueuer enqueuer,
                LocalLookup npcLookup,
                Enqueuer npcEnqueuer,
                PrefixLookup prefixLookup,
                TaggedLookup taggedLookup,
                TaggedEnqueuer taggedEnqueuer,
                FullCacher fullCacher,
                BooleanSupplier backendAvailable,
                Clock clock
        ) {
            this.localLookup = localLookup;
            this.enqueuer = enqueuer;
            this.npcLookup = npcLookup;
            this.npcEnqueuer = npcEnqueuer;
            this.prefixLookup = prefixLookup;
            this.taggedLookup = taggedLookup;
            this.taggedEnqueuer = taggedEnqueuer;
            this.fullCacher = fullCacher;
            this.backendAvailable = backendAvailable;
            this.clock = clock;
        }

        synchronized void clear() {
            lastObservedRaw = null;
            lastTemplate = null;
            lastNpc = "";
            npcRequestedFor = "";
            resetBodyPage("", 0L);
            lastChoices = List.of();
            choicesRequested.clear();
            controlsRequested.clear();
            clearRenderCache();
        }

        private void resetBodyPage(String newBody, long now) {
            lastBody = newBody;
            pageStartMs = now;
            lastBodyChangeMs = now;
            firstRequestMs = 0L;
            bodyGrowing = false;
            everGrew = false;
            fastForwarded = false;
            lockedPrefix = null;
            lastPrefixCheckedBody = "";
            requestedClauses.clear();
            requestedHighlights.clear();
            requestedTaggedUpgrades.clear();
            fullSentenceCached = false;
            revealedChars = 0;
            lastRevealMs = now;
            lastTargetPlainZh = "";
        }

        synchronized void clearRenderCache() {
            cachedRaw = null;
            cachedNpcDisp = null;
            cachedBodyOverride = false;
            cachedBodySpans = null;
            cachedChoicesDisp = null;
            cachedControlsDisp = null;
            cachedRendered = null;
        }

        synchronized WynnDialogueTextTemplate observe(Component raw) {
            if (raw == null) {
                clear();
                return null;
            }
            if (raw == lastObservedRaw && lastTemplate != null) {
                return lastTemplate;
            }
            WynnDialogueTextTemplate template = WynnDialogueTextTemplateParser.parse(raw);
            lastObservedRaw = raw;
            lastTemplate = template;
            if (template == null) {
                return null;
            }
            long now = clock.nowMs();
            boolean hasBackend = backendAvailable.getAsBoolean();

            // 1. Nameplate（静态，用 NPC 专用查询，不受在线玩家名掩码干扰）
            String npc = template.npcName();
            if (!npc.equals(lastNpc)) {
                lastNpc = npc;
                npcRequestedFor = "";
            }
            if (!npc.isBlank() && npcLookup.lookup(npc) == null && hasBackend && !npc.equals(npcRequestedFor)) {
                npcRequestedFor = npc;
                npcEnqueuer.enqueue(npc);
            }

            // 2. Body 状态机推进（区分同页逐字增长、Shift 快进与翻到新页）
            String body = template.dialogue();
            if (!body.equals(lastBody)) {
                boolean isPrefixGrowth = !lastBody.isEmpty()
                        && body.length() > lastBody.length()
                        && body.startsWith(lastBody);
                if (isPrefixGrowth) {
                    // 仅在玩家真正按 Shift 跳过整段（单 tick 跳增 >= 28 字符且到句末）时才快进，避免普通网络波动误关打字机
                    boolean jump = (body.length() - lastBody.length() >= 28) && looksCompleteSentence(body);
                    if (jump) {
                        fastForwarded = true;
                        bodyGrowing = false;
                    } else {
                        bodyGrowing = true;
                        everGrew = true;
                    }
                    lastBody = body;
                    lastBodyChangeMs = now;
                } else {
                    // 全新对话页
                    resetBodyPage(body, now);
                }
            }

            // 3. Choices（选项整批出现，不走打字机，立即逐条查/排队）
            List<String> choiceTexts = template.choices().stream()
                    .map(WynnDialogueTextTemplate.ChoiceSlot::readableText)
                    .toList();
            if (!choiceTexts.equals(lastChoices)) {
                lastChoices = choiceTexts;
                choicesRequested.clear();
            }
            if (hasBackend) {
                for (String ch : choiceTexts) {
                    if (!ch.isBlank() && localLookup.lookup(ch) == null && choicesRequested.add(ch)) {
                        enqueuer.enqueue(ch);
                    }
                }
            }
            return template;
        }

        synchronized Component resolveForRender(Component raw, WynnDialogueInlinePresenter presenter) {
            if (raw == null || presenter == null) {
                return raw;
            }
            WynnDialogueTextTemplate template = (raw == lastObservedRaw && lastTemplate != null)
                    ? lastTemplate
                    : observe(raw);
            if (template == null) {
                return raw;
            }

            long now = clock.nowMs();
            boolean hasBackend = backendAvailable.getAsBoolean();

            // 1. Nameplate（使用 NPC 专用查询并自动补齐残余英文人名）
            String origNpc = template.npcName();
            String dispNpc = origNpc;
            if (!origNpc.isBlank()) {
                String zhNpc = npcLookup.lookup(origNpc);
                if (zhNpc != null && !zhNpc.isBlank()) {
                    dispNpc = polishNpcName(origNpc, zhNpc, npcLookup);
                } else if (hasBackend && !origNpc.equals(npcRequestedFor)) {
                    npcRequestedFor = origNpc;
                    npcEnqueuer.enqueue(origNpc);
                }
            }

            // 2. Body（Mode 1 同步打字机 + Mode 2 分句流式平滑打字机 + 行内原色）
            String origBody = template.dialogue();
            BodyDisplay bodyDisplay = resolveBody(template, origBody, now, hasBackend);

            // 3. Choices
            List<WynnDialoguePresentation.OptionPresentation> options = new ArrayList<>(template.choices().size());
            List<String> choiceDispList = new ArrayList<>(template.choices().size());
            boolean optionsPending = false;
            for (WynnDialogueTextTemplate.ChoiceSlot ch : template.choices()) {
                String origCh = ch.readableText();
                String dispCh = origCh;
                boolean chPending = false;
                if (!origCh.isBlank()) {
                    String zhCh = localLookup.lookup(origCh);
                    if (zhCh != null && !zhCh.isBlank()) {
                        dispCh = zhCh;
                    } else {
                        chPending = true;
                        optionsPending = true;
                        if (hasBackend && choicesRequested.add(origCh)) {
                            enqueuer.enqueue(origCh);
                        }
                    }
                }
                choiceDispList.add(dispCh);
                options.add(new WynnDialoguePresentation.OptionPresentation(
                        ch.index(), origCh, dispCh, chPending, ""));
            }

            // 4. Controls（支持底部多组按键提示与 hud/overlay/control 骑乘下马等提示）
            List<String> dispControls = new ArrayList<>(template.controls().size());
            for (WynnDialogueTextTemplate.ControlSlot ctrl : template.controls()) {
                String origCtrl = ctrl.readableText();
                String zhCtrl = translateControlLocal(origCtrl, localLookup);
                if (zhCtrl.equals(origCtrl) && hasBackend
                        && Normalizer.hasLatinLetter(origCtrl) && !Normalizer.isMostlyCjk(origCtrl)
                        && origCtrl.length() >= 4 && controlsRequested.add(origCtrl)) {
                    enqueuer.enqueue(origCtrl);
                }
                dispControls.add(zhCtrl);
            }
            String origControl = template.controlText();
            String dispControl = dispControls.isEmpty() ? "" : String.join(" | ", dispControls);

            // O(1) 渲染缓存命中：结果与上一帧一致直接返回，零分配
            if (raw == cachedRaw
                    && Objects.equals(dispNpc, cachedNpcDisp)
                    && bodyDisplay.overrideActive() == cachedBodyOverride
                    && Objects.equals(bodyDisplay.spans(), cachedBodySpans)
                    && Objects.equals(choiceDispList, cachedChoicesDisp)
                    && Objects.equals(dispControls, cachedControlsDisp)
                    && cachedRendered != null) {
                return cachedRendered;
            }

            String dispBodyPlain = bodyDisplay.overrideActive()
                    ? plainTextOf(bodyDisplay.spans())
                    : origBody;

            WynnDialoguePresentation presentation = new WynnDialoguePresentation(
                    0L, "", origNpc, dispNpc, origBody, dispBodyPlain,
                    bodyDisplay.overrideActive(), bodyDisplay.spans(),
                    options, origControl, dispControl, dispControls,
                    bodyDisplay.pending(), optionsPending, "", List.of(), "");
            Component rendered = presenter.render(template, presentation);
            Component finalOut = rendered == null ? raw : rendered;

            cachedRaw = raw;
            cachedNpcDisp = dispNpc;
            cachedBodyOverride = bodyDisplay.overrideActive();
            cachedBodySpans = bodyDisplay.spans();
            cachedChoicesDisp = List.copyOf(choiceDispList);
            cachedControlsDisp = List.copyOf(dispControls);
            cachedRendered = finalOut;
            return finalOut;
        }

        private BodyDisplay resolveBody(
                WynnDialogueTextTemplate template,
                String origBody,
                long now,
                boolean hasBackend
        ) {
            if (origBody.isBlank() || !Normalizer.hasLatinLetter(origBody) || Normalizer.isMostlyCjk(origBody)) {
                return BodyDisplay.keepOriginal(false);
            }

            Style baseStyle = template.baseBodyStyle();
            List<WynnDialogueTextTemplate.StyledSpan> bodySpans = template.bodySpans();
            boolean choicesPresent = !template.choices().isEmpty();
            long settleDelay = endsCleanSentence(origBody)
                    ? SENTENCE_SETTLE_MS
                    : endsWithPausePunct(origBody) ? PAUSE_SETTLE_MS : TYPEWRITER_SETTLE_MS;
            boolean settled = (now - lastBodyChangeMs) >= settleDelay;
            boolean completeNow = settled || choicesPresent || fastForwarded
                    || (!bodyGrowing && looksCompleteSentence(origBody));

            String origLower = Normalizer.cacheKey(Normalizer.clean(origBody));

            // 校验已锁定的 Mode 1 前缀是否仍与服务器最新包一致（若服务器提前停在更短句子上，则释放过长前缀转 Mode 2）
            if (lockedPrefix != null) {
                String lockedLower = Normalizer.cacheKey(Normalizer.clean(lockedPrefix.key()));
                if (!lockedLower.startsWith(origLower)
                        || (settled && origLower.length() + 6 < lockedLower.length() && lookupBestLocal(origBody) == null)) {
                    lockedPrefix = null;
                    lastPrefixCheckedBody = "";
                }
            }

            // 尝试精确本地命中（覆盖短句 < 8 字符与前缀链到达句末的情况；本页已由 Mode 2 分句落盘则保持分句精确着色）
            String exactZh = null;
            if (completeNow && !fullSentenceCached) {
                exactZh = lookupBestLocal(origBody);
            }

            // 尝试 Mode 1 前缀匹配（>= 6 字符，每个不同前缀仅扫描一次，尽早锁定同步打字机）
            if (exactZh == null && lockedPrefix == null
                    && origBody.length() >= 6 && !origBody.equals(lastPrefixCheckedBody)) {
                lastPrefixCheckedBody = origBody;
                TranslationCache.PrefixMatch match = prefixLookup.find(origBody);
                if (match != null && match.text() != null && !match.text().isBlank()) {
                    lockedPrefix = match;
                }
            }

            // ==================== MODE 1：本地命中 / 音效 1:1 同步打字机 ====================
            if (exactZh != null || lockedPrefix != null) {
                String targetZh;
                String matchedFullEn;
                if (exactZh != null) {
                    targetZh = exactZh;
                    matchedFullEn = origBody;
                } else {
                    String taggedMem = taggedLookup.lookupTagged(lockedPrefix.key());
                    targetZh = (taggedMem != null && !taggedMem.isBlank()) ? taggedMem : lockedPrefix.text();
                    matchedFullEn = lockedPrefix.key();
                }

                String matchedLower = Normalizer.cacheKey(Normalizer.clean(matchedFullEn));
                boolean serverReachedEnd = exactZh != null
                        || completeNow
                        || choicesPresent
                        || fastForwarded
                        || origLower.equals(matchedLower)
                        || origBody.length() >= matchedFullEn.length();

                TaggedText fullBodyTag = buildTaggedFromSpans(bodySpans, baseStyle, serverReachedEnd);
                ColorApplyResult colorRes = applyInlineColorsDetailed(
                        targetZh, baseStyle, fullBodyTag.highlights(),
                        localLookup, enqueuer, hasBackend, requestedHighlights);
                // 若旧纯文本缓存含高亮词且本地模糊匹配仍未命中，后台补发 1 次带 <c1> 标签的精准着色请求
                if (!colorRes.allCompleteMatched() && serverReachedEnd && hasBackend && !fullBodyTag.highlights().isEmpty()) {
                    String upgKey = Normalizer.cacheKey(Normalizer.clean(origBody));
                    if (!upgKey.isEmpty() && requestedTaggedUpgrades.add(upgKey)) {
                        taggedEnqueuer.enqueueTagged(origBody, fullBodyTag.taggedText(), fullBodyTag.highlightSources());
                    }
                }
                List<WynnDialogueTextTemplate.StyledSpan> fullStyled = colorRes.spans();
                String targetPlain = plainTextOf(fullStyled);
                int totalZhChars = codePointCount(fullStyled);
                if (totalZhChars <= 0) {
                    return BodyDisplay.keepOriginal(false);
                }

                reconcileRevealCursor(targetPlain, now);

                int syncCap;
                if (serverReachedEnd) {
                    syncCap = totalZhChars;
                } else {
                    double progress = origBody.length() / (double) Math.max(1, matchedFullEn.length());
                    int scaled = (int) Math.floor(progress * totalZhChars);
                    // 服务器仍在打字发声时最多揭示到倒数第 2 字，把最后 1 字留给服务器最后一拍音效，做到同起同停
                    syncCap = totalZhChars <= 1 ? 1 : Math.max(1, Math.min(totalZhChars - 1, scaled));
                }

                // 1 帧瞬间弹出的提示（无打字过程）或 Shift 快进直接显示全句；否则按音效拍点 1:1 同步推进
                boolean instantReveal = fastForwarded || (!everGrew && serverReachedEnd);
                advanceMode1Cursor(syncCap, now, instantReveal, serverReachedEnd);
                List<WynnDialogueTextTemplate.StyledSpan> visible = sliceStyledSpans(fullStyled, revealedChars);
                boolean stillTyping = revealedChars < totalZhChars || !serverReachedEnd;
                return BodyDisplay.override(visible, stillTyping);
            }

            // ==================== MODE 2：全新对话（并行分句流式翻译 + 平滑打字机） ====================
            List<StyledClause> clauses = splitStyledClauses(bodySpans, baseStyle, settled || choicesPresent || fastForwarded);
            List<WynnDialogueTextTemplate.StyledSpan> readyStyled = new ArrayList<>();
            StringBuilder readyPlain = new StringBuilder();
            boolean allClausesReady = !clauses.isEmpty();
            boolean displayOpen = true;

            for (StyledClause clause : clauses) {
                boolean readyToLookup = clause.complete() || completeNow;
                boolean readyToRequest = clause.complete() || settled || choicesPresent || fastForwarded;
                String clauseZh = readyToLookup ? lookupBestLocal(clause.plainText()) : null;
                if (clauseZh != null && !clauseZh.isBlank()) {
                    if (displayOpen) {
                        ColorApplyResult colorRes = applyInlineColorsDetailed(
                                clauseZh, baseStyle, clause.highlights(),
                                localLookup, enqueuer, hasBackend, requestedHighlights);
                        if (!colorRes.allCompleteMatched() && hasBackend
                                && (clause.complete() || completeNow) && !clause.highlights().isEmpty()) {
                            String upgKey = clause.cacheKey();
                            if (!upgKey.isEmpty() && requestedTaggedUpgrades.add(upgKey)) {
                                taggedEnqueuer.enqueueTagged(
                                        clause.plainText(), clause.taggedText(), clause.highlightSources());
                            }
                        }
                        for (WynnDialogueTextTemplate.StyledSpan s : colorRes.spans()) {
                            appendMerged(readyStyled, s.text(), s.style());
                        }
                        readyPlain.append(plainTextOf(colorRes.spans()));
                    }
                } else {
                    allClausesReady = false;
                    displayOpen = false;
                    if (readyToRequest && hasBackend && Normalizer.hasLatinLetter(clause.plainText())) {
                        String reqKey = clause.cacheKey();
                        if (!reqKey.isEmpty() && requestedClauses.add(reqKey)) {
                            if (firstRequestMs == 0L) {
                                firstRequestMs = now;
                            }
                            if (clause.highlights().isEmpty()) {
                                enqueuer.enqueue(clause.plainText());
                            } else {
                                taggedEnqueuer.enqueueTagged(
                                        clause.plainText(), clause.taggedText(), clause.highlightSources());
                            }
                        }
                    }
                }
            }

            // 多分句全部就绪且正文已稳定 -> 把整句持久化写回本地缓存，下次直接走 Mode 1 0 token！
            if (allClausesReady && settled && clauses.size() >= 2 && !fullSentenceCached) {
                fullSentenceCached = true;
                fullCacher.save(origBody, readyPlain.toString());
            }

            if (!readyStyled.isEmpty()) {
                String targetPlain = readyPlain.toString();
                int targetChars = codePointCount(readyStyled);
                reconcileRevealCursor(targetPlain, now);
                boolean audioDone = completeNow || settled || choicesPresent;
                boolean instantReveal = fastForwarded || (!everGrew && audioDone);
                advanceMode2Cursor(targetChars, targetPlain, now, instantReveal, audioDone);
                List<WynnDialogueTextTemplate.StyledSpan> visible = sliceStyledSpans(readyStyled, revealedChars);
                boolean pending = !allClausesReady || revealedChars < targetChars;
                return BodyDisplay.override(visible, pending);
            }

            // 尚未收到任何中文分句：等待态处理（清晰柔和的“正在翻译…”，无 Key 或请求超时优雅回退原文）
            long elapsed = Math.max(0L, now - pageStartMs);
            if (!hasBackend) {
                if (origBody.length() < 6 && elapsed < OFFLINE_GRACE_MS) {
                    return BodyDisplay.override(List.of(), true);
                }
                return BodyDisplay.keepOriginal(false);
            }
            boolean reqTimedOut = firstRequestMs > 0L && (now - firstRequestMs) >= WAIT_AFTER_REQ_TIMEOUT_MS;
            if (reqTimedOut || elapsed >= WAIT_FALLBACK_MS) {
                return BodyDisplay.keepOriginal(true);
            }
            if (elapsed < WAIT_GRACE_BLANK_MS) {
                return BodyDisplay.override(List.of(), true);
            }
            int dotFrame = (int) ((elapsed / WAIT_DOT_PERIOD_MS) % 3L);
            String hint = dotFrame == 0 ? "正在翻译." : dotFrame == 1 ? "正在翻译.." : "正在翻译...";
            Style hintStyle = baseStyle.withColor(WAIT_HINT_COLOR).withItalic(false).withBold(false);
            return BodyDisplay.override(
                    List.of(new WynnDialogueTextTemplate.StyledSpan(hint, hintStyle)),
                    true
            );
        }

        private String lookupBestLocal(String plainEn) {
            String tagged = taggedLookup.lookupTagged(plainEn);
            if (tagged != null && !tagged.isBlank()) {
                return tagged;
            }
            return localLookup.lookup(plainEn);
        }

        private void reconcileRevealCursor(String newTargetPlain, long now) {
            if (!newTargetPlain.equals(lastTargetPlainZh)) {
                int common = commonCodePointPrefix(lastTargetPlainZh, newTargetPlain);
                if (revealedChars > common) {
                    revealedChars = common;
                    lastRevealMs = now;
                }
                lastTargetPlainZh = newTargetPlain;
            }
        }

        /**
         * Mode 1（已缓存/词库命中）音效 1:1 同步推进：
         * <ul>
         *   <li>正常逐拍推进（{@code backlog == 1}）：直接紧跟服务器 {@code syncCap}，0ms 额外刹车，字与音效拍点严格对齐；</li>
         *   <li>服务器最后一拍到达且仅余 1~2 字：立刻落尾，绝不在音效停后拖尾；</li>
         *   <li>初锁瞬间（{@code backlog >= 2}）：以 {@code 16ms/字} 平滑追平，随后自动进入 1:1 同步。</li>
         * </ul>
         */
        private void advanceMode1Cursor(int targetCap, long now, boolean instant, boolean serverFinished) {
            if (targetCap <= 0) {
                revealedChars = 0;
                return;
            }
            if (instant) {
                revealedChars = targetCap;
                lastRevealMs = now;
                return;
            }
            if (revealedChars >= targetCap) {
                return;
            }
            int backlog = targetCap - revealedChars;
            // 服务器刚好播完最后一拍，若只差 1~2 字直接同帧收尾，避免音效已停而尾巴慢半拍
            if (serverFinished && backlog <= 2) {
                revealedChars = targetCap;
                lastRevealMs = now;
                return;
            }
            // 服务器正在打字且游标紧跟（仅推进 1 字）：直接同拍落字，绝不额外叠加 58ms 刹车或二次标点停顿
            if (!serverFinished && backlog == 1) {
                revealedChars = targetCap;
                lastRevealMs = now;
                return;
            }
            if (revealedChars <= 0) {
                revealedChars = 1;
                lastRevealMs = now;
                return;
            }
            long interval = serverFinished ? POST_AUDIO_FAST_CHAR_MS : MODE1_CATCHUP_CHAR_MS;
            long dt = now - lastRevealMs;
            if (dt >= interval) {
                int maxSteps = serverFinished ? 3 : 2;
                int steps = (int) Math.min(backlog, Math.min(maxSteps, Math.max(1L, dt / interval)));
                revealedChars += steps;
                long rem = dt - steps * interval;
                lastRevealMs = (rem > 0L && rem < interval) ? (now - rem) : now;
            }
        }

        /**
         * Mode 2（全新未缓存对话）双速自适应推进：
         * <ul>
         *   <li>NPC 仍在发声打字时（{@code !audioDone}）：以 {@code 20~30ms/字} 贴合原版语速顺滑打出；</li>
         *   <li>NPC 音效已经播完后译文才到达（{@code audioDone}）：以 {@code 12~15ms/字}（避开 60fps 跳帧混叠并保留余数累加）顺滑扫入，
         *       保留打字手感的同时彻底消除“音效早停、文字还默默敲 1~2 秒”的割裂感。</li>
         * </ul>
         */
        private void advanceMode2Cursor(int targetCap, String targetPlain, long now, boolean instant, boolean audioDone) {
            if (targetCap <= 0) {
                revealedChars = 0;
                return;
            }
            if (instant) {
                revealedChars = targetCap;
                lastRevealMs = now;
                return;
            }
            if (revealedChars <= 0) {
                revealedChars = 1;
                lastRevealMs = now;
                return;
            }
            if (revealedChars >= targetCap) {
                return;
            }
            int backlog = targetCap - revealedChars;
            long interval;
            int minSteps = 1;
            int maxSteps;
            if (audioDone) {
                if (backlog > 16) {
                    interval = POST_AUDIO_FAST_CHAR_MS;
                    minSteps = 2;
                    maxSteps = 3;
                } else if (backlog > 10) {
                    interval = POST_AUDIO_FAST_CHAR_MS;
                    maxSteps = 2;
                } else {
                    interval = POST_AUDIO_CHAR_MS;
                    maxSteps = 2;
                }
            } else {
                interval = backlog > 12 ? TYPEWRITER_FAST_MS : TYPEWRITER_CHAR_MS;
                if (targetPlain != null && revealedChars > 0) {
                    int cpOffset = targetPlain.offsetByCodePoints(0,
                            Math.min(revealedChars, targetPlain.codePointCount(0, targetPlain.length())) - 1);
                    int prevCp = targetPlain.codePointAt(cpOffset);
                    if (prevCp == '\u3002' || prevCp == '\uFF01' || prevCp == '\uFF1F' || prevCp == '\u2026') {
                        interval += TYPEWRITER_PUNCT_PAUSE_MS;
                    }
                }
                maxSteps = backlog > 18 ? 2 : 1;
            }
            long dt = now - lastRevealMs;
            if (dt >= interval) {
                int steps = (int) Math.min(backlog, Math.min(maxSteps, Math.max(minSteps, dt / interval)));
                revealedChars += steps;
                long rem = dt - steps * interval;
                lastRevealMs = (rem > 0L && rem < interval) ? (now - rem) : now;
            }
        }

        private record BodyDisplay(
                boolean overrideActive,
                List<WynnDialogueTextTemplate.StyledSpan> spans,
                boolean pending
        ) {
            static BodyDisplay keepOriginal(boolean pending) {
                return new BodyDisplay(false, List.of(), pending);
            }

            static BodyDisplay override(List<WynnDialogueTextTemplate.StyledSpan> spans, boolean pending) {
                return new BodyDisplay(true, spans == null ? List.of() : List.copyOf(spans), pending);
            }
        }
    }
}
