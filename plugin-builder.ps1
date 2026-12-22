<#
.SYNOPSIS
    Compila plugins de iDempiere y copia los JARs resultantes.
    Si $env:REPOSITORY_PLUGINS esta definida, crea y usa la subcarpeta "compilados" dentro de ella.
    Si no esta definida, usa la carpeta "target\" local por defecto.

.EXAMPLE
    ./plugin-builder `
        "$env:REPOSITORY_PLUGINS\net.frontuari.payselection\net.frontuari.payselection" `
        "$env:REPOSITORY_PLUGINS\net.frontuari.custom\net.frontuari.custom" `
        "$env:REPOSITORY_PLUGINS\net.frontuari.mfg\net.frontuari.mfg"

.EXAMPLE
    ./plugin-builder -DebugMode `
        "$env:REPOSITORY_PLUGINS\net.frontuari.custom\net.frontuari.custom"

.EXAMPLE
    ./plugin-builder.ps1 -Select
#>

param(
    [switch]$DebugMode,
    [switch]$commit,
    [switch]$build,
    [switch]$Select,
    [string]$Dir,
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$PluginPaths
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$CallerDir = (Get-Location).Path
$HasDirArg = $PSBoundParameters.ContainsKey('Dir')
if ($HasDirArg -and [string]::IsNullOrWhiteSpace($Dir)) {
    Write-Error "El valor de -Dir no puede estar vacio. Uso: -dir=<ruta|clave>"
    exit 1
}

# Permitir tambien -dir=<ruta|clave>, --dir=<ruta|clave> o -dir <ruta|clave> en argumentos restantes
if ($PluginPaths -and $PluginPaths.Count -gt 0) {
    $FilteredPaths = @()
    for ($i = 0; $i -lt $PluginPaths.Count; $i++) {
        $arg = $PluginPaths[$i]
        if ($arg -ieq "-dir" -or $arg -ieq "--dir") {
            if ($i + 1 -ge $PluginPaths.Count -or [string]::IsNullOrWhiteSpace($PluginPaths[$i + 1])) {
                Write-Error "Falta el valor para $arg. Uso: -dir=<ruta|clave>"
                exit 1
            }
            $Dir = $PluginPaths[++$i]
            $HasDirArg = $true
        } elseif ($arg -match '^--?dir=(.*)$') {
            $Dir = $matches[1]
            if ([string]::IsNullOrWhiteSpace($Dir)) {
                Write-Error "El valor de $arg no puede estar vacio. Uso: -dir=<ruta|clave>"
                exit 1
            }
            $HasDirArg = $true
        } else {
            $FilteredPaths += $arg
        }
    }
    $PluginPaths = $FilteredPaths
}

# ---------------------------------------------------------------------------
# Opciones de Maven
# ---------------------------------------------------------------------------
$MavenOptions = @()

if ($DebugMode) {
    Write-Host "[INFO] Debug mode activado"
    $MavenOptions += "-X"
}

if ($commit) {
    if (-not $env:GIT_COMMIT) {
        Write-Error "Debes definir la variable GIT_COMMIT antes de usar la opcion -commit"
        exit 1
    }
    Write-Host "[INFO] Usando qualifier de commit: $env:GIT_COMMIT"
    $MavenOptions += "-DforceContextQualifier=$env:GIT_COMMIT"
}

if ($build) {
    if (-not $env:BUILD_NUMBER) {
        Write-Error "Debes definir la variable BUILD_NUMBER antes de usar la opcion -build"
        exit 1
    }
    Write-Host "[INFO] Usando qualifier de build: $env:BUILD_NUMBER"
    $MavenOptions += "-DforceContextQualifier=$env:BUILD_NUMBER"
}

# ---------------------------------------------------------------------------
# Carpeta de salida de JARs compilados
# Prioridad: -dir=<ruta|clave> > REPOSITORY_PLUGINS_COMPILADOS / REPOSITORY_PLUGINS > target\
# ---------------------------------------------------------------------------
if (-not $HasDirArg) {
    if ($env:REPOSITORY_PLUGINS) {
        $CompiladosPath = Join-Path $env:REPOSITORY_PLUGINS "compilados"
        if (-not (Test-Path $CompiladosPath)) {
            New-Item -ItemType Directory -Path $CompiladosPath -Force | Out-Null
            Write-Host "[INFO] Carpeta creada: $CompiladosPath"
        }
        $env:REPOSITORY_PLUGINS_COMPILADOS = $CompiladosPath
    } else {
        $env:REPOSITORY_PLUGINS_COMPILADOS = ""
    }
}

# ---------------------------------------------------------------------------
# Resolver rutas de plugins y escribirlas en plugins.txt (sin BOM)
#
# Por que plugins.txt y no argumentos directos a java?
#   PowerShell separa las rutas Windows ("D:\path") en dos tokens cuando
#   hace splatting (@array) hacia procesos externos: "D:" y "\path".
#   Java recibe ":" como ruta y lanza InvalidPathException.
#   Escribir en un archivo evita este problema por completo.
# ---------------------------------------------------------------------------
$pluginsTxtPath     = Join-Path $PSScriptRoot "plugins.txt"
$pluginsTxtCreated  = $false
$selectedFilePath   = Join-Path $PSScriptRoot ".selected-plugins.tmp"
$javaListArgs       = @()

# Permitir tambien ./plugin-builder.ps1 select como argumento posicional
if (-not $Select -and $PluginPaths -and ($PluginPaths | Where-Object { $_ -ieq "select" })) {
    $Select = $true
    $PluginPaths = @($PluginPaths | Where-Object { $_ -ine "select" })
}

if (-not $Select) {
    if ($PluginPaths -and $PluginPaths.Count -gt 0) {

        # Quitar trailing backslash/slash que PowerShell incluye cuando la ruta
        # termina en \ dentro de comillas dobles: "D:\path\"
        $CleanPaths = $PluginPaths | ForEach-Object { $_.TrimEnd('\', '/') }

        # Escribir en UTF-8 SIN BOM.
        # Set-Content -Encoding UTF8 en PowerShell 5 agrega BOM (\xEF\xBB\xBF),
        # lo que Java interpreta como caracter invalido al inicio de la primera ruta.
        $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
        [System.IO.File]::WriteAllLines($pluginsTxtPath, [string[]]$CleanPaths, $utf8NoBom)
        $pluginsTxtCreated = $true

        Write-Host "[INFO] Rutas de plugins:"
        $CleanPaths | ForEach-Object { Write-Host "        $_" }

    } elseif (Test-Path $pluginsTxtPath) {
        Write-Host "[INFO] Leyendo rutas desde: $pluginsTxtPath"
    } else {
        Write-Warning "No se especificaron rutas de plugins y no existe plugins.txt"
    }
}

# ---------------------------------------------------------------------------
# Ejecutar build desde la carpeta del script
# ---------------------------------------------------------------------------
Push-Location $PSScriptRoot
try {

    # Compilar TargetPlatformPluginTagger una sola vez para validar/resolver la ruta destino antes de Maven
    & javac TargetPlatformPluginTagger.java
    if ($LASTEXITCODE -ne 0) { throw "Error compilando TargetPlatformPluginTagger.java" }

    if ($HasDirArg) {
        $ResolvedOutputDir = (& java TargetPlatformPluginTagger --resolve-dir $Dir --base-dir $CallerDir) | Select-Object -Last 1
    } else {
        $ResolvedOutputDir = (& java TargetPlatformPluginTagger --resolve-dir-default) | Select-Object -Last 1
    }
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($ResolvedOutputDir)) {
        throw "No se pudo resolver la carpeta de salida."
    }

    Write-Host "[INFO] Compilados se guardaran en: $ResolvedOutputDir"
    if (-not (Test-Path $ResolvedOutputDir)) {
        Write-Host "[INFO] La carpeta destino no existe; se creara automaticamente al copiar los JARs."
    }

    if ($Select) {
        if (Test-Path $selectedFilePath) { Remove-Item $selectedFilePath -Force }
        & javac TargetPlatformPluginSelector.java
        if ($LASTEXITCODE -ne 0) { throw "Error compilando TargetPlatformPluginSelector.java" }

        & java TargetPlatformPluginSelector --output $selectedFilePath
        if ($LASTEXITCODE -ne 0) {
            if ($LASTEXITCODE -eq 2) {
                return
            }
            throw "Error ejecutando TargetPlatformPluginSelector"
        }
        $javaListArgs = @("--list-file", $selectedFilePath)
    }

    Write-Host "`n[STEP 1/4] Generando POMs..."
    & javac TargetPlatformPomGenerator.java
    if ($LASTEXITCODE -ne 0) { throw "Error compilando TargetPlatformPomGenerator.java" }

    & java TargetPlatformPomGenerator @javaListArgs
    if ($LASTEXITCODE -ne 0) { throw "Error ejecutando TargetPlatformPomGenerator" }

    Write-Host "`n[STEP 2/4] Maven validate..."
    $mvnValidateArgs = @("validate", "-Didempiere.target=com.ingeint.template.p2.targetplatform") + $MavenOptions
    & mvn @mvnValidateArgs
    if ($LASTEXITCODE -ne 0) { throw "Maven validate fallo" }

    Write-Host "`n[STEP 3/4] Maven verify..."
    $mvnVerifyArgs = @("verify", "-Didempiere.target=com.ingeint.template.p2.targetplatform") + $MavenOptions
    & mvn @mvnVerifyArgs
    if ($LASTEXITCODE -ne 0) { throw "Maven verify fallo" }

    Write-Host "`n[STEP 4/4] Copiando JARs compilados..."
    & java TargetPlatformPluginTagger --output-dir $ResolvedOutputDir @javaListArgs
    if ($LASTEXITCODE -ne 0) { throw "Error ejecutando TargetPlatformPluginTagger" }

} finally {
    # Eliminar plugins.txt si fue creado por este script
    if ($pluginsTxtCreated -and (Test-Path $pluginsTxtPath)) {
        Remove-Item $pluginsTxtPath -Force
    }
    if ($Select -and (Test-Path $selectedFilePath)) {
        Remove-Item $selectedFilePath -Force
    }
    Pop-Location
}

Write-Host "`n[OK] Build completado." -ForegroundColor Green
