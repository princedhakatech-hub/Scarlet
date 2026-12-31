$ErrorActionPreference = "Stop"

$Root = $PSScriptRoot
$Blood = "D:\AI & Development\Agentic ai\blood-ecosystem\blood\bin\blood.exe"
$NdkBin = "D:\Android\Sdk\ndk\30.0.16248370\toolchains\llvm\prebuilt\windows-x86_64\bin"
$Clang = Join-Path $NdkBin "aarch64-linux-android28-clang.cmd"
$JniOut = Join-Path $Root "app\src\main\jniLibs\arm64-v8a"
$CoreDir = Join-Path $Root "core"
$CoreBuild = Join-Path $CoreDir "build"

$env:PATH = "$NdkBin;$env:PATH"
New-Item -ItemType Directory -Force -Path $JniOut | Out-Null
New-Item -ItemType Directory -Force -Path $CoreBuild | Out-Null

Write-Host "[1/2] Building Blood core (android-arm64)..." -ForegroundColor Red
Push-Location $CoreDir
try {
    & $Blood build --emit cdylib --emit-header "$CoreBuild\scarlet_android.h" --target android-arm64 -o "$CoreBuild\libscarlet_core.so"
    if ($LASTEXITCODE -ne 0) { throw "Blood build failed" }
} finally {
    Pop-Location
}

Write-Host "[2/2] Building JNI bridge (arm64-v8a)..." -ForegroundColor Red
Copy-Item "$CoreBuild\libscarlet_core.so" "$JniOut\libscarlet_core.so" -Force

& $Clang -shared -fPIC -O2 -Wall -Wextra `
    -I"$CoreBuild" `
    -L"$JniOut" -lscarlet_core `
    "-Wl,-rpath,`$ORIGIN" `
    "-Wl,-soname,libscarlet_jni.so" `
    -o "$JniOut\libscarlet_jni.so" `
    "$Root\jni\scarlet_jni.c"
if ($LASTEXITCODE -ne 0) { throw "NDK clang JNI build failed" }

Write-Host "Done:" -ForegroundColor Green
Get-ChildItem $JniOut | Select-Object Name, Length
