import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.Manifest;

public class TargetPlatformPluginSelector {

    private static final String PLUGINS_DIR_ENV = "IDEMPIERE_PLUGINS_DIR";
    private static final String REPOSITORY_PLUGINS_ENV = "REPOSITORY_PLUGINS";
    private static final String DEFAULT_OUTPUT_FILE = ".selected-plugins.tmp";
    private static final int EXIT_CANCELLED = 2;
    private static final int MAX_SCAN_DEPTH = 3;
    private static final Set<String> EXCLUDED_DIRS = new HashSet<>(Arrays.asList(
            ".git", "target", "bin", "compilados", "docs", "tasks", ".impeccable", ".settings", ".idea"
    ));

    static final class PluginInfo {
        final String symbolicName;
        final Path directory;
        final List<String> requiredBundles;
        final String fragmentHost;
        final List<String> exportedPackages;
        final List<String> importedPackages;

        PluginInfo(String symbolicName, Path directory, List<String> requiredBundles,
                   String fragmentHost, List<String> exportedPackages, List<String> importedPackages) {
            this.symbolicName = symbolicName;
            this.directory = directory;
            this.requiredBundles = Collections.unmodifiableList(requiredBundles);
            this.fragmentHost = fragmentHost;
            this.exportedPackages = Collections.unmodifiableList(exportedPackages);
            this.importedPackages = Collections.unmodifiableList(importedPackages);
        }
    }

    static Path resolvePluginsRoot() {
        String envDir = System.getenv(PLUGINS_DIR_ENV);
        if (envDir != null && !envDir.isBlank()) {
            return Paths.get(envDir).toAbsolutePath().normalize();
        }
        String repoPlugins = System.getenv(REPOSITORY_PLUGINS_ENV);
        if (repoPlugins != null && !repoPlugins.isBlank()) {
            return Paths.get(repoPlugins).toAbsolutePath().normalize();
        }
        return Paths.get("..", "plugins").toAbsolutePath().normalize();
    }

    static List<PluginInfo> discoverPlugins(Path pluginsRoot) throws IOException {
        if (!Files.isDirectory(pluginsRoot)) {
            throw new IOException("Plugins directory not found: " + pluginsRoot);
        }

        List<PluginInfo> discovered = new ArrayList<>();
        Files.walkFileTree(pluginsRoot, EnumSet.noneOf(FileVisitOption.class), MAX_SCAN_DEPTH, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(pluginsRoot)) {
                    Path fileName = dir.getFileName();
                    if (fileName != null && EXCLUDED_DIRS.contains(fileName.toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }

                Path pomPath = dir.resolve("pom.xml");
                Path manifestPath = dir.resolve("META-INF").resolve("MANIFEST.MF");
                if (Files.isRegularFile(pomPath) && Files.isRegularFile(manifestPath)) {
                    try {
                        PluginInfo info = parseManifest(dir, manifestPath);
                        if (info != null && !info.symbolicName.endsWith(".test")) {
                            discovered.add(info);
                        }
                    } catch (IOException e) {
                        System.err.printf("[WARN] Omitiendo plugin por error leyendo %s: %s%n",
                                manifestPath, e.getMessage());
                    }
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }
        });

        discovered.sort(Comparator.comparing(p -> p.symbolicName));
        return discovered;
    }

    static PluginInfo parseManifest(Path pluginDir, Path manifestPath) throws IOException {
        Map<String, String> headers = readManifestHeaders(manifestPath);
        String symbolicName = parseSymbolicName(headers.get("bundle-symbolicname"));
        if (symbolicName == null || symbolicName.isEmpty()) {
            return null;
        }
        List<String> requiredBundles = parseOsgiHeaderNames(headers.get("require-bundle"));
        String fragmentHost = parseSymbolicName(headers.get("fragment-host"));
        List<String> exportedPackages = parseOsgiHeaderNames(headers.get("export-package"));
        List<String> importedPackages = parseOsgiHeaderNames(headers.get("import-package"));
        return new PluginInfo(
                symbolicName,
                pluginDir.toAbsolutePath().normalize(),
                requiredBundles,
                fragmentHost,
                exportedPackages,
                importedPackages
        );
    }

