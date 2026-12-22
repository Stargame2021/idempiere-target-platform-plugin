# Documentación Funcional — iDempiere Target Platform Plugin Builder (`idempiere-target-platform-plugin`)

## Control de Versiones del Documento

| Versión | Fecha | Commit | Autor | Tipo SemVer | Descripción de Cambios |
|---|---|---|---|---|---|
| `v1.0.0` | `2026-12-22` | `working-tree` (sobre `ea5c411`) | `Jorge Colmenarez` | `Inicial (Minor)` | Emisión inicial de la documentación funcional de la herramienta (`plugin-builder`, modo `select`, generador POM y etiquetador JAR), incorporando el soporte de directorio destino `-dir=<ruta\|clave>` con alias en `.Env`/`.env`, creación automática de carpetas y normalización limpia de nombres JAR (`cleanSymbolicName` / `toSnapshotVersion`). |

---

## 1. Alcance Funcional y Casos de Uso

`idempiere-target-platform-plugin` es una herramienta de compilación multiplataforma (Linux/macOS y Windows CMD/PowerShell) basada en Java 17 y Maven/Tycho para construir plugins OSGi de iDempiere v12.

Casos de uso principales:

1. **Compilación por rutas explícitas o `plugins.txt`:** genera dinámicamente los archivos `pom.xml` y `.target` a partir de las plantillas en `template/` y ejecuta `mvn validate` y `mvn verify`.
2. **Compilación selectiva interactiva (`select`):** descubre plugins locales (profundidad máxima 3, excluyendo fragmentos `*.test`), resuelve sus dependencias transitivas locales (`Require-Bundle`, `Fragment-Host` e `Import-Package`/`Export-Package`) y los ordena topológicamente antes de compilar.
3. **Exportación de compilados por cliente (`-dir=<ruta|clave>`):** permite dirigir los JARs generados a carpetas distintas por cliente mediante ruta directa (creándola automáticamente si no existe) o mediante alias configurados en un archivo `.Env` (o `.env`) en la raíz del repositorio.
4. **Normalización de nombres de JAR:** garantiza el formato `<Bundle-SymbolicName>-<Version>-SNAPSHOT.jar`, eliminando directivas OSGi (como `;singleton:=true`) y normalizando qualifiers/timestamps de versión.

---

## 2. Cambios Incorporados en `v1.0.0` (`working-tree` sobre `ea5c411`)

