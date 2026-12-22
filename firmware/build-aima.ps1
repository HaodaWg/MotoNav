param([string]$CliPath='arduino-cli',[string]$ConfigFile='',
      [ValidateRange(1,32)][int]$Jobs=4)
$ErrorActionPreference='Stop'
$taskRoot=$PSScriptRoot
$repoRoot=Split-Path $taskRoot -Parent
$libs=Join-Path $taskRoot 'libraries'
$taskBuild=Join-Path $repoRoot '.build/175'
$taskSketch=Join-Path $taskBuild 'MotoNav'
$taskOutput=Join-Path $taskBuild 'output'
New-Item -ItemType Directory -Force $taskSketch,$taskOutput | Out-Null
Get-ChildItem -LiteralPath (Join-Path $taskRoot 'boards/175/MotoNav') -File | Where-Object Extension -in '.ino','.h' | Copy-Item -Destination $taskSketch -Force
$taskArgs=@()
if($ConfigFile){$taskArgs+=@('--config-file',$ConfigFile)}
$taskArgs+=@('compile','--jobs',"$Jobs",'--libraries',$libs,
    '--build-path',(Join-Path $taskBuild 'build'),
    '--fqbn','esp32:esp32:esp32s3:FlashSize=16M,PartitionScheme=app3M_fat9M_16MB,PSRAM=opi,CDCOnBoot=cdc',
    '--output-dir',$taskOutput,$taskSketch)
& $CliPath @taskArgs
if($LASTEXITCODE -ne 0){throw "Arduino build failed ($LASTEXITCODE)"}
$taskDest=Join-Path $repoRoot 'dist/175/panel0'
New-Item -ItemType Directory -Force $taskDest | Out-Null
$taskName='MotoNav-Aima_1.75_v7.8.14-qweather_panel0'
$taskApp=[IO.File]::ReadAllBytes((Join-Path $taskOutput 'MotoNav.ino.bin'))
$taskMerged=[IO.File]::ReadAllBytes((Join-Path $taskOutput 'MotoNav.ino.merged.bin'))
$taskLength=0x10000+$taskApp.Length
if($taskMerged.Length -lt $taskLength){throw 'Merged image is shorter than the application image.'}
$taskSegment=[byte[]]::new($taskApp.Length)
[Array]::Copy($taskMerged,0x10000,$taskSegment,0,$taskApp.Length)
[IO.File]::WriteAllBytes((Join-Path $taskDest "${taskName}_app_0x10000.bin"),$taskApp)
[IO.File]::WriteAllBytes((Join-Path $taskDest "${taskName}_full_0x0.bin"),$taskMerged[0..($taskLength-1)])
Get-ChildItem -LiteralPath $taskDest -File | Get-FileHash -Algorithm SHA256 | Format-Table -AutoSize
