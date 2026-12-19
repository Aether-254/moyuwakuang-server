# Finds or downloads JDK 25 and writes its path to runtime\java-path.txt. Keep this file ASCII (PowerShell 5.1).
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$root = Split-Path $PSScriptRoot
$rt = Join-Path $root 'runtime'

function Test-Jdk25([string]$exe) {
    if (-not $exe -or -not (Test-Path -LiteralPath $exe)) { return $false }
    $release = Join-Path (Split-Path (Split-Path $exe)) 'release'
    if (-not (Test-Path -LiteralPath $release)) { return $false }
    $t = [IO.File]::ReadAllText($release)
    return ($t -match 'JAVA_VERSION="25[."]') -and ($t -match 'jdk\.compiler')
}

try {
    # java.exe cannot start from a path that the system ANSI code page cannot represent
    $ansi = [Text.Encoding]::Default
    if ($ansi.GetString($ansi.GetBytes($root)) -cne $root) { throw 'Java cannot run from this folder. Move it to a path with English letters only, e.g. C:\moyu.' }
    New-Item -ItemType Directory -Force $rt | Out-Null
    $candidates = @($env:MOYU_JAVA, "$rt\jdk\bin\java.exe")
    if ($env:JAVA_HOME) { $candidates += "$env:JAVA_HOME\bin\java.exe" }
    $candidates += @(Get-Command java.exe -All -ErrorAction SilentlyContinue | ForEach-Object { $_.Source })
    $java = $candidates | Where-Object { Test-Jdk25 $_ } | Select-Object -First 1
    if (-not $java) {
        if ($env:PROCESSOR_ARCHITECTURE -ne 'AMD64') { throw 'Automatic Java download supports x64 only. Install JDK 25 and set MOYU_JAVA.' }
        $f = (Get-Content "$PSScriptRoot\files.tsv" | Where-Object { $_ -like "java-windows-x64`t*" }) -split "`t"
        $zip = Join-Path $root $f[1]
        Write-Host 'JDK 25 not found. Downloading it to runtime\ (about 135 MB), please wait...'
        Invoke-WebRequest -UseBasicParsing $f[4] -OutFile $zip
        if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne $f[3]) { Remove-Item $zip; throw 'Java download is corrupted, please retry.' }
        foreach ($d in "$rt\jdk.tmp", "$rt\jdk") { if (Test-Path $d) { Remove-Item -Recurse -Force $d } }
        New-Item -ItemType Directory "$rt\jdk.tmp" | Out-Null
        # Relative names: this tar cannot open paths with non-ASCII characters
        Push-Location $rt
        & "$env:SystemRoot\System32\tar.exe" -xf jdk.zip -C jdk.tmp --strip-components=1
        Pop-Location
        if ($LASTEXITCODE -ne 0) { throw 'Could not unpack Java.' }
        Move-Item "$rt\jdk.tmp" "$rt\jdk"
        Remove-Item $zip
        $java = "$rt\jdk\bin\java.exe"
        if (-not (Test-Jdk25 $java)) { throw 'The downloaded Java is unusable.' }
    }
    [IO.File]::WriteAllText("$rt\java-path.txt", $java + "`r`n", (New-Object Text.UTF8Encoding $false))
} catch {
    Write-Host "ERROR: $($_.Exception.Message)"
    exit 1
}
