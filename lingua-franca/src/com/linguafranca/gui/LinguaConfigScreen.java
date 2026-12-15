package com.linguafranca.gui;

import com.linguafranca.LinguaConfig;
import com.linguafranca.LinguaFrancaTranslate;
import com.linguafranca.TextTranslator;
import com.linguafranca.core.TranslationCache;
import com.mojang.blaze3d.Blaze3D;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 翻译设置：逐项开关 + 词库一键导出/导入（支持拖拽文件进窗口、自动打开文件夹、导入归档）。
 * 导出：config/lingua-franca/export/
 * 导入：config/lingua-franca/import/（支持 .tsv / .txt / .csv，导入后归档至 import/已导入/）
 */
public class LinguaConfigScreen extends Screen {
    private static final int W = 152;
    private static final int H = 20;

    private static final int COLOR_TITLE = 0xFFFFFFFF;
    private static final int COLOR_SUBTITLE = 0xFFD0D0D0;
    private static final int COLOR_HINT = 0xFFAAAAAA;
    private static final int COLOR_OK = 0xFF7CFC00;
    private static final int COLOR_INFO = 0xFFFFD166;
    private static final int COLOR_ERR = 0xFFFF6B6B;

    private static final DateTimeFormatter EXPORT_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private String status = "";
    private int statusColor = COLOR_OK;
    private int pendingImportCount = 0;
    private Button importButton;

    public LinguaConfigScreen() {
        super(Component.literal("Lingua Franca 翻译设置"));
    }

    private static Path root() {
        return LinguaFrancaTranslate.configPath().getParent().resolve("lingua-franca");
    }

    public static Path importFolder() {
        return root().resolve("import");
    }

    public static Path exportFolder() {
        return root().resolve("export");
    }

    public static Path archiveFolder() {
        return importFolder().resolve("已导入");
    }

    @Override
    protected void init() {
        LinguaConfig cfg = LinguaConfig.get();
        if (cfg == null) {
            return;
        }
        int left = this.width / 2 - W - 2;
        int right = this.width / 2 + 2;
        int top = 44;
        int gap = 24;

        toggle(left, top, "总开关", () -> cfg.enabled, v -> cfg.enabled = v);
        toggle(right, top, "聊天", () -> cfg.translateChat, v -> cfg.translateChat = v);
        toggle(left, top + gap, "物品提示", () -> cfg.translateTooltip, v -> cfg.translateTooltip = v);
        toggle(right, top + gap, "物品名", () -> cfg.translateItemName, v -> cfg.translateItemName = v);
        toggle(left, top + gap * 2, "物品 Lore", () -> cfg.translateItemLore, v -> cfg.translateItemLore = v);
        toggle(right, top + gap * 2, "木牌", () -> cfg.translateSigns, v -> cfg.translateSigns = v);
        toggle(left, top + gap * 3, "浮空字", () -> cfg.translateTextDisplay, v -> cfg.translateTextDisplay = v);
        toggle(right, top + gap * 3, "成就", () -> cfg.translateAdvancements, v -> cfg.translateAdvancements = v);
        toggle(left, top + gap * 4, "出站聊天", () -> cfg.translateOutbound, v -> cfg.translateOutbound = v,
                "自动将公屏聊天、私聊（/msg、/r、/w、/tell 等）以及队伍/公会/领域频道中的中文翻成英文发出。");
        toggle(right, top + gap * 4, "中文字体", () -> cfg.useDefaultFontForChinese, v -> cfg.useDefaultFontForChinese = v);

        int y = top + gap * 5 + 8;
        addRenderableWidget(Button.builder(Component.literal("导出词库"), b -> exportDictionary())
                .bounds(left, y, W, H)
                .tooltip(Tooltip.create(Component.literal(
                        "把当前服务器的全部已翻译词条导出为 .tsv 文件，并自动打开文件夹，方便发给朋友分享。")))
                .build());

        this.importButton = addRenderableWidget(Button.builder(Component.literal("导入词库"), b -> importDictionary())
                .bounds(right, y, W, H)
                .tooltip(Tooltip.create(Component.literal(
                        "导入 config/lingua-franca/import/ 中的 .tsv / .txt / .csv 词库（支持 Tab、逗号或 英文=中文）；"
                                + "若文件夹为空会自动打开。也可以直接把词库文件拖进游戏窗口！")))
                .build());
        refreshImportButton();

        int y2 = y + gap;
        addRenderableWidget(Button.builder(Component.literal("重新加载词表"), b -> {
            int cached = LinguaFrancaTranslate.reloadLocalDictionaries();
            refreshImportButton();
            setStatus("已从磁盘重载词表与本地缓存（当前 " + cached + " 条），修改已生效", COLOR_OK);
            toast("Lingua Franca", "已重载本地词库（" + cached + " 条）");
        }).bounds(left, y2, W, H)
                .tooltip(Tooltip.create(Component.literal("重新读取本地词表与当前服务器缓存文件并清空内存缓存，手改 .tsv 后点此立即生效。")))
                .build());

        addRenderableWidget(Button.builder(Component.literal("完成"), b -> this.onClose())
                .bounds(right, y2, W, H)
                .tooltip(Tooltip.create(Component.literal("关闭设置界面并返回游戏（开关已自动保存）。")))
                .build());
    }

