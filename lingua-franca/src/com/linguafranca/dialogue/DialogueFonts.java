package com.linguafranca.dialogue;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;

import java.util.Optional;

/** 判断 Wynncraft 对话字体（minecraft:hud/dialogue/text/...）。 */
public final class DialogueFonts {
    private DialogueFonts() {
    }

    public static boolean isDialogueFont(FontDescription source) {
        if (!(source instanceof FontDescription.Resource font)) {
            return false;
        }
        String path = font.id().getPath();
        return path.startsWith("hud/dialogue/text/") || "hud/overlay/control".equals(path);
    }

    /**
     * 判断组件是否包含 Wynncraft 自定义坐标排版 HUD 字体（选角页 hud/selector、血蓝条 hud/gameplay、
     * 衣橱 hud/wardrobe、表情 hud/emote、banner 等）。此类字体依赖自定义 ascent 与负间距坐标，
     * 绝不能交由通用 TextTranslator.safeHud 强切 minecraft:default 字体，否则会把整页 UI 挤乱。
     */
    public static boolean hasCustomHudFont(Component component) {
        if (component == null) {
            return false;
        }
        final boolean[] found = {false};
        component.visitUnbounded((style, text) -> {
            if (style instanceof Style s && isCustomHudFont(s.getFont())) {
                found[0] = true;
            }
            return found[0] ? Optional.of(true) : Optional.<Boolean>empty();
        }, Style.EMPTY);
        return found[0];
    }

    public static boolean isCustomHudFont(FontDescription source) {
        if (!(source instanceof FontDescription.Resource font)) {
            return false;
        }
        String path = font.id().getPath();
        if (path.isEmpty() || "default".equals(path) || "uniform".equals(path) || "alt".equals(path)) {
            return false;
        }
        return path.startsWith("hud/")
                || path.startsWith("banner/")
                || path.startsWith("screen/")
                || path.startsWith("language/")
                || "overlay".equals(path)
                || "keybind".equals(path);
    }

    /**
     * 仅识别“强坐标锁定画布类”HUD 字体（如选角页 {@code hud/selector}、血蓝条 {@code hud/gameplay}、
     * 对话框 {@code hud/dialogue}、闪屏/阵亡图 {@code screen/static}、暂停遮罩 {@code overlay}）。
     * 不拦截普通文本字体（{@code language/five} / {@code language/wynncraft}）与徽章图标字体（{@code banner/...}），
     * 以便怪物名牌、Boss 条、Tab 列表和计分板里的文字正常翻译且保留徽章。
     */
    public static boolean isLayoutLockedHudFont(Component component) {
        if (component == null) {
            return false;
        }
        final boolean[] found = {false};
        component.visitUnbounded((style, text) -> {
            if (style instanceof Style s && isLayoutLockedHudFont(s.getFont())) {
                found[0] = true;
            }
            return found[0] ? Optional.of(true) : Optional.<Boolean>empty();
        }, Style.EMPTY);
        return found[0];
    }

    public static boolean isLayoutLockedHudFont(FontDescription source) {
        if (!(source instanceof FontDescription.Resource font)) {
            return false;
        }
        String path = font.id().getPath();
        if (path.isEmpty() || "default".equals(path) || "uniform".equals(path) || "alt".equals(path)) {
            return false;
        }
        return path.startsWith("hud/")
                || path.startsWith("screen/")
                || "overlay".equals(path)
                || "keybind".equals(path);
    }

    public static boolean hasDialogueFont(Component component) {
        if (component == null) {
            return false;
        }
        final boolean[] found = {false};
        component.visitUnbounded((style, text) -> {
            if (style instanceof Style s && isDialogueFont(s.getFont())) {
                found[0] = true;
            }
            return found[0] ? Optional.of(true) : Optional.<Boolean>empty();
        }, Style.EMPTY);
        return found[0];
    }
}
