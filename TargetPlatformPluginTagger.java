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

    private static final Path PLUGINS_TARGET_PATH = Paths.get("target").toAbsolutePath();
    private static final Path COMPILADOS_PATH = System.getenv("PLUGINS_OUTPUT_DIR") != null
            ? Paths.get(System.getenv("PLUGINS_OUTPUT_DIR")).toAbsolutePath().normalize()
            : Paths.get("../plugins/compilados").toAbsolutePath().normalize();
    private static final Path PLUGIN_FILE_LIST = Paths.get("plugins.txt").toAbsolutePath();

    public static void main(String[] args) throws IOException {
        createBundlesTarget();
        copyJars(getPluginsPath(args));
    }

    private static void copyJars(List<Path> paths) throws IOException {
        for (Path path : paths) {
            Path targetPath = path.resolve("target").toAbsolutePath().normalize();
            File targetFolder = targetPath.toFile();
            if (!targetFolder.exists() || targetFolder.listFiles() == null) {
                continue;
            }
            for (File file : targetFolder.listFiles()) {
                if (file.isFile() && file.getName().endsWith("SNAPSHOT.jar")) {
                    Manifest manifest;
                    try (JarInputStream jarStream = new JarInputStream(new FileInputStream(file))) {
                        manifest = jarStream.getManifest();
                    }

                    String symbolicName = manifest.getMainAttributes().getValue("Bundle-SymbolicName");
                    if (symbolicName != null && symbolicName.contains(";")) {
                        symbolicName = symbolicName.split(";")[0].trim();
                    }
                    String version = manifest.getMainAttributes().getValue("Bundle-Version");
                    String cleanVersion = version;
                    if (version != null) {
                        String[] parts = version.split("\\.");
                        if (parts.length >= 3) {
                            cleanVersion = parts[0] + "." + parts[1] + "." + parts[2];
                        }
                    }

                    String snapshotJarName = file.getName();
                    String cleanJarName = String.format("%s-%s.jar", symbolicName, cleanVersion);

                    Path newJarInTarget = PLUGINS_TARGET_PATH.resolve(cleanJarName).toAbsolutePath();
                    Path newJarInCompilados = COMPILADOS_PATH.resolve(snapshotJarName).toAbsolutePath();

                    Files.copy(file.toPath(), newJarInTarget, StandardCopyOption.REPLACE_EXISTING);
                    Files.copy(file.toPath(), newJarInCompilados, StandardCopyOption.REPLACE_EXISTING);

                    System.out.printf("Output plugin: %s\n", newJarInCompilados);
                }
            }
        }
    }

    private static void createBundlesTarget() {
        PLUGINS_TARGET_PATH.toFile().mkdirs();
        COMPILADOS_PATH.toFile().mkdirs();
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
