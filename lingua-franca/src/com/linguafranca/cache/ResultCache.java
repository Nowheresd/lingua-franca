package com.linguafranca.cache;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.chat.Component;

/**
 * 翻译结果的两级缓存：
 * <ul>
 *   <li>一级按组件对象（木牌/浮空字每帧返回同一对象），二级按文本+样式（tooltip 每帧新建对象）；</li>
 *   <li>完整翻译结果（{@code partialPending == false}）永久缓存，零额外开销；</li>
 *   <li><b>部分翻译结果</b>（例如多行浮空字里第 3 行命中本地缓存、前 2 行仍在排队机翻）带短 TTL 与版本号，
 *       一旦后台有新译文落盘（{@code revision} 递增）或到期即立刻重算，绝不会把“半英半中”永久冻死！</li>
 * </ul>
 */
public final class ResultCache {
    public record Entry(Component out, long until, long revision) {
        public boolean isPermanent() {
            return out != null && until == Long.MAX_VALUE;
        }
    }

    private static final long NEGATIVE_TTL = 500L;
    private static final long PARTIAL_TTL = 350L;
    private static final int MAX_ENTRIES = 4096;

    private final Map<Component, Entry> byIdentity =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<String, Entry> byKey = new ConcurrentHashMap<>();

    public Entry identity(Component component) {
        return byIdentity.get(component);
    }

    public Entry key(String key) {
        return byKey.get(key);
    }

    public void put(Component component, String key, Component original, Component result) {
        put(component, key, original, result, false, 0L);
    }

    public void put(Component component, String key, Component original, Component result,
                    boolean partialPending, long revision) {
        long now = System.currentTimeMillis();
        Entry entry;
        if (result == original) {
            entry = new Entry(null, now + NEGATIVE_TTL, revision);
        } else if (partialPending) {
            entry = new Entry(result, now + PARTIAL_TTL, revision);
        } else {
            entry = new Entry(result, Long.MAX_VALUE, revision);
        }
        putEntry(component, key, entry);
    }

    /** 把二级缓存命中的条目同步挂到一级对象引用上，完整保留其 TTL 与版本号（不误将半翻译升格为永久）。 */
    public void aliasIdentity(Component component, Entry entry) {
        if (component == null || entry == null) {
            return;
        }
        if (byIdentity.size() > MAX_ENTRIES) {
            byIdentity.clear();
        }
        byIdentity.put(component, entry);
    }

    private void putEntry(Component component, String key, Entry entry) {
        if (byIdentity.size() > MAX_ENTRIES) {
            byIdentity.clear();
        }
        byIdentity.put(component, entry);
        if (key != null) {
            if (byKey.size() > MAX_ENTRIES) {
                byKey.clear();
            }
            byKey.put(key, entry);
        }
    }

    public void clear() {
        byIdentity.clear();
        byKey.clear();
    }

    public boolean hasResult(Component component) {
        Entry e = byIdentity.get(component);
        return e != null && (e.isPermanent() || System.currentTimeMillis() < e.until);
    }

    /** 兼容旧调用点（不校验版本号）。 */
    public static Component replay(Entry entry, Component input) {
        return entry == null ? null : replay(entry, input, entry.revision);
    }

    /**
     * 命中则返回可直接使用的结果；返回 {@code null} 表示需要重新翻译：
     * <ul>
     *   <li>完整永久条目直接返回；</li>
     *   <li>半翻译或未命中条目一旦 {@code currentRevision} 变化（有新译文回包）或超期立即失效重算。</li>
     * </ul>
     */
    public static Component replay(Entry entry, Component input, long currentRevision) {
        if (entry == null) {
            return null;
        }
        if (entry.isPermanent()) {
            return entry.out;
        }
        if (entry.revision != currentRevision || System.currentTimeMillis() >= entry.until) {
            return null;
        }
        return entry.out != null ? entry.out : input;
    }
}
