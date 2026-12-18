@echo off
setlocal enabledelayedexpansion

set DEBUG_MODE=
set SELECT_MODE=0
set PLUGINS_PATH=
set SELECTED_FILE=.selected-plugins.tmp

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

if "%SELECT_MODE%"=="1" (
  if exist "%SELECTED_FILE%" del /f /q "%SELECTED_FILE%"
  javac TargetPlatformPluginSelector.java
  if errorlevel 1 exit /b 1
  java TargetPlatformPluginSelector --output "%SELECTED_FILE%"
  set SEL_EXIT=!errorlevel!
  if not "!SEL_EXIT!"=="0" (
    if exist "%SELECTED_FILE%" del /f /q "%SELECTED_FILE%"
    exit /b !SEL_EXIT!
  )
  set PLUGINS_PATH=--list-file "%SELECTED_FILE%"
)

set BUILD_EXIT=0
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
javac TargetPlatformPluginTagger.java
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)
java TargetPlatformPluginTagger %PLUGINS_PATH%
if errorlevel 1 (
  set BUILD_EXIT=!errorlevel!
  goto cleanup
)

:cleanup
if "%SELECT_MODE%"=="1" (
  if exist "%SELECTED_FILE%" del /f /q "%SELECTED_FILE%"
)
exit /b %BUILD_EXIT%
