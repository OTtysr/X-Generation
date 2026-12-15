package dev.xgeneration.colossus;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Steel wounds follow synchronized health. Only Colossus suits receive a durability finish. */
public final class ColossusDamage {
    private ColossusDamage(){}

    public static int marks(Player p){
        if(!p.isAlive()||!Colossus.steel(p))return 0;
        float lost=Mth.clamp(1-p.getHealth()/Math.max(.001f,p.getMaxHealth()),0,1);
        // Like Wolverine, severity uses the square root of missing health.
        // The chest is marked first, with additional sites as health drops.
        return grade(lost,0f,.94f)
            | (grade(lost,.22f,.78f)<<4)
            | (grade(lost,.38f,.85f)<<8)
            | (grade(lost,.66f,1f)<<12);
    }

    private static int grade(float lost,float start,float weight){
        float severity=(float)Math.sqrt(Math.max(0,lost-start)/(1-start));
        return Math.round(15*severity*weight);
    }

    static float strength(int marks,int index){return ((marks>>>(index*4))&15)/15f;}

    public static float wear(ItemStack stack){
        return stack.getItem() instanceof ColossusSuits.Piece&&stack.isDamageableItem()&&stack.getMaxDamage()>0
            ? Mth.clamp(stack.getDamageValue()/(float)stack.getMaxDamage(),0,1):0;
    }

    // Local coordinates in model pixels; zero at the edges to keep adjacent faces joined.
    static float pit(int marks,int bone,int face,float x,float y){
        if(marks==0||face!=1&&face!=3)return 0;
        if(bone==0){
            int index=face==1?0:1;
            float a=oval(x-(index==0?-1.75f:1.5f),y-(index==0?2.55f:3.3f),2.05f,2.12f);
            return a*strength(marks,index)*1.14f;
        }
        if(bone==1||bone==2){
            float a=oval(x-(bone==1?-1.16f:1.16f),y-3.1f,1.12f,1.92f);
            return a*strength(marks,bone+1)*(face==1?.84f:.47f);
        }
        return 0;
    }
    private static float oval(float x,float y,float w,float h){
        float q=Mth.clamp(1-(x*x/(w*w)+y*y/(h*h)),0,1);
        return q*q;
    }

    // Short stepped scratches and exposed edges, not a uniform dark tint.
    static float abrasion(float wear,int variant,float u,float v){
        if(wear<.24f)return 1;
        float center=.29f+.12f*(variant&3);
        float scratch=Math.abs(u-center+(v-.39f)*.68f);
        if(v>.26f&&v<.54f&&scratch<.065f)
            return Mth.lerp(Mth.clamp((wear-.24f)/.45f,0,1),1,.56f);
        if(v>.27f&&v<.56f&&scratch<.12f) return .93f;
        if(wear>=.52f){
            float second=Math.abs(u-(.89f-center*.72f)-(v-.68f)*.87f);
            if(v>.51f&&v<.84f&&second<.075f)return Mth.lerp((wear-.52f)/.48f,1,.27f);
            if(wear>=.76f&&v>.65f&&v<.89f&&Math.abs(u-center-(v-.8f)*.38f)<.10f)
                return Mth.lerp((wear-.76f)/.24f,1,.20f);
        }
        return 1;
    }
}
