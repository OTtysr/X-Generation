package dev.xgeneration.colossus;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.xgeneration.XGeneration;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;

/** Steel body with shorts; preserve the original facial and hair shapes in monochrome. */
public final class ColossusSkin {
    private record Variant(AbstractTexture source,int gl,ResourceLocation location){}
    private record SkinKey(ResourceLocation original,int palette,int stage){}
    private static final Map<SkinKey,Variant> CACHE=new LinkedHashMap<>(32,.75f,true);
    private static int serial;
    private ColossusSkin(){}

    public static ResourceLocation steel(ResourceLocation original){return variant(original,0,0);}
    public static ResourceLocation nightcrawler(ResourceLocation original,boolean slim){return variant(original,slim?2:1,0);}
    public static ResourceLocation ice(ResourceLocation original,boolean slim,int stage){return stage<=0?original:variant(original,slim?4:3,stage);}

    private static final Map<java.util.UUID,Form> FORMS=new LinkedHashMap<>(16,.75f,true);
    private static final class Form {
        final AbstractTexture source;
        final int gl;
        final int[] pixels;
        final ResourceLocation id=XGeneration.id("dynamic/solar_skin/"+serial++);
        final DynamicTexture texture;
        int phase;
        Form(AbstractTexture source,int gl,NativeImage image){
            this.source=source;
            this.gl=gl;
            int w=image.getWidth();
            pixels=new int[w*w];
            for(int i=0;i<pixels.length;i++)pixels[i]=image.getPixelRGBA(i%w,i/w);
            texture=new DynamicTexture(image);
        }
    }

