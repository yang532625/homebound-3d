# Builds HOMEBOUND-3D-Windows.zip: HOMEBOUND.exe with its own Java runtime (run on Windows, JDK 17+).
# usage: powershell -File packaging\package-windows.ps1 [path\to\Homebound3D.jar]
param([string]$Jar = "Homebound3D.jar")
$ErrorActionPreference = "Stop"
$work = Join-Path $env:TEMP ("hbpkg_" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path "$work\in" | Out-Null
Copy-Item $Jar "$work\in\Homebound3D.jar"
jpackage --type app-image --name HOMEBOUND --input "$work\in" --main-jar Homebound3D.jar `
  --main-class homebound.gl.Main3D --dest "$work\out" --app-version 3.0 `
  --vendor "Yang Torres Aguilera" --copyright "Copyright (c) 2026 Yang Torres Aguilera" `
  --description "HOMEBOUND 3D" `
  --add-modules java.base,java.desktop,java.logging,java.management,jdk.management,jdk.unsupported,java.xml,java.prefs `
  --jlink-options "--strip-debug --no-man-pages --no-header-files" --java-options "-Xmx2g" `
  --icon (Join-Path $PSScriptRoot "HOMEBOUND.ico")
if ($LASTEXITCODE -ne 0) { throw "jpackage failed" }
if (Test-Path HOMEBOUND-3D-Windows.zip) { Remove-Item HOMEBOUND-3D-Windows.zip }
& "$env:SystemRoot\System32\tar.exe" -a -cf HOMEBOUND-3D-Windows.zip -C "$work\out" HOMEBOUND
Remove-Item -Recurse -Force $work
Write-Output "built HOMEBOUND-3D-Windows.zip"
