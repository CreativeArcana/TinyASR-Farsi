param([Parameter(Mandatory)][string]$Sdk,[Parameter(Mandatory)][string]$Ndk,[Parameter(Mandatory)][string]$Jdk)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
Set-Location (Split-Path $PSScriptRoot -Parent)

$bt="$Sdk\build-tools\36.0.0"
$jar="$Sdk\platforms\android-36\android.jar"
$javaBin="$Jdk\bin"
$build="target/android"
New-Item -ItemType Directory -Force $build | Out-Null
rustc --edition 2024 --target aarch64-linux-android --crate-name tinyasr --crate-type staticlib --cfg 'feature="std"' --cfg 'feature="c-api"' -C opt-level=3 -C codegen-units=1 -C panic=abort -C relocation-model=pic upstream/src/lib.rs -o target/android/libtinyasr.a
$bin="$Ndk\toolchains\llvm\prebuilt\windows-x86_64\bin"
& "$bin\clang.exe" --target=aarch64-linux-android26 -O3 -fPIC -shared -Iupstream/include android/engine.c target/android/libtinyasr.a '-Wl,--gc-sections,--exclude-libs,ALL,-z,max-page-size=16384,--no-undefined' -lm -ldl -llog -o target/android/libdictation.so
if ($LASTEXITCODE) {throw 'Native link failed'}
& "$bin\llvm-strip.exe" --strip-unneeded target/android/libdictation.so
& "$bin\llvm-readelf.exe" --dyn-syms target/android/libdictation.so | Select-String 'Java_ir'
$work="$build/pack-$([guid]::NewGuid().ToString('N').Substring(0,8))"
$assets="$work/assets"
New-Item -ItemType Directory -Force $assets,"$work/gen","$work/classes","$work/apk/lib/arm64-v8a" | Out-Null
Copy-Item "$build/libdictation.so" "$work/apk/lib/arm64-v8a/"
Copy-Item upstream/models/fa.tzf.gz,upstream/models/silero_vad.onnx.gz,upstream/models/tinypar.tpar.gz,LICENSE,android/NOTICE.txt "$assets/"
Copy-Item android/sample.pcm "$assets/"
& "$bt/aapt2.exe" compile --dir android/res -o "$work/res.zip"
& "$bt/aapt2.exe" link -I $jar --manifest android/AndroidManifest.xml --java "$work/gen" -A $assets -o "$work/base.apk" "$work/res.zip"
& "$javaBin/javac.exe" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$bt/core-lambda-stubs.jar;$jar" -d "$work/classes" "$work/gen/ir/tinyasr/farsi/R.java" android/MainActivity.java
& "$javaBin/jar.exe" cf "$work/classes.jar" -C "$work/classes" .
& "$javaBin/java.exe" -cp "$bt/lib/d8.jar" com.android.tools.r8.D8 --min-api 26 --release --lib $jar --output "$work/apk" "$work/classes.jar"
& "$javaBin/jar.exe" uf "$work/base.apk" -C "$work/apk" .
& "$bt/zipalign.exe" -f -P 16 4 "$work/base.apk" "$work/aligned.apk"
$apk="TinyASR-Farsi-Android.apk"
& "$javaBin/java.exe" -jar "$bt/lib/apksigner.jar" sign --ks "$env:USERPROFILE\.android\debug.keystore" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --v4-signing-enabled false --out $apk "$work/aligned.apk"
& "$javaBin/java.exe" -jar "$bt/lib/apksigner.jar" verify --verbose $apk
& "$bt/zipalign.exe" -c -P 16 4 $apk
& "$bt/aapt2.exe" dump badging $apk | Select-String 'package:|native-code:|sdkVersion|uses-permission|launchable-activity'
Get-Item $apk | Select-Object Name,Length



