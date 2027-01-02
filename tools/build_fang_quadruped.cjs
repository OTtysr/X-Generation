// Authored four-foot Fang sprint for the XG R6 adapter, normalized to one full gallop.
// Bone translations are model pixels: Y increases towards the ground, -Z is forward.
const fs=require("node:fs"),path=require("node:path");
const dirs=["data/xgeneration/engine_motion","assets/xgeneration/r6"].map(part=>path.join(__dirname,"../src/main/resources",part,"fang/quadruped"));
for(const dir of dirs)fs.mkdirSync(dir,{recursive:true});
const TAU=Math.PI*2,rad=Math.PI/180,sin=Math.sin,cos=Math.cos,clamp=(v,a,b)=>Math.max(a,Math.min(b,v)),smooth=v=>{v=clamp(v,0,1);return v*v*(3-2*v);};
const rnd=n=>+n.toFixed(8);
const euler=(x,y=0,z=0)=>{x*=rad/2;y*=rad/2;z*=rad/2;return [
 sin(x)*cos(y)*cos(z)-cos(x)*sin(y)*sin(z),
 cos(x)*sin(y)*cos(z)+sin(x)*cos(y)*sin(z),
 cos(x)*cos(y)*sin(z)-sin(x)*sin(y)*cos(z),
 cos(x)*cos(y)*cos(z)+sin(x)*sin(y)*sin(z)];};
