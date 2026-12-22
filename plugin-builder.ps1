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
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$PluginPaths
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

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
# Si REPOSITORY_PLUGINS esta definida -> crea y usa subcarpeta "compilados"
# Si no -> usa "target\" local
# ---------------------------------------------------------------------------
if ($env:REPOSITORY_PLUGINS) {
    $cleanRepoPlugins = $env:REPOSITORY_PLUGINS.TrimEnd('\', '/')
    if ((Split-Path $cleanRepoPlugins -Leaf) -ieq "compilados") {
        $CompiladosPath = $cleanRepoPlugins
    } else {
        $CompiladosPath = Join-Path $cleanRepoPlugins "compilados"
    }
    if (-not (Test-Path $CompiladosPath)) {
        New-Item -ItemType Directory -Path $CompiladosPath -Force | Out-Null
        Write-Host "[INFO] Carpeta creada: $CompiladosPath"
    }
    $env:REPOSITORY_PLUGINS_COMPILADOS = $CompiladosPath
    Write-Host "[INFO] Compilados se guardaran en: $CompiladosPath"
} else {
    Write-Host "[INFO] REPOSITORY_PLUGINS no definido, se usara la carpeta por defecto: target\"
    $env:REPOSITORY_PLUGINS_COMPILADOS = ""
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
$buildClassesDir    = Join-Path $PSScriptRoot ".build"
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
    if (-not (Test-Path $buildClassesDir)) {
        New-Item -ItemType Directory -Path $buildClassesDir -Force | Out-Null
    }

    if ($Select) {
        if (Test-Path $selectedFilePath) { Remove-Item $selectedFilePath -Force }
        & javac -d $buildClassesDir TargetPlatformPluginSelector.java
        if ($LASTEXITCODE -ne 0) { throw "Error compilando TargetPlatformPluginSelector.java" }

        & java -cp $buildClassesDir TargetPlatformPluginSelector --output $selectedFilePath
        if ($LASTEXITCODE -ne 0) {
            if ($LASTEXITCODE -eq 2) {
                return
            }
            throw "Error ejecutando TargetPlatformPluginSelector"
        }
        $javaListArgs = @("--list-file", $selectedFilePath)
    }

    Write-Host "`n[STEP 1/4] Generando POMs..."
    & javac -d $buildClassesDir TargetPlatformPomGenerator.java
    if ($LASTEXITCODE -ne 0) { throw "Error compilando TargetPlatformPomGenerator.java" }

    & java -cp $buildClassesDir TargetPlatformPomGenerator @javaListArgs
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
    & javac -d $buildClassesDir TargetPlatformPluginTagger.java
    if ($LASTEXITCODE -ne 0) { throw "Error compilando TargetPlatformPluginTagger.java" }

    & java -cp $buildClassesDir TargetPlatformPluginTagger @javaListArgs
    if ($LASTEXITCODE -ne 0) { throw "Error ejecutando TargetPlatformPluginTagger" }

} finally {
    # Eliminar archivos temporales creados durante el build
    if ($pluginsTxtCreated -and (Test-Path $pluginsTxtPath)) {
        Remove-Item $pluginsTxtPath -Force
    }
    if (Test-Path $selectedFilePath) {
        Remove-Item $selectedFilePath -Force
    }
    if (Test-Path $buildClassesDir) {
        Remove-Item $buildClassesDir -Recurse -Force
    }
    Pop-Location
}

Write-Host "`n[OK] Build completado." -ForegroundColor Green
