param(
    [Parameter(Mandatory = $true)]
    [string]$InputAar
)

$ErrorActionPreference = 'Stop'
$expectedHash = 'A8D09D1D32F3EB8520482C6D3D43FAE674681C5B050385967C70A3C2C9BF0EE7'
if ((Get-FileHash -LiteralPath $InputAar -Algorithm SHA256).Hash -ne $expectedHash) {
    throw '公式 sherpa-onnx 2.0.1 AAR の SHA-256 と一致しません。'
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$outputDirectory = Join-Path $PSScriptRoot '../app/build'
$null = New-Item -ItemType Directory -Force -Path $outputDirectory
$output = Join-Path $outputDirectory 'sherpa-onnx-2.0.1-private-ort.aar'
$temporary = Join-Path $outputDirectory ([guid]::NewGuid().ToString() + '.aar')
$runtimeName = 'libonnxruntime.so'
$privateRuntimeName = 'libsherpa_ortx.so'
$binaryEncoding = [Text.Encoding]::GetEncoding(28591)
try {
    $source = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $InputAar).Path)
    try {
        $target = [IO.Compression.ZipFile]::Open($temporary, [IO.Compression.ZipArchiveMode]::Create)
        try {
            $renamed = 0
            foreach ($entry in $source.Entries) {
                $entryName = $entry.FullName
                if ($entryName -match '^jni/[^/]+/libonnxruntime\.so$') {
                    $entryName = $entryName.Replace($runtimeName, $privateRuntimeName)
                    $renamed++
                }
                $copy = $target.CreateEntry($entryName)
                $copy.LastWriteTime = $entry.LastWriteTime
                if ($entry.FullName.EndsWith('/')) { continue }
                $inputStream = $entry.Open()
                try {
                    $outputStream = $copy.Open()
                    try {
                        if ($entryName -match '^jni/[^/]+/[^/]+\.so$') {
                            # ハッシュ照合済みELFの文字列を等長で置換し、SONAME・依存名・バージョン参照を揃える。
                            $buffer = [IO.MemoryStream]::new()
                            try {
                                $inputStream.CopyTo($buffer)
                                $binary = $binaryEncoding.GetString($buffer.GetBuffer(), 0, [int]$buffer.Length)
                                $bytes = $binaryEncoding.GetBytes($binary.Replace("$runtimeName`0", "$privateRuntimeName`0"))
                                $outputStream.Write($bytes, 0, $bytes.Length)
                            } finally { $buffer.Dispose() }
                        } else {
                            $inputStream.CopyTo($outputStream)
                        }
                    } finally { $outputStream.Dispose() }
                } finally { $inputStream.Dispose() }
            }
            if ($renamed -ne 4) { throw '想定した4 ABIのRuntimeが見つかりません。' }
        } finally { $target.Dispose() }
    } finally { $source.Dispose() }
    Move-Item -LiteralPath $temporary -Destination $output -Force
    Get-Item -LiteralPath $output
} finally {
    if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary }
}
