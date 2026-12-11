package com.linguafranca.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 品牌/货币/服务器专有名词的兜底修正（同步纠正已有本地缓存中的旧译名，按服隔离防串味）。 */
public final class TermFix {
    /** 分服术语隔离档案（与 {@code ServerScope.ServerProfile} 一一对应，不反向依赖上层包）。 */
    public enum ServerProfile {
        DEFAULT,
        ORIGIN_REALMS,
        WYNNCRAFT
    }

    private static final Map<String, String> ORIGIN_REALMS_TERMS = new LinkedHashMap<>();
    private static final Map<String, String> COMMON_RANK_TERMS = new LinkedHashMap<>();
    private static final Map<String, String> WYNN_TERMS = new LinkedHashMap<>();
    private static final Map<String, String> WYNN_MIXED_NAMES = new LinkedHashMap<>();

    private static volatile ServerProfile serverProfile = ServerProfile.DEFAULT;

    static {
        // ===== Origin Realms 专属术语修正（仅在起源领域生效，绝不污染 Wynncraft 或通用服） =====
        ORIGIN_REALMS_TERMS.put("or-bucks", "OR币");
        ORIGIN_REALMS_TERMS.put("or bucks", "OR币");
        ORIGIN_REALMS_TERMS.put("orbucks", "OR币");
        ORIGIN_REALMS_TERMS.put("or-buck", "OR币");
        // 模型曾把 OR-Bucks 拆成「OR + Bucks」翻成“或币”，这里一并纠正
        ORIGIN_REALMS_TERMS.put("或币", "OR币");
        ORIGIN_REALMS_TERMS.put("或 币", "OR币");
        ORIGIN_REALMS_TERMS.put("or币", "OR币");
        ORIGIN_REALMS_TERMS.put("完成几率", "炫彩几率");
        ORIGIN_REALMS_TERMS.put("完成概率", "炫彩概率");
        ORIGIN_REALMS_TERMS.put("炫彩令牌", "炫彩代币");
        ORIGIN_REALMS_TERMS.put("皮肤令牌", "皮肤代币");
        ORIGIN_REALMS_TERMS.put("生成令牌", "生成代币");
        ORIGIN_REALMS_TERMS.put("段位", "等级");
        ORIGIN_REALMS_TERMS.put("宇宙之帽", "Cosmo 之帽");
        ORIGIN_REALMS_TERMS.put("宇宙长袍", "Cosmo 长袍");
        ORIGIN_REALMS_TERMS.put("联动手势", "已关联动作");
        ORIGIN_REALMS_TERMS.put("你领地的访客", "你领域的访客");
        ORIGIN_REALMS_TERMS.put("黑獾箱子", "獾补给箱");

        // 通用多人服会员等级名保留大写英文（Wynncraft 排除，因其 MYTHIC=神话品质、ELITE=精英怪）
        COMMON_RANK_TERMS.put("必须是精英", "必须是 ELITE");
        COMMON_RANK_TERMS.put("必须为精英", "必须为 ELITE");
        COMMON_RANK_TERMS.put("需要精英", "需要 ELITE");
        COMMON_RANK_TERMS.put("精英等级", "ELITE 等级");
        COMMON_RANK_TERMS.put("精英会员", "ELITE 会员");
        COMMON_RANK_TERMS.put("必须是神话", "必须是 MYTHIC");
        COMMON_RANK_TERMS.put("必须为神话", "必须为 MYTHIC");
        COMMON_RANK_TERMS.put("需要神话", "需要 MYTHIC");
        COMMON_RANK_TERMS.put("神话等级", "MYTHIC 等级");
        COMMON_RANK_TERMS.put("神话会员", "MYTHIC 会员");
        COMMON_RANK_TERMS.put("必须是终极", "必须是 ULTRA");
        COMMON_RANK_TERMS.put("必须是超级", "必须是 ULTRA");
        COMMON_RANK_TERMS.put("终极等级", "ULTRA 等级");
        COMMON_RANK_TERMS.put("超级等级", "ULTRA 等级");
        COMMON_RANK_TERMS.put("终极会员", "ULTRA 会员");
        COMMON_RANK_TERMS.put("超级会员", "ULTRA 会员");
        COMMON_RANK_TERMS.put("必须是专业", "必须是 PRO");
        COMMON_RANK_TERMS.put("专业等级", "PRO 等级");
        COMMON_RANK_TERMS.put("专业会员", "PRO 会员");

        // ===== Wynncraft 专属奇幻 RPG 质感修正（仅在 Wynncraft 生效，绝不污染其它服务器） =====
        WYNN_TERMS.put("赢得地牢", "通关地牢");
        WYNN_TERMS.put("戴特拉斯", "德特拉斯");
        WYNN_TERMS.put("德塔斯", "德特拉斯");
        WYNN_TERMS.put("阿莱金", "阿列金");
        WYNN_TERMS.put("守卫傀儡", "守卫魔像");
        WYNN_TERMS.put("统计傀儡", "属性魔像");
        WYNN_TERMS.put("迷你任务", "支线任务");
        WYNN_TERMS.put("海军上将神盾", "埃癸斯上将");
        WYNN_TERMS.put("市长 alvin", "阿尔文市长");
        WYNN_TERMS.put("市长alvin", "阿尔文市长");
        WYNN_TERMS.put("镇长 alvin", "阿尔文市长");
        WYNN_TERMS.put("镇长alvin", "阿尔文市长");
        WYNN_TERMS.put("alvin市长", "阿尔文市长");
        WYNN_TERMS.put("alvin镇长", "阿尔文市长");
        WYNN_TERMS.put("市长阿尔文", "阿尔文市长");
        WYNN_TERMS.put("fenor队长", "芬诺队长");
        WYNN_TERMS.put("fenor 队长", "芬诺队长");
        WYNN_TERMS.put("空气粉末", "风系符文粉");
        WYNN_TERMS.put("大地粉末", "地系符文粉");
        WYNN_TERMS.put("土粉末", "地系符文粉");
        WYNN_TERMS.put("火焰粉末", "火系符文粉");
        WYNN_TERMS.put("火粉末", "火系符文粉");
        WYNN_TERMS.put("水粉末", "水系符文粉");
        WYNN_TERMS.put("雷电粉末", "雷系符文粉");
        WYNN_TERMS.put("雷粉末", "雷系符文粉");
        WYNN_TERMS.put("能力碎片", "技能碎片");
        WYNN_TERMS.put("能力树", "技能树");
        WYNN_TERMS.put("秘密发现", "隐藏发现");
        WYNN_TERMS.put("战利品搜寻", "寻宝跑图");
        WYNN_TERMS.put("战利品大师", "寻宝跑图大师");
        WYNN_TERMS.put("法力回复", "魔力回复");
        WYNN_TERMS.put("法力再生", "魔力回复");
        WYNN_TERMS.put("魔力再生", "魔力回复");
        WYNN_TERMS.put("法力偷取", "魔力偷取");
        WYNN_TERMS.put("法力消耗", "魔力消耗");
        WYNN_TERMS.put("法力值", "魔力值");
        WYNN_TERMS.put("桶商", "铁桶商人");
        WYNN_TERMS.put("马商", "马匹商人");
        WYNN_TERMS.put("旧版骨头", "陈旧骨头");

        // 中英夹杂旧缓存里残留的 Wynncraft 专名（仅在整句已含中文时按整词边界替换，绝不误伤纯英文或单词内部）
        WYNN_MIXED_NAMES.put("nivla woods", "尼夫拉森林");
        WYNN_MIXED_NAMES.put("detlas", "德特拉斯");
        WYNN_MIXED_NAMES.put("ragni", "拉格尼");
        WYNN_MIXED_NAMES.put("alekin", "阿列金");
        WYNN_MIXED_NAMES.put("nemract", "奈姆拉克特");
        WYNN_MIXED_NAMES.put("nesaak", "奈萨克");
        WYNN_MIXED_NAMES.put("almuj", "阿尔穆杰");
        WYNN_MIXED_NAMES.put("troms", "特罗姆斯");
        WYNN_MIXED_NAMES.put("cinfras", "辛弗拉斯");
        WYNN_MIXED_NAMES.put("llevigar", "勒维加尔");
        WYNN_MIXED_NAMES.put("rodoroc", "罗多罗克");
        WYNN_MIXED_NAMES.put("ahmsord", "阿姆索德");
        WYNN_MIXED_NAMES.put("selchar", "塞尔查");
        WYNN_MIXED_NAMES.put("gavel", "加维尔");
        WYNN_MIXED_NAMES.put("corkus", "科库斯");
        WYNN_MIXED_NAMES.put("nivla", "尼夫拉");
        WYNN_MIXED_NAMES.put("aledar", "阿莱达尔");
        WYNN_MIXED_NAMES.put("tasim", "塔西姆");
        WYNN_MIXED_NAMES.put("alvin", "阿尔文");
        WYNN_MIXED_NAMES.put("fenor", "芬诺");
        WYNN_MIXED_NAMES.put("aegis", "埃癸斯");
        WYNN_MIXED_NAMES.put("bylvis", "拜尔维斯");
        WYNN_MIXED_NAMES.put("grooks", "咕噜鸟");
        WYNN_MIXED_NAMES.put("grook", "咕噜鸟");
        WYNN_MIXED_NAMES.put("ope", "奥普");
        WYNN_MIXED_NAMES.put("uth", "乌斯");
    }

