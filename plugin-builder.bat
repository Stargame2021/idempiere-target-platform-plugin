@echo off
setlocal enabledelayedexpansion

set DEBUG_MODE=
set SELECT_MODE=0
set PLUGINS_PATH=
set SELECTED_FILE=.selected-plugins.tmp
set BUILD_DIR=.build

:parse_args
if "%~1"=="" goto after_parse
if /i "%~1"=="debug" (
  set DEBUG_MODE=-X
) else if /i "%~1"=="select" (
  set SELECT_MODE=1
) else (
  if defined PLUGINS_PATH (
    set PLUGINS_PATH=!PLUGINS_PATH! %1
  ) else (
    set PLUGINS_PATH=%1
  )
)
shift
goto parse_args

:after_parse
if defined REPOSITORY_PLUGINS (
  echo [INFO] Compilados se guardaran en: %REPOSITORY_PLUGINS%
) else (
  echo [INFO] REPOSITORY_PLUGINS no definido, se usara la carpeta por defecto: target\
)

set BUILD_EXIT=0
if not exist "%BUILD_DIR%" mkdir "%BUILD_DIR%"

if "%SELECT_MODE%"=="1" (
  if exist "%SELECTED_FILE%" del /f /q "%SELECTED_FILE%"
  javac -d "%BUILD_DIR%" TargetPlatformPluginSelector.java
  if errorlevel 1 (
    set BUILD_EXIT=!errorlevel!
    goto cleanup
  )
  java -cp "%BUILD_DIR%" TargetPlatformPluginSelector --output "%SELECTED_FILE%"
  set SEL_EXIT=!errorlevel!
  if not "!SEL_EXIT!"=="0" (
    set BUILD_EXIT=!SEL_EXIT!
    goto cleanup
  )
  set PLUGINS_PATH=--list-file "%SELECTED_FILE%"
)

javac -d "%BUILD_DIR%" TargetPlatformPomGenerator.java
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
java -cp "%BUILD_DIR%" TargetPlatformPomGenerator %PLUGINS_PATH%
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
javac -d "%BUILD_DIR%" TargetPlatformPluginTagger.java
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
java -cp "%BUILD_DIR%" TargetPlatformPluginTagger %PLUGINS_PATH%
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)

:cleanup
if exist "%SELECTED_FILE%" del /f /q "%SELECTED_FILE%"
if exist "%BUILD_DIR%" rmdir /s /q "%BUILD_DIR%"
exit /b %BUILD_EXIT%
