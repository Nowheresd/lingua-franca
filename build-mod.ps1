$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
Set-Location $PSScriptRoot

# 游戏目录（改了安装位置就改这里）
$MC = "D:\klpqdq\.minecraft"
$JDK = "C:\Program Files\Zulu\zulu-26\bin"

$CP = @(
  "$MC\versions\26.3\26.3.jar",
  "libs\fabric-stubs.jar",
  "$MC\libraries\net\fabricmc\fabric-loader\0.20.1\fabric-loader-0.20.1.jar",
  "$MC\libraries\net\fabricmc\sponge-mixin\0.17.5+mixin.0.8.7\sponge-mixin-0.17.5+mixin.0.8.7.jar",
  "$MC\libraries\com\google\code\gson\gson\2.14.0\gson-2.14.0.jar",
  "$MC\libraries\org\slf4j\slf4j-api\2.0.17\slf4j-api-2.0.17.jar",
  "$MC\libraries\com\mojang\brigadier\1.3.11\brigadier-1.3.11.jar",
  "$MC\libraries\com\mojang\authlib\10.0.77\authlib-10.0.77.jar",
  "$MC\libraries\com\mojang\datafixerupper\10.0.21\datafixerupper-10.0.21.jar",
  "$MC\libraries\org\jspecify\jspecify\1.0.0\jspecify-1.0.0.jar",
  "$MC\libraries\it\unimi\dsi\fastutil\8.5.18\fastutil-8.5.18.jar",
  "$MC\libraries\org\joml\joml\1.10.9\joml-1.10.9.jar"
) -join ";"

$src = "lingua-franca\src"
$res = "lingua-franca\resources"
$out = "lingua-franca\build\classes"
$ver = "0.0.2-beta"
Remove-Item -Recurse -Force "lingua-franca\build" -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $out | Out-Null

Copy-Item -Recurse -Force "$res\*" $out
New-Item -ItemType Directory -Force "$out\assets\lingua-franca" | Out-Null
Copy-Item -Force "data\vanilla-zh.tsv" "$out\assets\lingua-franca\vanilla-zh.tsv"
Copy-Item -Force "data\server-zh.tsv" "$out\assets\lingua-franca\server-zh.tsv"
Copy-Item -Force "data\orqol-zh.tsv" "$out\assets\lingua-franca\orqol-zh.tsv"
New-Item -ItemType Directory -Force "$out\assets\lingua-franca\servers" | Out-Null
if (Test-Path "data\servers") { Copy-Item -Force "data\servers\*.tsv" "$out\assets\lingua-franca\servers\" }

$files = Get-ChildItem -Recurse $src -Filter *.java | ForEach-Object { $_.FullName }
& "$JDK\javac.exe" -encoding UTF-8 --release 25 -nowarn -proc:none -cp $CP -d $out @files
if ($LASTEXITCODE -ne 0) { Write-Output "COMPILE FAILED"; exit 1 }

& "$JDK\jar.exe" --create --file "lingua-franca\build\lingua-franca-$ver.jar" -C $out .
Copy-Item -Force "lingua-franca\build\lingua-franca-$ver.jar" "dist\lingua-franca-$ver.jar"
Write-Output ("JAR OK " + (Get-Item "dist\lingua-franca-$ver.jar").Length)
