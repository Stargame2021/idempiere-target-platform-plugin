set DEBUG_MODE=

set PLUGINS_PATH=%*

if "%1" == "debug" (
  set DEBUG_MODE=-X
  call set PLUGINS_PATH=%%PLUGINS_PATH:*%1=%%
)

if defined REPOSITORY_PLUGINS (
  echo [INFO] Compilados se guardaran en: %REPOSITORY_PLUGINS%
) else (
  echo [INFO] REPOSITORY_PLUGINS no definido, se usara la carpeta por defecto: target\
)

javac TargetPlatformPomGenerator.java
java TargetPlatformPomGenerator %PLUGINS_PATH%
call mvn validate -Didempiere.target=com.ingeint.template.p2.targetplatform %DEBUG_MODE%
call mvn verify -Didempiere.target=com.ingeint.template.p2.targetplatform %DEBUG_MODE%
javac TargetPlatformPluginTagger.java
java TargetPlatformPluginTagger %PLUGINS_PATH%
