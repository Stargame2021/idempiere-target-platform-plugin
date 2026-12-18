# iDempiere Plugin Template - Target Platform

A target platform is necessary to build a iDempiere plugin. This is a smart target platform. Current iDempiere Version `9`.

## Prerequisites

- Java 17, commands `java` and `javac`.
- Maven 3.6.0
- Set `IDEMPIERE_REPOSITORY` env variable.

## Getting started

- Compile target platform:

```bash
./plugin-builder
```

You could create a file `plugins.txt` with all plugin's paths on newlines, example:

```text
/plugin-path-1
/plugin-path-2
```

- Compiling target platform and plugins:

```bash
./plugin-builder /plugin-path-1 /plugin-path-2
```

- Using parameter `debug` for debug mode example:

```bash
./plugin-builder debug /plugin-path-1 /plugin-path-2
```

> Use `.\plugin-builder.bat` for windows.

- Set the current hash commit as qualifier (*just for linux*) `commit` parameter (it'll need a $GIT_COMMIT env variable):

```bash
./plugin-builder commit
```

- Set build number as qualifier (*just for linux, usually on jenkins*) `build` parameter (it'll need a $BUILD_NUMBER env variable):

```bash
./plugin-builder build
```

## Selective Plugin Compilation (`select` mode)

When working with many plugins, you can compile only the plugin(s) you need instead of building everything in `plugins.txt`. The `select` mode automatically discovers local OSGi plugins, resolves their transitive dependencies between each other, and builds them in topological order without modifying `plugins.txt`.

### Usage

```bash
# Linux / macOS
./plugin-builder select

# Windows (CMD)
.\plugin-builder.bat select

# Windows (PowerShell)
.\plugin-builder.ps1 -Select
.\plugin-builder.ps1 select

# Combined with existing flags
.\plugin-builder.ps1 -Select -DebugMode
.\plugin-builder.bat debug select
./plugin-builder debug select
./plugin-builder build select
./plugin-builder commit select
```

### Interactive Menu Commands

| Command | Description |
| --- | --- |
| `1, 5, 12` or `1 5 12` | Select one or more plugins by number |
| `1-4` or `1-3, 8` | Select ranges of plugins |
| `all` | Select all currently visible plugins |
| `/text` | Filter the list by substring (e.g. `/tubrica`); `/` resets the filter |
| `info <n>` | Inspect direct dependencies and full topological build order for plugin `#n` |
| `q` | Cancel and exit without touching `pom.xml` or running Maven |

After selecting, the tool prints the ordered build plan distinguishing:

- `[SEL]` — plugins you explicitly selected
- `[DEP]` — local plugins automatically added as transitive dependencies (showing which plugin requires them)

Confirm with `S` (or Enter) to compile, `e` to edit the selection, or `n` to cancel.

### How Dependency Resolution Works

- Scans the plugins root recursively (up to depth 3) for folders containing both `pom.xml` and `META-INF/MANIFEST.MF`, excluding helper folders and `*.test` fragments by default.
- Parses each `META-INF/MANIFEST.MF` to detect local inter-plugin dependencies declared via `Require-Bundle`, `Fragment-Host`, and `Import-Package` (matched against local `Export-Package`). Core iDempiere and third-party bundles are ignored since they come from the Target Platform.
- Orders the transitive closure topologically (dependencies before dependents) and warns if a circular dependency is detected.
- Writes the resolved paths to a temporary `.selected-plugins.tmp` file (passed via `--list-file` to `TargetPlatformPomGenerator` and `TargetPlatformPluginTagger`) and deletes it automatically when finished.

### Optional Environment Variables

- `IDEMPIERE_PLUGINS_DIR`: overrides the directory scanned by `select` mode (takes precedence over `REPOSITORY_PLUGINS`).
- `REPOSITORY_PLUGINS`: directory scanned by `select` mode if `IDEMPIERE_PLUGINS_DIR` is not set (defaults to `../plugins`), and used by `plugin-builder.ps1` to set `REPOSITORY_PLUGINS_COMPILADOS`.
- `REPOSITORY_PLUGINS_COMPILADOS`: output folder where `TargetPlatformPluginTagger` copies compiled SNAPSHOT JARs (defaults to `target/`).

### Running Selector Unit Tests

```bash
# Linux / macOS
javac TargetPlatformPomGenerator.java TargetPlatformPluginTagger.java TargetPlatformPluginSelector.java TargetPlatformPluginSelectorTest.java && java -ea TargetPlatformPluginSelectorTest

# Windows (PowerShell)
javac TargetPlatformPomGenerator.java TargetPlatformPluginTagger.java TargetPlatformPluginSelector.java TargetPlatformPluginSelectorTest.java; java -ea TargetPlatformPluginSelectorTest
```

## How does it work?

This script will generate automatically the files to compile any plugin:

- `./pom.xml`
- `com.ingeint.template.p2.targetplatform/com.ingeint.template.p2.targetplatform.target`
- `com.ingeint.template.p2.targetplatform/pom.xml`

For more information about the plugin structure go to:

- <https://wiki.idempiere.org/en/Category:Plug-In_Development>.
- <https://wiki.idempiere.org/en/Building_iDempiere_Plugins_with_Maven>.
