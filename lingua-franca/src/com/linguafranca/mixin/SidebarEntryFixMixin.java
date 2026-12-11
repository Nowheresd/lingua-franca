package com.linguafranca.mixin;

import com.linguafranca.HudRenderScope;
import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 右侧计分板渲染期翻译：
 * <ul>
 *   <li>HEAD/RETURN 标记 {@link HudRenderScope#enterSidebar()}，使 {@link ObjectiveMixin} 仅在绘制时返回中文，
 *       绝不影响 Wynntils 读取计分板标题识别任务/队伍/领地；</li>
 *   <li>对计分板文本做内容签名去重：仅当行内容真正变化时才批量预取，消除原本每帧 60~240 次重复预取开销；</li>
 *   <li>反射句柄（{@code name}/{@code score}/{@code scoreWidth} 及构造器）静态缓存一次，消除每帧每行重复反射查表。</li>
 * </ul>
 */
@Mixin(Hud.class)
public abstract class SidebarEntryFixMixin {
    @Unique
    private static Constructor<?> lingua$entryCtor;
    @Unique
    private static Method lingua$nameMethod;
    @Unique
    private static Method lingua$scoreMethod;
    @Unique
    private static Method lingua$scoreWidthMethod;
    @Unique
    private static boolean lingua$reflectFailed;
    @Unique
    private String lingua$lastSidebarSig = "";

    @Inject(method = "displayScoreboardSidebar", at = @At("HEAD"), require = 0)
    private void lingua$beforeSidebar(GuiGraphicsExtractor gfx, Objective objective, CallbackInfo ci) {
        HudRenderScope.enterSidebar();
        if (!TextTranslator.tabBossEnabled(true) || objective == null) {
            return;
        }
        try {
            List<String> lines = new ArrayList<>();
            StringBuilder sig = new StringBuilder(128);
            for (PlayerScoreEntry e : objective.getScoreboard().listPlayerScores(objective)) {
                String text = e.ownerName().getString();
                if (!text.isBlank()) {
                    lines.add(text);
                    sig.append(text).append('\n');
                }
            }
            String curSig = sig.toString();
            if (!curSig.isEmpty() && !curSig.equals(this.lingua$lastSidebarSig)) {
                this.lingua$lastSidebarSig = curSig;
                TextTranslator.prefetchLines(lines);
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = "displayScoreboardSidebar", at = @At("RETURN"), require = 0)
    private void lingua$afterSidebar(GuiGraphicsExtractor gfx, Objective objective, CallbackInfo ci) {
        HudRenderScope.resetSidebar();
    }

    @Inject(method = "lambda$displayScoreboardSidebar$1", at = @At("RETURN"),
            cancellable = true, require = 0)
    private void lingua$row(Scoreboard scoreboard, NumberFormat format,
                            PlayerScoreEntry entry,
                            CallbackInfoReturnable<Object> cir) {
        if (!TextTranslator.tabBossEnabled(true) || lingua$reflectFailed) {
            return;
        }
        try {
            Object row = cir.getReturnValue();
            if (row == null) {
                return;
            }
            if (lingua$entryCtor == null) {
                Class<?> rowCls = row.getClass();
                Method mName = rowCls.getMethod("name");
                Method mScore = rowCls.getMethod("score");
                Method mWidth = rowCls.getMethod("scoreWidth");
                Constructor<?> c = rowCls.getDeclaredConstructor(
                        Component.class, Component.class, int.class);
                mName.setAccessible(true);
                mScore.setAccessible(true);
                mWidth.setAccessible(true);
                c.setAccessible(true);
                lingua$nameMethod = mName;
                lingua$scoreMethod = mScore;
                lingua$scoreWidthMethod = mWidth;
                lingua$entryCtor = c;
            }
            Component name = (Component) lingua$nameMethod.invoke(row);
            if (name == null || DialogueFonts.isLayoutLockedHudFont(name)) {
                return;
            }
            Component fixed = TextTranslator.safeHud(name);
            if (fixed == name) {
                return;
            }
            Component score = (Component) lingua$scoreMethod.invoke(row);
            int width = (int) lingua$scoreWidthMethod.invoke(row);
            cir.setReturnValue(lingua$entryCtor.newInstance(fixed, score, width));
        } catch (Throwable t) {
            lingua$reflectFailed = true;
        }
    }
}
