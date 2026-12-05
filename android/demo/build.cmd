@echo off
setlocal
if not defined JAVA_HOME exit /b 1
if not defined ANDROID_HOME exit /b 1
set "BT=%ANDROID_HOME%\build-tools\35.0.0"
set "API=%ANDROID_HOME%\platforms\android-35\android.jar"
if not exist build mkdir build
"%JAVA_HOME%\bin\javac.exe" -source 8 -target 8 -cp "%API%" -d build src\org\sailinguk\racecam\demo\DemoActivity.java
if errorlevel 1 exit /b 1
call "%BT%\d8.bat" --lib "%API%" --min-api 26 --output build build\org\sailinguk\racecam\demo\*.class
if errorlevel 1 exit /b 1
"%BT%\aapt.exe" package -f -M AndroidManifest.xml -I "%API%" -F build\unsigned.apk
if errorlevel 1 exit /b 1
copy /y build\classes.dex classes.dex >nul
"%BT%\aapt.exe" add build\unsigned.apk classes.dex
if errorlevel 1 exit /b 1
"%BT%\zipalign.exe" -f 4 build\unsigned.apk build\aligned.apk
if errorlevel 1 exit /b 1
if not exist build\demo-only.keystore "%JAVA_HOME%\bin\keytool.exe" -genkeypair -keystore build\demo-only.keystore -storepass android -keypass android -alias demo -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=RaceCam Demo ONLY"
if errorlevel 1 exit /b 1
call "%BT%\apksigner.bat" sign --ks build\demo-only.keystore --ks-key-alias demo --ks-pass pass:android --key-pass pass:android --out build\RaceCamDemo.apk build\aligned.apk
if errorlevel 1 exit /b 1
call "%BT%\apksigner.bat" verify build\RaceCamDemo.apk
