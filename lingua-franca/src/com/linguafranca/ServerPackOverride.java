package com.linguafranca;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.flag.FeatureFlagSet;

/**
 * Ensures Lingua Franca companion UI resource packs override server-pushed resource packs:
 * 1. Any already-selected user pack in resourcepacks/ whose id starts with "file/lingua-" or
 *    "file/lingua_" (case-insensitive) is hoisted right after the last PackSource.SERVER pack.
 * 2. Any valid .zip or unzipped pack directory (containing pack.mcmeta) inside
 *    config/lingua-franca/packs/ is auto-appended at the very end (unless the same filename is
 *    already selected in resourcepacks/).
 */
public final class ServerPackOverride {
    private static final String PREFIX_DASH = "file/lingua-";
    private static final String PREFIX_UNDERSCORE = "file/lingua_";
    private static final String EXTRA_ID_PREFIX = "lingua-override/";
    private static final Pack.Metadata COMPAT_META = new Pack.Metadata(
            Component.empty(),
            PackCompatibility.COMPATIBLE,
            FeatureFlagSet.of(),
            List.of()
    );

    private ServerPackOverride() {
    }

    public static List<PackResources> apply(List<PackResources> original) {
        if (original == null || original.isEmpty()) {
            return original;
        }
        Path extraDir = resolveExtraPacksDir();
        return apply(original, extraDir);
    }

    static List<PackResources> apply(List<PackResources> original, Path extraDir) {
        if (original == null || original.isEmpty()) {
            return original;
        }

        int lastServerIdx = -1;
        for (int i = 0; i < original.size(); i++) {
            PackResources pack = original.get(i);
            if (pack != null && isServerPack(pack)) {
                lastServerIdx = i;
            }
        }

        List<PackResources> hoisted = new ArrayList<>();
        List<PackResources> result = new ArrayList<>(original.size() + 2);
        if (lastServerIdx >= 0) {
            for (int i = 0; i < original.size(); i++) {
                PackResources pack = original.get(i);
                if (i < lastServerIdx && pack != null && isUserOverridePack(pack)) {
                    hoisted.add(pack);
                } else {
                    result.add(pack);
                    if (i == lastServerIdx && !hoisted.isEmpty()) {
                        result.addAll(hoisted);
                    }
                }
            }
        } else {
            result.addAll(original);
        }

        List<String> extraIds = new ArrayList<>();
        if (extraDir != null && Files.isDirectory(extraDir)) {
            Set<String> seenNames = collectLoadedNames(result);
            List<Path> candidates = listSortedCandidates(extraDir);
            for (Path candidate : candidates) {
                Path fileNamePath = candidate.getFileName();
                if (fileNamePath == null) {
                    continue;
                }
                String name = fileNamePath.toString();
                if (name.startsWith(".")) {
                    continue;
                }
                String lowerName = name.toLowerCase(Locale.ROOT);
                if (seenNames.contains(lowerName)) {
                    continue;
                }
                List<PackResources> opened = openExtraPack(candidate, name, lowerName);
                if (!opened.isEmpty()) {
                    result.addAll(opened);
                    seenNames.add(lowerName);
                    extraIds.add(EXTRA_ID_PREFIX + name);
                }
            }
        }

        if (hoisted.isEmpty() && extraIds.isEmpty()) {
            return original;
        }

        List<String> hoistedIds = new ArrayList<>(hoisted.size());
        for (PackResources pack : hoisted) {
            hoistedIds.add(pack.packId());
        }
        LinguaFrancaTranslate.LOG.info(
                "[lingua] resource pack override active: hoisted={}, extra={}",
                hoistedIds,
                extraIds
        );
        return List.copyOf(result);
    }

    static boolean isUserOverridePack(PackResources pack) {
        String id = pack.packId();
        if (id == null) {
            return false;
        }
        String lower = id.toLowerCase(Locale.ROOT);
        return lower.startsWith(PREFIX_DASH) || lower.startsWith(PREFIX_UNDERSCORE);
    }

    static boolean isServerPack(PackResources pack) {
        PackLocationInfo loc = pack.location();
        if (loc != null && loc.source() == PackSource.SERVER) {
            return true;
        }
        String id = pack.packId();
        return id != null && id.toLowerCase(Locale.ROOT).startsWith("server/");
    }

    private static Path resolveExtraPacksDir() {
        try {
            return FabricLoader.getInstance()
                    .getConfigDir()
                    .resolve("lingua-franca")
                    .resolve("packs");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Set<String> collectLoadedNames(List<PackResources> packs) {
        Set<String> names = new HashSet<>();
        for (PackResources pack : packs) {
            if (pack == null) {
                continue;
            }
            String id = pack.packId();
            if (id == null) {
                continue;
            }
            String lower = id.toLowerCase(Locale.ROOT);
            if (lower.startsWith("file/")) {
                names.add(lower.substring("file/".length()));
            } else if (lower.startsWith(EXTRA_ID_PREFIX)) {
                names.add(lower.substring(EXTRA_ID_PREFIX.length()));
            }
        }
        return names;
    }

    private static List<Path> listSortedCandidates(Path extraDir) {
        List<Path> paths = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(extraDir)) {
            for (Path p : stream) {
                paths.add(p);
            }
        } catch (Throwable t) {
            LinguaFrancaTranslate.LOG.warn("[lingua] failed to list override packs in {}: {}", extraDir, t.getMessage());
            return List.of();
        }
        paths.sort(Comparator.comparing(
                (Path p) -> p.getFileName() == null ? "" : p.getFileName().toString().toLowerCase(Locale.ROOT)
        ).thenComparing(p -> p.getFileName() == null ? "" : p.getFileName().toString()));
        return paths;
    }

    private static List<PackResources> openExtraPack(Path candidate, String name, String lowerName) {
        PackLocationInfo info = new PackLocationInfo(
                EXTRA_ID_PREFIX + name,
                Component.literal(name),
                PackSource.DEFAULT,
                Optional.empty()
        );
        try {
            if (Files.isDirectory(candidate)) {
                if (!Files.isRegularFile(candidate.resolve("pack.mcmeta"))) {
                    return List.of();
                }
                return List.of(new PathPackResources(info, candidate));
            }
            if (Files.isRegularFile(candidate) && lowerName.endsWith(".zip")) {
                try (ZipFile zf = new ZipFile(candidate.toFile())) {
                    if (zf.getEntry("pack.mcmeta") == null) {
                        LinguaFrancaTranslate.LOG.warn("[lingua] skipping override zip without pack.mcmeta: {}", name);
                        return List.of();
                    }
                }
                FilePackResources.FileResourcesSupplier supplier = new FilePackResources.FileResourcesSupplier(candidate);
                try (Stream<PackResources> opened = supplier.openResources(info, COMPAT_META)) {
                    return opened.toList();
                }
            }
        } catch (Throwable t) {
            LinguaFrancaTranslate.LOG.warn("[lingua] skipping invalid override pack {}: {}", name, t.getMessage());
        }
        return List.of();
    }
}
