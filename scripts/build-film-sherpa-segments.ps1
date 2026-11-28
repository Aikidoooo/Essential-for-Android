param(
    [Parameter(Mandatory = $true)] [string]$NdkToolchain,
    [Parameter(Mandatory = $true)] [string]$Cmake,
    [string]$Header = 'app/build/sherpa-c-api-v2.0.1.h',
    [string]$Aar = 'app/build/sherpa-onnx-2.0.1.aar',
    [ValidateSet('arm64-v8a','armeabi-v7a','x86','x86_64')]
    [string]$Abi = 'x86_64'
)

$ErrorActionPreference = 'Stop'
$headerPath = (Resolve-Path -LiteralPath $Header).Path
$aarPath = (Resolve-Path -LiteralPath $Aar).Path
if ((Get-FileHash -LiteralPath $headerPath).Hash -ne '5698F38BA09AD2BDF085C56A6CBBD7741ACF15E25F4CE5C7097B9702CADF437F' -or
    (Get-FileHash -LiteralPath $aarPath).Hash -ne 'A8D09D1D32F3EB8520482C6D3D43FAE674681C5B050385967C70A3C2C9BF0EE7') {
    throw 'sherpa-onnx v2.0.1の入力ハッシュが一致しません。'
}

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$work = Join-Path $root "app/build/film-sherpa-native/$Abi"
$include = Join-Path $work 'include'
$headerFolder = Join-Path $include 'sherpa-onnx/c-api'
$jni = Join-Path $root "app/build/film-sherpa-jni/$Abi"
$null = New-Item -ItemType Directory -Force -Path $headerFolder,$jni
Copy-Item -LiteralPath $headerPath -Destination (Join-Path $headerFolder 'c-api.h') -Force
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($aarPath)
$library = Join-Path $work 'libsherpa-onnx-c-api.so'
try {
    $entry = $zip.GetEntry("jni/$Abi/libsherpa-onnx-c-api.so")
    if (!$entry) { throw "AARに$AbiのC APIがありません。" }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $library, $true)
} finally { $zip.Dispose() }

$source = Join-Path $root 'app/src/filmSherpaValidation/cpp'
$build = Join-Path $work 'cmake'
$configure = @('-S', $source, '-B', $build, '-G', 'Ninja',
    "-DCMAKE_TOOLCHAIN_FILE=$NdkToolchain", "-DANDROID_ABI=$Abi",
    '-DANDROID_PLATFORM=android-26', '-DANDROID_STL=c++_static',
    "-DSHERPA_INCLUDE_DIR=$include", "-DSHERPA_C_API=$library", '-DCMAKE_BUILD_TYPE=Release')
& $Cmake @configure
if ($LASTEXITCODE) { throw 'JNIのCMake構成に失敗しました。' }
& $Cmake --build $build
if ($LASTEXITCODE) { throw 'JNIのビルドに失敗しました。' }
Copy-Item -LiteralPath (Join-Path $build 'libfilm_sherpa_segments.so') -Destination $jni -Force
