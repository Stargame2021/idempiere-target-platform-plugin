@echo off
setlocal enabledelayedexpansion

set DEBUG_MODE=
set SELECT_MODE=0
set PLUGINS_PATH=
set SELECTED_FILE=.selected-plugins.tmp
set "DIR_TMP=.resolved-dir.tmp"
set "CALLER_DIR=%CD%"
set EXPECT_DIR=0
set HAS_DIR_ARG=0
set "OUTPUT_DIR_ARG="
set "RESOLVED_OUTPUT_DIR="

:parse_args
if "%~1"=="" goto after_parse
set "ARG=%~1"
if "%EXPECT_DIR%"=="1" (
  if "!ARG!"=="" (
    echo [ERROR] El valor de -dir no puede estar vacio. Uso: -dir=^<ruta^|clave^>
    exit /b 1
  )
  set "OUTPUT_DIR_ARG=!ARG!"
  set HAS_DIR_ARG=1
  set EXPECT_DIR=0
  goto next_arg
)
if /i "!ARG!"=="debug" (
  set DEBUG_MODE=-X
  goto next_arg
)
if /i "!ARG!"=="select" (
  set SELECT_MODE=1
  goto next_arg
)
if /i "!ARG!"=="-dir" (
  set EXPECT_DIR=1
  goto next_arg
)
if /i "!ARG!"=="--dir" (
  set EXPECT_DIR=1
  goto next_arg
)
if /i "!ARG:~0,5!"=="-dir=" (
  set "OUTPUT_DIR_ARG=!ARG:~5!"
  if "!OUTPUT_DIR_ARG!"=="" (
    echo [ERROR] El valor de -dir= no puede estar vacio. Uso: -dir=^<ruta^|clave^>
    exit /b 1
  )
  set HAS_DIR_ARG=1
  goto next_arg
)
if /i "!ARG:~0,6!"=="--dir=" (
  set "OUTPUT_DIR_ARG=!ARG:~6!"
  if "!OUTPUT_DIR_ARG!"=="" (
    echo [ERROR] El valor de --dir= no puede estar vacio. Uso: --dir=^<ruta^|clave^>
    exit /b 1
  )
  set HAS_DIR_ARG=1
  goto next_arg
)
if defined PLUGINS_PATH (
  set PLUGINS_PATH=!PLUGINS_PATH! %1
) else (
  set PLUGINS_PATH=%1
)
:next_arg
shift
goto parse_args

:after_parse
if "%EXPECT_DIR%"=="1" (
  echo [ERROR] Falta el valor para -dir. Uso: -dir=^<ruta^|clave^>
  exit /b 1
)

set BUILD_EXIT=0
javac TargetPlatformPluginTagger.java
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)

if exist "%DIR_TMP%" del /f /q "%DIR_TMP%"
if "%HAS_DIR_ARG%"=="1" (
  java TargetPlatformPluginTagger --resolve-dir "%OUTPUT_DIR_ARG%" --base-dir "%CALLER_DIR%" > "%DIR_TMP%"
) else (
  java TargetPlatformPluginTagger --resolve-dir-default > "%DIR_TMP%"
)
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
set /p RESOLVED_OUTPUT_DIR=<"%DIR_TMP%"
if exist "%DIR_TMP%" del /f /q "%DIR_TMP%"

echo [INFO] Compilados se guardaran en: %RESOLVED_OUTPUT_DIR%
if not exist "%RESOLVED_OUTPUT_DIR%" (
  echo [INFO] La carpeta destino no existe; se creara automaticamente al copiar los JARs.
)

if "%SELECT_MODE%"=="1" (
  if exist "%SELECTED_FILE%" del /f /q "%SELECTED_FILE%"
  javac TargetPlatformPluginSelector.java
  if errorlevel 1 (
    set BUILD_EXIT=!errorlevel!
    goto cleanup
  )
  java TargetPlatformPluginSelector --output "%SELECTED_FILE%"
  set SEL_EXIT=!errorlevel!
  if not "!SEL_EXIT!"=="0" (
    set BUILD_EXIT=!SEL_EXIT!
    goto cleanup
  )
  set PLUGINS_PATH=--list-file "%SELECTED_FILE%"
)

javac TargetPlatformPomGenerator.java
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
java TargetPlatformPomGenerator %PLUGINS_PATH%
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
call mvn validate -Didempiere.target=com.ingeint.template.p2.targetplatform %DEBUG_MODE%
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
call mvn verify -Didempiere.target=com.ingeint.template.p2.targetplatform %DEBUG_MODE%
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
java TargetPlatformPluginTagger --output-dir "%RESOLVED_OUTPUT_DIR%" %PLUGINS_PATH%
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)

:cleanup
if exist "%DIR_TMP%" del /f /q "%DIR_TMP%"
if "%SELECT_MODE%"=="1" (
  if exist "%SELECTED_FILE%" del /f /q "%SELECTED_FILE%"
)
exit /b %BUILD_EXIT%
