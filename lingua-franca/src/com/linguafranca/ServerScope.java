package com.linguafranca;

import com.linguafranca.core.TermFix;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

/** 当前在哪个服：用来分文件存译文、切换分服翻译语境与术语表，国服/外服互不干扰。 */
public final class ServerScope {
    /** 服务器翻译语境档案：隔离不同服务器的提示词、术语修正与专属词库。 */
    public enum ServerProfile {
        DEFAULT,
        ORIGIN_REALMS,
        WYNNCRAFT
    }

    private static final Pattern NON_SAFE = Pattern.compile("[^a-z0-9._-]");
    private static volatile String lastRawIp;
    private static volatile String lastScoped;
    private static volatile String testOverride;

    private ServerScope() {
    }

    /** 仅供离线单测切换模拟服务器作用域（传 null 恢复自动探测）。 */
    public static void setTestOverride(String scope) {
        testOverride = scope;
        syncTermFixProfile(profileForScope(scope));
    }

    public static ServerProfile profileForScope(String scope) {
        if (scope == null || scope.isBlank()) {
            return ServerProfile.DEFAULT;
        }
        String lower = scope.toLowerCase(Locale.ROOT);
        if (lower.contains("wynncraft")) {
            return ServerProfile.WYNNCRAFT;
        }
        if (lower.contains("originrealms")) {
            return ServerProfile.ORIGIN_REALMS;
        }
        return ServerProfile.DEFAULT;
    }

    public static ServerProfile profile() {
        return profileForScope(current());
    }

    public static boolean isWynncraft() {
        return profile() == ServerProfile.WYNNCRAFT;
    }

    public static boolean isOriginRealms() {
        return profile() == ServerProfile.ORIGIN_REALMS;
    }

    private static void syncTermFixProfile(ServerProfile profile) {
        TermFix.setServerProfile(switch (profile) {
            case WYNNCRAFT -> TermFix.ServerProfile.WYNNCRAFT;
            case ORIGIN_REALMS -> TermFix.ServerProfile.ORIGIN_REALMS;
            case DEFAULT -> TermFix.ServerProfile.DEFAULT;
        });
    }

    public static String current() {
        String override = testOverride;
        if (override != null && !override.isBlank()) {
            return override;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                syncTermFixProfile(ServerProfile.DEFAULT);
                return "menu";
            }
            ServerData data = mc.getCurrentServer();
            if (data != null && data.ip != null && !data.ip.isBlank()) {
                String ip = data.ip;
                if (ip.equals(lastRawIp) && lastScoped != null) {
                    return lastScoped;
                }
                String scoped = "server-" + sanitize(ip);
                lastRawIp = ip;
                lastScoped = scoped;
                syncTermFixProfile(profileForScope(scoped));
                return scoped;
            }
            syncTermFixProfile(ServerProfile.DEFAULT);
            if (mc.hasSingleplayerServer()) {
                return "singleplayer";
            }
            return "menu";
        } catch (Throwable t) {
            return "menu";
        }
    }

    private static String sanitize(String s) {
        String out = NON_SAFE.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("_");
        return out.length() > 48 ? out.substring(0, 48) : out;
    }
}
