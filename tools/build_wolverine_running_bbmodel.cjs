/* Bake the existing Java arm poses into the starting Blockbench keyframes.
 * The generated .bbmodel is the editable project; do not rerun this over user edits. */
const fs = require('node:fs');
const path = require('node:path');
const {randomUUID} = require('node:crypto');
const repo=path.resolve(__dirname,'..');
const template=JSON.parse(fs.readFileSync(path.join(repo,'art/characters/wolverine-review/Wolverine-classic-Classic.bbmodel'),'utf8').replace(/^\uFEFF/,''));
const uuid=()=>randomUUID();
const cl=(v)=>Math.max(0,Math.min(v,1));
const lerp=(p,a,b)=>a+(b-a)*p;
const d=(r)=>+((r*180/Math.PI).toFixed(4));
template.name='Wolverine - Running Claw Slashes';
template.model_identifier='wolverine_running_claws';
template.textures.forEach(t=>{if(t.source?.startsWith('data:')){t.path='';t.relative_path='';t.internal=true;}});
const textureIndex=template.textures.length;
const tex=fs.readFileSync(path.join(repo,'src/main/resources/assets/xgeneration/textures/misc/feral_pixel.png'));
template.textures.push({name:'Claw steel',id:String(textureIndex),uuid:uuid(),source:'data:image/png;base64,'+tex.toString('base64'),
    path:'',internal:true,visible:true,saved:true,width:1,height:1,uv_width:64,uv_height:64,mode:'bitmap'});
for(const [name,side] of [['right_arm',-1],['left_arm',1]]){
    const arm=template.groups.find(g=>g.name===name);
    const branch=template.outliner.find(g=>g.uuid===arm.uuid);
    branch.isOpen=true;
    for(let i=0;i<3;i++){
        const x=side*8.25,z=(i-1)*1.02;
        const faces=Object.fromEntries(['north','east','south','west','up','down'].map(face=>[face,{uv:[0,0,1,1],texture:textureIndex}]));
        const cube={name:'steel_claw_'+(i+1),uuid:uuid(),type:'cube',from:[x-.14,5.3-i*.22,z-.16],to:[x+.14,12.75,z+.16],
            origin:[x,12.75,z],faces,box_uv:false,rescale:false,visibility:true,export:true,color:2};
        template.elements.push(cube);branch.children.push(cube.uuid);
    }
}
const beats=[
    [0,0,0,0],[.035,26,-10,14],[.075,73,-22,25],[.105,112,-35,32],
    [.145,127,-27,27],[.18,122,-8,5],[.215,100,16,-29],
    [.25,78,27,-49],[.285,52,30,-46],[.325,28,16,-27],
    [.365,10,6,-10],[.4,0,0,0],
];
template.animations=[['left',1],['right',-1]].map(([name,side],index)=>{
    const bone=name+'_arm';
    const group=template.groups.find(g=>g.name===bone);
    const keyframes=beats.map(([time,x,y,z])=>({
        channel:'rotation',time,uuid:uuid(),color:-1,interpolation:'catmullrom',
        data_points:[{x,y:side*y,z:side*z}],
    }));
    return {uuid:uuid(),name:'run_slash_'+name,loop:'once',override:false,length:.4,snapping:200,selected:index===0,
        group_name:'',scope:0,anim_time_update:'',blend_weight:'',start_delay:'',loop_delay:'',
        animators:{[group.uuid]:{name:bone,type:'bone',rotation_global:false,quaternion_interpolation:false,keyframes}}};
});
const dest=path.join(repo,'src/main/resources/assets/xgeneration/animations/wolverine_running_claws.bbmodel');
fs.mkdirSync(path.dirname(dest),{recursive:true});
if(fs.existsSync(dest)&&!process.argv.includes('--replace'))throw new Error('Refusing to overwrite the editable project; pass --replace only to rebuild the starter.');
fs.writeFileSync(dest,JSON.stringify(template,null,2)+'\n','utf8');
console.log(dest);