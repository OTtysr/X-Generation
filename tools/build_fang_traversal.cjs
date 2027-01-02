// Rebuild only the authored Sabretooth traversal takes. No runtime or external dependencies.
const fs=require("node:fs"), path=require("node:path");
const out=path.join(__dirname,"../src/main/resources/data/xgeneration/engine_motion/fang/traversal");
const viewOut=path.join(__dirname,"../src/main/resources/assets/xgeneration/r6/fang/traversal");
for(const dir of [out,viewOut]) fs.mkdirSync(dir,{recursive:true});
const TAU=2*Math.PI, s=Math.sin,c=Math.cos,rad=Math.PI/180;
const round=x=>+x.toFixed(7);
function quat([x=0,y=0,z=0]) {
  // Euler ZYX, output quaternion xyzw: no wraparound through the long arc.
  const a=x*rad/2,b=y*rad/2,d=z*rad/2;
  return [s(a)*c(b)*c(d)-c(a)*s(b)*s(d),c(a)*s(b)*c(d)+s(a)*c(b)*s(d),
    c(a)*c(b)*s(d)-s(a)*s(b)*c(d),c(a)*c(b)*c(d)+s(a)*s(b)*s(d)].map(round);
}
function keypose(points,t) {
  let i=1;while(i<points.length-1 && points[i][0]<t)i++;
  const [u,a]=points[i-1],[v,b]=points[i];let k=Math.max(0,Math.min(1,(t-u)/(v-u)));
  k=k*k*(3-2*k);
  return a.map((x,j)=>x+(b[j]-x)*k);
}
const R="right_upper_arm",L="left_upper_arm",RL="right_upper_leg",LL="left_upper_leg",T="torso";
function torso(t,r,l,rr,ll){return {[T]:t,[R]:r,[L]:l,[RL]:rr,[LL]:ll};}
function view(right,left){return {[R]:right,[L]:left};}
function poseTrajectory(list,t) {
  const pose={};
  for(const bone of Object.keys(list[0][1]))
    pose[bone]=keypose(list.map(([time,p])=>[time,p[bone]]),t);
  return pose;
}
function emit(name,length,loop,sampler,steps=Math.ceil(length*24)){
  const tracks={};
  for(let i=0;i<=steps;i++){
    const u=loop&&i===steps?0:i/steps, time=round(length*i/steps);
    const pose=sampler(u);
    for(const [bone,values] of Object.entries(pose)){
      const key={time,rotation:quat(values)};
      if(values.length>3)key.translation=values.slice(3).map(round);
      (tracks[bone]??=[]).push(key);
    }
  }
  const asset={format:1,id:"xgeneration:fang/traversal/"+name,length,loop,tracks,notifies:[]};
  const bytes=JSON.stringify(asset)+"\n";
  for(const dir of [out,viewOut]) fs.writeFileSync(path.join(dir,name+".json"),bytes);
}
function still(name,pose){emit(name,1,false,()=>pose,1);}
// Broad shoulders, not a permanently crouched gorilla silhouette. Feet stay planted at rest.
emit("guard",2.8,true,u=>{const h=s(TAU*u);return torso([5+1.25*h,-2,0],
  [-11-1.1*h,6,12],[-16-.9*h,-7,-13],[-4,0,4],[3,0,-4]);});
for(const sprint of [false,true]){
  const arm=sprint?40:24, leg=sprint?49:29;
  emit(sprint?"run":"gait",sprint?.70:1,true,u=>{
    const beat=c(TAU*u),sway=s(TAU*u),lift=(1-c(2*TAU*u))*.5;
    return torso([sprint?17+6*lift:6+2*lift,-beat*(sprint?13:7),sway*(sprint?5:2)],
      [-(sprint?18:12)+arm*beat,6+4*beat,13+3*lift],
      [-(sprint?18:12)-arm*beat,-6+4*beat,-13-3*lift],
      [-leg*beat-4,2,4],[leg*beat-4,-2,-4]);
  });
}
// Leap reads as a launch, long midair hold and landing brace; gameplay owns horizontal travel.
const leap=[
 [0,torso([10,4,0],[-24,8,16],[-18,-8,-14],[-12,1,5],[7,-1,-5])],
 [.13,torso([25,10,3],[-59,8,22],[-43,-5,-25],[-42,8,7],[18,-5,-10])],
 [.34,torso([35,12,3],[-116,-9,20],[-92,8,-26],[-51,9,9],[36,-8,-8])],
 [.66,torso([28,8,2],[-111,-7,17],[-88,6,-22],[-38,7,7],[28,-7,-8])],
 [.85,torso([16,3,0],[-62,4,23],[-58,-4,-23],[-43,3,9],[-15,-4,-9])],
 [1,torso([7,0,0],[-17,6,12],[-14,-6,-12],[-7,3,5],[1,-3,-5])]];