    private void toggle(int x, int y, String label, Supplier<Boolean> get, Consumer<Boolean> set) {
        toggle(x, y, label, get, set, null);
    }

    private void toggle(int x, int y, String label, Supplier<Boolean> get, Consumer<Boolean> set, String tip) {
        Button.Builder builder = Button.builder(text(label, get.get()), btn -> {
            set.accept(!get.get());
            btn.setMessage(text(label, get.get()));
            LinguaConfig.save(LinguaFrancaTranslate.configPath(), LinguaConfig.get());
        }).bounds(x, y, W, H);
        if (tip != null && !tip.isEmpty()) {
            builder.tooltip(Tooltip.create(Component.literal(tip)));
        }
        addRenderableWidget(builder.build());
    }

    private static Component text(String label, boolean on) {
        return Component.literal(label + (on ? "：开" : "：关"));
    }

    private void refreshImportButton() {
        this.pendingImportCount = TranslationCache.listImportableFiles(importFolder()).size();
        if (this.importButton != null) {
            String label = pendingImportCount > 0 ? ("导入词库 (" + pendingImportCount + ")") : "导入词库";
            this.importButton.setMessage(Component.literal(label));
        }
    }

    private void setStatus(String msg, int color) {
        this.status = msg == null ? "" : msg;
        this.statusColor = color;
    }

    private static void toast(String title, String message) {
        try {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            net.minecraft.client.gui.components.toasts.SystemToast.add(
                    mc.gui.toastManager(),
                    net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    Component.literal(title),
                    Component.literal(message));
        } catch (Throwable ignored) {
        }
    }

    private static void openFolderSafe(Path dir) {
        try {
            Files.createDirectories(dir);
            Blaze3D.openPath(dir);
        } catch (Throwable ignored) {
        }
    }

    /** 生成易读的导出文件名，如 {@code originrealms-词库-7406条-20261207-2258.tsv}。 */
    public static String buildExportFilename(String scope, int count, LocalDateTime now) {
        String tag = friendlyScopeTag(scope);
        String stamp = (now == null ? LocalDateTime.now() : now).format(EXPORT_STAMP);
        return tag + "-词库-" + Math.max(0, count) + "条-" + stamp + ".tsv";
    }

    private static String friendlyScopeTag(String scope) {
        if (scope == null || scope.isBlank() || "menu".equalsIgnoreCase(scope)) {
            return "menu";
        }
        String s = scope.trim();
        if (s.startsWith("server-")) {
            s = s.substring("server-".length());
        }
        if (s.startsWith("play.")) {
            s = s.substring("play.".length());
        }
        String safe = s.replaceAll("[^A-Za-z0-9._-]", "_");
        return safe.isEmpty() ? "dict" : safe;
    }

    private static String displayScope(String scope) {
        if (scope == null || scope.isBlank() || "menu".equalsIgnoreCase(scope)) {
            return "主菜单/通用";
        }
        return scope.startsWith("server-") ? scope.substring("server-".length()) : scope;
    }

    private void exportDictionary() {
        try {
            TranslationCache cache = LinguaFrancaTranslate.cache();
            Path dir = exportFolder();
            Files.createDirectories(dir);
            String filename = buildExportFilename(cache.scope(), cache.size(), LocalDateTime.now());
            Path file = dir.resolve(filename);
            int n = cache.exportTo(file);
            if (n >= 0) {
                openFolderSafe(dir);
                setStatus("已导出 " + n + " 条并打开文件夹：" + filename, COLOR_OK);
                toast("词库导出成功", "已导出 " + n + " 条，已自动打开 export 文件夹");
            } else {
                setStatus("导出失败，请查看游戏日志", COLOR_ERR);
                toast("词库导出失败", "请查看游戏日志");
            }
        } catch (Throwable t) {
            setStatus("导出失败：" + t.getMessage(), COLOR_ERR);
            toast("词库导出失败", String.valueOf(t.getMessage()));
        }
    }

