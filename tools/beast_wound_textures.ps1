param([string]$Root=(Join-Path $PSScriptRoot '..'))
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Drawing
$skins=(Resolve-Path (Join-Path $Root 'src/main/resources/assets/xgeneration/textures/entity/beast')).Path

function Mark([Drawing.Bitmap]$im,[int]$x,[int]$y,[string[]]$rows,[double]$strength){
    for($v=0;$v-lt $rows.Length;$v++){for($u=0;$u-lt $rows[$v].Length;$u++){
        $k=$rows[$v][$u];if($k -eq '.'){continue}
        $c=$im.GetPixel($x+$u,$y+$v)
        if($c.A -eq 0){throw "Scratch outside opaque UV: $($x+$u),$($y+$v)"}
        # Tight ink-dark cuts, a narrow fresh blood line, and a tiny shaded rim. No exposed bone.
        $tone=@();$alpha=0
        switch($k){
            'X'{$tone=@(36,16,23);$alpha=.88}
            'B'{$tone=@(139,41,48);$alpha=.84}
            'E'{$tone=@(161,99,103);$alpha=.60}
            default {throw "Invalid scratch pixel $k"}
        }
        $weight=$alpha*$strength
        $rgb=for($i=0;$i-lt 3;$i++){[int][Math]::Round((1-$weight)*@($c.R,$c.G,$c.B)[$i]+$weight*$tone[$i])}
        $im.SetPixel($x+$u,$y+$v,[Drawing.Color]::FromArgb($c.A,$rgb[0],$rgb[1],$rgb[2]))
    }}
}

foreach($name in @('classic','slim','gray_classic','gray_slim')){
    $base=[Drawing.Bitmap]::new((Join-Path $skins ($name+'.png')))
    try{
        # Copy 64px skin texels exactly to a 128px canvas, not filtered. Only the scratches use the finer grid.
        $canvas=[Drawing.Bitmap]::new(128,128,[Drawing.Imaging.PixelFormat]::Format32bppArgb)
        for($y=0;$y-lt 128;$y++){for($x=0;$x-lt 128;$x++){$canvas.SetPixel($x,$y,$base.GetPixel($x-shr 1,$y-shr 1))}}
        try{
            for($stage=1;$stage-le 3;$stage++){
                $im=$canvas.Clone([Drawing.Rectangle]::new(0,0,128,128),[Drawing.Imaging.PixelFormat]::Format32bppArgb)
                try{
                    $strength=@(.73,.91,1.0)[$stage-1]
                    # Chest and forearm: two short, readable injuries even in the lowest stage.
                    Mark $im 45 45 @('E.......','.X......','..XB....','....XB..','......X.','.......E') $strength
                    Mark $im 88 52 @('E...','.X..','.XB.','..XB','...X') $strength
                    if($stage-ge 2){
                        Mark $im 69 48 @('......E.','....XXB.','..XB....','.X......','E.......') $strength
                        Mark $im 33 50 @('..E','..X','.XB','.B.','X..') $strength
                        Mark $im 73 113 @('..E','.XB','X..') $strength
                    }
                    if($stage-ge 3){
                        Mark $im 27 24 @('..E','.XB','X..') $strength
                        Mark $im 57 44 @('...E','..XB','.XB.','X...') $strength
                        Mark $im 64 53 @('E......','.XXB...','....XB.','......E') $strength
                        Mark $im 81 53 @('E..','.XB','..X','..B') $strength
                        Mark $im 73 55 @('.E','XB','X.') $strength
                        if($name.StartsWith('gray_')){
                            Mark $im 10 56 @('..E','.XB','X..','B..') $strength
                            Mark $im 49 117 @('E..','.X.','.XB','..X') $strength
                        }
                    }
                    $im.Save((Join-Path $skins ($name+'_wounds_'+$stage+'.png')),[Drawing.Imaging.ImageFormat]::Png)
                }finally{$im.Dispose()}
            }
        }finally{$canvas.Dispose()}
    }finally{$base.Dispose()}
}
