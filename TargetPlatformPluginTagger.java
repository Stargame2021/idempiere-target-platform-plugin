import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;

import static java.util.stream.Collectors.toList;

public class TargetPlatformPluginTagger {

    /**
     * Variable de entorno que apunta a la subcarpeta "compilados" dentro de REPOSITORY_PLUGINS.
     * Es establecida automaticamente por plugin-builder.ps1.
     * Si no esta definida, se usa la carpeta local "target/".
     */
    private static final String COMPILADOS_ENV = "REPOSITORY_PLUGINS_COMPILADOS";

    private static final Path PLUGINS_TARGET_PATH = resolveOutputPath();
    private static final Path PLUGIN_FILE_LIST = Paths.get("plugins.txt").toAbsolutePath();

    private static Path resolveOutputPath() {
        String envPath = System.getenv(COMPILADOS_ENV);
        if (envPath != null && !envPath.trim().isEmpty()) {
            Path compiladosPath = Paths.get(envPath).toAbsolutePath();
            System.out.printf("Output folder (compilados): %s%n", compiladosPath);
            return compiladosPath;
        }
        Path defaultPath = Paths.get("target").toAbsolutePath();
        System.out.printf("REPOSITORY_PLUGINS_COMPILADOS no definido, usando carpeta por defecto: %s%n", defaultPath);
        return defaultPath;
    }

    public static void main(String[] args) throws IOException {
        createBundlesTarget();
        copyJars(getPluginsPath(args));
    }

    private static void copyJars(List<Path> paths) throws IOException {
        int count = 0;
        for (Path path : paths) {
            Path targetPath = path.resolve("target").toAbsolutePath().normalize();
            File targetFolder = targetPath.toFile();

            if (!targetFolder.exists() || !targetFolder.isDirectory()) {
                System.out.printf("Skipping (target folder not found): %s%n", targetPath);
                continue;
            }

            File[] files = targetFolder.listFiles();
            if (files == null) continue;

            for (File file : files) {
                // Solo procesar SNAPSHOT jars; omitir test jars
                if (!file.isFile()) continue;
                String fileName = file.getName();
                if (!fileName.endsWith("SNAPSHOT.jar")) continue;
                if (fileName.contains("-tests") || fileName.contains(".tests")) continue;

                try (JarInputStream jarStream = new JarInputStream(new FileInputStream(file))) {
                    Manifest manifest = jarStream.getManifest();
                    if (manifest == null) {
                        System.out.printf("Skipping (no manifest): %s%n", fileName);
                        continue;
                    }

                    String symbolicName = cleanSymbolicName(manifest.getMainAttributes().getValue("Bundle-SymbolicName"));
                    String version = manifest.getMainAttributes().getValue("Bundle-Version");

                    if (symbolicName == null || version == null) {
                        System.out.printf("Skipping (missing Bundle-SymbolicName or Bundle-Version): %s%n", fileName);
                        continue;
                    }

                    // Eliminar qualifier/timestamp: 12.0.0.202607281953 -> 12.0.0-SNAPSHOT
                    String cleanVersion = toSnapshotVersion(version);
                    String jarName = String.format("%s-%s.jar", symbolicName, cleanVersion);

                    // Copia renombrada en la carpeta target del propio plugin
                    Path newJarInPlugin = file.toPath().getParent().resolve(jarName).toAbsolutePath();
                    Files.copy(file.toPath(), newJarInPlugin, StandardCopyOption.REPLACE_EXISTING);

                    // Copia en la carpeta centralizada de compilados
                    Path newJarInTarget = PLUGINS_TARGET_PATH.resolve(jarName).toAbsolutePath();
                    Files.copy(file.toPath(), newJarInTarget, StandardCopyOption.REPLACE_EXISTING);

                    System.out.printf("Output plugin: %s%n", newJarInTarget);
                    count++;
                }
            }
        }
        System.out.printf("%nTotal plugins copiados: %d -> %s%n", count, PLUGINS_TARGET_PATH);
    }

    static String cleanSymbolicName(String rawSymbolicName) {
        if (rawSymbolicName == null) {
            return null;
        }
        int semiIdx = rawSymbolicName.indexOf(';');
        String cleaned = (semiIdx >= 0 ? rawSymbolicName.substring(0, semiIdx) : rawSymbolicName).trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    /**
     * Convierte una version OSGi con qualifier de timestamp (ej: "12.0.0.202607281953")
     * en una version limpia SNAPSHOT (ej: "12.0.0-SNAPSHOT").
     */
    private static String toSnapshotVersion(String version) {
        String[] parts = version.split("\\.", 4);
        if (parts.length == 4) {
            String qualifier = parts[3];
            if (!qualifier.equalsIgnoreCase("SNAPSHOT")) {
                return parts[0] + "." + parts[1] + "." + parts[2] + "-SNAPSHOT";
            }
        }
        if (!version.endsWith("SNAPSHOT")) {
            return version + "-SNAPSHOT";
        }
        return version;
    }

    private static void createBundlesTarget() {
        if (PLUGINS_TARGET_PATH.toFile().mkdirs()) {
            System.out.printf("Carpeta creada: %s%n", PLUGINS_TARGET_PATH);
        }
    }

    static List<Path> getPluginsPath(String[] args) throws IOException {
        List<String> stringPaths;

        if (args.length >= 2 && "--list-file".equals(args[0])) {
            Path listFile = Paths.get(args[1]).toAbsolutePath().normalize();
            stringPaths = Files.readAllLines(listFile, StandardCharsets.UTF_8);
        } else {
            stringPaths = Arrays.asList(args);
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