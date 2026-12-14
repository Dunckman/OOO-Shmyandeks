#requires -Version 7.0
[CmdletBinding()]
param(
    [string]$EvidenceDirectory,
    [string]$AppImage
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$s12Root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$s12Started = [DateTime]::UtcNow.ToString('o')
$s12RunId = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmss').ToLowerInvariant() + '-' + [Guid]::NewGuid().ToString('N').Substring(0, 6)
$s12Project = 'staff-s12-' + $s12RunId
if (!$EvidenceDirectory) { $EvidenceDirectory = Join-Path $s12Root "docs/evidence/s12/$s12RunId" }
$s12Output = [IO.Path]::GetFullPath($EvidenceDirectory)
if (Test-Path -LiteralPath $s12Output) { throw 'Evidence directory already exists; choose a fresh directory.' }
New-Item -ItemType Directory -Path $s12Output | Out-Null
$s12Commit = (& git -C $s12Root rev-parse HEAD).Trim()
if ($LASTEXITCODE) { throw 'Cannot identify source commit' }
$s12Status = @(& git -C $s12Root status --porcelain=v1 --untracked-files=normal)
$s12Compose = @('compose', '--project-name', $s12Project, '--project-directory', $PSScriptRoot, '-f', (Join-Path $PSScriptRoot 'compose.yaml'))
$s12Steps = [Collections.Generic.List[object]]::new()
$s12Info = [ordered]@{
    startedUtc = $s12Started; completed = $false; gitCommit = $s12Commit; gitStatusBefore = $s12Status
    project = $s12Project; target = 'http://app:8080'
    stand = 'fresh isolated internal network and disposable PostgreSQL volume; no host ports published'
    mode = 'ZAP safe mode; controlled HTTP requests and passive analysis; no active scan, spider or fuzzing'
    sourceImageProvided = [bool]$AppImage
}
$s12EnvNames = @('S12_DB_PASSWORD', 'S12_ACCOUNT_PASSWORD', 'S12_ZAP_API_KEY', 'S12_APP_IMAGE', 'S12_SEED_IMAGE', 'S12_OUTPUT')
$s12OldEnv = @{}
foreach ($s12Name in $s12EnvNames) { $s12OldEnv[$s12Name] = [Environment]::GetEnvironmentVariable($s12Name, 'Process') }
$env:S12_DB_PASSWORD = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
$env:S12_ACCOUNT_PASSWORD = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
$env:S12_ZAP_API_KEY = [Guid]::NewGuid().ToString('N')
$env:S12_APP_IMAGE = if ($AppImage) { $AppImage } else { "staff-s12:$($s12Commit.Substring(0, 12))-$s12RunId" }
$env:S12_SEED_IMAGE = "staff-s12-seed:$($s12Commit.Substring(0, 12))-$s12RunId"
$env:S12_OUTPUT = $s12Output.Replace('\', '/')

function Invoke-S12Docker([string]$Step, [string[]]$DockerArguments, [switch]$AllowFailure) {
    $s12StepStarted = [DateTime]::UtcNow.ToString('o')
    & docker @DockerArguments 2>&1 | ForEach-Object { "$_" } | Tee-Object -FilePath (Join-Path $s12Output "$Step.txt") | Write-Host
    $s12Code = $LASTEXITCODE
    $script:s12Steps.Add([ordered]@{ step = $Step; arguments = $DockerArguments; startedUtc = $s12StepStarted; exitCode = $s12Code })
    if ($s12Code -ne 0 -and !$AllowFailure) { throw "Docker step $Step failed ($s12Code). See its transcript." }
    return $s12Code
}

try {
    $s12Info.dockerVersion = (& docker version --format '{{json .}}' | ConvertFrom-Json)
    if ($LASTEXITCODE) { throw 'Docker is unavailable' }
    $s12Info.composeVersion = (& docker compose version --short)
    if ($AppImage) {
        $s12ExpectedImage = (& docker image inspect $AppImage --format '{{.Id}}')
        if ($LASTEXITCODE -or !$s12ExpectedImage) { throw 'The supplied application image must exist locally; no substitute will be built.' }
        $s12Info.requestedImageId = $s12ExpectedImage.Trim()
    }
    $s12Files = @(
        Get-ChildItem -LiteralPath (Join-Path $s12Root 'staff/src/main') -Recurse -File
        Get-ChildItem -LiteralPath (Join-Path $s12Root 'staff/.mvn') -Recurse -File
        Get-ChildItem -LiteralPath (Join-Path $s12Root 'staff/scripts') -File
        Get-Item -LiteralPath (Join-Path $s12Root 'staff/pom.xml'), (Join-Path $s12Root 'staff/Dockerfile'), (Join-Path $s12Root 'staff/mvnw')
        Get-ChildItem -LiteralPath $PSScriptRoot -File
    )
    $s12Manifest = @($s12Files | Sort-Object FullName -Unique | ForEach-Object {
        [ordered]@{ path = [IO.Path]::GetRelativePath($s12Root, $_.FullName).Replace('\', '/'); sha256 = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant() }
    })
    $s12Manifest | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath (Join-Path $s12Output 'source-manifest.json') -Encoding utf8
    $s12BuildServices = if ($AppImage) { @('seed') } else { @('app', 'seed') }
    $null = Invoke-S12Docker 'build' ($s12Compose + @('build') + $s12BuildServices)
    $null = Invoke-S12Docker 'start' ($s12Compose + @('up', '-d', '--wait', '--no-build', 'app'))
    $null = Invoke-S12Docker 'seed' ($s12Compose + @('run', '--rm', '--no-deps', 'seed'))
    $null = Invoke-S12Docker 'start-zap' ($s12Compose + @('up', '-d', '--quiet-pull', 'zap'))
    $s12Containers = @{}
    foreach ($s12Service in @('app', 'db', 'zap')) {
        $s12Container = (& docker @s12Compose ps -q $s12Service).Trim()
        if ($LASTEXITCODE -or !$s12Container) { throw "Missing $s12Service container" }
        $s12Inspected = @(& docker inspect $s12Container | ConvertFrom-Json)[0]
        $s12ImageMeta = @(& docker image inspect $s12Inspected.Image | ConvertFrom-Json)[0]
        $s12Containers[$s12Service] = [ordered]@{
            imageReference = $s12Inspected.Config.Image; imageId = $s12Inspected.Image
            repoDigests = $s12ImageMeta.RepoDigests; platform = "$($s12ImageMeta.Os)/$($s12ImageMeta.Architecture)"
            ports = $s12Inspected.NetworkSettings.Ports; hostPortBindings = $s12Inspected.HostConfig.PortBindings
        }
    }
    $s12Info.containers = $s12Containers
    if ($AppImage -and $s12Containers.app.imageId -ne $s12Info.requestedImageId) { throw 'Running image differs from the requested image' }
    $s12NetworkId = (& docker network ls --filter "label=com.docker.compose.project=$s12Project" --format '{{.ID}}').Trim()
    $s12Network = @(& docker network inspect $s12NetworkId | ConvertFrom-Json)[0]
    $s12Info.network = [ordered]@{ name = $s12Network.Name; internal = $s12Network.Internal }
    if (!$s12Network.Internal) { throw 'S12 network is not internal' }
    $null = Invoke-S12Docker 'driver' ($s12Compose + @('run', '--rm', '--no-deps', 'driver'))
    $null = Invoke-S12Docker 'browser' ($s12Compose + @('run', '--rm', '--no-deps', 'browser'))
    $null = Invoke-S12Docker 'confirm-swagger-headers' ($s12Compose + @('exec', '-T', 'app', 'curl', '--fail', '--silent', '--show-error', '--dump-header', '-', '--output', '/dev/null', 'http://127.0.0.1:8080/swagger-ui/index.html'))
    $s12Result = Get-Content -Raw -LiteralPath (Join-Path $s12Output 'result.json') | ConvertFrom-Json
    if (!$s12Result.completed -or $s12Result.exitCode -ne 0) { throw 'DAST driver did not complete' }
    $s12Info.sourceUnchangedAtEnd = $true
    foreach ($s12Entry in $s12Manifest) {
        if ((Get-FileHash -LiteralPath (Join-Path $s12Root $s12Entry.path) -Algorithm SHA256).Hash.ToLowerInvariant() -ne $s12Entry.sha256) {
            $s12Info.sourceUnchangedAtEnd = $false
            throw "Source changed during the run: $($s12Entry.path)"
        }
    }
    $s12Info.completed = $true
} catch {
    $s12Info.error = $_.Exception.Message
    Write-Host "S12 incomplete: $($s12Info.error)"
    $s12Diagnostic = (& docker @s12Compose logs --no-color --tail 100 app zap db 2>&1 | Out-String)
    foreach ($s12Secret in @($env:S12_ACCOUNT_PASSWORD, $env:S12_DB_PASSWORD, $env:S12_ZAP_API_KEY)) {
        $s12Diagnostic = $s12Diagnostic.Replace($s12Secret, '<redacted>')
    }
    $s12Diagnostic | Set-Content -LiteralPath (Join-Path $s12Output 'failure-diagnostics.txt') -Encoding utf8
} finally {
    try {
        $s12CleanupCode = Invoke-S12Docker 'cleanup' ($s12Compose + @('down', '--volumes', '--timeout', '10')) -AllowFailure
        if ($s12CleanupCode -ne 0) {
            $s12Info.cleanupError = "Docker cleanup failed ($s12CleanupCode)"
            $s12Info.completed = $false
        }
    }
    catch { $s12Info.cleanupError = $_.Exception.Message; $s12Info.completed = $false }
    $s12Info.finishedUtc = [DateTime]::UtcNow.ToString('o')
    $s12Info.steps = $s12Steps
    $s12Info | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath (Join-Path $s12Output 'run-info.json') -Encoding utf8
    $s12Hashes = @{}
    Get-ChildItem -LiteralPath $s12Output -File | Where-Object Name -ne 'sha256.json' | ForEach-Object {
        $s12Hashes[$_.Name] = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    }
    $s12Hashes | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $s12Output 'sha256.json') -Encoding utf8
    foreach ($s12Name in $s12EnvNames) { [Environment]::SetEnvironmentVariable($s12Name, $s12OldEnv[$s12Name], 'Process') }
}
Write-Host "Evidence: $s12Output"
if (!$s12Info.completed) { throw 'S12 did not complete. Preserve the evidence and fix the reported cause.' }