| Categoría | Elemento / Archivo | Cambio Aplicado (Evidencia en Diff) | Impacto Operativo |
|---|---|---|---|
| `Build / Tagger` | `TargetPlatformPluginTagger.java` | Se eliminó la inicialización estática temprana de `PLUGINS_TARGET_PATH` y se añadieron `loadEnvAliases`, `resolveOutputPath` y `expandHome` para leer pares `CLAVE=RUTA` desde `.env` y `.Env` (precedencia de `.Env`), con soporte para comentarios `#`, líneas en blanco, BOM UTF-8, prefijo `export `, comillas simples/dobles y expansión de `~`. | Permite definir el destino dinámicamente por ejecución con precedencia `-dir`/`--dir` → `REPOSITORY_PLUGINS_COMPILADOS` → `target/`. |
| `Build / CLI` | `TargetPlatformPluginTagger.java` | Se añadieron los modos `--resolve-dir <valor> [--base-dir <dir>]` y `--resolve-dir-default`, además de los parámetros `--output-dir`, `-dir`, `--dir` y `--base-dir` (preservando `--list-file` y `plugins.txt` en `getPluginsPath`). | Valida alias y rutas antes de lanzar Maven; si se pasa una clave inexistente (sin parecer una ruta), aborta con error y lista las claves disponibles. |
| `Build / Naming` | `TargetPlatformPluginTagger.java` | Se añadieron `cleanSymbolicName` (recorta desde el primer `;`) y se amplió `toSnapshotVersion` (normaliza timestamps, `.SNAPSHOT`, `.qualifier`, `-snapshot` y versiones sin sufijo a `X.Y.Z-SNAPSHOT`). En `copyJars` se usa `JarFile`, se crea el directorio destino con `Files.createDirectories`, se omiten JARs antiguos que contengan `;` y se evitan autocopias. | Todos los JARs copiados quedan con nombre limpio (p. ej., `net.frontuari.bi-12.0.0-SNAPSHOT.jar` y `kanbanBoard-12.0.0-SNAPSHOT.jar`) y las carpetas destino anidadas se crean automáticamente. |
| `Scripts` | `plugin-builder`, `plugin-builder.bat`, `plugin-builder.ps1` | Se agregó el parseo de `-dir=<ruta\|clave>`, `--dir=<ruta\|clave>`, `-dir <ruta\|clave>` y `--dir <ruta\|clave>` en cualquier posición (además del parámetro `-Dir` en PowerShell). Se compila `TargetPlatformPluginTagger.java` una sola vez al inicio para validar/resolver el destino antes de `select`/Maven y se pasa `--output-dir` en el paso 4. En `plugin-builder.ps1`, si se pasa `-Dir`/`-dir`, no se crea la subcarpeta `compilados` de `REPOSITORY_PLUGINS`. | Experiencia consistente en Linux/macOS, Windows CMD y PowerShell, con fallo rápido ante `-dir` vacío o clave desconocida. |
| `Configuración` | `.env.example`, `.gitignore` | Se creó la plantilla `.env.example` con ejemplos comentados (`GSS`, `Coposa`, `Tubrica`) y se agregaron `.env` y `.Env` a `.gitignore`. | Evita versionar rutas locales de clientes y documenta el formato esperado del archivo de alias. |
| `Pruebas` | `TargetPlatformPluginSelectorTest.java` | Se añadieron `testTaggerCleanSymbolicNameAndVersion`, `testTaggerResolveOutputPathWithEnvFileAndDirectPaths`, `testTaggerCopyJarsCleansNameAndCreatesDir` y `testTaggerGetPluginsPathStripsDirOptions`. | Cobertura unitaria para limpieza de nombres/versiones, resolución de `.Env`/`.env`, creación de carpetas anidadas, omisión de JARs con `;` y filtrado de opciones `-dir`. |
| `Documentación` | `README.md`, `doc/idempiere-target-platform-plugin_v1.0.0.md` | Se documentaron `-dir`, `.Env`, la precedencia de salida, la normalización de JARs y la estructura del repositorio registrando `doc/idempiere-target-platform-plugin_v1.0.0.md`. | Manual técnico y funcional alineados con el estado actual del repositorio. |

---

## 3. Prerrequisitos, Variables de Entorno, `MSysConfig` y `[PENDIENTE AD / 2Pack]`

### Prerrequisitos de Ejecución

- Java 17 (`java` y `javac` disponibles en `PATH`).
- Apache Maven 3.6.0 o superior.
- Repositorio local de iDempiere compilado con su p2 repository en `<IDEMPIERE_REPOSITORY>/org.idempiere.p2/target/repository` y `<IDEMPIERE_REPOSITORY>/org.idempiere.parent/pom.xml`.

### Variables de Entorno

| Variable | Obligatoria | Propósito y Comportamiento |
|---|---|---|
| `IDEMPIERE_REPOSITORY` | Sí | Ruta al repositorio local de iDempiere. Requerida por `TargetPlatformPomGenerator`. |
| `IDEMPIERE_PLUGINS_DIR` | No | Directorio raíz escaneado por el modo `select` (tiene prioridad sobre `REPOSITORY_PLUGINS`). |
| `REPOSITORY_PLUGINS` | No | Directorio escaneado por `select` si no existe `IDEMPIERE_PLUGINS_DIR` (por defecto `../plugins`). En `plugin-builder.ps1` también se usa para definir `REPOSITORY_PLUGINS_COMPILADOS=<REPOSITORY_PLUGINS>/compilados` cuando no se pasa `-dir`. |
| `REPOSITORY_PLUGINS_COMPILADOS` | No | Carpeta destino usada por `TargetPlatformPluginTagger` cuando no se indica `-dir` (por defecto `target/`). |
| `GIT_COMMIT` | Solo con `commit` | Define `-DforceContextQualifier=$GIT_COMMIT` en `plugin-builder` / `plugin-builder.ps1`. |
| `BUILD_NUMBER` | Solo con `build` | Define `-DforceContextQualifier=$BUILD_NUMBER` en `plugin-builder` / `plugin-builder.ps1`. |

