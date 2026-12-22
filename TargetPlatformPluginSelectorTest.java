import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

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
        testTaggerCleanSymbolicNameAndVersion();
        testTaggerResolveOutputPathWithEnvFileAndDirectPaths();
        testTaggerCopyJarsCleansNameAndCreatesDir();
        testTaggerGetPluginsPathStripsDirOptions();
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

    private static void testTaggerCleanSymbolicNameAndVersion() {
        assertEquals("net.frontuari.bi",
                TargetPlatformPluginTagger.cleanSymbolicName("net.frontuari.bi;singleton:=true"),
                "Strip singleton directive from BSN");
        assertEquals("kanbanBoard",
                TargetPlatformPluginTagger.cleanSymbolicName("kanbanBoard;singleton:=true"),
                "Strip singleton directive from kanbanBoard");
        assertEquals("org.example.bundle",
                TargetPlatformPluginTagger.cleanSymbolicName("org.example.bundle; singleton:=true; fragment-attachment:=always"),
                "Strip multiple OSGi directives");
        assertEquals(null,
                TargetPlatformPluginTagger.cleanSymbolicName("  ;singleton:=true "),
                "Blank BSN before semicolon returns null");

        List<String> versionInputs = Arrays.asList(
                "12.0.0.202612221830",
                "12.0.0.SNAPSHOT",
                "12.0.0.qualifier",
                "12.0.0-SNAPSHOT",
                "12.0.0-snapshot",
                "12.0.0"
        );
        for (String input : versionInputs) {
            assertEquals("12.0.0-SNAPSHOT",
                    TargetPlatformPluginTagger.toSnapshotVersion(input),
                    "Normalize version: " + input);
        }
    }

    private static void testTaggerResolveOutputPathWithEnvFileAndDirectPaths() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-tagger-env-test-");
        try {
            Path envDir = tempRoot.resolve("tool");
            Path baseDir = tempRoot.resolve("caller");
            Files.createDirectories(envDir);
            Files.createDirectories(baseDir);
            Path userHome = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();

            // Lowercase .env only
            Files.writeString(envDir.resolve(".env"),
                    "LowerOnly=/tmp/from-lowercase\n"
                            + "Shared=/tmp/from-lowercase-shared\n",
                    StandardCharsets.UTF_8);

            // Uppercase .Env overrides .env
            String envContent = "\uFEFF"
                    + "# Client aliases\n"
                    + "\n"
                    + "Shared=/tmp/from-uppercase-shared\n"
                    + "GSS=\"/tmp/client spaces/gss\"\n"
                    + "export Coposa='~/Documentos/Coposa/pluginsCoposa12'\n";
            Files.writeString(envDir.resolve(".Env"), envContent, StandardCharsets.UTF_8);

            assertEquals(Path.of("/tmp/from-lowercase").toAbsolutePath().normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath("LowerOnly", envDir, baseDir, null),
                    "Fallback to .env when key only in .env");
            assertEquals(Path.of("/tmp/from-uppercase-shared").toAbsolutePath().normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath("Shared", envDir, baseDir, null),
                    ".Env takes precedence over .env");
            assertEquals(Path.of("/tmp/client spaces/gss").toAbsolutePath().normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath("gss", envDir, baseDir, "/tmp/env-compilados"),
                    "Case-insensitive alias lookup overrides envCompilados");
            assertEquals(userHome.resolve("Documentos/Coposa/pluginsCoposa12").normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath("Coposa", envDir, baseDir, null),
                    "Supports export prefix, single quotes, and ~ expansion");

            Path directNonExistent = tempRoot.resolve("new/nested/plugins");
            assertEquals(directNonExistent.toAbsolutePath().normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath(directNonExistent.toString(), envDir, baseDir, "/tmp/env-compilados"),
                    "Direct absolute path overrides envCompilados");
            assertEquals(baseDir.resolve("rel-out").normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath("./rel-out", envDir, baseDir, null),
                    "Relative ./ path resolved against baseDir");

            assertEquals(Path.of("/tmp/env-compilados").toAbsolutePath().normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath(null, envDir, baseDir, "/tmp/env-compilados"),
                    "envCompilados used when -dir is absent");
            assertEquals(envDir.resolve("target").toAbsolutePath().normalize(),
                    TargetPlatformPluginTagger.resolveOutputPath(null, envDir, baseDir, null),
                    "Default target/ used when neither -dir nor envCompilados is set");

            // Unknown bare key with .Env present should fail and list available keys
            try {
                TargetPlatformPluginTagger.resolveOutputPath("UnknownClient", envDir, baseDir, null);
                throw new AssertionError("Expected IllegalArgumentException for unknown alias key");
            } catch (IllegalArgumentException expected) {
                if (!expected.getMessage().contains("GSS") || !expected.getMessage().contains("Coposa")) {
                    throw new AssertionError("Error message should list available keys, got: " + expected.getMessage());
                }
            }

            // Unknown bare key with no .Env/.env present should fail
            Path emptyEnvDir = tempRoot.resolve("no-env");
            Files.createDirectories(emptyEnvDir);
            assertThrowsIllegalArg(
                    () -> {
                        try {
                            TargetPlatformPluginTagger.resolveOutputPath("MissingEnvKey", emptyEnvDir, baseDir, null);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    },
                    "unknown bare key without .Env/.env"
            );
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testTaggerCopyJarsCleansNameAndCreatesDir() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-tagger-copy-test-");
        try {
            Path pluginDir = tempRoot.resolve("net.frontuari.bi");
            Path pluginTarget = pluginDir.resolve("target");
            Files.createDirectories(pluginTarget);

            createFakeJar(
                    pluginTarget.resolve("net.frontuari.bi-12.0.0-SNAPSHOT.jar"),
                    "net.frontuari.bi;singleton:=true",
                    "12.0.0.202612221830"
            );
            createFakeJar(
                    pluginTarget.resolve("net.frontuari.bi;singleton:=true-12.0.0-SNAPSHOT.jar"),
                    "net.frontuari.bi;singleton:=true",
                    "12.0.0.202612221830"
            );
            createFakeJar(
                    pluginTarget.resolve("net.frontuari.bi-tests-12.0.0-SNAPSHOT.jar"),
                    "net.frontuari.bi.tests",
                    "12.0.0.202612221830"
            );

            Path nestedOutput = tempRoot.resolve("clients/coposa/plugins12");
            TargetPlatformPluginTagger.copyJars(Collections.singletonList(pluginDir), nestedOutput);

            assertEquals(true, Files.isDirectory(nestedOutput), "Nested output directory created");
            List<String> outputNames = new java.util.ArrayList<>();
            try (java.util.stream.Stream<Path> stream = Files.list(nestedOutput)) {
                stream.forEach(p -> outputNames.add(p.getFileName().toString()));
            }
            assertEquals(
                    Collections.singletonList("net.frontuari.bi-12.0.0-SNAPSHOT.jar"),
                    outputNames,
                    "Output folder should contain only clean JAR name"
            );
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void testTaggerGetPluginsPathStripsDirOptions() throws IOException {
        Path tempRoot = Files.createTempDirectory("tp-tagger-args-test-");
        try {
            Path p1 = tempRoot.resolve("plugin-a").toAbsolutePath().normalize();
            Path p2 = tempRoot.resolve("plugin-b").toAbsolutePath().normalize();
            Path listFile = tempRoot.resolve(".selected-plugins.tmp");
            Files.write(listFile, Arrays.asList(p1.toString(), p2.toString()), StandardCharsets.UTF_8);

            List<Path> positional = TargetPlatformPluginTagger.getPluginsPath(new String[]{
                    "--output-dir", "/tmp/out",
                    p1.toString(),
                    "-dir=Coposa",
                    "--dir", "GSS",
                    "--base-dir", "/tmp/caller",
                    p2.toString()
            });
            assertEquals(Arrays.asList(p1, p2), positional, "Dir options stripped from positional args");

            List<Path> fromList = TargetPlatformPluginTagger.getPluginsPath(new String[]{
                    "--output-dir", "/tmp/out",
                    "--list-file", listFile.toString()
            });
            assertEquals(Arrays.asList(p1, p2), fromList, "List file read even when preceded by --output-dir");
        } finally {
            deleteRecursively(tempRoot);
        }
    }

    private static void createFakeJar(Path jarPath, String symbolicName, String version) throws IOException {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.putValue("Bundle-SymbolicName", symbolicName);
        main.putValue("Bundle-Version", version);
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath), manifest)) {
            jos.flush();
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
