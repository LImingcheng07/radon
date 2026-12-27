$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Push-Location $root
try {
    $relOutDir = '..\common\src\main\resources\natives\windows-x86_64'
    New-Item -ItemType Directory -Force -Path $relOutDir | Out-Null
    $relOutDll = Join-Path $relOutDir 'rattlecore_native.dll'

    $gcc = 'C:\mingw64\mingw64\bin\gcc.exe'
    $jdkInc = 'D:\jdk21\include'
    $jdkWin = 'D:\jdk21\include\win32'

    & $gcc -O3 -shared -std=c11 -Wall -Wextra -Werror `
        -static-libgcc `
        "-I$jdkInc" "-I$jdkWin" '-I.' `
        'rattlecore_kernels.c' `
        'rattlecore_jni.c' `
        -o $relOutDll

    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    Get-Item $relOutDll | Select-Object FullName, Length
} finally {
    Pop-Location
}