    public static void setServerProfile(ServerProfile profile) {
        serverProfile = profile == null ? ServerProfile.DEFAULT : profile;
    }

    public static ServerProfile serverProfile() {
        return serverProfile;
    }

    public static void setWynncraftMode(boolean enabled) {
        serverProfile = enabled ? ServerProfile.WYNNCRAFT : ServerProfile.DEFAULT;
    }

    public static boolean isWynncraftMode() {
        return serverProfile == ServerProfile.WYNNCRAFT;
    }

    public static boolean isOriginRealmsMode() {
        return serverProfile == ServerProfile.ORIGIN_REALMS;
    }

    /** 文本不含可疑字符时直接返回，避免每帧创建字符串。 */
    public static String guard(String text) {
        if (text == null || text.indexOf('\u6216') < 0 || serverProfile != ServerProfile.ORIGIN_REALMS) {
            return text;
        }
        return apply(text);
    }

    private TermFix() {
    }

    /** Origin Realms 专属修正的快速预检，避免绝大多数无关文本产生字符串分配。 */
    private static boolean mayNeedOriginRealmsFix(String text) {
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            switch (c) {
                case 'o', 'O', '或', '完', '炫', '皮', '生', '段', '宇', '联', '你', '黑' -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    /** 通用会员等级/天境预检（Wynncraft 下不执行，避免误伤神话装备/精英怪）。 */
    private static boolean mayNeedCommonFix(String text) {
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            switch (c) {
                case '必', '需', '精', '神', '终', '超', '专', '以' -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    private static boolean mayNeedWynnFix(String text) {
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                return true;
            }
            switch (c) {
                case '赢', '戴', '德', '阿', '守', '统', '迷', '海', '市', '镇',
                        '空', '大', '土', '火', '水', '雷', '能', '秘', '战', '法', '魔', '桶', '马', '旧' -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    public static String apply(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (text.indexOf('\u00a7') >= 0) {
            text = net.minecraft.ChatFormatting.stripFormatting(text);
            if (text == null || text.isEmpty()) {
                return text;
            }
        }
        ServerProfile profile = serverProfile;
        String out = text;
        if (profile == ServerProfile.ORIGIN_REALMS && mayNeedOriginRealmsFix(out)) {
            out = applyMap(out, ORIGIN_REALMS_TERMS);
        }
        if (profile != ServerProfile.WYNNCRAFT && mayNeedCommonFix(out)) {
            out = applyMap(out, COMMON_RANK_TERMS);
            out = replaceAether(out);
        }
        if (profile == ServerProfile.WYNNCRAFT && mayNeedWynnFix(out)) {
            out = applyWynncraft(out);
        }
        return out;
    }

    private static String applyMap(String text, Map<String, String> rules) {
        String out = text;
        String lower = out.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : rules.entrySet()) {
            String target = e.getKey();
            int idx = lower.indexOf(target);
            if (idx >= 0) {
                out = replaceAllAt(out, lower, target, e.getValue(), idx);
                lower = out.toLowerCase(Locale.ROOT);
            }
        }
        return out;
    }

    private static String applyWynncraft(String text) {
        String out = text;
        String lower = out.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : WYNN_TERMS.entrySet()) {
            String target = e.getKey();
            int idx = lower.indexOf(target);
            if (idx >= 0) {
                out = replaceAllAt(out, lower, target, e.getValue(), idx);
                lower = out.toLowerCase(Locale.ROOT);
            }
        }
        if (Normalizer.hasCjk(out) && Normalizer.hasLatinLetter(out)) {
            boolean replacedMixed = false;
            lower = out.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : WYNN_MIXED_NAMES.entrySet()) {
                String target = e.getKey();
                int idx = lower.indexOf(target);
                if (idx >= 0) {
                    String next = replaceWordBounded(out, lower, target, e.getValue(), idx);
                    if (!next.equals(out)) {
                        out = next;
                        lower = out.toLowerCase(Locale.ROOT);
                        replacedMixed = true;
                    }
                }
            }
            if (replacedMixed) {
                out = tightenCjkSpaces(out);
            }
        }
        return out;
    }

    private static String replaceWordBounded(String text, String lower, String target, String replacement, int firstIdx) {
        StringBuilder sb = null;
        int from = 0;
        int idx = firstIdx;
        int tLen = target.length();
        while (idx >= 0) {
            int end = idx + tLen;
            boolean leftOk = idx == 0 || !isAsciiWordChar(text.charAt(idx - 1));
            boolean rightOk = end >= text.length() || !isAsciiWordChar(text.charAt(end));
            if (leftOk && rightOk) {
                if (sb == null) {
                    sb = new StringBuilder(text.length() + 8);
                }
                sb.append(text, from, idx).append(replacement);
                from = end;
            }
            idx = lower.indexOf(target, end);
        }
        if (sb == null) {
            return text;
        }
        sb.append(text, from, text.length());
        return sb.toString();
    }

    private static boolean isAsciiWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    private static String tightenCjkSpaces(String s) {
        if (s.indexOf(' ') < 0) {
            return s;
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
        return sb.toString();
    }

    /** 把“以太”统一修正为 MC 通用译名“天境”，但避开“以太网 / 以太坊”。 */
    private static String replaceAether(String text) {
        int idx = text.indexOf("以太");
        if (idx < 0) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int from = 0;
        while (idx >= 0) {
            int after = idx + 2;
            char next = after < text.length() ? text.charAt(after) : 0;
            sb.append(text, from, idx);
            if (next == '网' || next == '坊') {
                sb.append("以太");
            } else {
                sb.append("天境");
            }
            from = after;
            idx = text.indexOf("以太", from);
        }
        sb.append(text, from, text.length());
        return sb.toString();
    }

    private static String replaceAllAt(String text, String lower, String target, String replacement, int firstIdx) {
        StringBuilder sb = new StringBuilder(text.length() + 8);
        int from = 0;
        int idx = firstIdx;
        while (idx >= 0) {
            sb.append(text, from, idx).append(replacement);
            from = idx + target.length();
            idx = lower.indexOf(target, from);
        }
        sb.append(text, from, text.length());
        return sb.toString();
    }
}
