# Spec: Selective Plugin Builder (`select` mode)

## Objective

Agregar un modo interactivo (`select`) a `idempiere-target-platform-plugin` para que cualquier desarrollador (en Windows o Linux) pueda:

1. Descubrir automáticamente todos los plugins OSGi locales de iDempiere v12 ubicados en `..\plugins` (sin mantener [plugins.txt](file:///c:/development/iDempiere/iDempiereV12/idempiere-target-platform-plugin/plugins.txt) a mano).
2. Seleccionar uno o varios plugins en un menú interactivo de terminal.
3. Resolver automáticamente todas sus **dependencias transitivas locales** (declaradas vía `Require-Bundle`, `Fragment-Host` e `Import-Package` contra `Export-Package` de otros plugins locales) y ordenarlas en **orden topológico** (dependencias primero, dependientes después).
4. Revisar y confirmar el plan de compilación (distinguiendo seleccionados vs. dependencias arrastradas) antes de ejecutar el flujo existente de Maven/Tycho (`mvn validate` → `mvn verify` → `TargetPlatformPluginTagger`).

El comportamiento actual de `./plugin-builder` y `plugin-builder.bat` (sin argumentos leyendo `plugins.txt`, con rutas explícitas, o con `debug` / `commit` / `build` en CI/Jenkins) debe permanecer **100% intacto**.

## Tech Stack

- **Lenguaje:** Java 11+ (probado con OpenJDK 17.0.20), usando únicamente la biblioteca estándar (`java.nio.file`, `java.util.jar.Manifest`, `java.util.*`), sin dependencias externas.
- **Scripts de entrada:**
  - Windows: `plugin-builder.bat` (Batch / `cmd.exe`)
  - Linux / macOS: `plugin-builder` (POSIX `sh`)
- **Build system existente:** Apache Maven 3.6+ / Tycho (`mvn validate`, `mvn verify`), `TargetPlatformPomGenerator.java` y `TargetPlatformPluginTagger.java`.

## Commands

```bash
# Modo interactivo en Windows
.\plugin-builder.bat select

# Modo interactivo con debug en Windows
.\plugin-builder.bat debug select
.\plugin-builder.bat select debug

# Modo interactivo en Linux / macOS
./plugin-builder select

# Modo interactivo combinado con flags existentes en Linux / macOS
./plugin-builder debug select
./plugin-builder build select

# Modo no interactivo existente (sin cambios)
.\plugin-builder.bat
.\plugin-builder.bat ..\plugins\net.frontuari.custom\net.frontuari.custom
./plugin-builder
./plugin-builder commit

# Compilar y ejecutar pruebas unitarias del selector/resolvedor (Windows PowerShell)
javac TargetPlatformPluginSelector.java TargetPlatformPluginSelectorTest.java; java -ea TargetPlatformPluginSelectorTest

# Compilar y ejecutar pruebas unitarias (Linux / macOS)
javac TargetPlatformPluginSelector.java TargetPlatformPluginSelectorTest.java && java -ea TargetPlatformPluginSelectorTest
```

## Project Structure

```text
idempiere-target-platform-plugin/
├── plugin-builder                       → Script POSIX sh (se agrega soporte para modo `select`)
├── plugin-builder.bat                   → Script Windows Batch (se agrega soporte para modo `select`)
├── TargetPlatformPluginSelector.java    → Nuevo: escaneo de plugins, parser OSGi MANIFEST.MF, grafo + orden topológico y menú interactivo
├── TargetPlatformPluginSelectorTest.java→ Nuevo: pruebas unitarias sin dependencias externas (Java `-ea`)
├── TargetPlatformPomGenerator.java      → Existente: se agrega soporte opcional para `--list-file <archivo>`
├── TargetPlatformPluginTagger.java      → Existente: se agrega soporte opcional para `--list-file <archivo>`
├── .gitignore                           → Se agrega `.selected-plugins.tmp`
├── README.md                            → Documentación del nuevo modo `select` y variable opcional `IDEMPIERE_PLUGINS_DIR`
└── SPEC.md                              → Esta especificación
```

## Design Details

### 1. Descubrimiento de plugins (`..\plugins`)

- Directorio raíz por defecto: `../plugins` (sobrescribible con la variable de entorno `IDEMPIERE_PLUGINS_DIR`).
- Recorrido recursivo hasta profundidad máxima 3, omitiendo directorios `.git`, `target`, `bin`, `compilados`, `docs`, `tasks`, `.impeccable`.
- Un directorio califica como plugin compilable si contiene simultáneamente `pom.xml` y `META-INF/MANIFEST.MF`.
- Los bundles cuyo `Bundle-SymbolicName` termina en `.test` (fragmentos de pruebas presentes en casi todos los repositorios de `..\plugins`) se excluyen por defecto del listado principal, ya que no se incluyen en el flujo habitual de compilación de plugins productivos.

### 2. Resolución de dependencias OSGi locales

Usando `java.util.jar.Manifest` (que maneja nativamente continuaciones de línea RFC 822 / OSGi) y un parser de cláusulas OSGi que respeta comillas (ej. `bundle-version="[1.0.0,2.0.0)"`):

- **`Bundle-SymbolicName`**: identificador único del bundle (descartando parámetros como `;singleton:=true`).
- **`Require-Bundle`**: cada bundle requerido que exista en el catálogo local agrega una arista `plugin -> dependencia`. (Los bundles de iDempiere core o terceros no presentes en `..\plugins` se ignoran, pues los resuelve el Target Platform).
- **`Fragment-Host`**: si el host existe en el catálogo local, agrega una arista `fragment -> host`.
- **`Export-Package` / `Import-Package`**: se construye un índice `paquete -> bundle local`. Si un plugin importa un paquete exportado por otro plugin local (caso real detectado: `com.arichuna.custom -> net.frontuari.lvewithholding` y `net.frontuari.bpallocation -> net.frontuari.custom`), también se agrega la arista `plugin -> proveedor`.

### 3. Clausura transitiva y orden topológico

- Dado el conjunto de plugins seleccionados `S`, se calcula su clausura transitiva (DFS/BFS) obteniendo `S ∪ D`, donde `D` son las dependencias arrastradas automáticamente.
- Se aplica **ordenamiento topológico (algoritmo de Kahn)** con desempate alfabético por `Bundle-SymbolicName` para que el orden sea 100% determinista y reproducible.
- Si se detecta un ciclo entre plugins locales, se muestra una advertencia clara listando los bundles involucrados y se ordenan los nodos restantes alfabéticamente antes de pedir confirmación al usuario.

### 4. Interacción en terminal (multiplataforma)

- Entrada estándar (`System.in` con `BufferedReader` / `Scanner`), 100% compatible con Windows CMD, PowerShell, Git Bash y terminales Linux sin requerir ANSI raw mode.
- Muestra el listado numerado (ordenado alfabéticamente) indicando para cada plugin su `Bundle-SymbolicName` y cuántas dependencias locales directas tiene.
- Comandos aceptados en el prompt de selección:
  - Números separados por coma o espacio, y rangos: `1, 5, 12` o `1-3 8`
  - `/texto`: filtrar el listado visible por subcadena (ej. `/tubrica`, `/frontuari`); `/` restaura el listado completo
  - `info <n>`: muestra detalle de dependencias directas y transitivas del plugin `#n`
  - `all`: selecciona todos los plugins visibles
  - `q`: cancelar y salir sin compilar (código de salida `2` para que el script `.bat`/`sh` aborte limpiamente sin tocar `pom.xml` ni invocar Maven)
- Tras seleccionar, imprime el **Plan de Compilación** numerado en orden de compilación, marcando `[SEL]` (seleccionado) y `[DEP]` (dependencia arrastrada, indicando qué plugin la requiere).
- Pide confirmación: `¿Continuar con la compilación? [S/n/e(ditar)]`.
- Al confirmar, escribe las rutas resueltas (una por línea) en `.selected-plugins.tmp` y sale con código `0`.
- `plugin-builder` / `plugin-builder.bat` invoca `TargetPlatformPomGenerator --list-file .selected-plugins.tmp`, ejecuta `mvn validate`, `mvn verify`, invoca `TargetPlatformPluginTagger --list-file .selected-plugins.tmp`, y elimina `.selected-plugins.tmp` al finalizar (exitoso o con error).

## Code Style

Seguir las convenciones actuales de [TargetPlatformPomGenerator.java](file:///c:/development/iDempiere/iDempiereV12/idempiere-target-platform-plugin/TargetPlatformPomGenerator.java) y [TargetPlatformPluginTagger.java](file:///c:/development/iDempiere/iDempiereV12/idempiere-target-platform-plugin/TargetPlatformPluginTagger.java):
- Clases en el paquete por defecto en la raíz del repositorio (compilables directamente con `javac`).
- Indentación de 4 espacios, nombres claros en inglés para identificadores Java, mensajes interactivos claros y concisos.
- Uso de `java.nio.file.Path` y `Files` con `StandardCharsets.UTF_8`, cerrando streams con `try-with-resources`.

```java
static List<String> parseOsgiHeaderNames(String headerValue) {
    if (headerValue == null || headerValue.isBlank()) {
        return Collections.emptyList();
    }
    List<String> names = new ArrayList<>();
    for (String clause : splitRespectingQuotes(headerValue, ',')) {
        String name = clause.split(";")[0].trim();
        if (!name.isEmpty()) {
            names.add(name);
        }
    }
    return names;
}
```

## Testing Strategy

- **Framework:** Pruebas unitarias en Java puro (`TargetPlatformPluginSelectorTest.java` usando `assert` con `java -ea`) sin dependencias externas, ejecutables en Windows y Linux.
- **Qué se prueba:**
  1. Parsing de headers OSGi (`Require-Bundle` con rangos de versión entre comillas `[1.0.0,2.0.0)`, `Export-Package` con `uses:=`, `Fragment-Host`, `Bundle-SymbolicName;singleton:=true`).
  2. Descubrimiento de plugins en directorios temporales (profundidad 1 y 2, exclusión de `*.test` y directorios sin `pom.xml` o sin `MANIFEST.MF`).
  3. Resolución de dependencias por `Require-Bundle`, `Import-Package` -> `Export-Package` y `Fragment-Host`, ignorando dependencias externas (core iDempiere).
  4. Clausura transitiva multinivel y ordenamiento topológico determinista (incluyendo detección de ciclos).
  5. Parsing de entradas del usuario (`1, 3, 5`, `2-4`, espacios, duplicados, entradas inválidas).
  6. Soporte de `--list-file` en `TargetPlatformPomGenerator` y `TargetPlatformPluginTagger` sin alterar el comportamiento por defecto (`plugins.txt` y argumentos posicionales).
- **Verificación manual end-to-end:** Ejecutar `.\plugin-builder.bat select` contra el directorio real `..\plugins` de iDempiere v12, verificar el grafo real (ej. `com.tubrica.custom`, `com.arichuna.custom`, `net.frontuari.bpallocation`) y confirmar que cancelar (`q`) no modifica `pom.xml` ni `plugins.txt`.

## Boundaries

- **Always:**
  - Mantener 100% de retrocompatibilidad con `plugin-builder`, `plugin-builder.bat`, `plugins.txt`, y los flags `debug`, `commit`, `build`.
  - Mantener compatibilidad Java 11+ y cero dependencias externas.
  - Limpiar `.selected-plugins.tmp` al terminar o cancelar.
  - Ejecutar `TargetPlatformPluginSelectorTest` tras cada cambio en el código Java.
- **Ask first:**
  - Si se quiere incluir también plugins `*.test` en el menú o agregar una opción para guardar la selección en `plugins.txt`.
  - Si se requiere modificar archivos dentro de `template/` o de `com.ingeint.template.p2.targetplatform/`.
- **Never:**
  - Modificar código fuente, `pom.xml` o `MANIFEST.MF` de los plugins en `..\plugins` durante la selección (solo `TargetPlatformPomGenerator` actualiza `<relativePath>` al compilar, como hoy).
  - Sobrescribir `plugins.txt`.
  - Introducir dependencias de terceros o scripts exclusivos de un solo sistema operativo.

## Success Criteria

1. Ejecutar `.\plugin-builder.bat select` descubre todos los plugins productivos en `..\plugins` (~35 plugins) sin incluir `*.test` ni carpetas auxiliares (`compilados`, `docs`, `tasks`, etc.).
2. Seleccionar `com.tubrica.custom` arrastra automáticamente `net.frontuari.custom`, `net.frontuari.payselection`, `net.frontuari.mfg` y `net.frontuari.recordweight` en orden topológico válido (`custom`/`payselection` antes de `mfg`/`recordweight`, y todos antes de `com.tubrica.custom`).
3. Seleccionar `com.arichuna.custom` detecta también `net.frontuari.lvewithholding` vía `Import-Package`, y seleccionar `net.frontuari.bpallocation` detecta `net.frontuari.custom` vía `Import-Package`.
4. Seleccionar varios plugins a la vez deduplica dependencias compartidas y produce un único plan ordenado.
5. Cancelar en el menú (`q` o `n`) termina limpiamente sin modificar `pom.xml`, `plugins.txt` ni invocar Maven.
6. Confirmar en el menú ejecuta exactamente el flujo actual (`TargetPlatformPomGenerator` → `mvn validate` → `mvn verify` → `TargetPlatformPluginTagger`) solo con los plugins del plan, generando los JARs en `target/` y `..\plugins\compilados` sin tocar `plugins.txt`.
7. Ejecutar `./plugin-builder` o `.\plugin-builder.bat` sin `select` (con `plugins.txt`, rutas por argumento o flags `debug`/`commit`/`build`) funciona exactamente igual que antes.
8. Todas las pruebas en `TargetPlatformPluginSelectorTest` pasan con `java -ea TargetPlatformPluginSelectorTest`.

## Open Questions

1. **Plugins `*.test`:** Al inspeccionar `..\plugins` vimos ~35 plugins productivos y ~34 fragmentos `*.test`. Asumimos excluir `*.test` por defecto en el listado. ¿Quieres dejarlo así, o agregar un comando en el menú (por ejemplo `tests`) para mostrarlos cuando los necesites?
2. **Solo ver el plan sin compilar (dry-run):** ¿Te sería útil un modo o tecla para solo evaluar dependencias y ver el orden sin lanzar Maven (por ejemplo `plan` o simplemente cancelar en la confirmación)?
