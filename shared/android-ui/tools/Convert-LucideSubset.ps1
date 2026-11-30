# SPDX-License-Identifier: Apache-2.0
# Converts only the four checked-in official Lucide SVGs; no network access or runtime library.
$ErrorActionPreference = 'Stop'
$moduleRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$hostDrawables = [IO.Path]::GetFullPath((Join-Path $moduleRoot '..\..\apps\简应用\制作文件\app\src\main\res\drawable'))
$mapping = [ordered]@{home='house';bookmark='bookmark';tabs='panels-top-left';globe='globe'}
function N([double]$Value) { $Value.ToString('0.########', [Globalization.CultureInfo]::InvariantCulture) }
foreach ($key in $mapping.Keys) {
    $source = Join-Path $moduleRoot ('third-party\lucide-0.468.0\' + $mapping[$key] + '.svg')
    [xml]$svg = Get-Content -LiteralPath $source -Raw
    if ($svg.DocumentElement.GetAttribute('viewBox') -ne '0 0 24 24') { throw 'Unexpected SVG viewport' }
    $paths = foreach ($node in $svg.DocumentElement.ChildNodes) {
        if ($node.NodeType -ne [Xml.XmlNodeType]::Element) { continue }
        switch ($node.LocalName) {
            'path' { $node.GetAttribute('d') }
            'circle' {
                $x=[double]$node.GetAttribute('cx');$y=[double]$node.GetAttribute('cy');$r=[double]$node.GetAttribute('r')
                'M'+(N ($x-$r))+' '+(N $y)+'a'+(N $r)+' '+(N $r)+' 0 1 0 '+(N (2*$r))+' 0a'+(N $r)+' '+(N $r)+' 0 1 0 '+(N (-2*$r))+' 0Z'
            }
            'rect' {
                $x=[double]$node.GetAttribute('x');$y=[double]$node.GetAttribute('y')
                $w=[double]$node.GetAttribute('width');$h=[double]$node.GetAttribute('height');$r=[double]$node.GetAttribute('rx')
                'M'+(N ($x+$r))+' '+(N $y)+'H'+(N ($x+$w-$r))+'a'+(N $r)+' '+(N $r)+' 0 0 1 '+(N $r)+' '+(N $r)+
                'V'+(N ($y+$h-$r))+'a'+(N $r)+' '+(N $r)+' 0 0 1 '+(N (-$r))+' '+(N $r)+
                'H'+(N ($x+$r))+'a'+(N $r)+' '+(N $r)+' 0 0 1 '+(N (-$r))+' '+(N (-$r))+
                'V'+(N ($y+$r))+'a'+(N $r)+' '+(N $r)+' 0 0 1 '+(N $r)+' '+(N (-$r))+'Z'
            }
            default { throw ('Unsupported SVG primitive: ' + $node.LocalName) }
        }
    }
    $xml = @('<?xml version="1.0" encoding="utf-8"?>',
        '<!-- Lucide 0.468.0 '+$mapping[$key]+'; ISC. Geometry from checked-in official SVG; stroke normalized to baseline 1.8. -->',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">')
    foreach ($path in $paths) {
        $xml += '    <path android:pathData="'+$path+'" android:fillColor="@android:color/transparent" android:strokeColor="#334155" android:strokeWidth="1.8" android:strokeLineCap="round" android:strokeLineJoin="round" />'
    }
    $xml += '</vector>'
    [IO.File]::WriteAllLines((Join-Path $moduleRoot ('src\main\res\drawable\jian_ui_ic_'+$key+'.xml')), $xml, [Text.UTF8Encoding]::new($false))
    [IO.File]::WriteAllLines((Join-Path $hostDrawables ('ic_ui_'+$key+'.xml')), $xml, [Text.UTF8Encoding]::new($false))
}
'Converted 4 official SVG assets; geometry preserved, no new icon library.'
