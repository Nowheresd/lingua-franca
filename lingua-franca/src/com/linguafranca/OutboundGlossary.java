package com.linguafranca;

import java.util.LinkedHashMap;
import java.util.Map;

/** 高频整句直接查表，发公屏与私聊消息零延迟、零 token。 */
public final class OutboundGlossary {
    private static final Map<String, String> MAP = new LinkedHashMap<>();

    static {
        MAP.put("你好", "hello");
        MAP.put("您好", "hello");
        MAP.put("嗨", "hi");
        MAP.put("大家好", "hello everyone");
        MAP.put("早安", "good morning");
        MAP.put("晚安", "good night");
        MAP.put("谢谢", "thanks");
        MAP.put("谢谢你", "thank you");
        MAP.put("感谢", "thanks");
        MAP.put("多谢", "thanks a lot");
        MAP.put("非常感谢", "thank you so much");
        MAP.put("好的谢谢", "ok thanks");
        MAP.put("不客气", "you're welcome");
        MAP.put("没事", "no problem");
        MAP.put("没关系", "no worries");
        MAP.put("没问题", "no problem");
        MAP.put("好的没问题", "sure, no problem");
        MAP.put("抱歉", "sorry");
        MAP.put("对不起", "sorry");
        MAP.put("不好意思", "sorry");
        MAP.put("再见", "bye");
        MAP.put("拜拜", "bye");
        MAP.put("有人吗", "anyone here?");
        MAP.put("在吗", "you there?");
        MAP.put("怎么了", "what's up?");
        MAP.put("什么事", "what's up?");
        MAP.put("多少钱", "how much?");
        MAP.put("怎么卖", "how much?");
        MAP.put("组队吗", "wanna team?");
        MAP.put("等我一下", "wait a sec");
        MAP.put("等下", "one sec");
        MAP.put("稍等", "one sec");
        MAP.put("稍等一下", "wait a sec");
        MAP.put("马上来", "coming");
        MAP.put("马上", "coming");
        MAP.put("来了", "coming");
        MAP.put("收到", "got it");
        MAP.put("明白了", "got it");
        MAP.put("好的", "ok");
        MAP.put("好呀", "sure");
        MAP.put("行", "sure");
        MAP.put("嗯", "yeah");
        MAP.put("嗯嗯", "yeah");
        MAP.put("可以", "ok");
        MAP.put("可以吗", "is that ok?");
        MAP.put("不行", "no");
        MAP.put("不用了", "no thanks");
        MAP.put("为什么", "why?");
        MAP.put("在哪里", "where?");
        MAP.put("在哪", "where?");
        MAP.put("帮我一下", "can you help me?");
        MAP.put("收吗", "buying?");
        MAP.put("卖吗", "selling?");
        MAP.put("换吗", "trade?");
        MAP.put("恭喜", "gg!");
        MAP.put("欢迎", "welcome!");
        MAP.put("太棒了", "awesome!");
        MAP.put("真好看", "looks great!");
        MAP.put("真好听", "sounds great!");
        MAP.put("我爱你", "love you");
        MAP.put("哈哈", "haha");
        MAP.put("哈哈哈", "hahaha");
        MAP.put("笑死", "lol");
        MAP.put("牛逼", "nice");
    }

    private OutboundGlossary() {
    }

    public static String lookup(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String direct = MAP.get(trimmed);
        if (direct != null) {
            return direct;
        }
        // 剥离末尾单个常见标点再查（如 "谢谢！" / "在吗？" / "好的。"）
        String stripped = stripTrailingPunctuation(trimmed);
        if (!stripped.isEmpty() && !stripped.equals(trimmed)) {
            return MAP.get(stripped);
        }
        return null;
    }

    private static String stripTrailingPunctuation(String s) {
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (c == '!' || c == '！' || c == '?' || c == '？' || c == '.' || c == '。' || c == '~' || c == '～') {
                end--;
            } else {
                break;
            }
        }
        return end == s.length() ? s : s.substring(0, end);
    }
}