    // Read the original once and update one texture per wearer, including mid-transition reversals.
    public static ResourceLocation blackForm(java.util.UUID owner,ResourceLocation original,int phase){
        if(!RenderSystem.isOnRenderThread())return original;
        var tm=Minecraft.getInstance().getTextureManager();
        var tex=tm.getTexture(original,null);
        if(tex==null || tex==MissingTextureAtlasSprite.getTexture())return original;
        int gl=tex.getId();
        Form form=FORMS.get(owner);
        if(form!=null && form.source==tex && form.gl==gl && form.phase==phase)return form.id;
        int previous=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try{
            if(form==null || form.source!=tex || form.gl!=gl){
                GlStateManager._bindTexture(gl);
                int w=GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_WIDTH);
                int h=GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_HEIGHT);
                if(w<64 || w>512 || w!=h || w%64!=0)return original;
                if(form!=null)tm.release(form.id);
                NativeImage image=new NativeImage(w,h,false);
                image.downloadTexture(0,false);
                form=new Form(tex,gl,image);
                tm.register(form.id,form.texture);
                FORMS.put(owner,form);
                if(FORMS.size()>48){
                    var it=FORMS.values().iterator();
                    tm.release(it.next().id);
                    it.remove();
                }
            }
            darken(form.texture.getPixels(),form.pixels,phase);
            form.texture.upload();
            form.phase=phase;
            return form.id;
        }finally{GlStateManager._bindTexture(previous);}
    }

    // Minecraft skin UV islands. Both layers follow the same height measured from the soles.
    private static int height(int u,int v){
        if(v<16)return v>=8?39-v:(u%32<16?31:24);
        boolean leg=v<48?u<16:u<32;
        int bottom=leg?0:12;
        int row=v%16;
        if(row>=4)return bottom+15-row;
        int local=v>=48?u%16:u<16?u:u<40?u-16:u-40;
        int split=v<48 && u>=16 && u<40?12:8;
        return bottom+(local<split?11:0);
    }

    private static void darken(NativeImage image,int[] source,int phase){
        int w=image.getWidth(),unit=w/64;
        for(int y=0;y<w;y++)for(int x=0;x<w;x++){
            int pixel=source[y*w+x];
            if((pixel>>>24)==0)continue;
            int u=x/unit,v=y/unit;
            float jitter=((u*37+v*17+u*v*7)&15)/16f;
            float d=phase*(37f/256)-height(u,v)-jitter;
            if(d<=0){image.setPixelRGBA(x,y,pixel);continue;}
            int r=pixel&255,g=(pixel>>>8)&255,b=(pixel>>>16)&255;
            int gray=3+((r*54+g*183+b*19)*37+32640)/65280;
            float mix=Math.min(1,d/4);
            float heat=4*mix*(1-mix);
            image.setPixelRGBA(x,y,rgba(blend(r,gray,mix,255,heat),blend(g,gray,mix,158+gray,heat),
                    blend(b,gray,mix,36,heat),pixel>>>24));
        }
    }

    private static int blend(int src,int gray,float mix,int glow,float heat){
        float value=src+(gray-src)*mix;
        return Math.round(value+(glow-value)*heat);
    }

    private static ResourceLocation variant(ResourceLocation original,int palette,int stage){
        var key=new SkinKey(original,palette,stage);
        if(!RenderSystem.isOnRenderThread())return original;
        var tm=Minecraft.getInstance().getTextureManager();
        var tex=tm.getTexture(original,null);
        if(tex==null||tex==MissingTextureAtlasSprite.getTexture())return original;
        int gl=tex.getId();
        Variant cached=CACHE.get(key);
        if(cached!=null&&cached.source()==tex&&cached.gl()==gl)return cached.location();
        if(cached!=null&&!cached.location().equals(original))tm.release(cached.location());
        CACHE.remove(key);
        int previous=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        NativeImage buffer=null;
        try{
            GlStateManager._bindTexture(gl);
            int w=GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_WIDTH);
            int h=GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_HEIGHT);
            if(w<64||h<64||w>512||h!=w||w%64!=0)return original;
            buffer=new NativeImage(w,h,false);
            buffer.downloadTexture(0,false);
            if(!(palette>=3?dev.xgeneration.iceman.client.IceAppearance.recolor(buffer,palette==4,stage):palette==0?recolor(buffer):recolorBlue(buffer,palette==2))){
                add(key,new Variant(tex,gl,original));
                return original;
            }
            var id=XGeneration.id("dynamic/mutant_skin/"+serial++);
            tm.register(id,new DynamicTexture(buffer));
            buffer=null; // owned by the texture manager
            add(key,new Variant(tex,gl,id));
            return id;
        } finally{
            if(buffer!=null)buffer.close();
            GlStateManager._bindTexture(previous);
        }
    }

    private static void add(SkinKey source,Variant v){
        CACHE.put(source,v);
        if(CACHE.size()>48){
            var first=CACHE.entrySet().iterator();
            var old=first.next();
            if(!old.getValue().location().equals(old.getKey().original()))
                Minecraft.getInstance().getTextureManager().release(old.getValue().location());
            first.remove();
        }
    }

    public static void clear(){
        var tm=Minecraft.getInstance().getTextureManager();
        CACHE.forEach((id,v)->{if(!id.original().equals(v.location()))tm.release(v.location());});
        CACHE.clear();
        FORMS.values().forEach(form->tm.release(form.id));
        FORMS.clear();
    }

    // Sample before overwriting any pixels. Compare colours, not just brightness:
    // light hair and dark complexions should retain their original silhouettes.
    private static int meanPatch(NativeImage image,int unit,int u,int v,int width,int height){
        int r=0,g=0,b=0,count=width*height*unit*unit;
        for(int y=v*unit;y<(v+height)*unit;y++)for(int x=u*unit;x<(u+width)*unit;x++){
            int pixel=image.getPixelRGBA(x,y);
            r+=pixel&255;
            g+=(pixel>>>8)&255;
            b+=(pixel>>>16)&255;
        }
        return rgba(r/count,g/count,b/count,255);
    }

    private static int distanceRGB(int a,int b){
        int dr=(a&255)-(b&255),dg=((a>>>8)&255)-((b>>>8)&255),db=((a>>>16)&255)-((b>>>16)&255);
        return dr*dr+dg*dg+db*db;
    }

    private static int steelHead(int src,int u,int v,int crown,int cheek){
        int alpha=src>>>24;
        if(alpha==0)return src;
        int l=((src&255)*54+((src>>>8)&255)*183+((src>>>16)&255)*19)/256;
        int col=u&31; // outer head layer shares the base UV layout
        boolean front=col>=8&&col<16&&v>=8;
        boolean features=front&&v>=11&&col>=9&&col<=14;
        int hairDistance=distanceRGB(src,crown),skinDistance=distanceRGB(src,cheek);
        boolean hairZone=v<8?col>=8&&col<16:!features;
        if(hairZone&&distanceRGB(crown,cheek)>650&&hairDistance<skinDistance){
            int strand=switch(col&3){case 0->-10;case 1->16;case 2->5;default->0;};
            int sheen=(v==9+(col%3==0?1:0)||v==3+(col&1))&&col%5!=0?22:0;
            int shade=Math.max(22,Math.min(112,43+(l-(crown&255))/2+strand+sheen));
            return rgba(shade,shade+12,shade+30,alpha);
        }
        int crease=(v&3)==0?-9:(v&3)==1?5:0;
        int lum=(features||u>=32)&&skinDistance>1800?25+l*7/8:114+l/3+crease;
        return metal(lum,alpha);
    }
    static boolean recolor(NativeImage image){
        int unit=image.getWidth()/64;
        int crown=meanPatch(image,unit,9,1,6,6),cheek=meanPatch(image,unit,9,13,6,1);
        for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++){
            int u=x/unit,v=y/unit;
            if(v<16)image.setPixelRGBA(x,y,steelHead(image.getPixelRGBA(x,y),u,v,crown,cheek));
            else image.setPixelRGBA(x,y,0);
        }
        buildBody(image,unit,16,16,8,12,4,0);
        buildBody(image,unit,40,16,4,12,4,1);
        buildBody(image,unit,32,48,4,12,4,1);
        buildBody(image,unit,0,16,4,12,4,2);
        buildBody(image,unit,16,48,4,12,4,2);
        return true;
    }
    public static boolean recolorBlue(NativeImage image,boolean slim){
        int n=image.getWidth()/64;
        int crown=meanPatch(image,n,9,1,6,6),cheek=meanPatch(image,n,9,13,6,1);
        long eyes=eyeMask(image,n,cheek,crown);
        for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++){
            int u=x/n,v=y/n,p=image.getPixelRGBA(x,y);
            int col=(u&31)-8,row=v-8;
            boolean eye=col>=0&&col<8&&row>=0&&row<8&&(eyes&(1L<<(row*8+col)))!=0;
            image.setPixelRGBA(x,y,v<16?(eye?goldEye(p):blueHead(p,u,v,crown,cheek)):0);
        }
        blueBody(image,n,16,16,8,12,4,0);
        blueBody(image,n,40,16,slim?3:4,12,4,1);
        blueBody(image,n,32,48,slim?3:4,12,4,1);
        blueBody(image,n,0,16,4,12,4,2);
        blueBody(image,n,16,48,4,12,4,2);
        return true;
    }

    // Read the visible face including transparent HD hat overlays, then find a pair of eyes.
    // A single high-contrast decoration is not enough to tint either side.
    private static long eyeMask(NativeImage image,int n,int cheek,int crown){
        int[][] face=new int[8][8];
        for(int y=0;y<8;y++)for(int x=0;x<8;x++)face[y][x]=faceCell(image,n,x,y);
        long selected=0;
        float best=0;
        for(int y=2;y<=6;y++)for(int l=0;l<=2;l++)for(int r=4;r<=6;r++){
            if(r-l<4)continue;
            float a=eyePair(face[y][l],face[y][l+1],cheek,crown);
            float b=eyePair(face[y][r],face[y][r+1],cheek,crown);
            if(a<=0||b<=0)continue;
            float score=a+b-Math.abs(a-b)*.45f-Math.abs(l+r-6)*10-Math.abs(y-4)*7;
            if(score>best){
                best=score;
                selected=eyesOnRow(y,l,r);
                // Multi-row eyes may have shaded upper/lower whites. Extend only if both
                // eyes continue at the same columns and their pupils are on the same sides.
                for(int neighbor:new int[]{y-1,y+1}){
                    if(neighbor<2||neighbor>6)continue;
                    if(continuesEye(face[y],face[neighbor],l,cheek,crown)
                        &&continuesEye(face[y],face[neighbor],r,cheek,crown))
                        selected|=eyesOnRow(neighbor,l,r);
                }
            }
        }
        return selected;
    }

    private static long eyesOnRow(int y,int l,int r){return (3L<<(y*8+l))|(3L<<(y*8+r));}
    private static boolean continuesEye(int[] origin,int[] neighbor,int col,int cheek,int crown){
        int a=neighbor[col],b=neighbor[col+1],first=lum(a),second=lum(b);
        if((lum(origin[col])>lum(origin[col+1]))!=(first>second))return false;
        return eyePair(a,b,cheek,crown,108)>0;
    }

    private static int faceCell(NativeImage image,int n,int x,int y){
        int red=0,green=0,blue=0;
        for(int j=0;j<n;j++)for(int i=0;i<n;i++){
            int base=image.getPixelRGBA((8+x)*n+i,(8+y)*n+j);
            int hat=image.getPixelRGBA((40+x)*n+i,(8+y)*n+j);
            float a=(hat>>>24)/255f;
            red+=Math.round((base&255)*(1-a)+(hat&255)*a);
            green+=Math.round(((base>>>8)&255)*(1-a)+((hat>>>8)&255)*a);
            blue+=Math.round(((base>>>16)&255)*(1-a)+((hat>>>16)&255)*a);
        }
        return rgba(red/(n*n),green/(n*n),blue/(n*n),255);
    }

    private static int lum(int p){return ((p&255)*54+((p>>>8)&255)*183+((p>>>16)&255)*19)/256;}
    private static float eyePair(int one,int two,int cheek,int crown){
        return eyePair(one,two,cheek,crown,147);
    }

    private static float eyePair(int one,int two,int cheek,int crown,int minLight){
        int a=lum(one),b=lum(two);
        int light=a>b?one:two,dark=a>b?two:one;
        int high=Math.max(a,b),low=Math.min(a,b);
        if(high<minLight||high-low<46||distanceRGB(light,cheek)<1400)return 0;
        if(distanceRGB(dark,cheek)<600)return 0; // bright spots next to exposed skin are decorations
        if(distanceRGB(light,crown)<800&&distanceRGB(crown,cheek)>1800&&high<211)return 0;
        return high-low+Math.min(35f,(float)Math.sqrt(distanceRGB(light,cheek))*.18f);
    }

    private static int goldEye(int src){
        int a=src>>>24;
        if(a==0)return src;
        int level=lum(src);
        if(level<58)return rgba(37+level/2,22+level/4,9,a); // retain contrast at the pupil
        return rgba(Math.min(255,180+level/3),Math.min(232,120+level/2),24+level/6,a);
    }

    private static int blueHead(int p,int u,int v,int crown,int cheek){
        int a=p>>>24;if(a==0)return p;
        int x=u&31;
        boolean face=x>=8&&x<16&&v>=8, features=face&&v>=11&&x>=9&&x<=14;
        int hair=distanceRGB(p,crown),skin=distanceRGB(p,cheek);
        if(u>=32&&(v<11||!face)&&skin>1100)return p; // keep hat-layer hair strands and their original hue
        if(distanceRGB(crown,cheek)>650&&hair<skin&&(!features||v<12))return p;
        int lum=((p&255)*54+((p>>>8)&255)*183+((p>>>16)&255)*19)/256;
        if(features&&v<=12&&(lum>225||lum<38||skin>7200))return p; // eyes, lashes and brows
        int shade=83+(face?0:-6)+Math.max(-20,Math.min(16,(lum-lum(cheek))/2));
        return nightBlue(shade,a);
    }

    private static void blueBody(NativeImage img,int n,int u,int v,int w,int h,int d,int type){
        int[][] faces={{u+d,v,w,d},{u+d+w,v,w,d},{u,v+d,d,h},{u+d,v+d,w,h},
                       {u+d+w,v+d,d,h},{u+2*d+w,v+d,w,h}};
        for(int side=0;side<6;side++){
            int[] f=faces[side];
            for(int y=0;y<f[3];y++)for(int x=0;x<f[2];x++){
                boolean shorts=(type==0&&(side==1||side>=2&&y>=9))||(type==2&&(side==0||side>=2&&y<4));
                boolean edge=x==0||x==f[2]-1;
                int pixel;
                if(shorts){
                    int shade=(type==0&&y==9?30:19)+(side==3?6:0)+(edge?-4:0)+((x+y)%3);
                    pixel=rgba(shade,shade+1,shade+7,255);
                }else{
                    int stripe=side>=2&&(y==3||y==7)?-5:0;
                    int shade=side==0?90:side==1?57:side==3?83:side==5?72:68;
                    shade+=stripe+(edge?-9:4)+((x+2*y)%4)*2;
                    pixel=nightBlue(shade,255);
                }
                for(int dy=0;dy<n;dy++)for(int dx=0;dx<n;dx++)
                    img.setPixelRGBA((f[0]+x)*n+dx,(f[1]+y)*n+dy,pixel);
            }
        }
    }

    private static int nightBlue(int shade,int alpha){return rgba(shade-31,shade+5,shade+84,alpha);}
    private static int rgba(int r,int g,int b,int a){return(a<<24)|(b<<16)|(g<<8)|r;}
    private static int metal(int l,int a){return rgba(l,Math.min(255,l+10),Math.min(255,l+22),a);}
    private static void buildBody(NativeImage img,int unit,int u,int v,int w,int h,int d,int type){
        scan(img,unit,u+d,v,w,d,0,type);
        scan(img,unit,u+d+w,v,w,d,1,type);
        scan(img,unit,u,v+d,d,h,2,type);
        scan(img,unit,u+d,v+d,w,h,3,type);
        scan(img,unit,u+d+w,v+d,d,h,4,type);
        scan(img,unit,u+2*d+w,v+d,w,h,5,type);
    }
    // Metallic highlights follow each muscle rather than wrapping around as bands.
    private static final String[] CHEST={
        "46655664","67855876","79866897","68744786","35433453",
        "24655642","43544534","25755752","34533543"};
    private static final String[] BACK={
        "55777755","67855876","78644687","67533576","56422465",
        "46322364","35422453","24433442","23433432"};
    private static final String[] FLANK={
        "4555","5666","4455","3345","3443","4544","3453","3344","2333"};
    private static final String[] ARM_FRONT={
        "5775","7986","6854","4653","5763","4643",
        "3432","5753","6854","5743","4543","4554"};
    private static final String[] ARM_BACK={
        "5665","6875","6754","4543","5653","4543",
        "3332","4543","5764","4653","3543","4443"};
    private static final String[] LEG_FRONT={
        "0000","0000","0000","0000","6874","5753","4653","3543",
        "5743","5843","4733","4554"};
    private static final String[] LEG_BACK={
        "0000","0000","0000","0000","5654","4543","3432","4553",
        "5764","4654","3543","3443"};
    private static void scan(NativeImage img,int n,int u,int v,int w,int h,int side,int type){
        boolean left=type!=0&&v>=48;
        boolean inner=side==(left?2:4);
        String[] tones=switch(type){
            case 0->side==3?CHEST:side==5?BACK:FLANK;
            case 1->side==5?ARM_BACK:ARM_FRONT;
            default->side==5?LEG_BACK:LEG_FRONT;
        };
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            boolean shorts=(type==0&&(side==1||side>=2&&y>=9))||(type==2&&(side==0||side>=2&&y<4));
            int color;
            if(shorts){
                int edge=type==0&&y==9?18:type==2&&y==3?12:0;
                int red=(side==3?117:84)+(x&1)*4+edge;
                color=rgba(red,37+edge/2,48+edge/2,255);
            }else if(side<2){
                color=metal((side==0?200:114)-(x==0||x==w-1?10:0),255);
            }else{
                boolean flip=side==2||(type!=0&&(side==3&&left||side==5&&!left));
                int tone=tones[y].charAt(flip?w-1-x:x)-'0';
                int shade=side==3?0:side==5?8:type!=0&&inner?32:15;
                color=metal(86+tone*16-shade,255);
            }
            for(int dy=0;dy<n;dy++)for(int dx=0;dx<n;dx++)
                img.setPixelRGBA((u+x)*n+dx,(v+y)*n+dy,color);
        }
    }
}