**Precedencia del directorio de salida de JARs:**

1. Argumento `-dir=<ruta|clave>` / `--dir=<ruta|clave>` (o `-Dir` en PowerShell).
2. Variable de entorno `REPOSITORY_PLUGINS_COMPILADOS`.
3. Carpeta por defecto `target/` dentro de este repositorio.

### Variables `MSysConfig` y Componentes OSGi

Esta herramienta de compilación no es un bundle OSGi de ejecución en iDempiere; por lo tanto, no lee ni define variables `MSysConfig` ni requiere componentes `OSGI-INF/*.xml`.

### `[PENDIENTE AD / 2Pack]`

Ninguno. Esta herramienta opera únicamente fuera de iDempiere (compilación y copiado de JARs); no requiere cambios en el Diccionario de Aplicación (`AD_*`), vistas SQL ni paquetes `2Pack`.

---

## 4. Manual Operativo Paso a Paso

### 4.1 Configurar alias por cliente (`.Env` / `.env`)

1. Copiar `.env.example` a `.Env` (o `.env`) en la raíz del repositorio (ambos están ignorados por Git):
   ```env
   GSS=/home/usuario/Documentos/GSS/pluginsGSS12
   Coposa=/home/usuario/Documentos/Coposa/pluginsCoposa12
   Tubrica="~/Documentos/Tubrica/plugins Tubrica 12"
   ```
2. Si existen ambos archivos (`.env` y `.Env`), `.Env` tiene precedencia sobre `.env`.
3. Las rutas con espacios deben ir entre comillas dobles o simples; `~` se expande automáticamente al directorio home del usuario.

### 4.2 Compilar indicando ruta directa o alias (`-dir`)

```bash
# Linux / macOS — ruta directa (se crea automáticamente si no existe)
./plugin-builder /ruta/plugin-1 /ruta/plugin-2 -dir=/home/usuario/Documentos/Cliente/pluginsCliente12
./plugin-builder select -dir=~/Documentos/Cliente/pluginsCliente12

# Linux / macOS — usando clave de .Env (búsqueda exacta o sin distinguir mayúsculas/minúsculas)
./plugin-builder /ruta/plugin-1 -dir=Coposa
./plugin-builder select -dir=GSS

# Windows (CMD)
.\plugin-builder.bat select -dir=Coposa

# Windows (PowerShell)
.\plugin-builder.ps1 -Select -Dir Coposa
.\plugin-builder.ps1 -Select -dir=GSS
```

