import com.linguafranca.core.Glossary;
import com.linguafranca.core.Normalizer;
import com.linguafranca.core.TranslationCache;
import com.linguafranca.core.TranslationEngine;
import java.nio.file.Paths;

public final class Bench {
    public static void main(String[] args) throws Exception {
        Glossary g = Glossary.create();
        g.loadFile(Paths.get("data\\vanilla-zh.tsv"));
        g.loadFile(Paths.get("data\\server-zh.tsv"));
        TranslationCache cache = new TranslationCache(Paths.get("build\\bench-cache"), "b", 20000, () -> "bench");
        TranslationEngine engine = new TranslationEngine(g, cache, null, 0.85);

        String[] keys = new String[1000];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = "sample key " + i;
            cache.put(Normalizer.cacheKey(keys[i]), "示例译文 " + i, "bench");
        }

        int warm = 200_000;
        for (int i = 0; i < warm; i++) {
            engine.lookupOnly(keys[i % keys.length]);
        }

        int n = 2_000_000;
        long t0 = System.nanoTime();
        int hits = 0;
        for (int i = 0; i < n; i++) {
            if (engine.lookupOnly(keys[i % keys.length]).text() != null) {
                hits++;
            }
        }
        long ns = System.nanoTime() - t0;
        System.out.printf("lookupOnly: %d ops, %.0f ops/s, %.0f ns/op, hits=%d%n",
                n, n * 1e9 / ns, (double) ns / n, hits);

        String sample = "§6§lLEGENDARY SWORD  price: 250 (Click to purchase)";
        t0 = System.nanoTime();
        int m = 2_000_000;
        int len = 0;
        for (int i = 0; i < m; i++) {
            len += Normalizer.clean(sample).length();
        }
        ns = System.nanoTime() - t0;
        System.out.printf("clean+sanitize: %.0f ops/s, %.0f ns/op (len %d)%n", m * 1e9 / ns, (double) ns / m, len / m);
        engine.close();
    }
}
