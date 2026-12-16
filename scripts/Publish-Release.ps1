#requires -Version 7.2
param([switch]$Demo, [switch]$Publish, [string]$GitHubCli = 'gh')
. (Join-Path $PSScriptRoot 'Release-Common.ps1')
$projectDirectory = Split-Path $PSScriptRoot -Parent
Push-Location $projectDirectory
try {
    if (git status --porcelain) { throw 'Commit and push the reviewed source before making a release.' }
    $sourceCommit = git rev-parse HEAD
    & $GitHubCli auth status
    if ($LASTEXITCODE -ne 0) { throw 'Sign in through gh auth login --web --git-protocol https. Do not paste tokens into chat.' }
    & (Join-Path $PSScriptRoot 'Build-Release.ps1') -Demo:$Demo
    $version = (Get-StashdVersion) + $(if ($Demo) { '-demo' } else { '' })
    $output = Join-Path $projectDirectory "output\releases\v$version"
    $notes = Join-Path $projectDirectory $(if ($Demo) { 'docs\releases\demo-rc.md' } else { 'docs\releases\drive-rc.md' })
    if (git status --porcelain) { throw 'Source became dirty during packaging.' }
    if ((git rev-parse HEAD) -ne $sourceCommit) { throw 'HEAD changed during packaging.' }
    $remoteHead = & $GitHubCli api "repos/abhranilp1998/stasHD/commits/$sourceCommit" --jq '.sha'
    if ($LASTEXITCODE -ne 0 -or $remoteHead -ne $sourceCommit) { throw 'Push the reviewed source commit first.' }
    $checks = & $GitHubCli run list --repo abhranilp1998/stasHD --workflow checks.yml --commit $sourceCommit --json conclusion --jq '[.[] | select(.conclusion == "success")] | length'
    if ($LASTEXITCODE -ne 0 -or [int]$checks -lt 1) { throw 'A successful GitHub Actions check is required for this commit.' }
    $assets = @("Stashd-v$version.apk", 'SHA256SUMS.txt', 'release-certificate.pem', 'build-info.json', 'R8-mapping.txt', 'USER-GUIDE.md', 'PHONE-TEST-CHECKLIST.md')
    foreach ($asset in $assets) { if (!(Test-Path -LiteralPath (Join-Path $output $asset))) { throw "Missing release asset: $asset" } }
    $arguments = @('release','create',"v$version",'--repo','abhranilp1998/stasHD','--target',$sourceCommit,
        '--title',"Stashd $version",'--notes-file',$notes)
    if (!$Publish) { $arguments += '--draft' }
    if ($version.Contains('-')) { $arguments += '--prerelease' }
    $arguments += @($assets | ForEach-Object { Join-Path $output $_ })
    & $GitHubCli @arguments
    if ($LASTEXITCODE -ne 0) { throw 'GitHub release creation failed; the verified local APK is still available.' }
} finally { Pop-Location }
