package io.github.kelemiao.oleland.selftest;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

/** Only the focused synthetic uiassets scenario: the regular UI scenario remains unmodified. */
final class FieldAssetUiTest implements SelfTestRun.Stage {
    private static final String PACK = "file/oleland-field-asset-selftest.zip";
    private static final String PROBE = "mark-dark";
    private static final String PROBE_SHA = "83a026352ad6d4b86b4e1f663e422e6df56d1cc4fa3a3af613bc5588fab212dc";
    private static final Set<String> REMOVED = Set.of(
            "aperture", "exit-light", "plate-guard", "plate-sandbox", "plate-sync",
            "settings-dark", "settings-light", "sync-dark", "sync-light", "trace-dark", "trace-light");
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};

    private static Set<String> retained() {
        Set<String> names = new TreeSet<>(Set.of("exit-dark", "wordmark", "mark-dark", "mark-light",
                "source-snapshot", "source-projection", "source-orbits",
                "state-discard", "state-failed", "state-hurt", "state-return"));
        for (String tool : List.of("trace", "sync", "settings", "exit")) {
            names.add("glyph-" + tool);
            for (String theme : List.of("dark", "light")) {
                for (int i = 0; i < 3; i++) names.add(tool + "-" + theme + "-" + i);
            }
        }
        for (String name : List.of("sandbox", "guard", "sync")) {
            for (int i = 0; i < 3; i++) names.add("plate-" + name + "-" + i);
        }
        for (int i = 0; i < 6; i++) names.add("aperture-" + i);
        return names;
    }

    private static Identifier resource(String file) {
        return Identifier.fromNamespaceAndPath("oleland", "textures/gui/field/" + file);
    }

    private static String sha(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new AssertionError(ex);
        }
    }

    private static Resource probe(ResourceManager resources) {
        return resources.getResource(resource(PROBE + ".png"))
                .orElseThrow(() -> new AssertionError("missing field probe"));
    }

    private static boolean expectedProbe(Resource resource) throws IOException {
        try (var input = resource.open()) {
            byte[] bytes = input.readNBytes(4463);
            return bytes.length == 4462 && sha(bytes).equals(PROBE_SHA);
        }
    }

    private static void verifyFieldResources(ResourceManager resources, SelfTestRun run, String phase)
            throws IOException {
        Set<String> names = retained();
        if (names.size() != 54 || REMOVED.size() != 11 || !java.util.Collections.disjoint(names, REMOVED)) {
            throw new AssertionError("fixture field inventory mismatch");
        }
        List<String> badImages = new ArrayList<>(), badMetadata = new ArrayList<>(), leaked = new ArrayList<>();
        for (String n : names) {
            var found = resources.getResource(resource(n + ".png"));
            if (found.isEmpty()) {
                badImages.add(n + " missing");
                continue;
            }
            Resource image = found.get();
            try (var input = image.open()) {
                if (!Arrays.equals(input.readNBytes(8), PNG)) badImages.add(n + " signature");
            }
            // Read the actual native metadata from the chosen resource, including pack precedence.
            var meta = image.metadata().getSection(TextureMetadataSection.TYPE);
            if (meta.isEmpty() || !meta.get().blur() || !meta.get().clamp()) badMetadata.add(n);
        }
        for (String n : REMOVED) {
            for (String suffix : List.of(".png", ".png.mcmeta")) {
                var id = resource(n + suffix);
                if (resources.getResource(id).isPresent() || !resources.getResourceStack(id).isEmpty()) {
                    leaked.add(n + suffix);
                }
            }
        }
        run.check("field-assets-" + phase + "-images", badImages.isEmpty(),
                "54 native PNG resources, including direct exit-dark; invalid=" + badImages);
        run.check("field-assets-" + phase + "-metadata", badMetadata.isEmpty(),
                "54 actual texture metadata sections retain blur/clamp; invalid=" + badMetadata);
        run.check("field-assets-" + phase + "-removed", leaked.isEmpty(),
                "22 exact omitted resource paths unavailable from the complete active pack stack; leaked=" + leaked);
    }

    private int step;
    private List<String> original;
    private String originalSource;
    private CompletableFuture<Void> reload;

    @Override public String name() { return "uiassets/" + step; }
    @Override public long timeoutMillis() { return 150_000; }

    @Override public SelfTestRun.Stage tick(Minecraft mc, SelfTestRun run) {
        try {
            var repository = mc.getResourcePackRepository();
            if (step == 0) {
                // This scenario expects an unselected, exact synthetic fixture pack placed in the
                // owned game directory by its guarded launcher. No real profile is supported.
                repository.reload();
                original = List.copyOf(repository.getSelectedIds());
                run.check("field-assets-fixture", repository.getAvailableIds().contains(PACK) && !original.contains(PACK),
                        "exact external synthetic pack available but not selected");
                verifyFieldResources(mc.getResourceManager(), run, "builtin");
                Resource resource = probe(mc.getResourceManager());
                originalSource = resource.sourcePackId();
                run.check("field-assets-builtin-probe", !PACK.equals(originalSource) && expectedProbe(resource),
                        "native chosen mod mark equals locked original bytes; source=" + originalSource);
                List<String> selected = new ArrayList<>(original);
                selected.add(PACK);
                repository.setSelected(selected);
                reload = mc.reloadResourcePacks();
                step = 1;
                return this;
            }
            if (!reload.isDone()) return this;
            reload.join(); // fail on a real asynchronous reload error
            if (step == 1) {
                Resource resource = probe(mc.getResourceManager());
                run.check("field-assets-external-override",
                        repository.getSelectedIds().contains(PACK) && PACK.equals(resource.sourcePackId())
                                && expectedProbe(resource)
                                && mc.getResourceManager().getResourceStack(resource(PROBE + ".png")).stream()
                                .anyMatch(entry -> originalSource.equals(entry.sourcePackId())),
                        "selected external pack has higher lookup precedence over real original resource with same bytes");
                verifyFieldResources(mc.getResourceManager(), run, "override");
                repository.setSelected(original);
                reload = mc.reloadResourcePacks();
                step = 2;
                return this;
            }
            if (step != 2) throw new AssertionError("unexpected field asset state");
            Resource resource = probe(mc.getResourceManager());
            run.check("field-assets-restored",
                    List.copyOf(repository.getSelectedIds()).equals(original) && originalSource.equals(resource.sourcePackId())
                            && expectedProbe(resource),
                    "native original pack restored by asynchronous reload");
            verifyFieldResources(mc.getResourceManager(), run, "restored");
            return new FieldUiTest();
        } catch (IOException ex) {
            throw new AssertionError("real field resource could not be read", ex);
        }
    }
}