const inverse=([x,y,z,w])=>[-x,-y,-z,w];
const mul=([x,y,z,w],[a,b,c,d])=>[w*a+x*d+y*c-z*b,w*b-x*c+y*d+z*a,w*c+x*b-y*a+z*d,w*d-x*a-y*b-z*c];
const rotate=(q,[x,y,z])=>mul(mul(q,[x,y,z,0]),inverse(q)).slice(0,3);
const key=(q,t=[0,0,0])=>({rotation:q.map(rnd),translation:t.map(rnd)});
const frac=v=>((v%1)+1)%1;
function limbPhase(u,offset,contact){
  const p=frac(u-offset);
  const stance=p<contact;
  const k=stance?p/contact:(p-contact)/(1-contact);
  return {stance,k,lift:stance?0:sin(Math.PI*k)**2,sweep:stance?smooth(k):1-smooth(k)};
}
// Deliberate collected/extended rhythm. A real gallop alternates forehand landing,
// gathering the hind legs underneath, and a hind-powered suspension before reaching out again.
function value(points,u){
  let i=1;while(i<points.length-1&&points[i][0]<u)i++;
  const [a,x]=points[i-1],[b,y]=points[i];return x+(y-x)*smooth((u-a)/(b-a));
}
function foreStep(u,offset){
  const p=frac(u-offset),hit=.40;
  if(p<hit){const q=p/hit;return {pitch:value([[0,-48],[.25,-40],[.55,-25],[.80,-6],[1,16]],q),lift:0,contact:true};}
  const v=(p-hit)/(1-hit);
  return {pitch:value([[0,16],[.29,37],[.62,-15],[.88,-52],[1,-48]],v),
      lift:sin(Math.PI*v)**2,contact:false};
}
function hindStep(u,offset){
  // The rear feet gathered below the hip land forward, swing past vertical
  // with the pelvis elevated, then press towards the back and lift.
  const p=frac(u-offset),hit=.42;
  if(p<hit){const v=p/hit;return {pitch:-45+101*smooth(v),lift:0,contact:true};}
  const v=(p-hit)/(1-hit);
  return {pitch:value([[0,56],[.28,72],[.54,64],[.82,-52],[1,-45]],v),
      lift:sin(Math.PI*v)**2,contact:false};
}
function pose(u){
  const t=u*TAU, yaw=3.5*sin(t-.2),roll=2.1*sin(t);
  const fore=[foreStep(u,0),foreStep(u,.105)],hind=[hindStep(u,.43),hindStep(u,.52)];
  let hip=value([[0,5.05],[.13,5.55],[.24,3.9],[.38,.65],[.52,.18],[.67,.5],[.82,2.6],[1,5.05]],u);
  // World rig uses Y down. Elevate the pelvis at the gather phase so a
  // vertical rigid hind leg cannot pass through the floor. The shoe corner
  // extends below the centre of the end face when the leg leans backwards.
  for(const leg of hind){
    const a=leg.pitch*rad;
    const safeHip=23.78-12-12*cos(a)-1.60*Math.abs(sin(a));
    hip=Math.min(hip,safeHip+.07);
  }
  hip=clamp(hip,-.65,5.65);
  const torsoPitch=value([[0,72],[.13,65],[.27,60],[.42,61],[.61,68],[.83,74],[1,72]],u)
      +.9*sin(2*t);
  const body=euler(torsoPitch,yaw,roll),inv=inverse(body);
  const p={pelvis:key(euler(0),[0,hip,.44*sin(t-.3)]),torso:key(body)};
  for(let i=0;i<2;i++){
    const side=i===0?-1:1,label=i===0?"right":"left",step=fore[i];
    const local=frac(u-(i===0?0:.105));
    const contact=local<.40?smooth(Math.min(local/.065,(.40-local)/.095)):0;
    // Same real arm-axis palm turn as Wolverine's planted wall hand, adapted
    // from a vertical wall to horizontal ground. Outside of either hand faces
    // forward; the original skin, armor sleeve and claws all rotate together.
    const rollAngle=side*(69+21*contact-7*step.lift);
    const untwisted=euler(step.pitch,side*-3,side*6), twist=euler(0,rollAngle,0);
    const armWorld=mul(untwisted,twist);
    const armY=12+hip-10*cos(torsoPitch*rad)+.25;
    // Plant the hands when the shoulder is within reach of the ground.
    // Never slide shoulders more than a pixel or stretch the native arm.
    const shift=clamp(23.45-(armY+10*cos(step.pitch*rad)),-1.05,1.65)-.85*step.lift;
    p[label+"_upper_arm"]=key(mul(inv,armWorld),rotate(inv,[0,shift,0]));
    // Preserve the sagittal elbow plane as the entire forearm turns axially.
    const elbow=mul(mul(inverse(twist),euler(42*step.lift)),twist);
    p[label+"_lower_arm"]=key(elbow);
    p[label+"_hand"]=key(euler(0)); // nails are mounted rigidly on the native hand, no separate compensating rotation.
  }
  for(let i=0;i<2;i++){
    const side=i===0?-1:1,label=i===0?"right":"left",step=hind[i];
    p[label+"_upper_leg"]=key(euler(step.pitch,side*1.5,side*3.2));
    // Just a light virtual knee crease on the airborne recovery. Planted
    // feet always use the true rigid leg projection for safe floor clearance.
    p[label+"_lower_leg"]=key(euler(9*step.lift));
  }
  return p;
}
// Dedicated high quadruped leap (not the targeted combat pounce).
// Values: pelvis height, chest pitch/yaw/roll, right/left world forelimb pitch,
// right/left elbow, right/left hind pitch, right/left knee.
// Quad bound: propel with the rear feet, stretch the body forward as one
// feline silhouette, then gather all four limbs for the next gallop.
const jumpKeys=[
 [0,[4.2,67,3,0,-35,-19,0,0,56,50,0,0]],
 [.12,[2.2,75,5,2,-67,-55,3,6,69,62,0,0]],
 [.28,[1.1,81,4,2,-92,-82,3,6,82,74,0,3]],
 [.45,[1.0,77,3,1,-87,-79,5,8,71,66,4,7]],
 [.58,[1.3,70,3,1,-74,-65,8,11,49,42,10,12]],
 [.70,[2.1,64,2,1,-55,-45,8,8,31,35,5,5]],
 [.80,[3.1,65,1,0,-39,-29,1,1,43,48,0,0]],
 [.89,[4.75,68,0,0,-24,-30,0,0,62,58,0,0]],
 [1,[2.8,61,2,0,-20,-25,4,4,46,43,0,0]]
];

