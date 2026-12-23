package dev.xgeneration.colossus;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.joml.Vector3f;

/** Standalone mesh test. Samples the shipped Red Tank rig against an uninflated, skintight armor shell. */
public final class JuggernautArmorGeometryChecks {
    private static int slices;
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static float number(JsonArray a,int i){return a.get(i).getAsFloat();}
    // Forward projection of the fitter plus the existing rig-anchor scales, not the player root scale.
    private static Vector3f fit(float x,float y,float z,int bone,boolean slim){
        Vector3f p=new Vector3f(x,y,z);JuggernautArmorFit.adapt(p,bone,1,slim);
        return bone==0?p.mul(1.34f,1.12f,1.48f):bone<=2?p.mul(1.28f,1.24f,1.28f):p.mul(1.28f,1.17f,1.30f);
    }
    public static void main(String[] args) throws Exception {
        var stream=Objects.requireNonNull(JuggernautArmorGeometryChecks.class.getResourceAsStream("/assets/xgeneration/geo/entity/hulk.geo.json"));
        JsonArray bones;
        try(var input=new InputStreamReader(stream,StandardCharsets.UTF_8)){
            bones=JsonParser.parseReader(input).getAsJsonObject().getAsJsonArray("minecraft:geometry")
                .get(0).getAsJsonObject().getAsJsonArray("bones");
        }
        for(JsonElement node:bones){
            JsonObject rig=node.getAsJsonObject();String name=rig.get("name").getAsString();
            int bone=switch(name){case "body"->0;case "right_arm"->1;case "left_arm"->2;case "right_leg"->3;case "left_leg"->4;default->-1;};
            if(bone<0)continue;
            JsonArray pivot=rig.getAsJsonArray("pivot");
            for(boolean slim:new boolean[]{false,true})for(JsonElement e:rig.getAsJsonArray("cubes")){
                JsonArray o=e.getAsJsonObject().getAsJsonArray("origin"),s=e.getAsJsonObject().getAsJsonArray("size");
                boolean arm=bone==1||bone==2;
                float half=bone==0?4:arm&&slim?1.5f:2, center=arm?(bone==1?-1:1)*(half-1):0;
                float top=arm?-2:0,bottom=arm?10:12,py=bone==0?27:number(pivot,1);
                float x0=number(pivot,0)-number(o,0)-number(s,0),x1=x0+number(s,0);
                float z0=-number(o,2)-number(s,2),z1=-number(o,2);
                for(int i=0;i<=16;i++){
                    float y=py-number(o,1)-number(s,1)*i/16f;
                    float ymin=fit(center,top,0,bone,slim).y,ymax=fit(center,bottom,0,bone,slim).y;
                    check(y>=ymin&&y<=ymax,name+" height");
                    float at=top+(bottom-top)*(y-ymin)/(ymax-ymin);
                    // The actual 12px-long vanilla faces are subdivided into five segments by the contour stream.
                    int count=(int)Math.ceil((bottom-top)/2.5);
                    float k=(at-top)*count/(bottom-top);
                    int idx=Math.min(count-1,Math.max(0,(int)k));float t=k-idx;
                    float ya=top+(bottom-top)*idx/count,yb=top+(bottom-top)*(idx+1)/count;
                    Vector3f min=fit(center-half,ya,-2,bone,slim).lerp(fit(center-half,yb,-2,bone,slim),t);
                    Vector3f max=fit(center+half,ya,2,bone,slim).lerp(fit(center+half,yb,2,bone,slim),t);
                    check(min.x<=x0+.001f&&max.x>=x1-.001f&&min.z<=z0+.001f&&max.z>=z1-.001f,
                        name+" slim="+slim+" at "+y+" does not enclose "+x0+","+x1+","+z0+","+z1+" shell="+min+" "+max);
                    slices++;
                }
            }
        }
        for(int n=0;n<5;n++)for(boolean slim:new boolean[]{false,true}){
            var p=new Vector3f(-1,4,2);JuggernautArmorFit.adapt(p,n,0,slim);
            check(p.equals(new Vector3f(-1,4,2)),"off-state identity");
        }
        check(slices>900,"coverage");System.out.println("Juggernaut armor: "+slices+" rig cross-sections + 10 inactive-form checks passed.");
    }
}
