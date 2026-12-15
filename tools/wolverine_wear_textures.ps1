
# Rebuild the battle-wear PNG variants from the five intact 128 x 128 classic-scale maps.
# Run from the repository root in PowerShell. Geometry and intact textures are not changed.
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Drawing
$m=@'
{"one":[[8,8,"..e..","...e.","....."],[40,8,"......","e.....","e....."],[16,8,".e....","..re..",".....e"],[20,23,".e......","..re....","...r....",".....e..","......e."],[49,33,".....e","....re","...r..","..e..."],[32,21,".......e",".....re.","....r...","...e....","........"],[44,28,"..r.","...e",".e.."],[36,60,"..r","...","e.."],[48,28,"e...","re..",".r.."],[39,60,"e...","re..",".r.."],[4,28,".r..","e...","...e","..r."],[12,28,"e...","r...","....","..e."],[20,44,"..r.","...e","e..."]],"two":[[4,21,"....",".e..","..r.","..e.","....","e...","...."],[12,21,"...e","..r.","....","....","e...",".e..","...."],[20,29,"e......e","..r.....",".e.....e"],[43,41,"e...","....","...e"]],"cracks1":[[20,24,".....rd.","....rd..","...rda..","....ea.."],[49,33,"....rr","...rd.","..rd..",".re..."],[32,23,"........",".er.....","..rdr...","...rde..","....r..."],[44,27,"r...","dr..",".de.","..ra"],[36,59,"r..","dr.",".de","..a"],[8,8,".re.....","..r....."],[40,8,"...e....",".ar.....","..e....."],[4,29,"..da",".re.","er.."]],"cracks2":[[4,22,"....",".dr.","..da","..re",".r.."],[12,22,"e...","dr..",".dr.","..e.","...."],[20,29,"...e....","....rd..",".....e.."]],"tearing1":[[20,25,"....rrea","...rdda.","..rdxxa.","...axea."],[49,33,"...dea","..dxxa",".rdxa.","..aa.."],[32,25,"..rd....","...dxa..","....rxa.",".....re."],[44,27,"ea..","dxa.","rde.","..r."],[36,59,"ea.","dxa","rde","..r"],[4,30,".xda","..ea"]],"tearing2":[[4,23,"...a",".rda",".dxa","..xa","..ea"],[12,24,"a...","dxa.",".rd.","..r."],[20,30,"....d...",".ar..era"]]}
'@ | ConvertFrom-Json -AsHashtable
$dir='src/main/resources/assets/xgeneration/textures/armor/wolverine'
function Blend($p,$a,$r,$g,$b){
  [Drawing.Color]::FromArgb($p.A,
       [Math]::Round($p.R*(1-$a)+$r*$a),[Math]::Round($p.G*(1-$a)+$g*$a),[Math]::Round($p.B*(1-$a)+$b*$a))
}
function Stamp($img,$sheet,$data){
 foreach($glyph in $data) {
   for($j=2;$j -lt $glyph.Count;$j++){
    $str=[string]$glyph[$j]
    for($i=0;$i -lt $str.Length;$i++){
     $mark=[string]$str[$i];if($mark -eq '.'){continue}
     $x=2*($glyph[0]+$i);$y=2*($glyph[1]+$j-2)
     for($b=0;$b -lt 2;$b++){for($a=0;$a -lt 2;$a++){
       $p=$sheet.GetPixel($x+$a,$y+$b)
       if($p.A -eq 0){continue}
       $new=switch($mark){
          'e' {Blend $p .26 219 207 174}
          'a' {Blend $p .47 219 207 174}
          'r' {Blend $p .37 39 35 40}
          'd' {Blend $p .68 30 27 30}
          'x' {[Drawing.Color]::Transparent}
          default {throw "Unknown wear pixel $mark"}
       }
       $img.SetPixel($x+$a,$y+$b,$new)
     }}
    }
   }
 }
}
foreach($style in 'classic' ,'brown' ,'ultimate' ,'astonishing' ,'xforce'){
 for($layer=1;$layer -le 2;$layer++){
  $base=(Resolve-Path "$dir/${style}_layer_${layer}.png").Path
  $img=[Drawing.Bitmap]::new($base)
  try {
   if($img.Width -ne 128 -or $img.Height -ne 128){throw "Unexpected armor atlas size $base"}
   foreach($n in 0,1,2){
    $copy=[Drawing.Bitmap]::new(128,128,[Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g=[Drawing.Graphics]::FromImage($copy);$g.CompositingMode=[Drawing.Drawing2D.CompositingMode]::SourceCopy;$g.DrawImageUnscaled($img,0,0);$g.Dispose()
    Stamp $copy $img $(if($layer -eq 1){,$m.one}else{,$m.two})
    if($n -ge 1){Stamp $copy $img $(if($layer -eq 1){,$m.cracks1}else{,$m.cracks2})}
    if($n -eq 2){Stamp $copy $img $(if($layer -eq 1){,$m.tearing1}else{,$m.tearing2})}
    $level=@('scuffed' ,'worn' ,'torn')[$n]
    $dest=Join-Path (Split-Path $base) "${style}_layer_${layer}_$level.png"
    $copy.Save($dest,[Drawing.Imaging.ImageFormat]::Png);$copy.Dispose()
   }
  } finally {$img.Dispose()}
 }
}
