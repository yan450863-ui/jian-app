# SPDX-License-Identifier: Apache-2.0
# Checks real Java/XML tokens and supported text/boundary combinations; no UI or device access.
$ErrorActionPreference = 'Stop'
$moduleRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$source = Get-Content -LiteralPath (Join-Path $moduleRoot 'src\main\java\cn\jianui\JianUi.java') -Raw
$colors = @{}
foreach ($m in [regex]::Matches($source, 'public static final int (\w+) = 0x([0-9a-f]{8});')) {
    $colors[$m.Groups[1].Value] = [Convert]::ToUInt32($m.Groups[2].Value, 16)
}
[xml]$resources = Get-Content -LiteralPath (Join-Path $moduleRoot 'src\main\res\values\colors.xml') -Raw
foreach ($item in $resources.resources.color) {
    if ($item.InnerText.StartsWith('#')) {
        $key = $item.name.Replace('jian_ui_color_', '').ToUpperInvariant()
        if (!$colors.ContainsKey($key) -or $colors[$key] -ne [Convert]::ToUInt32($item.InnerText.Substring(1),16)) {
            throw ('Java/XML token mismatch: ' + $key)
        }
    }
}
if ($colors.SCRIM -ne [Convert]::ToUInt32('52000000',16)) { throw 'Android ARGB scrim mismatch' }
function Luminance([uint32]$Color) {
    $rgb = @()
    foreach ($shift in @(16,8,0)) {
        $v = (($Color -shr $shift) -band 255) / 255.0
        $rgb += $(if ($v -le 0.04045) { $v / 12.92 } else { [Math]::Pow(($v + 0.055) / 1.055,2.4) })
    }
    0.2126*$rgb[0] + 0.7152*$rgb[1] + 0.0722*$rgb[2]
}
function Composite([uint32]$Overlay, [uint32]$Background) {
    $a = (($Overlay -shr 24) -band 255)/255.0
    [uint32]$result = [Convert]::ToUInt32('ff000000',16)
    foreach ($shift in @(16,8,0)) {
        [uint32]$channel = [Math]::Round((($Overlay -shr $shift) -band 255)*$a + (($Background -shr $shift) -band 255)*(1-$a))
        $result = $result -bor ($channel -shl $shift)
    }
    $result
}
$pairs = @(
    @('primary/default','ON_BRAND_STRONG','BRAND_STRONG',4.5),
    @('primary/pressed','ON_BRAND_STRONG','PRIMARY_PRESSED',4.5),
    @('text/background','TEXT_PRIMARY','BACKGROUND',4.5),
    @('secondary/surface','TEXT_SECONDARY','SURFACE',4.5),
    @('secondary/group','TEXT_SECONDARY','SURFACE_GROUP',4.5),
    @('secondary/container','TEXT_SECONDARY','BRAND_CONTAINER',4.5),
    @('selected/container','ON_BRAND_CONTAINER','BRAND_CONTAINER',4.5),
    @('pressed/text','ON_BRAND_CONTAINER','PRESSED',4.5),
    @('success/badge','SUCCESS','SUCCESS_CONTAINER',4.5),
    @('warning/badge','WARNING','WARNING_CONTAINER',4.5),
    @('error/badge','ERROR','ERROR_CONTAINER',4.5),
    @('input/surface','OUTLINE_INTERACTIVE','SURFACE',3.0),
    @('input/group','OUTLINE_INTERACTIVE','SURFACE_GROUP',3.0),
    @('icon/surface','ICON_DEFAULT','SURFACE',3.0)
)
$rows = [Collections.Generic.List[object]]::new()
foreach ($pair in $pairs) {
    $fg = $colors[$pair[1]]; $bg = $colors[$pair[2]]
    $a = Luminance $fg; $b = Luminance $bg
    $ratio = ([Math]::Max($a,$b)+0.05)/([Math]::Min($a,$b)+0.05)
    $rows.Add([pscustomobject]@{Pair=$pair[0];Foreground=('{0:X8}'-f $fg);Background=('{0:X8}'-f $bg);Ratio=[Math]::Round($ratio,3);Minimum=$pair[3];Pass=$ratio -ge $pair[3]})
}
foreach ($pair in @(@('primary/ripple','ON_BRAND_STRONG','PRIMARY_PRESSED','PRIMARY_RIPPLE'),
                     @('selected-primary/ripple','ON_BRAND_CONTAINER','PRESSED','RIPPLE'),
                     @('secondary/ripple','ON_BRAND_CONTAINER','PRESSED','RIPPLE'))) {
    $fg=$colors[$pair[1]]; $bg=Composite $colors[$pair[3]] $colors[$pair[2]]
    $a=Luminance $fg; $b=Luminance $bg; $ratio=([Math]::Max($a,$b)+0.05)/([Math]::Min($a,$b)+0.05)
    $rows.Add([pscustomobject]@{Pair=$pair[0];Foreground=('{0:X8}'-f $fg);Background=('{0:X8}'-f $bg);Ratio=[Math]::Round($ratio,3);Minimum=4.5;Pass=$ratio -ge 4.5})
}
$output = Join-Path $moduleRoot 'work\blue-ui-verification'
New-Item -ItemType Directory -Path $output -Force | Out-Null
$rows.ToArray() | Export-Csv -LiteralPath (Join-Path $output 'contrast.csv') -NoTypeInformation -Encoding utf8
$rows.ToArray() | Format-Table -AutoSize
if (@($rows.ToArray() | Where-Object { !$_.Pass }).Count) { throw 'Contrast failure' }
'PASS: Java/XML tokens, Android ARGB scrim, normal/selected/pressed colors and simple ripple composites. Disabled/decorative colors are not approved as normal text.'