emit("leap",1,false,t=>poseTrajectory(leap,t),36);
const hold=torso([-11,0,0],[-105,4,20],[-115,-5,-20],[-29,5,10],[-37,-6,-10]);
still("wall_hold",hold);
emit("wall_stride",1.10,true,u=>{
  const beat=c(TAU*u),sway=s(TAU*u),lift=(1-c(2*TAU*u))*.5;
  return torso([-10-5*lift,sway*8,beat*4],[-108-31*beat,6+6*sway,21+4*sway],
    [-108+31*beat,-6+6*sway,-21+4*sway],[-36+18*beat,6,9+3*sway],[-36-18*beat,-6,-9+3*sway]);
});
still("wall_hang",torso([-9,9,7],[-124,12,26],[2,-7,-12],[-38,8,14],[-12,-2,-6]));
still("wall_slide",torso([-18,5,4],[-133,7,27],[-88,-8,-21],[-25,8,11],[-6,-5,-12]));
const vault=[
 [0,hold],[.23,torso([-20,-4,-2],[-143,4,18],[-137,-8,-23],[-52,6,10],[-34,-5,-8])],
 [.59,torso([12,6,4],[-103,-6,20],[-100,-10,-24],[-76,11,14],[-32,-4,-10])],
 [.83,torso([22,3,2],[-57,-5,23],[-61,6,-21],[-60,6,11],[-18,-4,-8])],
 [1,torso([12,1,0],[-20,6,13],[-23,-6,-14],[-20,3,6],[-5,-2,-5])]];
emit("wall_vault",.8,false,t=>poseTrajectory(vault,t));
// Camera-space offsets are model pixels; negative z extends forward, opposite x brings inward.
// Keep walking offhand under frame, make both hands visible during a committed sprint/pounce/grip.
for(const sprint of [false,true]){
  emit(sprint?"view_run":"view_gait",sprint?.70:1,true,u=>{
    const beat=c(TAU*u),sway=s(TAU*u);
    return view(sprint?[-9+10*beat,-5,7+3*sway,-.8+.34*sway,.5+.8*beat,-1.3-.9*beat]
                          :[-2+3*beat,-3,2,-.25+.15*sway,.22+.29*beat,-.3-.28*beat],
                sprint?[-9-10*beat,5,-7+3*sway,.8+.34*sway,-1.6-.8*beat,-1.1+.9*beat]:[0,0,0,0,-11,0]);
  });
}
const viewLeap=[
 [0,view([-4,0,3,0,0,0],[0,0,0,0,-7.5,0])],
 [.13,view([-15,-7,10,-1.4,1.2,-1.1],[-10,7,-9,1.1,-.3,-.7])],
 [.34,view([-28,-12,12,-2.2,2.8,-3.4],[-23,11,-12,1.8,1.7,-2.7])],
 [.66,view([-25,-10,11,-2.1,2.5,-3.15],[-20,10,-10,1.7,1.5,-2.6])],
 [.85,view([-14,-5,6,-1.2,.7,-1.6],[-13,7,-5,1.1,.1,-1.25])],
 [1,view([-3,0,2,0,0,0],[0,0,0,0,-8,0])]];
emit("view_leap",1,false,t=>poseTrajectory(viewLeap,t),36);
const viewHold=view([-28,-8,9,-2.8,5.4,-2.8],[-24,7,-10,3.1,4.7,-2.6]);
still("view_wall_hold",viewHold);
emit("view_wall_stride",1.1,true,u=>{
  const beat=c(TAU*u),sway=s(TAU*u);
  return view([-25-7*beat,-8,10+3*sway,-2.55+.25*sway,5.1+1.3*beat,-2.7-.6*beat],
              [-25+7*beat,8,-10+3*sway,2.55+.25*sway,5.1-1.3*beat,-2.7+.6*beat]);
});
still("view_wall_hang",view([-30,-9,11,-2.8,6.0,-3.25],[0,0,0,0,-11,0]));
still("view_wall_slide",view([-32,-7,13,-2.7,6.2,-2.85],[-19,8,-12,3.0,2.4,-2.6]));
emit("view_wall_vault",.8,false,t=>poseTrajectory([
 [0,viewHold],[.25,view([-34,-6,9,-2.8,6.8,-3.4],[-35,6,-9,2.8,6.6,-3.45])],
 [.65,view([-18,-7,13,-2.7,1.9,-3.6],[-19,6,-12,2.6,1.7,-3.5])],
 [1,view([5,-3,8,-1.5,-3.2,-1.7],[7,4,-8,1.45,-4.1,-1.5])]
],t),28);

// Continuous non-pounce locomotion. Distinct crouch and ordinary-jump takes
// are in-place and never change the collision shape, speed, or jump velocity.
emit("relaxed_idle",3.2,true,u=>{const h=s(TAU*u);return torso([1.8+.65*h,0,0],
    [-3-.6*h,3,5],[-4-.5*h,-3,-5],[-1,0,1.5],[1,0,-1.5]);});
