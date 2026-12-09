# Repeated dictation on an isolated COPY of a large history (MW-129 acceptance).
# Build with --features custom-protocol,latency-probe. Root must be a copied
# profile (State/settings.json, Data, Models); never a live profile. Sample is
# an explicitly selected public PCM16 fixture. Writes result.json with each
# dictation's stop-to-paste from the copy's latency.json.
param(
 [Parameter(Mandatory=$true)][string]$Executable,
 [Parameter(Mandatory=$true)][string]$Root,
 [Parameter(Mandatory=$true)][string]$Sample,
 [Parameter(Mandatory=$true)][string]$OutputDirectory,
 [ValidateRange(2,50)][int]$Dictations=20,
 [ValidateRange(1,86400)][int]$TimeoutSeconds=3600
)
$ErrorActionPreference='Stop'
if(Test-Path $OutputDirectory){throw 'Use a fresh output directory'}
if(-not (Test-Path (Join-Path $Root 'Data/jobs')) -or -not (Test-Path (Join-Path $Root 'State/settings.json'))){throw 'Root must be a copied profile with history'}
if($Root -like "*com.tricktic.dictate*"){throw 'Never run against the live profile'}
New-Item -ItemType Directory $OutputDirectory | Out-Null
$started=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$before=@{}; Get-ChildItem (Join-Path $Root 'Data/jobs') -Filter '*.json' | ForEach-Object { $before[$_.Name]=$true }
Add-Type -AssemblyName System.Windows.Forms
Add-Type @'
using System;using System.Runtime.InteropServices;
public static class WriterHistoryReplayFocus {
 [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr window);
}
'@
$form=New-Object Windows.Forms.Form
$form.Text='Writer large-history dictation acceptance';$form.Width=700;$form.Height=300
$field=New-Object Windows.Forms.TextBox
$field.Multiline=$true;$field.Dock='Fill';$form.Controls.Add($field)
$script:child=$null;$script:failed=$false;$script:failure=$null
$form.Add_Shown({
 try {
  $field.Focus() | Out-Null
  [WriterHistoryReplayFocus]::SetForegroundWindow($form.Handle) | Out-Null
  [IO.File]::WriteAllText((Join-Path $Root 'fixture-target.json'),("["+$form.Handle.ToInt64()+","+$PID+"]"))
  $info=New-Object Diagnostics.ProcessStartInfo
  $info.FileName=$Executable;$info.Arguments='--dictation-probe "'+$Root+'" "'+$Sample+'" '+$Dictations
  $info.UseShellExecute=$false;$info.CreateNoWindow=$true
  $script:child=New-Object Diagnostics.Process;$script:child.StartInfo=$info
  $script:watch=[Diagnostics.Stopwatch]::StartNew();$script:child.Start() | Out-Null
 } catch {$script:failed=$true;$script:failure=$_.Exception.Message;$form.Close()}
})
$timer=New-Object Windows.Forms.Timer;$timer.Interval=100
$timer.Add_Tick({
 if($null -eq $script:child){return}
 if(-not $script:child.HasExited){
  if($script:watch.Elapsed.TotalSeconds -gt $TimeoutSeconds){$script:child.Kill();$script:failed=$true;$script:failure='deadline';$form.Close()}
  return
 }
 $form.Close()
})
$timer.Start()
try {[Windows.Forms.Application]::Run($form)} finally {
 $timer.Stop()
 if($null -ne $script:child -and -not $script:child.HasExited){$script:child.Kill();$script:failed=$true}
}
$probe=$null; if(Test-Path (Join-Path $Root 'probe.json')){$probe=Get-Content -Raw (Join-Path $Root 'probe.json') | ConvertFrom-Json}
$newJobs=@(Get-ChildItem (Join-Path $Root 'Data/jobs') -Filter '*.json' | Where-Object { -not $before.ContainsKey($_.Name) })
$ids=@{}; foreach($j in $newJobs){ $job=Get-Content -Raw -Encoding UTF8 $j.FullName | ConvertFrom-Json; $ids[$job.request.recording_id]=$job.status.state }
$latency=Get-Content -Raw (Join-Path $Root 'Data/latency.json') | ConvertFrom-Json
$records=@($latency.records | Where-Object { $ids.ContainsKey($_.recording_id) } | ForEach-Object {
 @{recording_id=$_.recording_id;outcome=$_.outcome;stop_to_insertion_ms=$_.stages_ms.stop_to_insertion;import_budget_wait_ms=$_.stages_ms.import_budget_wait;native_import_ms=$_.stages_ms.native_import}
})
$failuresPath=Join-Path $Root 'State/dictation-failures.json'
$failures=@(); if(Test-Path $failuresPath){$failures=@((Get-Content -Raw $failuresPath | ConvertFrom-Json).failures | Where-Object { $_.at_ms -ge $started })}
$exitCode=$null; if($null -ne $script:child){$exitCode=$script:child.ExitCode}
$result=@{exit_code=$exitCode;probe=$probe;dictations=$Dictations;new_jobs=$newJobs.Count;job_states=$ids;records=$records;failures_recorded=$failures.Count;failures=$failures;field_characters=$field.Text.Length;runner_failure=$script:failure}
$result | ConvertTo-Json -Depth 8 | Set-Content -Encoding UTF8 (Join-Path $OutputDirectory 'result.json')
$times=@($records | ForEach-Object { $_.stop_to_insertion_ms } | Where-Object { $null -ne $_ } | Sort-Object)
@{exit_code=$exitCode;new_jobs=$newJobs.Count;measured=$times.Count;failures=$failures.Count;stop_to_insertion_ms=$times} | ConvertTo-Json -Compress
if($script:failed -or $exitCode -ne 0){throw "Large-history acceptance failed: $script:failure"}
