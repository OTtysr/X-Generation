const fs=require('node:fs');
const assert=require('node:assert/strict');
const {randomUUID:uuid}=require('node:crypto');
const [template,out]=process.argv.slice(2);
if(!template||!out)throw new Error('Usage: node tools/build_wolverine_basic_bbmodel.cjs <rig.bbmodel> <output.bbmodel>');
const model=JSON.parse(fs.readFileSync(template,'utf8'));
model.name='Wolverine - Basic Claw Attacks';
model.model_identifier='wolverine_basic_claws';
// (time in seconds, pitch, twist, sweep) for an original planted claw cut.
// Slight wind-up out of the gait, decisive down-and-in strike, low loose recovery.
const beats=[
 [0,0,0,0],[.04,17,-11,15],[.085,68,-25,31],[.135,113,-26,28],
 [.175,126,-8,9],[.215,104,18,-29],[.255,75,34,-39],[.29,46,24,-30],
 [.335,21,12,-13],[.37,6,4,-4],[.4,0,0,0],
];
model.animations=['left','right'].map((side,i)=>{
 const bone=side+'_arm', group=model.groups.find(b=>b.name===bone);
 assert(group);
 const mirror=i===0?1:-1;
 const keyframes=beats.map(([time,x,y,z])=>({
   channel:'rotation',time,uuid:uuid(),color:-1,interpolation:'catmullrom',
   data_points:[{x,y:mirror*y,z:mirror*z}]
 }));
 return {name:'basic_slash_'+side,uuid:uuid(),loop:'once',length:.4,override:false,snapping:200,selected:i===0,scope:0,
  animators:{[group.uuid]:{name:bone,type:'bone',rotation_global:false,quaternion_interpolation:false,keyframes}}};
});
fs.writeFileSync(out,JSON.stringify(model,null,2)+'\n',{flag:'wx'});
