package dev.xgeneration;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Test real command registration and token parsing without changing a real player's save. */
public final class HeroXpCommandChecks {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        for(int cap:new int[]{100,200})for(int i=0;i<=cap;i++){
            check(HeroXpMath.clamp(i,cap)==i,"clamp identity");
            check(HeroXpMath.visible(i,0,cap)==i,"natural xp");
            check(HeroXpMath.visible(0,i,cap)==i,"fractional credits");
            check(HeroXpMath.add(i,Integer.MAX_VALUE,cap)==cap,"positive overflow");
            check(HeroXpMath.add(i,Integer.MIN_VALUE,cap)==0,"negative overflow");
            check(HeroXpMath.level(i,cap)==1+i/100,"rank");
        }
        CommandDispatcher<CommandSourceStack> dispatcher=new CommandDispatcher<>();
        HeroExperience.register(dispatcher);
        CommandSourceStack op=new CommandSourceStack(CommandSource.NULL,Vec3.ZERO,Vec2.ZERO,null,2,"Test",Component.literal("Test"),null,null);
        CommandSourceStack guest=op.withPermission(0);
        var root=dispatcher.getRoot().getChild("xhero");
        check(root.canUse(op)&&!root.canUse(guest),"requires OP");
        var xp=root.getChild("xp");
        check(xp.getChild("adds")==null,"removed alias");
        for(String verb:new String[]{"add","set"}){
            var node=xp.getChild(verb);
            var targets=(ArgumentCommandNode<?,?>)node.getChild("targets");
            var amount=(ArgumentCommandNode<?,?>)targets.getChild("amount");
            var hero=(ArgumentCommandNode<?,?>)amount.getChild("hero");
            check(targets.getType() instanceof EntityArgument,"player targets "+verb);
            check(amount.getType() instanceof IntegerArgumentType,"integer "+verb);
            check(hero.getType() instanceof ResourceLocationArgument,"hero ID "+verb);
            check(amount.getCommand()!=null&&hero.getCommand()!=null,"both signatures executable "+verb);
            var number=(IntegerArgumentType)amount.getType();
            check(number.getMinimum()==(verb.equals("set")?0:Integer.MIN_VALUE),"minimum "+verb);
            check(number.getMaximum()==Integer.MAX_VALUE,"maximum "+verb);
        }
        var query=xp.getChild("query");
        var target=(ArgumentCommandNode<?,?>)query.getChild("target");
        check(query.getCommand()!=null&&target.getCommand()!=null&&target.getChild("hero").getCommand()!=null,"query signatures");
        check(target.getType() instanceof EntityArgument,"single player query");
        // The vanilla selector parser requires a running Forge-transformed registry; test the
        // real dispatcher shape and non-selector parsing here, not a fake standalone game.
        var result=dispatcher.parse("xhero xp query",op);
        check(!result.getReader().canRead()&&result.getContext().getCommand()!=null,"self query parses");
        check(dispatcher.parse("xhero xp query",guest).getReader().canRead(),"guest denied");
        try {
            check(IntegerArgumentType.integer().parse(new StringReader("-25"))==-25,"signed add amount");
            try{IntegerArgumentType.integer(0).parse(new StringReader("-1"));throw new AssertionError("negative set accepted");}
            catch(com.mojang.brigadier.exceptions.CommandSyntaxException expected){checks++;}
        } catch(com.mojang.brigadier.exceptions.CommandSyntaxException unexpected){throw new AssertionError(unexpected);}
        System.out.println("Hero XP command checks: "+checks+" assertions passed");
    }
}