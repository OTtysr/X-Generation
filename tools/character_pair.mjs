// Run after python tools/character_pair.py
import fs from 'node:fs'
import { pathToFileURL } from 'node:url'
const kit=pathToFileURL(process.env.MODEL_TOOLKIT || 'D:/Codex_/tools/Blockbench-Models-Toolkit/dist').href
const {Model,writeBbmodel,contactSheet}=await import(kit+'/index.js')
for(const name of ['Mystique','Quicksilver','QuicksilverGoggles']){
  const base=name.replace('Goggles','')
  const dir='art/characters/'+base.toLowerCase()+'/'
  const [bones,cubes]=JSON.parse(fs.readFileSync('build/'+base+'.json'))
  if(name!==base){
    bones.find(([id])=>id==='goggles')[1][1]-=3.75
    for(const cube of cubes.filter(c=>c.bone==='goggles')){
      for(const key of ['from','to','origin'])cube[key][1]-=3.75
    }
  }
  const m=new Model({name,resolution:[256,256]})
  m.addTexture({name:base+'.png',width:256,height:256,data:fs.readFileSync(dir+base+'.png'),particle:false,frameOrder:[],frameTime:1})
  for(const args of bones)m.bone(...args)
  for(const cube of cubes)m.cube(cube)
  if(m.warnings.length)throw Error(m.warnings.join(','))
  writeBbmodel(m,dir+name+'.bbmodel')
  const sheet=contactSheet(m,{width:258,height:404,views:['back','iso-back','front','left'],ambient:.82,tileBackground:[37,37,47,255]})
  fs.writeFileSync(dir+(name===base?'preview.png':'goggles.png'),sheet.toPng())
}
