param([Parameter(Mandatory)][string]$Version)
$ErrorActionPreference = 'Stop'
Set-Location "$PSScriptRoot\.."
$vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
$vs = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (!$vs) { throw "Install Visual Studio C++ Build Tools with the Windows SDK." }
$vcvars = "$vs\VC\Auxiliary\Build\vcvars64.bat"
cmd.exe /c "call `"$vcvars`" && cl /nologo /std:c++17 /EHsc /O2 /MT windows\audio.cpp /Fe:relay-audio.exe ole32.lib uuid.lib"
if ($LASTEXITCODE -ne 0) { throw "Audio compilation failed." }
python -m PyInstaller --clean --noconfirm --windowed --onedir --name "Relay Host" `
    --add-data "android/assets/controls.txt;android/assets" --add-binary "relay-audio.exe;." `
    --copy-metadata qrcode --copy-metadata cryptography --hidden-import windows_input windows_host.py
if ($LASTEXITCODE -ne 0) { throw "Host packaging failed." }
$dir = "dist\Relay Host"
foreach ($file in "Relay Host.exe", "_internal\relay-audio.exe", "_internal\android\assets\controls.txt") {
    if (!(Test-Path "$dir\$file")) { throw "Missing package file $file" }
}
Copy-Item LICENSE, README.md -Destination $dir
$python = python -c 'import sys; print(sys.base_prefix)'
Copy-Item "$python\LICENSE.txt" "$dir\PYTHON-LICENSE.txt"
New-Item -ItemType Directory -Force -Path "$dir\licenses" | Out-Null
$packages = python -c 'import sysconfig; print(sysconfig.get_path("purelib"))'
foreach ($dist in Get-ChildItem $packages -Directory -Filter '*.dist-info') {
    if ($dist.Name -match '^(qrcode|cryptography|cffi|pycparser|colorama|pywin32_ctypes|pyinstaller)-') {
        Get-ChildItem -Path $dist.FullName -Recurse -File -Filter 'LICENSE*' | ForEach-Object {
            Copy-Item $_.FullName "$dir\licenses\$($dist.Name)-$($_.Name)"
        }
    }
}
Compress-Archive -Path $dir -DestinationPath "dist\Relay-$Version-windows-x64.zip" -Force
