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

### Output Directory (`-dir=<path|key>`) and `.Env` Aliases

You can override the output directory for compiled JARs per build using `-dir=<path|key>` (also accepts `--dir=<path|key>` or `-dir <path|key>`). If the destination folder does not exist yet, it is created automatically when JARs are copied.

```bash
# Direct path (creates the directory if missing)
./plugin-builder /plugin-path-1 -dir=/home/user/Documentos/Cliente/pluginsCliente12
./plugin-builder select -dir=~/Documentos/Cliente/pluginsCliente12

# Using an alias defined in .Env (or .env) inside this repository
./plugin-builder /plugin-path-1 -dir=Coposa
./plugin-builder select -dir=GSS

# Windows CMD / PowerShell
.\plugin-builder.bat select -dir=Coposa
.\plugin-builder.ps1 -Select -Dir Coposa
.\plugin-builder.ps1 -Select -dir=GSS
```

Copy [`.env.example`](.env.example) to `.Env` (or `.env`) and define one `KEY=PATH` alias per line (both `.env` and `.Env` are git-ignored; if both exist, `.Env` takes precedence):

```env
GSS=/home/user/Documentos/GSS/pluginsGSS12
Coposa=/home/user/Documentos/Coposa/pluginsCoposa12
```

Resolution precedence:

1. `-dir=<path|key>` / `--dir=<path|key>` (alias lookup is exact first, then case-insensitive; paths with spaces can be quoted in `.Env`; `~` expands to the user home directory).
2. `REPOSITORY_PLUGINS_COMPILADOS` environment variable (set automatically to `$REPOSITORY_PLUGINS/compilados` by `plugin-builder.ps1` when `-dir` is not supplied).
3. Default `target/` folder inside this repository.

Unknown bare keys (not present in `.Env`/`.env` and not looking like a path) fail fast before Maven runs and list the available alias keys.

### Output JAR Naming

`TargetPlatformPluginTagger` always normalizes copied JAR filenames to `<Bundle-SymbolicName>-<Version>-SNAPSHOT.jar`:

- OSGi directives/parameters in `Bundle-SymbolicName` (such as `;singleton:=true`) are stripped (e.g. `net.frontuari.bi;singleton:=true` becomes `net.frontuari.bi-12.0.0-SNAPSHOT.jar`).
- Version qualifiers/timestamps (e.g. `12.0.0.202612221830`, `12.0.0.SNAPSHOT`, `12.0.0.qualifier`) are normalized to `12.0.0-SNAPSHOT`.
- Stale JARs with `;` in their filename from older builds are skipped when copying.

### Optional Environment Variables

- `IDEMPIERE_PLUGINS_DIR`: overrides the directory scanned by `select` mode (takes precedence over `REPOSITORY_PLUGINS`).
- `REPOSITORY_PLUGINS`: directory scanned by `select` mode if `IDEMPIERE_PLUGINS_DIR` is not set (defaults to `../plugins`), and used by `plugin-builder.ps1` to set `REPOSITORY_PLUGINS_COMPILADOS` when `-dir` is not passed.
- `REPOSITORY_PLUGINS_COMPILADOS`: output folder where `TargetPlatformPluginTagger` copies compiled SNAPSHOT JARs when `-dir` is not passed (defaults to `target/`).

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

## Repository Structure & Documentation

- `plugin-builder` / `plugin-builder.bat` / `plugin-builder.ps1`: build orchestrator scripts for Linux/macOS, Windows CMD, and PowerShell.
- `TargetPlatformPomGenerator.java`: generates Maven/Tycho POM and `.target` files from `template/*.xml`.
- `TargetPlatformPluginSelector.java`: interactive plugin discovery and topological OSGi dependency resolver (`select` mode).
- `TargetPlatformPluginTagger.java`: output directory resolver (`-dir`, `.Env`/`.env`, `REPOSITORY_PLUGINS_COMPILADOS`, `target/`) and JAR normalizer/copier.
- `TargetPlatformPluginSelectorTest.java`: standalone Java unit tests (`java -ea`).
- `.env.example`: template for local client output path aliases (`.Env` / `.env`, git-ignored).
- [`doc/idempiere-target-platform-plugin_v1.0.0.md`](doc/idempiere-target-platform-plugin_v1.0.0.md): versioned functional documentation.

For more information about the plugin structure go to:

- <https://wiki.idempiere.org/en/Category:Plug-In_Development>.
- <https://wiki.idempiere.org/en/Building_iDempiere_Plugins_with_Maven>.
