param([string]$Sdk=$env:ANDROID_HOME, [string]$Jdk=$env:JAVA_HOME, [switch]$TestsOnly)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
if ($Jdk) { $env:Path="$Jdk/bin;$env:Path" }
$bt="$Sdk/build-tools/35.0.0"
$platform="$Sdk/platforms/android-35/android.jar"
Set-Location "$PSScriptRoot\.."
$dest='build/wristfiles-release'
$keys='private/wristfiles-release'
New-Item -ItemType Directory -Force "$dest/tests" | Out-Null
javac --release 11 -encoding UTF-8 -d "$dest/tests" wristfiles/common/Protocol.java wristfiles/watch/Storage.java wristfiles/tests/StorageTest.java
java -ea -cp "$dest/tests" local.wristfiles.StorageTest
if ($TestsOnly) { return }
if (!$Sdk -or !(Test-Path $platform)) { throw 'Set ANDROID_HOME or pass -Sdk with Android platform 35 and build tools 35.0.0.' }
New-Item -ItemType Directory -Force $keys | Out-Null
if (!(Test-Path "$keys/sign.p12")) {
    $password=[guid]::NewGuid().ToString()
    $password | Set-Content "$keys/password" -Encoding ascii
    keytool -genkeypair -alias wristfiles -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=WristFiles Release" -storetype PKCS12 -keystore "$keys/sign.p12" -storepass $password
}
foreach ($device in 'watch','phone') {
    $out="$dest/$device"
    New-Item -ItemType Directory -Force "$out/classes","$out/dex" | Out-Null
    $src=Get-ChildItem wristfiles/common/*.java,"wristfiles/$device/*.java" | Select-Object -ExpandProperty FullName
    javac --release 11 -Xlint:unchecked -encoding UTF-8 -cp $platform -d "$out/classes" $src
    jar cf "$out/classes.jar" -C "$out/classes" .
    & "$bt/d8.bat" --min-api 31 --lib $platform --output "$out/dex" "$out/classes.jar"
    & "$bt/aapt.exe" package -f -M "wristfiles/$device/AndroidManifest.xml" -S wristfiles/res -I $platform -F "$out/raw.apk"
    Push-Location "$out/dex"
    try { & "$bt/aapt.exe" add ../raw.apk classes.dex } finally { Pop-Location }
    & "$bt/zipalign.exe" -f 4 "$out/raw.apk" "$out/aligned.apk"
    $apk="$dest/WristFiles-$device.apk"
    & "$bt/apksigner.bat" sign --ks "$keys/sign.p12" --ks-pass "file:$keys/password" --out $apk "$out/aligned.apk"
    & "$bt/apksigner.bat" verify $apk
    Get-Item $apk | Select-Object Name,Length
}
