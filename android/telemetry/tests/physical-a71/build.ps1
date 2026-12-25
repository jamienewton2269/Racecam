param([string]$OutputDirectory=(Join-Path $env:TEMP ('racecam-physical-'+[Guid]::NewGuid().ToString('N'))))
$ErrorActionPreference='Stop'
if(Test-Path $OutputDirectory){throw 'Use a new test output directory'}
$d=(New-Item -ItemType Directory -Path $OutputDirectory).FullName
$sdk=if($env:ANDROID_HOME){$env:ANDROID_HOME}else{"$env:LOCALAPPDATA\Android\Sdk"}
$bt="$sdk\build-tools\35.0.0"; $platform="$sdk\platforms\android-35\android.jar"
$base=Join-Path $PSScriptRoot '..\..\src\org\sailinguk\racecam'
$url='https://repo.maven.apache.org/maven2/org/bouncycastle/bcprov-jdk18on/1.87/bcprov-jdk18on-1.87.jar'
Invoke-WebRequest -UseBasicParsing $url -OutFile "$d\bcprov.jar"
if((Get-FileHash "$d\bcprov.jar" -Algorithm SHA256).Hash -ne '12D2D3DD82A9EC15E92EC7C7943EE64F6097C6DC12C07E984F1693B77565B9AA'){throw 'Dependency checksum mismatch'}
function Check {if($LASTEXITCODE){throw "Build command failed ($LASTEXITCODE)"}}
Push-Location $d
try {
 New-Item -ItemType Directory classes,dex | Out-Null
 & javac -source 8 -target 8 -cp "$platform;$d\bcprov.jar" -d classes "$PSScriptRoot\MainActivity.java" "$PSScriptRoot\HardwareCameraProbe.java" "$base\security\MqttTlsConnection.java" "$base\security\DeviceIdentity.java" "$base\security\JcmCertificateResponse.java" "$base\security\IssuedCertificateValidator.java" "$base\telemetry\EventOutbox.java" "$base\telemetry\MqttPublisher.java" "$base\telemetry\MqttV5Wire.java" "$base\telemetry\ReceiptIdentity.java" "$base\telemetry\BrokerWorker.java" "$base\telemetry\GpsCapture.java" "$base\telemetry\MarineFix.java" "$base\telemetry\Nmea0183Position.java" "$base\telemetry\SignalKPosition.java" "$base\telemetry\MarineLineCapture.java" "$base\telemetry\PositionProducer.java"; Check
 & jar cf compiled.jar -C classes .; Check
 & "$bt\d8.bat" --lib $platform --min-api 26 --output dex compiled.jar bcprov.jar; Check
 & "$bt\aapt.exe" package -f -M "$PSScriptRoot\AndroidManifest.xml" -I $platform -F unsigned.apk; Check
 Get-ChildItem dex\classes*.dex | ForEach-Object {Copy-Item $_.FullName $_.Name; & "$bt\aapt.exe" add unsigned.apk $_.Name; Check}
 & "$bt\zipalign.exe" -f 4 unsigned.apk aligned.apk; Check
 & keytool -genkeypair -keystore test.keystore -storepass android -keypass android -alias test -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=RaceCam disposable physical acceptance'; Check
 & "$bt\apksigner.bat" sign --ks test.keystore --ks-key-alias test --ks-pass pass:android --key-pass pass:android --out acceptance.apk aligned.apk; Check
 & "$bt\apksigner.bat" verify acceptance.apk; Check
 Write-Host "$d\acceptance.apk"
}finally{Pop-Location}
