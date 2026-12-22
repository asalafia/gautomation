@echo off
rem Compila e sobe o servidor do gautomation, e abre o navegador quando ele estiver pronto.
rem Uso:   run.bat [opcoes do servidor]
rem   ex.: run.bat --gautomation.world-seed=minhaseed
rem Para parar: Ctrl+C nesta janela (o mundo e salvo antes de desligar).
rem Variaveis opcionais: GAUTOMATION_PORT (padrao 18081), NO_BROWSER=1 (nao abre o navegador).

setlocal
cd /d "%~dp0"

rem ---- JDK 21 (o java do PATH desta maquina e o 8) ----
set "JDK=D:\tools\java\jdk-21.0.9+10"
if not exist "%JDK%\bin\java.exe" if defined JAVA_HOME set "JDK=%JAVA_HOME%"
if not exist "%JDK%\bin\java.exe" (
  echo Nao encontrei o JDK 21. Ajuste a variavel JDK no inicio de run.bat.
  pause
  exit /b 1
)
set "JAVA_HOME=%JDK%"

set "PORT=%GAUTOMATION_PORT%"
if not defined PORT set "PORT=18081"
set "JAR=server\target\gautomation-server-0.1.0-SNAPSHOT.jar"

rem ---- outro servidor do gautomation ja rodando? (o banco em saves\ so abre num processo) ----
set "RUNNING="
for /f %%p in ('powershell -NoProfile -Command "Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'java.exe' -and $_.CommandLine -like '*gautomation-server*' } | ForEach-Object { $_.ProcessId }"') do set "RUNNING=%%p"
if defined RUNNING (
  echo Ja existe um servidor do gautomation rodando ^(PID %RUNNING%^).
  echo Pare-o com Ctrl+C na janela dele, ou: taskkill /PID %RUNNING%
  pause
  exit /b 1
)

rem ---- porta livre? ----
powershell -NoProfile -Command "if (Get-NetTCPConnection -LocalPort %PORT% -State Listen -ErrorAction SilentlyContinue) { exit 1 }"
if errorlevel 1 (
  echo A porta %PORT% ja esta em uso. Feche o outro servidor ou use: set GAUTOMATION_PORT=outra_porta
  pause
  exit /b 1
)

rem ---- compila (rapido quando nada mudou) ----
echo Compilando...
call mvn -q install -DskipTests
if errorlevel 1 (
  echo Falha na compilacao.
  pause
  exit /b 1
)

rem ---- abre o navegador quando o servidor responder ----
if not defined NO_BROWSER (
  start "" /b powershell -NoProfile -WindowStyle Hidden -Command ^
    "for ($i = 0; $i -lt 120; $i++) { try { Invoke-WebRequest -UseBasicParsing http://localhost:%PORT%/api/map -TimeoutSec 2 | Out-Null; Start-Process http://localhost:%PORT%/; break } catch { Start-Sleep 1 } }"
)

echo Servidor em http://localhost:%PORT%  (Ctrl+C para parar e salvar)
"%JDK%\bin\java.exe" -jar "%JAR%" --server.port=%PORT% %*
endlocal
