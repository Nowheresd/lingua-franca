package com.linguafranca;

/**
 * 标记 HUD 各面板处于渲染提取期（{@code extractRenderState} / {@code displayScoreboardSidebar}）。
 *
 * <p>确保 {@code BossEvent.getName}、{@code PlayerInfo.getTabListDisplayName}、{@code Objective.getDisplayName}
 * 仅在游戏绘制 UI 瞬间返回中文译文，其余任何时刻（尤其是 Wynntils 等模组解析 BossBar / Tab / 计分板状态时）
 * 始终返回 100% 原始英文。
 */
public final class HudRenderScope {
    private static final ThreadLocal<Integer> BOSS_BAR_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> TAB_LIST_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> SIDEBAR_DEPTH = ThreadLocal.withInitial(() -> 0);

    private HudRenderScope() {
    }

    public static void enterBossBar() {
        BOSS_BAR_DEPTH.set(BOSS_BAR_DEPTH.get() + 1);
    }

    public static void exitBossBar() {
        int cur = BOSS_BAR_DEPTH.get();
        BOSS_BAR_DEPTH.set(cur > 1 ? cur - 1 : 0);
    }

    public static void resetBossBar() {
        BOSS_BAR_DEPTH.set(0);
    }

    public static boolean inBossBar() {
        return BOSS_BAR_DEPTH.get() > 0;
    }

    public static void enterTabList() {
        TAB_LIST_DEPTH.set(TAB_LIST_DEPTH.get() + 1);
    }

    public static void exitTabList() {
        int cur = TAB_LIST_DEPTH.get();
        TAB_LIST_DEPTH.set(cur > 1 ? cur - 1 : 0);
    }

    public static void resetTabList() {
        TAB_LIST_DEPTH.set(0);
    }

    public static boolean inTabList() {
        return TAB_LIST_DEPTH.get() > 0;
    }

    public static void enterSidebar() {
        SIDEBAR_DEPTH.set(SIDEBAR_DEPTH.get() + 1);
    }

    public static void exitSidebar() {
        int cur = SIDEBAR_DEPTH.get();
        SIDEBAR_DEPTH.set(cur > 1 ? cur - 1 : 0);
    }

    public static void resetSidebar() {
        SIDEBAR_DEPTH.set(0);
    }

    public static boolean inSidebar() {
        return SIDEBAR_DEPTH.get() > 0;
    }
}
