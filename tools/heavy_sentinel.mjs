// Run after heavy_sentinel.py. Set SENTINEL_TOOLKIT to the toolkit's dist directory.
import fs from 'node:fs'
import {pathToFileURL} from 'node:url'
const kit=pathToFileURL(process.env.SENTINEL_TOOLKIT || 'D:/Codex_/tools/Blockbench-Models-Toolkit/dist').href
const {Model,boxUv,writeBbmodel,clip}=await import(kit+'/index.js')
const {buildScene,projectScene,viewBasis,samplePose}=await import(kit+'/render/index.js')
const {Canvas}=await import(kit+'/texture/canvas.js')
const dir='art/characters/heavy-sentinel/',src='src/main/resources/assets/xgeneration/'
const m=new Model({name:'Heavy Sentinel',resolution:[256,256]})
m.addTexture({name:'heavy_sentinel.png',width:256,height:256,data:fs.readFileSync('build/sentinel-lit.png'),particle:false,frameOrder:[],frameTime:1})
function add(p,parent=null,pos=[0,24,0]){
 const [a,b,c,r,s,t]=p.pivot, [X,Y,Z]=[pos[0]-a,pos[1]-b,pos[2]+c]
 m.bone(p.name,[X,Y,Z],parent,{rotation:[-r,-s,t].map(v=>v*180/Math.PI)})
 let i=0
 for(const [u,v,x,y,z,w,h,d,j,k,l] of p.cubes){
  const faces=boxUv({from:[0,0,0],to:[w,h,d]},[u,v])
  faces.up=[u+d+w,v+d,u+d,v]; faces.down=[u+d+2*w,v,u+d+w,v+d]
  m.cube({name:p.name+'_'+ ++i,bone:p.name,from:[X-x-w-j,Y-y-h-k,Z+z-l],to:[X-x+j,Y-y+k,Z+z+d+l],faces})
 }
 p.children.forEach(q=>add(q,p.name,[X,Y,Z]))
}
const read=suffix=>JSON.parse(fs.readFileSync(src+'rig/heavy_sentinel'+suffix+'.json'))
read('').parts.forEach(p=>add(p))
const clips={}
for(const [name,{duration,tracks}] of Object.entries(read('_motion'))){
 const keys=[]
 for(const [bone,frames] of Object.entries(tracks)){
  const lift=bone==='lift'
  for(const [tick,x,y,z] of frames)keys.push({bone:lift?'root':bone,channel:lift?'position':'rotation',
    time:tick/20,value:lift?[0,x,0]:[-x,-y,z],interpolation:'linear'})
 }
 clips[name]=clip({name,length:duration/20,loop:['idle','walk'].includes(name)?'loop':'hold',keys})
 m.addClip(clips[name])
}
if(m.warnings.length)throw Error(m.warnings.join(','))
writeBbmodel(m,dir+'HeavySentinel.bbmodel')
function render(view,pose,w,h){
 return projectScene(buildScene(m,pose),viewBasis(view),{width:w,height:h,ambient:.84,background:[25,22,40,255]})
}
const sheet=new Canvas(1152,444,[51,51,75,255])
;['back','iso-back','left','iso'].forEach((view,i)=>sheet.blit(render(view,new Map(),284,440),288*i+2,2))
fs.writeFileSync(dir+'preview.png',sheet.toPng())
const moves=new Canvas(1200,300,[51,51,75,255])
;[['idle',0],['wake',0],['walk',7],['strike',9],['hurt',3],['death',20]].forEach(([name,t],i)=>{
 moves.blit(render('iso-back',samplePose(clips[name],t/20),196,296),200*i+2,2)
})
fs.writeFileSync(dir+'motions.png',moves.toPng())

if(process.argv.includes('--frames')){
 const frame={min:[-36,0,-40],max:[36,100,28]}
 fs.mkdirSync('build/sentinel-frames',{recursive:true})
 let index=0
 for(const name of ['wake','idle','walk','walk','strike','hurt','death']){
  const c=clips[name]
  let low=100,high=-100
  for(let t=0;t<=Math.round(c.length*20);t++){
   const scene=buildScene(m,samplePose(c,t/20))
   low=Math.min(low,scene.bounds.min[1])
   high=Math.max(high,scene.bounds.min[1])
   const image=projectScene(scene,viewBasis('iso-back'),{width:340,height:380,scale:3.35,frame,
     ambient:.87,background:[25,22,40,255]})
   fs.writeFileSync('build/sentinel-frames/'+String(index++).padStart(4,'0')+'.png',image.toPng())
  }
  console.log(name,'ground min/max',low.toFixed(2),high.toFixed(2))
 }
}
const full=buildScene(m,new Map())
const faceSheet=new Canvas(960,354,[51,51,75,255])
;['back','iso-back','left'].forEach((view,i)=>{
 const frame={min:[-9,80,-10],max:[9,97,9]}
 faceSheet.blit(projectScene(full,viewBasis(view),{width:316,height:350,scale:17.4,frame,
  ambient:.93,background:[25,22,40,255]}),320*i+2,2)
})
fs.writeFileSync(dir+'head.png',faceSheet.toPng())