    static Map<String, String> readManifestHeaders(Path manifestPath) throws IOException {
        try (InputStream in = Files.newInputStream(manifestPath)) {
            Manifest manifest = new Manifest(in);
            Attributes attrs = manifest.getMainAttributes();
            Map<String, String> headers = new HashMap<>();
            for (Map.Entry<Object, Object> entry : attrs.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    headers.put(entry.getKey().toString().toLowerCase(), entry.getValue().toString());
                }
            }
            return headers;
        } catch (IOException strictFailure) {
            List<String> lines = Files.readAllLines(manifestPath, StandardCharsets.UTF_8);
            return parseManifestHeadersLenient(lines);
        }
    }

    static Map<String, String> parseManifestHeadersLenient(List<String> lines) {
        Map<String, String> headers = new HashMap<>();
        String currentKey = null;
        StringBuilder currentValue = new StringBuilder();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i == 0 && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
                line = line.substring(1);
            }
            if (line.isEmpty() || line.trim().isEmpty()) {
                continue;
            }
            char first = line.charAt(0);
            if ((first == ' ' || first == '\t') && currentKey != null) {
                currentValue.append(first == ' ' ? line.substring(1) : line.trim());
                continue;
            }
            int colonIdx = line.indexOf(':');
            if (colonIdx <= 0) {
                continue;
            }
            if (currentKey != null) {
                headers.put(currentKey, currentValue.toString().trim());
            }
            currentKey = line.substring(0, colonIdx).trim().toLowerCase();
            currentValue.setLength(0);
            currentValue.append(line.substring(colonIdx + 1).trim());
        }
        if (currentKey != null) {
            headers.put(currentKey, currentValue.toString().trim());
        }
        return headers;
    }

    static String parseSymbolicName(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        return rawValue.split(";")[0].trim();
    }

    static List<String> parseOsgiHeaderNames(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        for (String clause : splitRespectingQuotes(headerValue, ',')) {
            String trimmed = clause.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int semiIdx = trimmed.indexOf(';');
            String name = (semiIdx >= 0 ? trimmed.substring(0, semiIdx) : trimmed).trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names;
    }

    private static List<String> splitRespectingQuotes(String input, char delimiter) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                current.append(c);
            } else if (c == delimiter && !inQuotes) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts;
    }

    static final class DependencyGraph {
        final Map<String, PluginInfo> pluginsByName;
        final Map<String, Set<String>> directDependencies;

        DependencyGraph(Map<String, PluginInfo> pluginsByName, Map<String, Set<String>> directDependencies) {
            this.pluginsByName = Collections.unmodifiableMap(pluginsByName);
            this.directDependencies = Collections.unmodifiableMap(directDependencies);
        }

        Set<String> getDirectDependencies(String symbolicName) {
            return directDependencies.getOrDefault(symbolicName, Collections.emptySet());
        }
    }

    static final class BuildPlan {
        final List<PluginInfo> orderedPlugins;
        final Set<String> explicitlySelected;
        final Map<String, Set<String>> requiredBy;
        final List<String> cycleMembers;

        BuildPlan(List<PluginInfo> orderedPlugins, Set<String> explicitlySelected,
                  Map<String, Set<String>> requiredBy, List<String> cycleMembers) {
            this.orderedPlugins = Collections.unmodifiableList(orderedPlugins);
            this.explicitlySelected = Collections.unmodifiableSet(explicitlySelected);
            this.requiredBy = Collections.unmodifiableMap(requiredBy);
            this.cycleMembers = Collections.unmodifiableList(cycleMembers);
        }
    }

    static DependencyGraph buildDependencyGraph(List<PluginInfo> plugins) {
        Map<String, PluginInfo> byName = new TreeMap<>();
        Map<String, String> packageToBundle = new HashMap<>();
        for (PluginInfo plugin : plugins) {
            byName.put(plugin.symbolicName, plugin);
            for (String exportedPkg : plugin.exportedPackages) {
                packageToBundle.putIfAbsent(exportedPkg, plugin.symbolicName);
            }
        }

        Map<String, Set<String>> directDeps = new TreeMap<>();
        for (PluginInfo plugin : plugins) {
            Set<String> deps = new TreeSet<>();
            for (String req : plugin.requiredBundles) {
                if (byName.containsKey(req) && !req.equals(plugin.symbolicName)) {
                    deps.add(req);
                }
            }
            if (plugin.fragmentHost != null
                    && byName.containsKey(plugin.fragmentHost)
                    && !plugin.fragmentHost.equals(plugin.symbolicName)) {
                deps.add(plugin.fragmentHost);
            }
            for (String importedPkg : plugin.importedPackages) {
                String provider = packageToBundle.get(importedPkg);
                if (provider != null && !provider.equals(plugin.symbolicName)) {
                    deps.add(provider);
                }
            }
            directDeps.put(plugin.symbolicName, Collections.unmodifiableSet(deps));
        }

        return new DependencyGraph(byName, directDeps);
    }

    static BuildPlan resolveBuildPlan(DependencyGraph graph, Collection<String> selectedNames) {
        Set<String> selected = new LinkedHashSet<>();
        for (String name : selectedNames) {
            if (graph.pluginsByName.containsKey(name)) {
                selected.add(name);
            }
        }

        // Compute transitive closure and track who requires each dependency
        Set<String> closure = new TreeSet<>();
        Map<String, Set<String>> requiredBy = new LinkedHashMap<>();
        Deque<String> queue = new ArrayDeque<>(selected);
        closure.addAll(selected);

        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String dep : graph.getDirectDependencies(current)) {
                requiredBy.computeIfAbsent(dep, k -> new TreeSet<>()).add(current);
                if (closure.add(dep)) {
                    queue.add(dep);
                }
            }
        }

        // Kahn's topological sort (dependencies before dependents)
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, Set<String>> dependents = new HashMap<>();
        for (String node : closure) {
            inDegree.put(node, 0);
            dependents.put(node, new TreeSet<>());
        }
        for (String node : closure) {
            for (String dep : graph.getDirectDependencies(node)) {
                if (closure.contains(dep)) {
                    // Edge: dep -> node (dep must be built before node)
                    dependents.get(dep).add(node);
                    inDegree.put(node, inDegree.get(node) + 1);
                }
            }
        }

        PriorityQueue<String> ready = new PriorityQueue<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                ready.add(entry.getKey());
            }
        }

        List<PluginInfo> ordered = new ArrayList<>(closure.size());
        Set<String> placed = new HashSet<>();
        while (!ready.isEmpty()) {
            String current = ready.poll();
            ordered.add(graph.pluginsByName.get(current));
            placed.add(current);
            for (String dependent : dependents.get(current)) {
                int remaining = inDegree.get(dependent) - 1;
                inDegree.put(dependent, remaining);
                if (remaining == 0) {
                    ready.add(dependent);
                }
            }
        }

        List<String> cycleMembers = new ArrayList<>();
        if (placed.size() < closure.size()) {
            for (String node : closure) {
                if (!placed.contains(node)) {
                    cycleMembers.add(node);
                    ordered.add(graph.pluginsByName.get(node));
                }
            }
        }

        return new BuildPlan(ordered, selected, requiredBy, cycleMembers);
    }

    static List<Integer> parseSelectionInput(String input, int maxIndex) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("Ingresa al menos un numero, rango (ej. 1-3) o 'all'.");
        }
        String trimmed = input.trim();
        if (trimmed.equalsIgnoreCase("all")) {
            List<Integer> all = new ArrayList<>(maxIndex);
            for (int i = 1; i <= maxIndex; i++) {
                all.add(i);
            }
            return all;
        }

        Set<Integer> indices = new LinkedHashSet<>();
        String[] tokens = trimmed.split("[,\\s]+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.contains("-")) {
                String[] bounds = token.split("-", -1);
                if (bounds.length != 2 || bounds[0].isEmpty() || bounds[1].isEmpty()) {
                    throw new IllegalArgumentException("Rango invalido: '" + token + "'. Usa formato inicio-fin (ej. 1-4).");
                }
                int start = parseIndex(bounds[0], maxIndex);
                int end = parseIndex(bounds[1], maxIndex);
                if (start > end) {
                    throw new IllegalArgumentException("Rango invertido: '" + token + "'.");
                }
                for (int i = start; i <= end; i++) {
                    indices.add(i);
                }
            } else {
                indices.add(parseIndex(token, maxIndex));
            }
        }

        if (indices.isEmpty()) {
            throw new IllegalArgumentException("No se selecciono ningun plugin.");
        }
        return new ArrayList<>(indices);
    }

    private static int parseIndex(String token, int maxIndex) {
        int value;
        try {
            value = Integer.parseInt(token);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Entrada no numerica: '" + token + "'.");
        }
        if (value < 1 || value > maxIndex) {
            throw new IllegalArgumentException("Numero fuera de rango: " + value + " (valido: 1-" + maxIndex + ").");
        }
        return value;
    }

    static void writeSelectedPluginsFile(Path outputFile, BuildPlan plan) throws IOException {
        List<String> lines = new ArrayList<>(plan.orderedPlugins.size());
        for (PluginInfo plugin : plan.orderedPlugins) {
            lines.add(plugin.directory.toAbsolutePath().normalize().toString());
        }
        Files.write(outputFile, lines, StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws IOException {
        Path outputFile = Paths.get(DEFAULT_OUTPUT_FILE).toAbsolutePath().normalize();
        Path pluginsRoot = resolvePluginsRoot();

        for (int i = 0; i < args.length; i++) {
            if ("--output".equals(args[i]) && i + 1 < args.length) {
                outputFile = Paths.get(args[++i]).toAbsolutePath().normalize();
            } else if ("--plugins-dir".equals(args[i]) && i + 1 < args.length) {
                pluginsRoot = Paths.get(args[++i]).toAbsolutePath().normalize();
            }
        }

        List<PluginInfo> allPlugins = discoverPlugins(pluginsRoot);
        if (allPlugins.isEmpty()) {
            System.err.println("No se encontraron plugins OSGi en: " + pluginsRoot);
            System.exit(1);
        }

        DependencyGraph graph = buildDependencyGraph(allPlugins);
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
        String activeFilter = "";

        while (true) {
            List<PluginInfo> visible = filterPlugins(allPlugins, activeFilter);
            printPluginList(visible, graph, pluginsRoot, activeFilter);

            System.out.println("Comandos: numeros/rangos (ej. 1, 5, 8-10) | all | /filtro (/ limpia) | info <n> | q (salir)");
            System.out.print("Selecciona plugins> ");
            String line = reader.readLine();
            if (line == null) {
                System.out.println("\nSeleccion cancelada.");
                System.exit(EXIT_CANCELLED);
            }
            line = line.trim();
            if (line.equalsIgnoreCase("q") || line.equalsIgnoreCase("quit") || line.equalsIgnoreCase("exit")) {
                System.out.println("Seleccion cancelada.");
                System.exit(EXIT_CANCELLED);
            }
            if (line.startsWith("/")) {
                activeFilter = line.substring(1).trim().toLowerCase();
                continue;
            }
            if (line.toLowerCase().startsWith("info ")) {
                handleInfoCommand(line.substring(5).trim(), visible, graph);
                continue;
            }
            if (visible.isEmpty()) {
                System.out.println("No hay plugins visibles con el filtro actual. Usa '/' para ver todos.");
                continue;
            }

            List<Integer> chosenIndices;
            try {
                chosenIndices = parseSelectionInput(line, visible.size());
            } catch (IllegalArgumentException e) {
                System.out.println("Error: " + e.getMessage());
                continue;
            }

            List<String> selectedNames = new ArrayList<>(chosenIndices.size());
            for (int idx : chosenIndices) {
                selectedNames.add(visible.get(idx - 1).symbolicName);
            }

            BuildPlan plan = resolveBuildPlan(graph, selectedNames);
            printBuildPlan(plan);

            System.out.print("Continuar con la compilacion de " + plan.orderedPlugins.size()
                    + " plugin(s) en este orden? [S/n/e(ditar)]: ");
            String confirm = reader.readLine();
            if (confirm == null) {
                System.out.println("\nCompilacion cancelada.");
                System.exit(EXIT_CANCELLED);
            }
            confirm = confirm.trim().toLowerCase();
            if (confirm.isEmpty() || confirm.equals("s") || confirm.equals("si") || confirm.equals("y") || confirm.equals("yes")) {
                writeSelectedPluginsFile(outputFile, plan);
                System.out.println("Plan guardado en: " + outputFile);
                return;
            }
            if (confirm.equals("e") || confirm.equals("editar")) {
                continue;
            }
            System.out.println("Compilacion cancelada.");
            System.exit(EXIT_CANCELLED);
        }
    }

    private static List<PluginInfo> filterPlugins(List<PluginInfo> allPlugins, String filter) {
        if (filter == null || filter.isEmpty()) {
            return allPlugins;
        }
        List<PluginInfo> filtered = new ArrayList<>();
        for (PluginInfo p : allPlugins) {
            if (p.symbolicName.toLowerCase().contains(filter)) {
                filtered.add(p);
            }
        }
        return filtered;
    }

    private static void printPluginList(List<PluginInfo> visible, DependencyGraph graph, Path root, String filter) {
        System.out.println();
        System.out.println("============================================================");
        System.out.println(" Plugins locales detectados en: " + root);
        if (filter != null && !filter.isEmpty()) {
            System.out.println(" Filtro activo: '" + filter + "' (" + visible.size() + " coincidencias)");
        } else {
            System.out.println(" Total: " + visible.size() + " plugins (excluyendo *.test)");
        }
        System.out.println("============================================================");
        for (int i = 0; i < visible.size(); i++) {
            PluginInfo p = visible.get(i);
            Set<String> deps = graph.getDirectDependencies(p.symbolicName);
            String depSummary = deps.isEmpty() ? "" : "  [deps: " + String.join(", ", deps) + "]";
            System.out.printf(" %2d) %-42s%s%n", i + 1, p.symbolicName, depSummary);
        }
        System.out.println("------------------------------------------------------------");
    }

    private static void handleInfoCommand(String arg, List<PluginInfo> visible, DependencyGraph graph) {
        try {
            int idx = parseIndex(arg, visible.size());
            PluginInfo p = visible.get(idx - 1);
            Set<String> direct = graph.getDirectDependencies(p.symbolicName);
            BuildPlan plan = resolveBuildPlan(graph, Collections.singletonList(p.symbolicName));
            System.out.println();
            System.out.println("--- Info: " + p.symbolicName + " ---");
            System.out.println("  Ruta: " + p.directory);
            System.out.println("  Dependencias locales directas (" + direct.size() + "): "
                    + (direct.isEmpty() ? "ninguna" : String.join(", ", direct)));
            System.out.println("  Orden completo de compilacion (" + plan.orderedPlugins.size() + "):");
            for (int i = 0; i < plan.orderedPlugins.size(); i++) {
                PluginInfo item = plan.orderedPlugins.get(i);
                String tag = item.symbolicName.equals(p.symbolicName) ? "[SEL]" : "[DEP]";
                System.out.printf("    %d. %s %s%n", i + 1, tag, item.symbolicName);
            }
        } catch (IllegalArgumentException e) {
            System.out.println("Error en info: " + e.getMessage());
        }
    }

    private static void printBuildPlan(BuildPlan plan) {
        System.out.println();
        System.out.println("============================================================");
        System.out.println(" Plan de compilacion (orden topologico)");
        System.out.println("============================================================");
        int selCount = plan.explicitlySelected.size();
        int depCount = plan.orderedPlugins.size() - selCount;
        System.out.printf(" Seleccionados: %d | Dependencias agregadas: %d | Total: %d%n",
                selCount, depCount, plan.orderedPlugins.size());
        System.out.println("------------------------------------------------------------");
        for (int i = 0; i < plan.orderedPlugins.size(); i++) {
            PluginInfo p = plan.orderedPlugins.get(i);
            boolean isSelected = plan.explicitlySelected.contains(p.symbolicName);
            String tag = isSelected ? "[SEL]" : "[DEP]";
            String reason = "";
            if (!isSelected) {
                Set<String> reqBy = plan.requiredBy.getOrDefault(p.symbolicName, Collections.emptySet());
                if (!reqBy.isEmpty()) {
                    reason = "  <- requerido por: " + String.join(", ", reqBy);
                }
            }
            System.out.printf(" %2d. %s %s%s%n", i + 1, tag, p.symbolicName, reason);
        }
        if (!plan.cycleMembers.isEmpty()) {
            System.out.println("------------------------------------------------------------");
            System.out.println(" ADVERTENCIA: Se detecto una dependencia circular entre: "
                    + String.join(", ", plan.cycleMembers));
        }
        System.out.println("============================================================");
    }
}
