import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import static java.util.stream.Collectors.toList;

public class TargetPlatformPluginTagger {

    /**
     * Variable de entorno que apunta a la subcarpeta "compilados" dentro de REPOSITORY_PLUGINS.
     * Es establecida automaticamente por plugin-builder.ps1 cuando no se indica -dir.
     * Si no esta definida, se usa la carpeta local "target/".
     */
    private static final String COMPILADOS_ENV = "REPOSITORY_PLUGINS_COMPILADOS";

    private static final Path PLUGIN_FILE_LIST = Paths.get("plugins.txt").toAbsolutePath();

    private static final class CliOptions {
        String dirArg;
        String outputDir;
        String baseDir;
        String listFile;
        boolean resolveDirMode;
        boolean resolveDirDefaultMode;
        final List<String> pluginArgs = new ArrayList<>();
    }

    public static void main(String[] args) throws IOException {
        Path envDir = Paths.get("").toAbsolutePath().normalize();
        CliOptions options;
        try {
            options = parseCliOptions(args);
        } catch (IllegalArgumentException e) {
            System.err.printf("[ERROR] %s%n", e.getMessage());
            System.exit(1);
            return;
        }

        Path baseDir = resolveBaseDir(options.baseDir, envDir);

        if (options.resolveDirMode || options.resolveDirDefaultMode) {
            try {
                Path resolved = options.resolveDirMode
                        ? resolveOutputPath(options.dirArg, envDir, baseDir, System.getenv(COMPILADOS_ENV))
                        : resolveOutputPath(null, envDir, baseDir, System.getenv(COMPILADOS_ENV));
                System.out.println(resolved);
                return;
            } catch (IllegalArgumentException e) {
                System.err.printf("[ERROR] %s%n", e.getMessage());
                System.exit(1);
                return;
            }
        }

        Path outputPath;
        try {
            if (options.outputDir != null && !options.outputDir.trim().isEmpty()) {
                outputPath = resolveDirectPath(options.outputDir.trim(), baseDir);
            } else {
                outputPath = resolveOutputPath(options.dirArg, envDir, baseDir, System.getenv(COMPILADOS_ENV));
            }
        } catch (IllegalArgumentException e) {
            System.err.printf("[ERROR] %s%n", e.getMessage());
            System.exit(1);
            return;
        }

        System.out.printf("Output folder: %s%n", outputPath);
        List<Path> pluginPaths = resolvePluginPaths(options);
        copyJars(pluginPaths, outputPath);
    }