    private void importDictionary() {
        try {
            Path dir = importFolder();
            Files.createDirectories(dir);
            List<Path> files = TranslationCache.listImportableFiles(dir);
            if (files.isEmpty()) {
                openFolderSafe(dir);
                setStatus("import 文件夹为空，已自动打开！放入词库后再点导入，或直接拖进窗口", COLOR_INFO);
                toast("请放入词库文件", "支持 .tsv / .txt / .csv，或直接拖进游戏窗口");
                refreshImportButton();
                return;
            }
            TranslationCache.ImportReport r =
                    LinguaFrancaTranslate.cache().importFilesDetailed(files, archiveFolder());
            TextTranslator.invalidateCaches();
            refreshImportButton();
            reportImportResult(r, true);
        } catch (Throwable t) {
            setStatus("导入失败：" + t.getMessage(), COLOR_ERR);
            toast("词库导入失败", String.valueOf(t.getMessage()));
        }
    }

    /** 支持直接把 .tsv / .txt / .csv 文件（或文件夹）拖进游戏窗口导入，不移动原文件。 */
    @Override
    public void onFilesDrop(List<Path> paths) {
        if (paths == null || paths.isEmpty()) {
            return;
        }
        try {
            List<Path> valid = new ArrayList<>();
            int unsupported = 0;
            for (Path p : paths) {
                if (p == null) {
                    continue;
                }
                if (Files.isDirectory(p)) {
                    List<Path> inside = TranslationCache.listImportableFiles(p);
                    if (inside.isEmpty()) {
                        unsupported++;
                    } else {
                        valid.addAll(inside);
                    }
                } else if (TranslationCache.isSupportedDictFile(p)) {
                    valid.add(p);
                } else {
                    unsupported++;
                }
            }
            if (valid.isEmpty()) {
                setStatus("不支持该文件格式，请拖入 .tsv、.txt 或 .csv 词库文件", COLOR_INFO);
                toast("无法导入", "请拖入 .tsv、.txt 或 .csv 词库文件");
                return;
            }
            TranslationCache.ImportReport r =
                    LinguaFrancaTranslate.cache().importFilesDetailed(valid, null);
            TextTranslator.invalidateCaches();
            reportImportResult(r, false);
            if (unsupported > 0) {
                this.status = this.status + "（已忽略 " + unsupported + " 个非词库项）";
            }
        } catch (Throwable t) {
            setStatus("拖入导入失败：" + t.getMessage(), COLOR_ERR);
            toast("词库导入失败", String.valueOf(t.getMessage()));
        }
    }

    private void reportImportResult(TranslationCache.ImportReport r, boolean fromFolder) {
        if (r.files() == 0 && r.failed() > 0) {
            setStatus("导入失败（" + r.failed() + " 个文件无法读取），请确认编码为 UTF-8 或 GBK", COLOR_ERR);
            toast("词库导入失败", "文件无法读取，请检查格式");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(fromFolder ? "已导入 " : "拖入导入 ").append(r.files()).append(" 个文件：");
        sb.append("新增 ").append(r.added())
                .append(" / 更新 ").append(r.updated());
        if (r.unchanged() > 0) {
            sb.append(" / 重复 ").append(r.unchanged());
        }
        if (r.skipped() > 0) {
            sb.append(" / 跳过无效 ").append(r.skipped());
        }
        if (r.archived() > 0) {
            sb.append("（已归档至 已导入/）");
        }
        if (r.failed() > 0) {
            sb.append(" / 失败 ").append(r.failed()).append(" 个");
        }
        int color = r.changed() > 0 ? COLOR_OK : COLOR_INFO;
        setStatus(sb.toString(), color);
        if (r.changed() > 0) {
            toast("词库导入成功", "新增 " + r.added() + " 条，更新 " + r.updated() + " 条（已保存）");
        } else if (r.unchanged() > 0) {
            toast("词库已是最新", "全部 " + r.unchanged() + " 条均已存在，无需重复更新");
        } else {
            toast("未导入有效词条", "请确认每行为 英文<Tab>中文 或 英文=中文");
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gfx) {
        super.extractRenderState(gfx);
        try {
            gfx.centeredText(this.font, this.title, this.width / 2, 12, COLOR_TITLE);

            TranslationCache cache = LinguaFrancaTranslate.cache();
            String scopeLabel = cache == null ? "未知" : displayScope(cache.scope());
            int total = cache == null ? 0 : cache.size();
            String sub = "当前：" + scopeLabel + "  |  已缓存 " + total + " 条  |  可直接拖入词库文件导入";
            gfx.centeredText(this.font, Component.literal(sub), this.width / 2, 26, COLOR_SUBTITLE);

            String hint = "导出：config/lingua-franca/export/    导入：config/lingua-franca/import/（支持 .tsv / .txt / .csv）";
            gfx.centeredText(this.font, Component.literal(hint), this.width / 2, this.height - 28, COLOR_HINT);

            if (!status.isEmpty()) {
                gfx.centeredText(this.font, Component.literal(status), this.width / 2, this.height - 14, statusColor);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
