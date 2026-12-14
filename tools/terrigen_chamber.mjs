import fs from 'node:fs'
import {pathToFileURL} from 'node:url'
const kit=pathToFileURL(process.env.MODEL_TOOLKIT || 'D:/Codex_/tools/Blockbench-Models-Toolkit/dist').href
const {Model,writeBbmodel,contactSheet}=await import(kit+'/index.js')
const dir='art/structures/terrigen-chamber/'
const m=new Model({name:'TerrigenChamber',resolution:[128,128]})
m.addTexture({name:'TerrigenChamber.png',width:128,height:128,data:fs.readFileSync(dir+'TerrigenChamber.png'),particle:false,frameOrder:[],frameTime:1})
const groups=new Set()
for(const cube of JSON.parse(fs.readFileSync('build/chamber.json'))){
  const bone=cube.name.replace(/_\d+$/,'')
  if(!groups.has(bone)){m.bone(bone,cube.origin,null);groups.add(bone)}
  m.cube({...cube,bone})
}
if(m.warnings.length)throw Error(m.warnings.join(','))
writeBbmodel(m,dir+'TerrigenChamber.bbmodel')
fs.writeFileSync(dir+'preview.png',contactSheet(m,{width:300,height:430,views:['back','iso-back','left','front'],ambient:.93,tileBackground:[38,35,51,255]}).toPng())