// Accepted crouch+right-click combat pounce, distinct from the mobility jump.
// Both hands strike forward after the rear limbs explosively unload. Keep
// the recovery genuinely four-foot, with no return to an upright skill pose.
const pounceKeys=[
 [0,[4.5,68,5,1,-36,-21,0,0,57,51,0,0]],
 [.09,[4.2,74,6,2,-26,-19,4,6,64,59,0,0]],
 [.20,[2.0,83,6,2,-83,-70,3,6,78,68,0,0]],
 [.33,[.95,86,4,2,-108,-95,5,7,83,76,0,2]],
 [.49,[1.1,82,3,1,-99,-88,6,8,72,66,3,6]],
 [.62,[1.7,74,3,1,-70,-62,8,10,48,43,9,9]],
 [.75,[2.6,67,2,1,-44,-35,5,6,31,38,3,3]],
 [.83,[3.5,69,1,0,-33,-25,0,0,47,50,0,0]],
 [.90,[4.65,70,0,0,-23,-29,0,0,61,57,0,0]],
 [1,[3.1,64,2,0,-25,-18,3,3,48,43,0,0]]
];
function jumpAt(u,keys=jumpKeys){
  let i=1;while(i<keys.length-1&&keys[i][0]<u)i++;
  const [a,x]=keys[i-1],[b,y]=keys[i];const v=smooth((u-a)/(b-a));
  const vals=x.map((z,k)=>z+(y[k]-z)*v);
  let [hip,chest,yaw,roll,ar,al,er,el,lr,ll,kr,kl]=vals;
  if(u>=.76 || keys===pounceKeys && u>=.69){
    for(const angle of [lr,ll])hip=Math.min(hip,23.8-12-12*cos(angle*rad)-1.45*Math.abs(sin(angle*rad)));
  }
  const body=euler(chest,yaw,roll),inv=inverse(body),p={pelvis:key(euler(0),[0,hip,.3*sin(Math.PI*u)]),torso:key(body)};
  for(const [side,label,armPitch,elbow,legPitch,knee] of [[-1,"right",ar,er,lr,kr],[1,"left",al,el,ll,kl]]){
    const support=Math.max(smooth((u-.70)/.17),smooth((.14-u)/.14));
    const twist=euler(0,side*(58+32*support),0);
    const armWorld=mul(euler(armPitch,side*-5,side*9),twist);
    const armY=12+hip-10*cos(chest*rad)+.25;
    const shift=clamp(23.45-(armY+10*cos(armPitch*rad)),-1.05,1.55)*support;
    const elbowQ=mul(mul(inverse(twist),euler(elbow)),twist);
    p[label+"_upper_arm"]=key(mul(inv,armWorld),rotate(inv,[0,shift,0]));
    p[label+"_lower_arm"]=key(elbowQ);
    p[label+"_hand"]=key(euler(0));
    p[label+"_upper_leg"]=key(euler(legPitch,side*2,side*5));
    p[label+"_lower_leg"]=key(euler(knee));
  }
  return p;
}
function emit(name,length,loop,n,sampler){
  const tracks={};
  for(let i=0;i<=n;i++){
    const p=sampler(loop&&i===n?0:i/n),time=rnd(length*i/n);
    for(const [bone,value] of Object.entries(p)){(tracks[bone]??=[]).push({time,...value});}
  }
  const motion={format:1,id:"xgeneration:fang/quadruped/"+name,length,loop,tracks,notifies:[]};
  const text=JSON.stringify(motion)+"\n";
  for(const d of dirs)fs.writeFileSync(path.join(d,name+".json"),text);
}
emit("gallop",.78,true,84,pose);
emit("jump",1.1,false,84,jumpAt);

emit("pounce",1.15,false,90,u=>jumpAt(u,pounceKeys));
