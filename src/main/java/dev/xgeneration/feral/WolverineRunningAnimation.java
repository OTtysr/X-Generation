package dev.xgeneration.feral;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.TreeMap;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class WolverineRunningAnimation {
    private static final Logger LOGGER=LogUtils.getLogger();
    private static final String FILE="wolverine_running_claws.bbmodel";
    private static final int MAX_BYTES=1_500_000;
    private static final String BASIC_FILE="wolverine_basic_claws.bbmodel";
    private static volatile Set loaded=new Set(null,null), basic=new Set(null,null);

    private WolverineRunningAnimation(){}

    @SubscribeEvent
    public static void register(RegisterClientReloadListenersEvent event){
        event.registerReloadListener((ResourceManagerReloadListener)WolverineRunningAnimation::reload);
    }

    static Path editablePath(){
        return FMLPaths.CONFIGDIR.get().resolve("xgeneration").resolve(FILE);
    }

    private static void reload(ResourceManager resources){
        var running=reloadFile(resources,FILE,"run_slash_");
        if(running!=null)loaded=running;
        var normal=reloadFile(resources,BASIC_FILE,"basic_slash_");
        if(normal!=null)basic=normal;
    }

    private static Set reloadFile(ResourceManager resources,String fileName,String prefix){
        Pair bundled;
        byte[] bytes;
        try(var in=resources.open(XGeneration.id("animations/"+fileName))){
            bytes=in.readNBytes(MAX_BYTES+1);
            if(bytes.length>MAX_BYTES)throw new IOException("Bundled project exceeds size limit");
            bundled=parse(new StringReader(new String(bytes,StandardCharsets.UTF_8)),prefix);
        }catch(IOException|RuntimeException error){
            LOGGER.warn("Could not load bundled Wolverine animations",error);
            return null;
        }

        var file=editablePath().resolveSibling(fileName);
        try{
            if(Files.notExists(file)){
                Files.createDirectories(file.getParent());
                try{Files.write(file,bytes,StandardOpenOption.CREATE_NEW);}
                catch(java.nio.file.FileAlreadyExistsException ignored){}
            }
            return new Set(bundled,read(file,prefix));
        }catch(IOException|RuntimeException error){
            LOGGER.warn("Could not read edited Wolverine animation at {}; using the bundled clips: {}",file,error.toString());
            return new Set(bundled,bundled);
        }
    }

    static Pair read(Path path) throws IOException {return read(path,"run_slash_");}
    private static Pair read(Path path,String prefix) throws IOException {
        if(Files.size(path)>MAX_BYTES)throw new IOException("Project exceeds 1.5 MB");
        try(Reader reader=Files.newBufferedReader(path,StandardCharsets.UTF_8)){
            return parse(reader,prefix);
        }
    }

    static Pair parse(Reader reader) {return parse(reader,"run_slash_");}
    static Pair parse(Reader reader,String prefix) {
        var project=JsonParser.parseReader(reader).getAsJsonObject();
        Clip left=null,right=null;
        boolean camera=prefix.equals("view_slash_");
        for(var entry:project.getAsJsonArray("animations")){
            var obj=entry.getAsJsonObject();
            String name=obj.get("name").getAsString();
            if(name.equals(prefix+"left"))left=readClip(obj,"left_arm",camera);
            if(name.equals(prefix+"right"))right=readClip(obj,"right_arm",camera);
        }
        if(left==null || right==null)throw new IllegalArgumentException("Keep clips "+prefix+"left and "+prefix+"right");
        return new Pair(left,right);
    }

    private static Clip readClip(JsonObject animation,String bone,boolean camera) {
        float length=scalar(animation.get("length"));
        if(length<.15f || length>2f)throw new IllegalArgumentException("Clip length must be between 0.15 and 2 seconds");
        var keys=new TreeMap<Float,Key>();
        var positions=new TreeMap<Float,Key>();
        for(var pair:animation.getAsJsonObject("animators").entrySet()){
            var animator=pair.getValue().getAsJsonObject();
            if(!animator.has("name") || !animator.get("name").getAsString().equals(bone))continue;
            for(var entry:animator.getAsJsonArray("keyframes")){
                var key=entry.getAsJsonObject();
                String channel=key.get("channel").getAsString();
                boolean position=camera && "position".equals(channel);
                if(!position && !"rotation".equals(channel))continue;
                float time=scalar(key.get("time"));
                if(time<0 || time>length+.001f)throw new IllegalArgumentException("Keyframe time outside "+bone+" clip");
                var point=key.getAsJsonArray("data_points").get(0).getAsJsonObject();
                float x=(float)Math.toRadians(-axis(point,"x"));
                float y=(float)Math.toRadians( axis(point,"y"));
                float z=(float)Math.toRadians(-axis(point,"z"));
                String mode=key.has("interpolation")?key.get("interpolation").getAsString():"linear";
                if(position){
                    var offset=new Rotation(axis(point,"x")/16,axis(point,"y")/16,axis(point,"z")/16);
                    positions.put(time,new Key(time,offset,mode));
                }else keys.put(time,new Key(time,new Rotation(x,y,z),mode));
            }
        }
        if(keys.size()<2 || keys.size()>256)throw new IllegalArgumentException("Expected 2–256 rotation keyframes for "+bone);
        if(camera && (positions.size()<2 || positions.size()>256))
            throw new IllegalArgumentException("Expected 2-256 position keyframes for "+bone);
        return new Clip(length,keys.values().toArray(Key[]::new),positions.values().toArray(Key[]::new));
    }

    private static float scalar(JsonElement element){
        if(element==null || !element.isJsonPrimitive())throw new IllegalArgumentException("Missing numeric keyframe value");
        String value=element.getAsString().trim();
        float number=value.isEmpty()?0:Float.parseFloat(value);
        if(!Float.isFinite(number))throw new IllegalArgumentException("Nonfinite keyframe");
        return number;
    }

    private static float axis(JsonObject point,String axis){return Mth.clamp(scalar(point.get(axis)),-360f,360f);}

    private record Set(Pair bundled,Pair active){}
    record Pair(Clip left,Clip right) {
        Clip hand(HumanoidArm arm){return arm==HumanoidArm.RIGHT?right:left;}
    }
    private record Key(float time,Rotation pose,String mode){}
    record Rotation(float x,float y,float z) {
        Rotation subtract(Rotation other){return new Rotation(x-other.x,y-other.y,z-other.z);}
    }

    record Clip(float length,Key[] frames,Key[] positions) {
        Rotation at(float normalized){return sampleFrames(normalized,frames);}
        Rotation positionAt(float normalized){return sampleFrames(normalized,positions);}
        private Rotation sampleFrames(float normalized,Key[] frames){
            float time=Mth.clamp(normalized,0f,1f)*length;
            int hi=1;
            while(hi<frames.length && frames[hi].time<time)hi++;
            if(hi>=frames.length)return frames[frames.length-1].pose;
            var a=frames[hi-1];
            var b=frames[hi];
            if(time<=a.time)return a.pose;
            if(time>=b.time)return b.pose;
            if("step".equals(a.mode))return a.pose;
            float t=(time-a.time)/(b.time-a.time);
            if("catmullrom".equals(a.mode) || "catmullrom".equals(b.mode)){
                var p=frames[Math.max(0,hi-2)].pose;
                var q=frames[Math.min(hi+1,frames.length-1)].pose;
                return new Rotation(spline(p.x,a.pose.x,b.pose.x,q.x,t),spline(p.y,a.pose.y,b.pose.y,q.y,t),spline(p.z,a.pose.z,b.pose.z,q.z,t));
            }
            return new Rotation(Mth.lerp(t,a.pose.x,b.pose.x),Mth.lerp(t,a.pose.y,b.pose.y),Mth.lerp(t,a.pose.z,b.pose.z));
        }
    }

    private static float spline(float p,float a,float b,float q,float t){
        return .5f*(2*a+(b-p)*t+(2*p-5*a+4*b-q)*t*t+(-p+3*a-3*b+q)*t*t*t);
    }

    static Rotation sample(HumanoidArm arm,float normalized){
        var active=loaded.active;
        return active==null?null:active.hand(arm).at(normalized);
    }

    static Rotation difference(HumanoidArm arm,float normalized){
        var snapshot=loaded;
        return snapshot.active==null || snapshot.active==snapshot.bundled?new Rotation(0,0,0):
            snapshot.active.hand(arm).at(normalized).subtract(snapshot.bundled.hand(arm).at(normalized));
    }

    static Rotation basicSample(HumanoidArm arm,float frame){
        var active=basic.active;
        return active==null?null:active.hand(arm).at(frame);
    }

    static int basicTicks(HumanoidArm arm){
        var active=basic.active;
        return active==null?7:Math.max(3,Math.round(active.hand(arm).length*20));
    }

    static int ticks(HumanoidArm arm){
        var active=loaded.active;
        return active==null?8:Math.max(3,Math.round(active.hand(arm).length*20));
    }
}