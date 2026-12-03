@echo off
setlocal
cd /d "%~dp0"
rem Usage: start-sprintboard.cmd              -> local H2 database (service\data\sprintboard.mv.db)
rem        start-sprintboard.cmd ilk-kurulum  -> create an empty H2 database once
rem        Oracle: set SPRINTBOARD_DB_URL, SPRINTBOARD_DB_USER, SPRINTBOARD_DB_PASSWORD first.
if not defined SPRINTBOARD_PORT set "SPRINTBOARD_PORT=4181"
set "SPRINTBOARD_URL=http://127.0.0.1:%SPRINTBOARD_PORT%/"
where curl >nul 2>nul
if not errorlevel 1 (
  curl --silent --fail --max-time 2 "%SPRINTBOARD_URL%api/health" >nul 2>nul
  if not errorlevel 1 (
    echo SprintBoard zaten calisiyor. Tarayicida aciliyor.
    start "" "%SPRINTBOARD_URL%"
    exit /b 0
  )
)
if not exist "target\sprintboard-service-0.1.0.jar" (
  echo SprintBoard paketi bulunamadi. Once README.md icindeki derleme adimini calistirin: mvn clean package
  pause
  exit /b 1
)
java -version >nul 2>nul
if errorlevel 1 (
  echo Java 21 bulunamadi. Java 21 kurup yeniden deneyin.
  pause
  exit /b 1
)
if defined SPRINTBOARD_DB_URL (
  set "SPRING_PROFILES_ACTIVE=oracle"
  echo SprintBoard: %SPRINTBOARD_URL%  ^(Oracle^)
  echo Kapatmak icin bu pencerede Ctrl+C kullanin.
  start "" "%SPRINTBOARD_URL%"
  java -jar "target\sprintboard-service-0.1.0.jar"
  pause
  exit /b
)
if not defined SPRINTBOARD_DB_PATH set "SPRINTBOARD_DB_PATH=%~dp0service\data\sprintboard"
rem IFEXISTS stops H2 from silently creating an empty database when the path is wrong.
set "SPRINTBOARD_DB_OPTIONS=;IFEXISTS=TRUE;DB_CLOSE_ON_EXIT=FALSE"
if /I "%~1"=="ilk-kurulum" (
  if exist "%SPRINTBOARD_DB_PATH%.mv.db" (
    echo Mevcut veritabani var; veri sifirlanmayacak. Normal baslatma yapiliyor.
  ) else (
    echo Bu islem BOS bir SprintBoard veritabani olusturur. Eski verileri geri yuklemez.
    set /p "confirm=Yeni kurulum icin EVET yazin: "
    call :confirmed || exit /b 1
    set "SPRINTBOARD_DB_OPTIONS=;DB_CLOSE_ON_EXIT=FALSE"
  )
)
if not exist "%SPRINTBOARD_DB_PATH%.mv.db" if not "%SPRINTBOARD_DB_OPTIONS%"==";DB_CLOSE_ON_EXIT=FALSE" (
  echo Veritabani bulunamadi: %SPRINTBOARD_DB_PATH%.mv.db
  echo Bos veriyle baslamamak icin uygulama durduruldu. Ilk kurulum icin: start-sprintboard.cmd ilk-kurulum
  pause
  exit /b 1
)
set "SPRINTBOARD_DB_PATH=%SPRINTBOARD_DB_PATH:\=/%"
echo SprintBoard: %SPRINTBOARD_URL%
echo Veritabani: %SPRINTBOARD_DB_PATH%.mv.db
echo Kapatmak icin bu pencerede Ctrl+C kullanin.
start "" "%SPRINTBOARD_URL%"
java -jar "target\sprintboard-service-0.1.0.jar" "--spring.datasource.url=jdbc:h2:file:%SPRINTBOARD_DB_PATH%%SPRINTBOARD_DB_OPTIONS%"
pause
exit /b

:confirmed
if /I "%confirm%"=="EVET" exit /b 0
exit /b 1