Si se envía una clave que no existe en `.Env`/`.env` (y no tiene forma de ruta como `/`, `\`, `~`, `.` o letra de unidad `C:`), la herramienta se detiene antes de invocar Maven y muestra las claves disponibles. Para una carpeta relativa nueva, use `./nombreCarpeta`.

### 4.3 Menú interactivo del modo `select`

| Comando | Descripción |
|---|---|
| `1, 5, 12` o `1 5 12` | Selecciona uno o varios plugins por número. |
| `1-4` o `1-3, 8` | Selecciona rangos de plugins. |
| `all` | Selecciona todos los plugins visibles. |
| `/texto` | Filtra por subcadena (`/` limpia el filtro). |
| `info <n>` | Muestra dependencias directas y orden topológico del plugin `#n`. |
| `q` | Cancela y sale sin modificar `pom.xml` ni ejecutar Maven. |

Tras confirmar con `S` (o Enter), se ejecuta `TargetPlatformPomGenerator` → `mvn validate` → `mvn verify` → `TargetPlatformPluginTagger --output-dir <destino>` y se elimina `.selected-plugins.tmp` al finalizar.

### 4.4 Formato de JARs de salida

Cada JAR `*-SNAPSHOT.jar` encontrado en `<plugin>/target/` (omitiendo `*-tests*`, `*.tests*` y archivos previos con `;` en el nombre) se lee mediante `META-INF/MANIFEST.MF` y se copia con el nombre limpio:

- `<Bundle-SymbolicName sin directivas>-<X.Y.Z>-SNAPSHOT.jar`
- Ejemplos verificados en pruebas/estructura real:
  - `net.frontuari.bi;singleton:=true` (`12.0.0.202612221830`) → `net.frontuari.bi-12.0.0-SNAPSHOT.jar`
  - `kanbanBoard;singleton:=true` (`12.0.0.202612221830`) → `kanbanBoard-12.0.0-SNAPSHOT.jar`

### 4.5 Ejecutar pruebas unitarias

```bash
# Linux / macOS
javac TargetPlatformPomGenerator.java TargetPlatformPluginTagger.java TargetPlatformPluginSelector.java TargetPlatformPluginSelectorTest.java && java -ea TargetPlatformPluginSelectorTest

# Windows (PowerShell)
javac TargetPlatformPomGenerator.java TargetPlatformPluginTagger.java TargetPlatformPluginSelector.java TargetPlatformPluginSelectorTest.java; java -ea TargetPlatformPluginSelectorTest
```

---

## 5. Glosario de Scripts, Clases Java y Plantillas

| Elemento | Tipo | Función Real en el Repositorio |
|---|---|---|
| `plugin-builder` | Script POSIX `sh` | Orquestador Linux/macOS: parsea `debug`, `commit`, `build`, `select`, `-dir`/`--dir`; valida salida; ejecuta los 4 pasos de compilación. |
| `plugin-builder.bat` | Script Windows Batch | Orquestador Windows CMD: parsea `debug`, `select`, `-dir`/`--dir`; valida salida y ejecuta los 4 pasos. |
| `plugin-builder.ps1` | Script PowerShell | Orquestador PowerShell: soporta `-DebugMode`, `-commit`, `-build`, `-Select`, `-Dir`/`-dir` y `REPOSITORY_PLUGINS`. |
| `TargetPlatformPomGenerator.java` | Clase Java | Lee `plugins.txt`, `--list-file` o argumentos posicionales; actualiza `<relativePath>` en cada plugin y genera `pom.xml`, `com.ingeint.template.p2.targetplatform/pom.xml` y `com.ingeint.template.p2.targetplatform/com.ingeint.template.p2.targetplatform.target`. |
| `TargetPlatformPluginSelector.java` | Clase Java | Descubre plugins OSGi locales, parsea `MANIFEST.MF`, resuelve dependencias transitivas por orden topológico (algoritmo de Kahn) y genera `.selected-plugins.tmp`. |
| `TargetPlatformPluginTagger.java` | Clase Java | Resuelve el directorio destino (`.Env`/`.env`, `-dir`, `REPOSITORY_PLUGINS_COMPILADOS`, `target/`), crea carpetas faltantes y copia JARs con nombre limpio `<Bundle-SymbolicName>-<Version>-SNAPSHOT.jar`. |
| `TargetPlatformPluginSelectorTest.java` | Pruebas Java (`-ea`) | Suite unitaria sin dependencias externas para el selector, resolvedor de dependencias y etiquetador JAR. |
| `template/main-pom-template.xml` | Plantilla Maven | Plantilla del `pom.xml` agregador raíz (`com.ingeint.template.targetplatform`). |
| `template/target-platform-pom-template.xml` | Plantilla Maven | Plantilla de `com.ingeint.template.p2.targetplatform/pom.xml` (`eclipse-target-definition`). |
| `template/target-platform-template.xml` | Plantilla Target | Plantilla de `com.ingeint.template.p2.targetplatform/com.ingeint.template.p2.targetplatform.target`. |
| `.env.example` | Plantilla de config | Ejemplo versionado para crear `.Env` o `.env` con alias de rutas de clientes. |
| `SPEC.md` | Especificación | Especificación de diseño del modo interactivo `select`. |