emit("crouch_hold",2.2,true,u=>{
  const breath=s(TAU*u);
  return torso([27+1.4*breath,-1,0,0,1.7,.3],
      [-32-1.5*breath,5,13],[-29-.8*breath,-5,-12],
      [-17,1,4,0,.15,1.3],[-14,-1,-4,0,.15,1.25]);
});
emit("crouch_gait",1.18,true,u=>{
  const beat=c(TAU*u),sway=s(TAU*u),lift=.5-.5*c(2*TAU*u);
  return torso([27+2.5*lift,-5*beat,sway*2,0,1.7+.14*lift,.3],
      [-29+15*beat,6+2*sway,13],[-27-15*beat,-5+2*sway,-12],
      [-15-20*beat,2,5,0,.15,1.25],[-15+20*beat,-2,-5,0,.15,1.25]);
});
const jumpRise=[
 [0,torso([10,5,1],[-18,5,11],[-10,-5,-11],[-10,2,5],[6,-2,-5])],
 [.35,torso([19,8,2],[-38,5,16],[-13,-6,-15],[-36,5,7],[22,-3,-6])],
 [1,torso([10,5,2],[-30,4,16],[-17,-5,-16],[-31,4,7],[12,-3,-7])]];
emit("jump_rise",.3,false,t=>poseTrajectory(jumpRise,t),18);
const jumpFall=[
 [0,torso([10,5,2],[-30,4,16],[-17,-5,-16],[-31,4,7],[12,-3,-7])],
 [.55,torso([16,2,1],[-27,4,20],[-23,-4,-18],[-17,3,7],[-6,-2,-7])],
 [1,torso([18,0,0],[-30,4,21],[-28,-4,-21],[-13,3,8],[-10,-3,-8])]];
emit("jump_fall",.32,false,t=>poseTrajectory(jumpFall,t),20);
const jumpLand=[
 [0,torso([17,0,0],[-29,4,19],[-24,-4,-18],[-15,3,7],[-9,-3,-7])],
 [.22,torso([32,0,0,0,1.5,.25],[-40,6,22],[-34,-6,-22],[-29,3,8,0,.12,.6],[-26,-3,-8,0,.12,.6])],
 [.58,torso([18,0,0,0,.65,.1],[-23,6,16],[-18,-5,-16],[-14,2,6,0,.05,.2],[-12,-2,-6,0,.05,.2])],
 [1,torso([7,0,0,0,0,0],[-9,4,8],[-10,-4,-8],[-3,1,3,0,0,0],[1,-1,-3,0,0,0])]];
// All vectors of each trajectory channel must carry the same translation dimensions.
const bodyKeys=(keys)=>keys.map(([t,p])=>[t,Object.fromEntries(Object.entries(p).map(([bone,v])=>[bone,v.length===6?v:[...v,0,0,0]]))]);
emit("jump_land",.4,false,t=>poseTrajectory(bodyKeys(jumpLand),t),20);
// Camera-relative motion follows the same phase but is independently authored. No body yaw
// or camera changes. Keep non-dominant hand out of view in casual crouch.
emit("view_crouch_hold",2.2,true,u=>view([-5+.5*s(TAU*u),-3,4,-.38,.3,-.54],[0,0,0,0,-11,0]));
emit("view_crouch_gait",1.18,true,u=>{
  const b=c(TAU*u),q=s(TAU*u);
  return view([-7+3*b,-3,3+.6*q,-.38+.14*q,.42+.19*b,-.45-.29*b],[0,0,0,0,-11,0]);
});
emit("view_jump_rise",.3,false,t=>poseTrajectory([
 [0,view([-3,-2,2,-.3,.4,-.35],[0,0,0,0,-10.8,0])],
 [.35,view([-14,-5,5,-.8,1.1,-1.1],[-3,4,-4,.45,-6.6,-.45])],
 [1,view([-10,-4,5,-.7,.9,-.92],[-3,3,-4,.4,-7.2,-.38])]
],t),18);
emit("view_jump_fall",.32,false,t=>poseTrajectory([
 [0,view([-10,-4,5,-.7,.9,-.92],[-3,3,-4,.4,-7.2,-.38])],
 [.6,view([-7,-3,5,-.5,.6,-.67],[-3,3,-4,.35,-7.9,-.35])],
 [1,view([-8,-3,5,-.55,.52,-.72],[-3,3,-4,.35,-8,-.4])]
],t),20);
emit("view_jump_land",.4,false,t=>poseTrajectory([
 [0,view([-8,-3,5,-.55,.52,-.72],[-3,3,-4,.35,-8,-.4])],
 [.22,view([-13,-4,6,-.8,-.25,-.9],[-8,4,-6,.7,-4.8,-.7])],
 [.58,view([-7,-3,4,-.45,.2,-.5],[-4,3,-4,.35,-8,-.4])],
 [1,view([0,0,0,0,0,0],[0,0,0,0,-11,0])]
],t),20);
