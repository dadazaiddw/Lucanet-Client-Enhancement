[CmdletBinding()]
param([string]$JarName = 'client-enhancement.jar')
$ErrorActionPreference = 'Stop'
if ($JarName -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]*\.jar$') { throw 'JarName must be a simple .jar file name, without directories.' }
$agent = Join-Path (Join-Path $PSScriptRoot 'dist') $JarName
if (-not (Test-Path -LiteralPath $agent -PathType Leaf)) { throw 'Run build.ps1 before packaging.' }
$projectVersion = ([xml](Get-Content -LiteralPath (Join-Path $PSScriptRoot 'pom.xml') -Raw)).project.version
if ($projectVersion -notmatch '^\d+\.\d+\.\d+(?:\.\d+)?$') { throw 'Unsupported release version.' }
$guiVersion = [Diagnostics.FileVersionInfo]::GetVersionInfo((Join-Path $PSScriptRoot 'enhancement.exe')).ProductVersion
if ($guiVersion -ne $projectVersion) { throw "GUI version $guiVersion differs from project $projectVersion. Run build.ps1 before packaging." }
# 客户交付包只包含 GUI 的运行依赖。源码、说明和构建入口保留在源码仓库，审计和测试文件仅在本地维护。
# 此清单同时对应 GUI 更新器 VerifyAndExtract 检查的完整运行包结构。
$files = @(
    'enhancement.exe',
    'install.ps1',
    'resolve-lucanet-jdk.ps1',
    'tools/gui-core.ps1',
    'tools/gui-service.ps1'
)
$archive = Join-Path $PSScriptRoot 'dist\lucanet-client-enhancement.zip'
$packageDirectory = 'lucanet-client-enhancement/'
# 按交付白名单直接写 ZIP，不再生成一整份 release-* 源码/JAR 副本。
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$entries = @()
foreach ($file in $files) {
    $path = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot $file))
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing delivery file: $file" }
    $entries += [pscustomobject]@{Path=$path;Name=$file}
}
$entries += [pscustomobject]@{Path=$agent;Name='dist/client-enhancement.jar'}
$root = [IO.Path]::GetFullPath($PSScriptRoot).TrimEnd('\')
foreach ($entry in $entries) {
    $cursor = [IO.Path]::GetFullPath($entry.Path)
    if (-not $cursor.StartsWith($root + '\', [StringComparison]::OrdinalIgnoreCase)) { throw 'Delivery source escaped project.' }
    while ($cursor -ine $root) {
        if ((Get-Item -LiteralPath $cursor -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Linked delivery source is not supported: $cursor" }
        $cursor = Split-Path -Parent $cursor
    }
}
# 依赖和许可证随 JAR 交付，避免同版本残缺构建通过打包检查。
$agentArchive = [IO.Compression.ZipFile]::OpenRead($agent)
try {
    $licenseEntry = $agentArchive.GetEntry('META-INF/ASM-LICENSE.txt')
    if ($null -eq $licenseEntry -or $licenseEntry.Length -eq 0) { throw 'Agent JAR must include META-INF/ASM-LICENSE.txt.' }
    $manifestEntry = $agentArchive.GetEntry('META-INF/MANIFEST.MF')
    if ($null -eq $manifestEntry -or $manifestEntry.Length -gt 65536) { throw 'Agent JAR must include a valid manifest.' }
    $reader = [IO.StreamReader]::new($manifestEntry.Open())
    try { $manifestText = $reader.ReadToEnd() } finally { $reader.Dispose() }
    $mainManifest = (($manifestText -replace '\r?\n ', '') -split '\r?\n\r?\n', 2)[0]
    $versionEntries = [regex]::Matches($mainManifest, '(?im)^Implementation-Version: ([^\r\n]+)\r?$')
    if ($versionEntries.Count -ne 1 -or $versionEntries[0].Groups[1].Value -ne $projectVersion) {
        throw "Agent JAR version differs from GUI/project $projectVersion. Run build.ps1 before packaging."
    }
    if ($mainManifest -notmatch '(?im)^Premain-Class: cn\.lucanet\.enhancement\.exit\.ExitAgent\r?$') { throw 'Agent JAR entry point is invalid.' }
    foreach ($resource in @('META-INF/JNA-LICENSE.txt', 'META-INF/IDEA-ICONS-LICENSE.txt', 'META-INF/IDEA-ICONS-NOTICE.txt',
            'com/sun/jna/win32-x86/jnidispatch.dll', 'com/sun/jna/win32-x86-64/jnidispatch.dll', 'com/sun/jna/win32-aarch64/jnidispatch.dll')) {
        $entry = $agentArchive.GetEntry($resource)
        if ($null -eq $entry -or $entry.Length -eq 0) { throw "Agent JAR is missing runtime resource: $resource" }
    }
    foreach ($className in @('cn/lucanet/enhancement/exit/ExitAgent.class', 'cn/lucanet/enhancement/exit/RuntimeModule.class',
            'cn/lucanet/enhancement/internal/asm/ClassReader.class', 'cn/lucanet/enhancement/exit/WindowsJavaCompletionHook.class', 'com/sun/jna/Native.class')) {
        $classEntry = $agentArchive.GetEntry($className)
        if ($null -eq $classEntry -or $classEntry.Length -lt 4) { throw "Agent JAR is missing runtime class: $className" }
        $classStream = $classEntry.Open()
        try {
            if ($classStream.ReadByte() -ne 202 -or $classStream.ReadByte() -ne 254 -or $classStream.ReadByte() -ne 186 -or $classStream.ReadByte() -ne 190) { throw "Invalid runtime class: $className" }
        } finally { $classStream.Dispose() }
    }
} finally { $agentArchive.Dispose() }
function Write-RuntimeArchive([string]$Destination) {
    $temporary = $Destination + '.' + [Guid]::NewGuid().ToString('N') + '.tmp'
    try {
        $zip = [IO.Compression.ZipFile]::Open($temporary, [IO.Compression.ZipArchiveMode]::Create)
        try {
            foreach ($entry in $entries) {
                [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $entry.Path, ($packageDirectory + $entry.Name), [IO.Compression.CompressionLevel]::Optimal) | Out-Null
            }
        } finally { $zip.Dispose() }
        Move-Item -LiteralPath $temporary -Destination $Destination -Force
    } finally {
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
    }
}
$versionedArchive = Join-Path $PSScriptRoot ('dist\lucanet-client-enhancement-v' + $projectVersion + '.zip')
Write-RuntimeArchive $archive
Write-RuntimeArchive $versionedArchive
# 使用 .NET 生成校验值，兼容 Windows PowerShell 5.1 的模块加载环境。
$checksumLines = foreach ($file in @($agent, (Join-Path $PSScriptRoot 'enhancement.exe'), $archive, $versionedArchive)) {
    $stream = [IO.File]::OpenRead($file)
    $sha256 = [Security.Cryptography.SHA256]::Create()
    try {
        $relative = if ($file -eq (Join-Path $PSScriptRoot 'enhancement.exe')) { '../enhancement.exe' } else { [IO.Path]::GetFileName($file) }
        [BitConverter]::ToString($sha256.ComputeHash($stream)).Replace('-', '') + '  ' + $relative
    } finally {
        $sha256.Dispose()
        $stream.Dispose()
    }
}
$checksumLines | Set-Content -LiteralPath (Join-Path $PSScriptRoot 'dist\SHA256SUMS.txt') -Encoding ascii
Write-Host "Packaged: $archive"
Write-Host 'Runtime package: 6 files inside lucanet-client-enhancement/. Extract all files and open lucanet-client-enhancement/enhancement.exe.'
Write-Host "GitHub Release asset: $versionedArchive (6 runtime files inside lucanet-client-enhancement/)."
