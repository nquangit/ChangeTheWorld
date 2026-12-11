# P0 spike runner: builds the spike jar, starts Burp headless (Community mode, Enter at the
# license prompt) with the spike extension, runs the harness, stops Burp.
# Usage: pwsh spike/p0/run-spike.ps1 -Out <dir>   (Burp must not already listen on 8080)
param(
  [string]$Out = "$env:TEMP\ctw-spike",
  [string]$Burp = "$env:LOCALAPPDATA\Programs\BurpSuitePro",
  [string]$Jdk = "C:\Program Files\Java\jdk-21",
  [string]$Mvn = "mvn"
)
$ErrorActionPreference = "Stop"
$here = $PSScriptRoot
New-Item -ItemType Directory -Force "$Out\out" | Out-Null
$env:JAVA_HOME = $Jdk
& $Mvn -q -o -f "$here\pom.xml" package
$jar = "$here\target\ctw-spike.jar"
"`n`n`n" | Set-Content "$Out\stdin.txt"

function Start-Burp {
  Remove-Item "$Out\out\ready.json" -ErrorAction SilentlyContinue
  $a = @("-Djava.awt.headless=true", "-Dctw.spike.dir=$Out\out", "-cp", "`"$Burp\burpsuite.jar;$jar`"", "burp.StartBurp",
    "--developer-extension-class-name=ctwspike.SpikeExtension", "--disable-auto-update", "--disable-extensions")
  $p = Start-Process -FilePath "$Burp\jre\bin\java.exe" -ArgumentList $a -RedirectStandardInput "$Out\stdin.txt" `
    -RedirectStandardOutput "$Out\burp-out.txt" -RedirectStandardError "$Out\burp-err.txt" -PassThru -WindowStyle Hidden
  for ($i = 0; $i -lt 90 -and -not (Test-Path "$Out\out\ready.json"); $i++) { Start-Sleep 2 }
  if (-not (Test-Path "$Out\out\ready.json")) { Stop-Process -Id $p.Id -Force; throw "Burp did not start" }
  Start-Sleep 3
  return $p
}

$p = Start-Burp
try {
  & "$Jdk\bin\java.exe" -cp $jar ctwspike.Harness main "$Out\out" 8080
} finally {
  Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
}
Write-Output "Results: $Out\out\harness-main.jsonl and $Out\out\spike-log.jsonl"
