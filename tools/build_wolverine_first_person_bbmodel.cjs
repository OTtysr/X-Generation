const fs=require('node:fs'),{randomUUID:uuid}=require('node:crypto');
const o=JSON.parse(fs.readFileSync(process.argv[2],'utf8'));
o.name='Wolverine - First Person Claw Attacks';o.model_identifier='wolverine_first_person_claws';
const poses=[[0,.64,-.60,-.72,45,0,0],[.24,.60,-.46,-1.15,41,-5,10],[.44,.20,-.63,-1.24,43,4,40],[.64,.08,-.91,-1.15,46,10,27],[1,.64,-.60,-.72,45,0,0]];
const lerp=(x,a,b)=>a+(b-a)*x;
for(const a of o.animations){
 const side=a.name.endsWith('right')?1:-1;
 a.name=a.name.replace('basic_','view_');
 a.snapping=100;
 const bone=Object.values(a.animators)[0];
 const keys=[];
 for(let i=0;i<poses.length-1;i++){
  const [p,...start]=poses[i],[q,...end]=poses[i+1];
  for(let j=0;j<=(i===poses.length-2?4:3);j++){
   const t=j/4,u=t*t*(3-2*t);
   const [x,y,z,yaw,pitch,roll]=start.map((n,k)=>lerp(u,n,end[k]));
   for(const [channel,values] of [['position',[side*(x-.64)*16,(y+.60)*16,(z+.72)*16]],['rotation',[-pitch,side*(yaw-45),-side*roll]]]){
    const [x,y,z]=values.map(n=>+(n.toFixed(4)));
    keys.push({channel,time:+(lerp(t,p,q)*a.length).toFixed(4),uuid:uuid(),color:-1,interpolation:'linear',data_points:[{x,y,z}]});
   }
  }
 }
 bone.keyframes=keys;
}
fs.writeFileSync(process.argv[3],JSON.stringify(o,null,2)+'\n');
