package com.linguafranca.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 本地术语表：英文 -> 中文，最长短语优先（线程安全，支持后台热重载）。 */
public final class Glossary {
    /** 仅适合整串精确匹配的短 UI/状态/方向词，禁止在 compose() 中拆词硬拼（避免 No Water → 否水、Old Bone → 旧版骨头、70 / 400 LEFT → 70 / 400左手）。 */
    private static final Set<String> COMPOSE_SKIP_WORDS = Set.of(
            "no", "yes", "ok", "on", "off", "up", "down", "old", "all", "afk", "in", "or",
            "left", "right", "back", "full", "fast", "fancy", "hard", "sent", "done", "none", "auto",
            "light", "thing", "flow", "current", "never", "limited", "visibility", "combat", "normal",
            "use", "run", "pan", "tab", "fine", "mm"
    );
    /** compose() 中允许原样保留的未匹配英文专名/缩写/键位（其余未匹配英文词一律放弃拼词，交回词表或大模型整句翻译）。 */
    private static final Set<String> ALLOWED_COMPOSE_UNMATCHED = Set.of(
            "or", "vip", "pro", "mvp", "elite", "ultra", "mythic", "bpm", "vol",
            "xp", "hp", "mp", "afk", "wasd", "shift", "ctrl", "alt", "tab", "esc",
            "npc", "pvp", "pve", "id", "ui", "hud", "fps", "tps", "cosmo", "discord", "rotm",
            "ii", "iii", "iv", "vi", "vii", "viii", "ix", "xi", "xii", "xv", "xx"
    );
    public record Composition(String text, double coverage) {
    }

    private final Map<String, String> map = new ConcurrentHashMap<>();
    private volatile int maxLen = 2;

    public static Glossary create() {
        return new Glossary();
    }

    /** 从 mod 内置资源加载（jar 内的 assets/mzkf/vanilla-zh.tsv）。 */
    public void loadResource(String resource) throws IOException {
        try (InputStream in = Glossary.class.getResourceAsStream(resource)) {
            if (in != null) {
                loadStream(in);
            }
        }
    }

    public void loadFile(Path path) throws IOException {
        if (path != null && Files.exists(path)) {
            try (InputStream in = Files.newInputStream(path)) {
                loadStream(in);
            }
        }
    }

    private void loadStream(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split("\t", 3);
                if (line.startsWith("#") && (parts.length < 2 || parts[1].indexOf('#') < 0)) {
                    continue;
                }
                if (parts.length < 2 || parts[0].isBlank() || parts[1].isBlank()) {
                    continue;
                }
                put(parts[0].trim(), parts[1].trim());
            }
        }
    }

    public void put(String en, String zh) {
        // 词表里可能带 § 颜色代码（历史上从服务器文本学来的），入库前一律剥掉
        if (zh != null && zh.indexOf('\u00a7') >= 0) {
            zh = net.minecraft.ChatFormatting.stripFormatting(zh);
        }
        String key = en.toLowerCase(Locale.ROOT);
        map.put(key, zh);
        maxLen = Math.max(maxLen, key.length());
    }

    public void clear() {
        map.clear();
        maxLen = 2;
    }

    public String exact(String cleaned) {
        return map.get(cleaned.toLowerCase(Locale.ROOT));
    }

    public int size() {
        return map.size();
    }

    public Composition compose(String cleaned) {
        if (cleaned == null || cleaned.isEmpty() || map.isEmpty()) {
            return new Composition(cleaned == null ? "" : cleaned, 0.0);
        }
        String s = cleaned;
        int total = Normalizer.letterCount(s);
        if (total == 0) {
            return new Composition(s, 0.0);
        }
        String lower = s.toLowerCase(Locale.ROOT);
        int limit = this.maxLen;
        int lenTotal = s.length();
        StringBuilder out = new StringBuilder(lenTotal + 16);
        int i = 0;
        int matched = 0;
        while (i < lenTotal) {
            char start = s.charAt(i);
            boolean canStart = Character.isLetterOrDigit(start)
                    && (i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)));
            String best = null;
            int bestLen = 0;
            if (canStart) {
                int max = Math.min(limit, lenTotal - i);
                for (int len = max; len >= 2; len--) {
                    int end = i + len;
                    if (end < lenTotal && Character.isLetterOrDigit(s.charAt(end))) {
                        continue;
                    }
                    String candidate = lower.substring(i, end);
                    if (COMPOSE_SKIP_WORDS.contains(candidate)) {
                        continue;
                    }
                    String zh = map.get(candidate);
                    if (zh != null) {
                        best = zh;
                        bestLen = len;
                        break;
                    }
                }
            }
            if (best != null) {
                out.append(best);
                matched += Normalizer.letterCount(s.substring(i, i + bestLen));
                i += bestLen;
            } else {
                // 拦截所有未匹配的英文词与属格 's（防止 "Book of Leggings" → "书 of 护腿"、"Soul of Cave Spider" → "灵魂 of 洞穴蜘蛛"、"Peanut's Pets" → "花生's 宠物"）
                if ((start == '\'' || start == '\u2019')
                        && i + 1 < lenTotal && (lower.charAt(i + 1) == 's')
                        && (i + 2 >= lenTotal || !Character.isLetterOrDigit(s.charAt(i + 2)))) {
                    return new Composition(s, 0.0);
                }
                if (isAsciiLetter(start)) {
                    int end = i + 1;
                    while (end < lenTotal && isAsciiLetter(s.charAt(end))) {
                        end++;
                    }
                    int wordLen = end - i;
                    if (!isAllowedUnmatched(s, lower, i, end, wordLen)) {
                        return new Composition(s, 0.0);
                    }
                    out.append(s, i, end);
                    i = end;
                    continue;
                }
                out.append(start);
                i++;
            }
        }
        return new Composition(tighten(out.toString()), (double) matched / total);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isAllowedUnmatched(String orig, String lower, int start, int end, int wordLen) {
        if (wordLen == 1) {
            char c = orig.charAt(start);
            // 数字紧跟的单字母单位/倍数字母（如 3x、5s、10m、2h、4d、1k）放行
            if (start > 0 && Character.isDigit(orig.charAt(start - 1))) {
                return true;
            }
            // 独立罗马数字 I / V / X 放行；a / A / i 等虚词或单字母一律拒绝拼词
            return c == 'I' || c == 'V' || c == 'X';
        }
        return ALLOWED_COMPOSE_UNMATCHED.contains(lower.substring(start, end));
    }

    private static String tighten(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' && sb.length() > 0 && i + 1 < s.length()) {
                char prev = sb.charAt(sb.length() - 1);
                char next = s.charAt(i + 1);
                if (prev == ' ') {
                    continue;
                }
                if (Normalizer.isCjk(prev) && Normalizer.isCjk(next)) {
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