    private static CliOptions parseCliOptions(String[] args) {
        CliOptions options = new CliOptions();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--resolve-dir".equals(arg)) {
                options.resolveDirMode = true;
                if (i + 1 >= args.length || args[i + 1].trim().isEmpty()) {
                    throw new IllegalArgumentException("Falta el valor para --resolve-dir.");
                }
                options.dirArg = args[++i];
            } else if ("--resolve-dir-default".equals(arg)) {
                options.resolveDirDefaultMode = true;
            } else if ("--output-dir".equals(arg)) {
                if (i + 1 >= args.length || args[i + 1].trim().isEmpty()) {
                    throw new IllegalArgumentException("Falta el valor para --output-dir.");
                }
                options.outputDir = args[++i];
            } else if ("--base-dir".equals(arg)) {
                if (i + 1 >= args.length || args[i + 1].trim().isEmpty()) {
                    throw new IllegalArgumentException("Falta el valor para --base-dir.");
                }
                options.baseDir = args[++i];
            } else if ("--list-file".equals(arg)) {
                if (i + 1 >= args.length || args[i + 1].trim().isEmpty()) {
                    throw new IllegalArgumentException("Falta el valor para --list-file.");
                }
                options.listFile = args[++i];
            } else if ("-dir".equals(arg) || "--dir".equals(arg)) {
                if (i + 1 >= args.length || args[i + 1].trim().isEmpty()) {
                    throw new IllegalArgumentException("Falta el valor para " + arg + ". Uso: -dir=<ruta|clave>");
                }
                options.dirArg = args[++i];
            } else if (arg.startsWith("-dir=")) {
                String value = arg.substring("-dir=".length());
                if (value.trim().isEmpty()) {
                    throw new IllegalArgumentException("El valor de -dir= no puede estar vacio. Uso: -dir=<ruta|clave>");
                }
                options.dirArg = value;
            } else if (arg.startsWith("--dir=")) {
                String value = arg.substring("--dir=".length());
                if (value.trim().isEmpty()) {
                    throw new IllegalArgumentException("El valor de --dir= no puede estar vacio. Uso: --dir=<ruta|clave>");
                }
                options.dirArg = value;
            } else {
                options.pluginArgs.add(arg);
            }
        }
        return options;
    }

    private static Path resolveBaseDir(String baseDirArg, Path fallbackDir) {
        if (baseDirArg != null && !baseDirArg.trim().isEmpty()) {
            return Paths.get(expandHome(baseDirArg.trim())).toAbsolutePath().normalize();
        }
        return fallbackDir;
    }

    private static Path resolveDirectPath(String rawPath, Path baseDir) {
        Path path = Paths.get(expandHome(rawPath));
        if (!path.isAbsolute()) {
            path = baseDir.resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }

    static Map<String, String> loadEnvAliases(Path envDir) throws IOException {
        Map<String, String> aliases = new LinkedHashMap<>();
        loadEnvFile(envDir.resolve(".env"), aliases);
        loadEnvFile(envDir.resolve(".Env"), aliases);
        return aliases;
    }

    private static void loadEnvFile(Path envFile, Map<String, String> target) throws IOException {
        if (!Files.isRegularFile(envFile)) {
            return;
        }
        List<String> lines = Files.readAllLines(envFile, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i == 0 && line.startsWith("\uFEFF")) {
                line = line.substring(1);
            }
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            if (trimmed.startsWith("export ")) {
                trimmed = trimmed.substring("export ".length()).trim();
            }
            int eqIdx = trimmed.indexOf('=');
            if (eqIdx <= 0) {
                continue;
            }
            String key = trimmed.substring(0, eqIdx).trim();
            String value = trimmed.substring(eqIdx + 1).trim();
            if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                    || (value.startsWith("'") && value.endsWith("'")))) {
                value = value.substring(1, value.length() - 1);
            }
            if (!key.isEmpty()) {
                target.put(key, value);
            }
        }
    }

    static Path resolveOutputPath(String dirArg, Path envDir, Path baseDir, String envCompilados) throws IOException {
        Path normalizedEnvDir = envDir.toAbsolutePath().normalize();
        Path normalizedBaseDir = baseDir.toAbsolutePath().normalize();

        if (dirArg != null && !dirArg.trim().isEmpty()) {
            String trimmed = dirArg.trim();
            Map<String, String> aliases = loadEnvAliases(normalizedEnvDir);

            String aliasValue = findAliasValue(aliases, trimmed);
            if (aliasValue != null && !aliasValue.trim().isEmpty()) {
                return resolveDirectPath(aliasValue.trim(), normalizedEnvDir);
            }

            if (looksLikePath(trimmed)) {
                return resolveDirectPath(trimmed, normalizedBaseDir);
            }

            if (!aliases.isEmpty()) {
                throw new IllegalArgumentException(String.format(
                        "Clave '%s' no encontrada en .Env/.env. Claves disponibles: %s. Para indicar una carpeta relativa usa ./%s",
                        trimmed, String.join(", ", aliases.keySet()), trimmed));
            }
            throw new IllegalArgumentException(String.format(
                    "Clave '%s' no encontrada (no existe archivo .Env/.env en %s). Indica una ruta completa o relativa (ej. ./%s) o crea un archivo .Env.",
                    trimmed, normalizedEnvDir, trimmed));
        }

        if (envCompilados != null && !envCompilados.trim().isEmpty()) {
            return resolveDirectPath(envCompilados.trim(), normalizedEnvDir);
        }

        return normalizedEnvDir.resolve("target").toAbsolutePath().normalize();
    }

    private static String findAliasValue(Map<String, String> aliases, String key) {
        if (aliases.containsKey(key)) {
            return aliases.get(key);
        }
        for (Map.Entry<String, String> entry : aliases.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static boolean looksLikePath(String value) {
        if (value.startsWith("/") || value.startsWith("\\") || value.startsWith("~") || value.startsWith(".")) {
            return true;
        }
        if (value.contains("/") || value.contains("\\")) {
            return true;
        }
        return value.length() >= 2 && Character.isLetter(value.charAt(0)) && value.charAt(1) == ':';
    }

    static String expandHome(String rawPath) {
        if (rawPath == null) {
            return null;
        }
        String userHome = System.getProperty("user.home");
        if (userHome == null || userHome.isEmpty()) {
            return rawPath;
        }
        if ("~".equals(rawPath)) {
            return userHome;
        }
        if (rawPath.startsWith("~/") || rawPath.startsWith("~\\")) {
            return userHome + rawPath.substring(1);
        }
        return rawPath;
    }

    static void copyJars(List<Path> paths, Path outputPath) throws IOException {
        Path normalizedOutput = outputPath.toAbsolutePath().normalize();
        if (!Files.exists(normalizedOutput)) {
            Files.createDirectories(normalizedOutput);
            System.out.printf("Carpeta creada: %s%n", normalizedOutput);
        } else {
            Files.createDirectories(normalizedOutput);
        }

        int count = 0;
        for (Path path : paths) {
            Path targetPath = path.resolve("target").toAbsolutePath().normalize();
            File targetFolder = targetPath.toFile();

            if (!targetFolder.exists() || !targetFolder.isDirectory()) {
                System.out.printf("Skipping (target folder not found): %s%n", targetPath);
                continue;
            }

            File[] files = targetFolder.listFiles();
            if (files == null) {
                continue;
            }

            for (File file : files) {
                // Solo procesar SNAPSHOT jars; omitir test jars y artefactos malformados previos con ';'
                if (!file.isFile()) {
                    continue;
                }
                String fileName = file.getName();
                if (!fileName.endsWith("SNAPSHOT.jar")) {
                    continue;
                }
                if (fileName.contains("-tests") || fileName.contains(".tests")) {
                    continue;
                }
                if (fileName.contains(";")) {
                    System.out.printf("Skipping (stale malformed jar name): %s%n", fileName);
                    continue;
                }

                try (JarFile jarFile = new JarFile(file)) {
                    Manifest manifest = jarFile.getManifest();
                    if (manifest == null) {
                        System.out.printf("Skipping (no manifest): %s%n", fileName);
                        continue;
                    }

                    String symbolicName = cleanSymbolicName(manifest.getMainAttributes().getValue("Bundle-SymbolicName"));
                    String version = manifest.getMainAttributes().getValue("Bundle-Version");

                    if (symbolicName == null || version == null || version.trim().isEmpty()) {
                        System.out.printf("Skipping (missing Bundle-SymbolicName or Bundle-Version): %s%n", fileName);
                        continue;
                    }

                    // Eliminar qualifier/timestamp: 12.0.0.202607281953 -> 12.0.0-SNAPSHOT
                    String cleanVersion = toSnapshotVersion(version);
                    String jarName = String.format("%s-%s.jar", symbolicName, cleanVersion);

                    Path sourcePath = file.toPath().toAbsolutePath().normalize();

                    // Copia renombrada en la carpeta target del propio plugin
                    Path newJarInPlugin = sourcePath.getParent().resolve(jarName).toAbsolutePath().normalize();
                    if (!sourcePath.equals(newJarInPlugin)) {
                        Files.copy(sourcePath, newJarInPlugin, StandardCopyOption.REPLACE_EXISTING);
                    }

                    // Copia en la carpeta de compilados destino
                    Path newJarInTarget = normalizedOutput.resolve(jarName).toAbsolutePath().normalize();
                    if (!sourcePath.equals(newJarInTarget)) {
                        Files.copy(sourcePath, newJarInTarget, StandardCopyOption.REPLACE_EXISTING);
                    }

                    System.out.printf("Output plugin: %s%n", newJarInTarget);
                    count++;
                }
            }
        }
        System.out.printf("%nTotal plugins copiados: %d -> %s%n", count, normalizedOutput);
    }

    /**
     * Limpia directivas y parametros OSGi del Bundle-SymbolicName
     * (ej: "net.frontuari.bi;singleton:=true" -> "net.frontuari.bi").
     */
    static String cleanSymbolicName(String rawValue) {
        if (rawValue == null) {
            return null;
        }
        int semiIdx = rawValue.indexOf(';');
        String cleaned = (semiIdx >= 0 ? rawValue.substring(0, semiIdx) : rawValue).trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    /**
     * Convierte una version OSGi con qualifier de timestamp (ej: "12.0.0.202607281953")
     * en una version limpia SNAPSHOT (ej: "12.0.0-SNAPSHOT").
     */
    static String toSnapshotVersion(String rawVersion) {
        if (rawVersion == null) {
            return null;
        }
        String version = rawVersion.trim();
        String[] parts = version.split("\\.", 4);
        if (parts.length == 4) {
            return parts[0] + "." + parts[1] + "." + parts[2] + "-SNAPSHOT";
        }
        String upper = version.toUpperCase(Locale.ROOT);
        if (upper.endsWith("-SNAPSHOT")) {
            return version.substring(0, version.length() - "-SNAPSHOT".length()) + "-SNAPSHOT";
        }
        if (upper.endsWith("SNAPSHOT")) {
            String base = version.substring(0, version.length() - "SNAPSHOT".length());
            while (base.endsWith(".") || base.endsWith("-")) {
                base = base.substring(0, base.length() - 1);
            }
            return base + "-SNAPSHOT";
        }
        return version + "-SNAPSHOT";
    }

    static List<Path> getPluginsPath(String[] args) throws IOException {
        CliOptions options = new CliOptions();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--output-dir".equals(arg) || "--base-dir".equals(arg) || "-dir".equals(arg) || "--dir".equals(arg)) {
                if (i + 1 < args.length) {
                    i++;
                }
            } else if (arg.startsWith("-dir=") || arg.startsWith("--dir=")) {
                // ignore output dir option
            } else if ("--list-file".equals(arg)) {
                if (i + 1 < args.length) {
                    options.listFile = args[++i];
                }
            } else {
                options.pluginArgs.add(arg);
            }
        }
        return resolvePluginPaths(options);
    }

    private static List<Path> resolvePluginPaths(CliOptions options) throws IOException {
        List<String> stringPaths;

        if (options.listFile != null && !options.listFile.trim().isEmpty()) {
            Path listFile = Paths.get(options.listFile).toAbsolutePath().normalize();
            stringPaths = Files.readAllLines(listFile, StandardCharsets.UTF_8);
        } else {
            stringPaths = options.pluginArgs;
            if (stringPaths.isEmpty() && PLUGIN_FILE_LIST.toFile().exists()) {
                stringPaths = Files.readAllLines(PLUGIN_FILE_LIST, StandardCharsets.UTF_8);
            }
        }

        return stringPaths.stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> Paths.get(s).toAbsolutePath().normalize())
                .collect(toList());
    }

}