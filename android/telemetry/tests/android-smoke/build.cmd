@echo off
setlocal
if defined ANDROID_HOME (set "SDK=%ANDROID_HOME%") else (set "SDK=%LOCALAPPDATA%\Android\Sdk")
set "BT=%SDK%\build-tools\35.0.0"
if not defined JAVA_HOME set "JAVA_HOME=C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot"
if not exist "%JAVA_HOME%\bin\javac.exe" (echo Set JAVA_HOME to a valid JDK 17 installation & exit /b 1)
if not exist bcprov-jdk18on-1.87.jar (echo Missing verified Bouncy Castle 1.87 dependency & exit /b 1)
if not exist build mkdir build
"%BT%\aapt.exe" package -f -M AndroidManifest.xml -I "%SDK%\platforms\android-35\android.jar" -F build\unsigned.apk
if errorlevel 1 exit /b 1
"%JAVA_HOME%\bin\javac.exe" -source 8 -target 8 -cp "%SDK%\platforms\android-35\android.jar;bcprov-jdk18on-1.87.jar" -d build src\org\sailinguk\racecam\security\InvitationVerifier.java src\org\sailinguk\racecam\security\DeviceIdentity.java src\org\sailinguk\racecam\security\DeviceCsr.java src\org\sailinguk\racecam\security\IssuedCertificateValidator.java src\org\sailinguk\racecam\security\JcmPairing.java src\org\sailinguk\racecam\security\JcmInvitationVerifier.java src\org\sailinguk\racecam\security\JcmEnrolmentRequest.java src\org\sailinguk\racecam\security\EnrolmentStore.java src\org\sailinguk\racecam\security\JcmHttpsTransport.java src\org\sailinguk\racecam\security\JcmCertificateResponse.java src\org\sailinguk\racecam\security\MqttTlsConnection.java src\org\sailinguk\racecam\smoketest\TestActivity.java
if errorlevel 1 exit /b 1
call "%BT%\d8.bat" --lib "%SDK%\platforms\android-35\android.jar" --output build build\org\sailinguk\racecam\security\*.class build\org\sailinguk\racecam\smoketest\*.class bcprov-jdk18on-1.87.jar
if errorlevel 1 exit /b 1
copy /y build\classes.dex classes.dex >nul
"%BT%\aapt.exe" add build\unsigned.apk classes.dex
if errorlevel 1 exit /b 1
"%BT%\zipalign.exe" -f 4 build\unsigned.apk build\aligned.apk
if errorlevel 1 exit /b 1
if not exist build\test.keystore "%JAVA_HOME%\bin\keytool.exe" -genkeypair -keystore build\test.keystore -storepass android -keypass android -alias test -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=RaceCam Invitation Smoke Test"
"%BT%\apksigner.bat" sign --ks build\test.keystore --ks-key-alias test --ks-pass pass:android --key-pass pass:android --out build\InvitationSmokeTest.apk build\aligned.apk
if errorlevel 1 exit /b 1
"%BT%\apksigner.bat" verify build\InvitationSmokeTest.apk
