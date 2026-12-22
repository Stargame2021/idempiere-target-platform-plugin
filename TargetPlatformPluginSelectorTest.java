import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class TargetPlatformPluginSelectorTest {

    public static void main(String[] args) throws Exception {
        testParseOsgiHeaderNamesWithQuotedVersions();
        testParseOsgiHeaderNamesEmptyAndNull();
        testParseSingleBundleName();
        testDiscoverPluginsDepthAndExclusions();
        testResolveTransitiveDependenciesAndTopologicalOrder();
        testResolveImportPackageAndFragmentDependencies();
        testDetectDependencyCycle();
        testParseSelectionInputValidAndInvalid();
        testWriteSelectedPluginsFile();
        testPluginTaggerReadsListFile();
        testPluginTaggerStripsSymbolicNameDirectives();
        testLenientManifestParsingOnInvalidHeaderField();
        System.out.println("ALL TESTS PASSED");
    }

    private static void testParseOsgiHeaderNamesWithQuotedVersions() {
        String header = "org.adempiere.base;bundle-version=\"[12.0.0,13.0.0)\","
                + " net.frontuari.custom;bundle-version=\"1.0.0\";resolution:=optional,"
                + " net.frontuari.mfg";
        List<String> names = TargetPlatformPluginSelector.parseOsgiHeaderNames(header);
        assertEquals(
                Arrays.asList("org.adempiere.base", "net.frontuari.custom", "net.frontuari.mfg"),
                names,
                "Require-Bundle parsing should respect quoted version ranges"
        );
    }

    private static void testParseOsgiHeaderNamesEmptyAndNull() {
        assertEquals(Collections.emptyList(), TargetPlatformPluginSelector.parseOsgiHeaderNames(null), "null header");
        assertEquals(Collections.emptyList(), TargetPlatformPluginSelector.parseOsgiHeaderNames("   "), "blank header");
    }

    private static void testParseSingleBundleName() {
        assertEquals("net.frontuari.custom",
                TargetPlatformPluginSelector.parseSymbolicName("net.frontuari.custom;singleton:=true"),
                "SymbolicName with singleton directive");
        assertEquals("theme-frontuari",
                TargetPlatformPluginSelector.parseSymbolicName(" theme-frontuari "),
                "Plain SymbolicName");
    }

    private static void testDiscoverPluginsDepthAndExclusions() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-selector-test-");
        try {
            // Depth 1 plugin
            createFakePlugin(tempRoot.resolve("theme-frontuari"), "theme-frontuari", null, null, null, null);
            // Depth 2 plugin
            createFakePlugin(
                    tempRoot.resolve("net.frontuari.custom/net.frontuari.custom"),
                    "net.frontuari.custom",
                    "org.adempiere.base;bundle-version=\"[12.0.0,13.0.0)\"",
                    null,
                    "net.frontuari.custom.model;uses:=\"org.compiere.model\",net.frontuari.custom.util",
                    null
            );
            // Depth 2 test fragment (must be excluded)
            createFakePlugin(
                    tempRoot.resolve("net.frontuari.custom/net.frontuari.custom.test"),
                    "net.frontuari.custom.test",
                    null,
                    "net.frontuari.custom",
                    null,
                    null
            );
            // Excluded helper folder
            createFakePlugin(
                    tempRoot.resolve("target/ignored.plugin"),
                    "ignored.plugin",
                    null, null, null, null
            );
            // Folder with MANIFEST.MF but no pom.xml (must be excluded)
            Path noPom = tempRoot.resolve("no.pom.plugin/META-INF");
            Files.createDirectories(noPom);
            Files.writeString(noPom.resolve("MANIFEST.MF"),
                    "Manifest-Version: 1.0\nBundle-SymbolicName: no.pom.plugin\n",
                    StandardCharsets.UTF_8);

            List<TargetPlatformPluginSelector.PluginInfo> plugins = TargetPlatformPluginSelector.discoverPlugins(tempRoot);
            assertEquals(2, plugins.size(), "Should discover exactly 2 production plugins");
            assertEquals("net.frontuari.custom", plugins.get(0).symbolicName, "Sorted alphabetically #1");
            assertEquals("theme-frontuari", plugins.get(1).symbolicName, "Sorted alphabetically #2");
            assertEquals(
                    Arrays.asList("net.frontuari.custom.model", "net.frontuari.custom.util"),
                    plugins.get(0).exportedPackages,
                    "Export-Package parsed cleanly"
            );
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testResolveTransitiveDependenciesAndTopologicalOrder() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-graph-test-");
        try {
            createFakePlugin(tempRoot.resolve("custom"), "net.frontuari.custom", "org.adempiere.base", null, null, null);
            createFakePlugin(tempRoot.resolve("pay"), "net.frontuari.payselection", null, null, null, null);
            createFakePlugin(tempRoot.resolve("mfg"), "net.frontuari.mfg", "net.frontuari.custom", null, null, null);
            createFakePlugin(tempRoot.resolve("rw"), "net.frontuari.recordweight", "net.frontuari.custom,net.frontuari.payselection", null, null, null);
            createFakePlugin(tempRoot.resolve("tubrica"), "com.tubrica.custom", "net.frontuari.custom,net.frontuari.mfg,net.frontuari.recordweight", null, null, null);
            createFakePlugin(tempRoot.resolve("unrelated"), "net.frontuari.unrelated", null, null, null, null);

            List<TargetPlatformPluginSelector.PluginInfo> plugins = TargetPlatformPluginSelector.discoverPlugins(tempRoot);
            TargetPlatformPluginSelector.DependencyGraph graph = TargetPlatformPluginSelector.buildDependencyGraph(plugins);
            TargetPlatformPluginSelector.BuildPlan plan = TargetPlatformPluginSelector.resolveBuildPlan(
                    graph, Collections.singletonList("com.tubrica.custom")
            );

            assertEquals(Collections.emptyList(), plan.cycleMembers, "No cycles expected");
            assertEquals(5, plan.orderedPlugins.size(), "Should pull 4 transitive deps + 1 selected");
            List<String> order = new java.util.ArrayList<>();
            for (TargetPlatformPluginSelector.PluginInfo p : plan.orderedPlugins) {
                order.add(p.symbolicName);
            }
            assertEquals(
                    Arrays.asList(
                            "net.frontuari.custom",
                            "net.frontuari.mfg",
                            "net.frontuari.payselection",
                            "net.frontuari.recordweight",
                            "com.tubrica.custom"
                    ),
                    order,
                    "Topological order with deterministic lexicographic priority"
            );
            assertBefore(order, "net.frontuari.custom", "net.frontuari.mfg");
            assertBefore(order, "net.frontuari.custom", "net.frontuari.recordweight");
            assertBefore(order, "net.frontuari.payselection", "net.frontuari.recordweight");
            assertBefore(order, "net.frontuari.mfg", "com.tubrica.custom");
            assertBefore(order, "net.frontuari.recordweight", "com.tubrica.custom");
            assertEquals(true, plan.explicitlySelected.contains("com.tubrica.custom"), "Explicitly selected tracked");
            assertEquals(false, plan.explicitlySelected.contains("net.frontuari.payselection"), "Transitive dep not marked selected");
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testResolveImportPackageAndFragmentDependencies() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-import-test-");
        try {
            createFakePlugin(tempRoot.resolve("wh"), "net.frontuari.lvewithholding", null, null, "net.frontuari.lvewithholding.model", null);
            createFakePlugin(tempRoot.resolve("arichuna"), "com.arichuna.custom", null, null, null, "net.frontuari.lvewithholding.model");
            createFakePlugin(tempRoot.resolve("frag"), "com.arichuna.fragment", null, "com.arichuna.custom", null, null);

            List<TargetPlatformPluginSelector.PluginInfo> plugins = TargetPlatformPluginSelector.discoverPlugins(tempRoot);
            TargetPlatformPluginSelector.DependencyGraph graph = TargetPlatformPluginSelector.buildDependencyGraph(plugins);
            TargetPlatformPluginSelector.BuildPlan plan = TargetPlatformPluginSelector.resolveBuildPlan(
                    graph, Collections.singletonList("com.arichuna.fragment")
            );

            List<String> order = new java.util.ArrayList<>();
            for (TargetPlatformPluginSelector.PluginInfo p : plan.orderedPlugins) {
                order.add(p.symbolicName);
            }
            assertEquals(
                    Arrays.asList("net.frontuari.lvewithholding", "com.arichuna.custom", "com.arichuna.fragment"),
                    order,
                    "Import-Package and Fragment-Host dependencies resolved in order"
            );
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testDetectDependencyCycle() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-cycle-test-");
        try {
            createFakePlugin(tempRoot.resolve("a"), "plugin.a", "plugin.b", null, null, null);
            createFakePlugin(tempRoot.resolve("b"), "plugin.b", "plugin.a", null, null, null);

            List<TargetPlatformPluginSelector.PluginInfo> plugins = TargetPlatformPluginSelector.discoverPlugins(tempRoot);
            TargetPlatformPluginSelector.DependencyGraph graph = TargetPlatformPluginSelector.buildDependencyGraph(plugins);
            TargetPlatformPluginSelector.BuildPlan plan = TargetPlatformPluginSelector.resolveBuildPlan(
                    graph, Collections.singletonList("plugin.a")
            );

            assertEquals(Arrays.asList("plugin.a", "plugin.b"), plan.cycleMembers, "Cycle members detected");
            assertEquals(2, plan.orderedPlugins.size(), "All plugins still included in fallback order");
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testParseSelectionInputValidAndInvalid() {
        assertEquals(Arrays.asList(1, 5, 12),
                TargetPlatformPluginSelector.parseSelectionInput("1, 5, 12", 15),
                "Comma-separated indices");
        assertEquals(Arrays.asList(2, 3, 4, 7),
                TargetPlatformPluginSelector.parseSelectionInput("2-4 7 3", 10),
                "Ranges, spaces and deduplication");
        assertEquals(Arrays.asList(1, 2, 3),
                TargetPlatformPluginSelector.parseSelectionInput("all", 3),
                "all keyword");

        assertThrowsIllegalArg(() -> TargetPlatformPluginSelector.parseSelectionInput("", 5), "empty");
        assertThrowsIllegalArg(() -> TargetPlatformPluginSelector.parseSelectionInput("0", 5), "zero");
        assertThrowsIllegalArg(() -> TargetPlatformPluginSelector.parseSelectionInput("6", 5), "out of range");
        assertThrowsIllegalArg(() -> TargetPlatformPluginSelector.parseSelectionInput("4-2", 5), "inverted range");
        assertThrowsIllegalArg(() -> TargetPlatformPluginSelector.parseSelectionInput("abc", 5), "non-numeric");
    }

    private static void testWriteSelectedPluginsFile() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-output-test-");
        try {
            createFakePlugin(tempRoot.resolve("a"), "plugin.a", null, null, null, null);
            createFakePlugin(tempRoot.resolve("b"), "plugin.b", "plugin.a", null, null, null);
            List<TargetPlatformPluginSelector.PluginInfo> plugins = TargetPlatformPluginSelector.discoverPlugins(tempRoot);
            TargetPlatformPluginSelector.DependencyGraph graph = TargetPlatformPluginSelector.buildDependencyGraph(plugins);
            TargetPlatformPluginSelector.BuildPlan plan = TargetPlatformPluginSelector.resolveBuildPlan(
                    graph, Collections.singletonList("plugin.b")
            );
            Path outFile = tempRoot.resolve(".selected-plugins.tmp");
            TargetPlatformPluginSelector.writeSelectedPluginsFile(outFile, plan);
            List<String> lines = Files.readAllLines(outFile, StandardCharsets.UTF_8);
            assertEquals(2, lines.size(), "Two plugin paths written");
            assertEquals(tempRoot.resolve("a").toAbsolutePath().normalize().toString(), lines.get(0), "First line is dep");
            assertEquals(tempRoot.resolve("b").toAbsolutePath().normalize().toString(), lines.get(1), "Second line is selected");
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testPluginTaggerReadsListFile() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-tagger-list-test-");
        try {
            Path p1 = tempRoot.resolve("plugin-a").toAbsolutePath().normalize();
            Path p2 = tempRoot.resolve("plugin-b").toAbsolutePath().normalize();
            Path listFile = tempRoot.resolve(".selected-plugins.tmp");
            Files.write(listFile, Arrays.asList(p1.toString(), "   ", p2.toString()), StandardCharsets.UTF_8);

            List<Path> resolved = TargetPlatformPluginTagger.getPluginsPath(new String[]{"--list-file", listFile.toString()});
            assertEquals(Arrays.asList(p1, p2), resolved, "Tagger should read non-empty paths from --list-file");

            List<Path> positional = TargetPlatformPluginTagger.getPluginsPath(new String[]{p1.toString()});
            assertEquals(Collections.singletonList(p1), positional, "Tagger should preserve positional args");
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testPluginTaggerStripsSymbolicNameDirectives() {
        assertEquals("net.frontuari.digitalprinter",
                TargetPlatformPluginTagger.cleanSymbolicName("net.frontuari.digitalprinter;singleton:=true"),
                "Tagger should strip ;singleton:=true from Bundle-SymbolicName");
        assertEquals("com.example.bundle",
                TargetPlatformPluginTagger.cleanSymbolicName(" com.example.bundle "),
                "Tagger should trim plain Bundle-SymbolicName");
        assertEquals(null,
                TargetPlatformPluginTagger.cleanSymbolicName(null),
                "Null Bundle-SymbolicName stays null");
    }

    private static void testLenientManifestParsingOnInvalidHeaderField() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-lenient-mf-test-");
        try {
            Path pluginDir = tempRoot.resolve("quirky.plugin");
            Files.createDirectories(pluginDir.resolve("META-INF"));
            Files.writeString(pluginDir.resolve("pom.xml"), "<project/>", StandardCharsets.UTF_8);
            // Triggers java.util.jar.Manifest IOException: invalid header field (BOM + tab continuation + malformed line)
            String quirkyManifest = "\uFEFFManifest-Version: 1.0\r\n"
                    + "Bundle-ManifestVersion: 2\r\n"
                    + "Bundle-SymbolicName: quirky.plugin;singleton:=true\r\n"
                    + "Require-Bundle: org.adempiere.base,\r\n"
                    + "\tnet.frontuari.custom;bundle-version=\"[12.0.0,13.0.0)\"\r\n"
                    + "InvalidLineWithoutColon\r\n"
                    + "Export-Package: quirky.plugin.api\r\n";
            Files.writeString(pluginDir.resolve("META-INF/MANIFEST.MF"), quirkyManifest, StandardCharsets.UTF_8);

            List<TargetPlatformPluginSelector.PluginInfo> plugins = TargetPlatformPluginSelector.discoverPlugins(tempRoot);
            assertEquals(1, plugins.size(), "Should parse quirky MANIFEST.MF via lenient fallback");
            assertEquals("quirky.plugin", plugins.get(0).symbolicName, "SymbolicName parsed");
            assertEquals(Arrays.asList("org.adempiere.base", "net.frontuari.custom"),
                    plugins.get(0).requiredBundles,
                    "Tab-indented Require-Bundle continuation parsed");
            assertEquals(Collections.singletonList("quirky.plugin.api"),
                    plugins.get(0).exportedPackages,
                    "Export-Package parsed after malformed line");
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void assertThrowsIllegalArg(Runnable action, String label) {
        try {
            action.run();
            throw new AssertionError("Expected IllegalArgumentException for: " + label);
        } catch (IllegalArgumentException expected) {
            // pass
        }
    }

    static void createFakePlugin(Path dir, String bsn, String requireBundle, String fragmentHost,
                                 String exportPackage, String importPackage) throws IOException {
        Files.createDirectories(dir.resolve("META-INF"));
        Files.writeString(dir.resolve("pom.xml"), "<project><packaging>eclipse-plugin</packaging></project>", StandardCharsets.UTF_8);
        StringBuilder mf = new StringBuilder();
        mf.append("Manifest-Version: 1.0\n");
        mf.append("Bundle-ManifestVersion: 2\n");
        mf.append("Bundle-SymbolicName: ").append(bsn).append(";singleton:=true\n");
        if (requireBundle != null) {
            mf.append("Require-Bundle: ").append(requireBundle).append("\n");
        }
        if (fragmentHost != null) {
            mf.append("Fragment-Host: ").append(fragmentHost).append("\n");
        }
        if (exportPackage != null) {
            mf.append("Export-Package: ").append(exportPackage).append("\n");
        }
        if (importPackage != null) {
            mf.append("Import-Package: ").append(importPackage).append("\n");
        }
        Files.writeString(dir.resolve("META-INF/MANIFEST.MF"), mf.toString(), StandardCharsets.UTF_8);
    }

    static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        Files.walk(path)
                .sorted((a, b) -> b.compareTo(a))
                .forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
    }

    static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " | expected: <" + expected + "> but was: <" + actual + ">");
        }
    }

    static void assertBefore(List<String> order, String dep, String dependent) {
        int depIdx = order.indexOf(dep);
        int dependentIdx = order.indexOf(dependent);
        if (depIdx < 0 || dependentIdx < 0 || depIdx >= dependentIdx) {
            throw new AssertionError("Expected " + dep + " before " + dependent + " in " + order);
        }
    }
}
