package dev.xgeneration.iceman.client;

import com.mojang.math.Axis;
import com.google.common.collect.MapMaker;
import dev.xgeneration.XGeneration;
import java.util.Map;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.Iceman;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.client.event.ViewportEvent;

/** The original stomp keeps its impact clock. Skill 3 gathers cold in the lead fist, then strikes the floor. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class IceStompPose {
    private static final Frame IDLE = new Frame(0, 0, 0, 0, 0, 0, 0);
    // Held wave state belongs to the visible player instance, not its reusable entity ID.
    private static final Map<Player,HeldPose> HELD = new MapMaker().weakKeys().makeMap();
    private static final class HeldPose {
        final net.minecraft.world.level.Level world;
        float previous,weight,previousProgress,progress;
        boolean striking;
        float strikeWeight,strikeProgress;
        HeldPose(Player player){world=player.level();}
    }
    private record HeldFrame(float weight,float progress) {
        static final HeldFrame NONE = new HeldFrame(0,0);
    }
    private record SurgeFrame(float weight,float progress,float windup,float contact,float compression) {}
    // Weight, lead pitch, boot height (pixels), torso pitch/shift, arm brace, camera brace.
    private static final Frame COIL = new Frame(.88f, -.045f, .39f, .10f, .042f, .045f, .07f);
    private static final Frame LIFT = new Frame(1f, -.28f, 2.62f, .035f, .080f, -.075f, -.08f);
    private static final Frame CONTACT = new Frame(1f, -.025f, 0f, .165f, .012f, .090f, .22f);
    private static final Frame REBOUND = new Frame(.50f, -.035f, 0f, .045f, .010f, .022f, .027f);

    private static net.minecraft.client.multiplayer.ClientLevel impactWorld;
    private static int impactActor = -1;
    private static long impactTick = Long.MIN_VALUE;
    private static float impactStrength=1f;
    private static boolean impactSurge;

    private IceStompPose() {}

    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e) {
        if(e.phase!=TickEvent.Phase.END || !e.player.level().isClientSide)return;
        Player p=e.player;
        if(!p.isAlive() || p.isRemoved() || p.isSpectator() || !Iceman.iceForm(p)){
            HELD.remove(p);
            return;
        }
        float progress=IceStatus.clientSurgeCharge(p,1f);
        boolean active=Float.isFinite(progress) && progress>=0f;
        HeldPose state=HELD.get(p);
        if(state!=null && state.world!=p.level()){HELD.remove(p);state=null;}
        // Preserve the actual displayed charge pose as the strike's starting frame.
        // GroundPunch is server-confirmed and the separate charge lease has ended.
        boolean striking=time(p,1f)>=0f && IceStatus.clientSurge(p);
        if(striking){
            if(state==null){
                state=new HeldPose(p);
                state.progress=.35f; // observer joined after the charge began
                HELD.put(p,state);
            }
            if(!state.striking){
                state.striking=true;
                state.strikeProgress=state.progress;
                state.strikeWeight=smooth(state.weight);
            }
            return;
        }
        if(state!=null && state.striking){HELD.remove(p);state=null;}
        if(state==null){
            if(!active)return;
            state=new HeldPose(p);
            HELD.put(p,state);
        }
        state.previous=state.weight;
        state.previousProgress=state.progress;
        state.weight=Mth.clamp(state.weight+(active?1f/5f:-1f/6f),0f,1f);
        if(active){
            float target=Mth.clamp(progress,0f,1f);
            // Charge samples grow linearly; smooth their presentation between packets.
            state.progress=Math.abs(target-state.progress)<.003f?target:Mth.lerp(.58f,state.progress,target);
        }
        if(!active && state.previous==0f && state.weight==0f)HELD.remove(p);
    }

    private static HeldFrame heldFrame(Player p,float partial) {
        HeldPose state=HELD.get(p);
        if(state==null || state.world!=p.level() || !p.isAlive() || p.isSpectator() || !Iceman.iceForm(p))
            return HeldFrame.NONE;
        // A newly accepted spray or another casting ability owns the arms immediately
        // after release. It need not wait out a visual-only wave fade.
        if(IceStatus.clientSurgeCharge(p,partial)<0f && (p.isUsingItem() || IceStatus.clientSpraying(p)))
            return HeldFrame.NONE;
        float pt=Mth.clamp(partial,0f,1f);
        return new HeldFrame(smooth(Mth.lerp(pt,state.previous,state.weight)),
                Mth.lerp(pt,state.previousProgress,state.progress));
    }

    /** One continuous choreography shared by first/third person and the fist-local frost. */
    private static SurgeFrame surgeFrame(Player p,float partial,float t){
        if(t<0f){
            HeldFrame h=heldFrame(p,partial);
            return new SurgeFrame(h.weight,h.progress,0f,0f,0f);
        }
        HeldPose cached=HELD.get(p);
        HeldFrame h=heldFrame(p,partial);
        boolean pinned=cached!=null && cached.world==p.level() && cached.striking;
        float g=pinned?cached.strikeProgress:cached==null?.35f:h.progress;
        float start=pinned?cached.strikeWeight:h.weight;
        float weight=Mth.lerp(smooth(t/2f),start,1f)
                *(1f-smooth((t-Iceman.SURGE_IMPACT-1.25f)/(Iceman.SURGE_DURATION-Iceman.SURGE_IMPACT-1.25f)));
        // The held fist is already prepared. Only a very short recoil (2t)
        // precedes the fast downward swing, with a brief planted contact.
        float windup=smooth(t/2f);
        float d=Mth.clamp((t-2f)/(Iceman.SURGE_IMPACT-2f),0f,1f);
        float contact=d*d*d*(4f-3f*d);
        float since=t-Iceman.SURGE_IMPACT;
        // Visual hit-stop: the fist stays planted while the torso absorbs the
        // impact for ~1.5 ticks. Do not freeze entity movement or the game.
        float compression=smooth(since/.40f)*(1f-smooth((since-.40f)/1.20f));
        return new SurgeFrame(weight,g,windup,contact,compression);
    }

    /** Render strength of the actual cold gathered on the dominant fist. Zero at ground contact. */
    static float chargeVisual(Player p,float partial){
        if(!p.isAlive() || p.isRemoved() || p.isSpectator() || !Iceman.iceForm(p))return 0f;
        float t=time(p,partial);
        // Arm recovery may blend out after cancellation, but cold is visualized
        // only during the live charge or the server-confirmed strike.
        if(t<0f ? IceStatus.clientSurgeCharge(p,partial)<0f : !IceStatus.clientSurge(p))return 0f;
        SurgeFrame f=surgeFrame(p,partial,t);
        float discharge=t<0f?1f:1f-smooth((t-Iceman.SURGE_IMPACT+.40f)/.40f);
        return Mth.clamp(f.weight*(.20f+.80f*f.progress)*discharge,0f,1f);
    }

    private static float stage(SurgeFrame f,float held,float wound,float impact){
        return Mth.lerp(f.contact,Mth.lerp(f.windup,held,wound),impact);
    }

    private static boolean surgeHand(Minecraft mc,Player player,RenderHandEvent event,float t) {
        SurgeFrame f=surgeFrame(player,event.getPartialTick(),t);
        if(f.weight<.003f || !event.getItemStack().isEmpty() || player.isUsingItem())return false;
        HumanoidArm arm=player.getMainArm();
        int side=arm==HumanoidArm.RIGHT?1:-1;
        var pose=event.getPoseStack();
        var renderer=(VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
        float clock=player.tickCount+event.getPartialTick(),w=f.weight,g=f.progress;
        pose.pushPose();
        try{
            // Gather by the chest; pull back a little on release, then drive the
            // SAME fist downward in an arc. Never reset to the idle hand between phases.
            float x=stage(f,.27f+.065f*g,.19f,.35f),y=stage(f,.20f+.055f*g,.30f,-.43f);
            float z=stage(f,-.055f,.12f,-.35f);
            float tremor=.004f*(.2f+.8f*g)*(1f-f.contact)*Mth.sin(clock*.47f);
            pose.translate(-side*x*w,(y+tremor-.046f*f.compression)*w,(z-.018f*f.compression)*w);
            // Rotate around the pinned vanilla distal center, not through the shoulder.
            pose.translate(side*.71f,-.52f,-1.10f);
            pose.mulPose(Axis.XP.rotationDegrees((stage(f,-15f,-26f,50f)+3.5f*f.compression)*w));
            pose.mulPose(Axis.YP.rotationDegrees(side*stage(f,10f,6f,-7f)*w));
            pose.mulPose(Axis.ZP.rotationDegrees(-side*stage(f,7f,12f,-6f)*w));
            pose.translate(-side*.71f,.52f,1.10f);
            renderer.xgeneration$renderPlayerArm(pose,event.getMultiBufferSource(),event.getPackedLight(),
                    event.getEquipProgress()*(1f-w),event.getSwingProgress()*(1f-w),arm);
            event.setCanceled(true);
            return true;
        }finally{pose.popPose();}
    }

    private static boolean surgeModel(PlayerModel<?> m,Player p,float partial,float t){
        SurgeFrame f=surgeFrame(p,partial,t);
        if(f.weight<.003f || p.isUsingItem())return false;
        float w=f.weight,g=f.progress,clock=p.tickCount+partial;
        boolean right=p.getMainArm()==HumanoidArm.RIGHT;
        int side=right?1:-1;
        ModelPart leadArm=right?m.rightArm:m.leftArm, otherArm=right?m.leftArm:m.rightArm;
        ModelPart leadSleeve=right?m.rightSleeve:m.leftSleeve, otherSleeve=right?m.leftSleeve:m.rightSleeve;
        ModelPart leadLeg=right?m.rightLeg:m.leftLeg, supportLeg=right?m.leftLeg:m.rightLeg;
        ModelPart leadPants=right?m.rightPants:m.leftPants, supportPants=right?m.leftPants:m.rightPants;

        // A stable, asymmetric grounded stance replaces (not stacks on top of)
        // vanilla's crouch pose. Keep the rigid legs attached at the hips and
        // plant their lowest sole corners instead of simply moving hips down.
        float oldHipY=(leadLeg.y+supportLeg.y)*.5f;
        float oldHipZ=(leadLeg.z+supportLeg.z)*.5f;
        float oldPitch=m.body.xRot,oldY=m.body.y,oldZ=m.body.z;
        float leadPitch=stage(f,-.38f-.10f*g,-.34f,-.78f-.025f*f.compression);
        float supportPitch=stage(f,.35f+.10f*g,.41f,.72f+.025f*f.compression);
        float leadRoll=side*stage(f,.075f,.055f,.045f),supportRoll=-leadRoll;
        float brace=p.onGround()?w*(1f-smooth((float)p.getDeltaMovement().horizontalDistance()/.16f)):0f;
        // PlayerRenderer lowers crouching players by 1/8 block. Compensate the
        // custom stance at full weight so neither foot sinks into the terrain.
        float sole=p.isCrouching()?22f:24f;
        float hipZ=stage(f,1.9f,1.8f,.85f);
        if(brace>.003f){
            leadLeg.y=Mth.lerp(brace,leadLeg.y,hipForSole(sole,leadPitch,leadRoll));
            supportLeg.y=Mth.lerp(brace,supportLeg.y,hipForSole(sole,supportPitch,supportRoll));
            leadLeg.z=Mth.lerp(brace,leadLeg.z,hipZ);
            supportLeg.z=Mth.lerp(brace,supportLeg.z,hipZ);
            pose(leadLeg,leadPants,brace,leadPitch,0f,leadRoll);
            pose(supportLeg,supportPants,brace,supportPitch,0f,supportRoll);
        }

        // Turn the torso about the *actual blended hip position*. At low weight
        // reproduce the vanilla offsets; at full weight build one coherent rig.
        // This is independent of whether the player keeps sneak pressed after
        // releasing the attack and doesn't layer a second crouch onto the arms.
        float pitch=Mth.lerp(w,oldPitch,stage(f,.40f+.075f*g,.29f,1.29f+.018f*f.compression));
        float hipY=(leadLeg.y+supportLeg.y)*.5f;
        float actualHipZ=(leadLeg.z+supportLeg.z)*.5f;
        float vanillaGapY=oldY+12f*Mth.cos(oldPitch)-oldHipY;
        float vanillaGapZ=oldZ+12f*Mth.sin(oldPitch)-oldHipZ;
        m.body.y=hipY+vanillaGapY*(1f-w)-12f*Mth.cos(pitch);
        m.body.z=actualHipZ+vanillaGapZ*(1f-w)-12f*Mth.sin(pitch);
        m.body.xRot=pitch;
        m.jacket.copyFrom(m.body);
        m.head.y=m.body.y+(m.head.y-oldY)*(1f-w);
        m.head.z=m.body.z+(m.head.z-oldZ)*(1f-w);
        // Preserve the player's live look direction; only add a subtle contact nod.
        m.head.xRot=Mth.clamp(m.head.xRot+.24f*f.contact*w,-Mth.HALF_PI,Mth.HALF_PI);
        m.hat.copyFrom(m.head);
        followSurgeShoulder(leadArm,m.body,oldY,oldZ,pitch,w);
        followSurgeShoulder(otherArm,m.body,oldY,oldZ,pitch,w);

        // Lead palm gathers near the upper chest; the other hand cradles the
        // charge and draws back for balance. A short recoil winds the fist up
        // before both shoulders drive into the seven-tick contact.
        float look=Mth.clamp(p.getViewXRot(partial)*Mth.DEG_TO_RAD*.16f,-.10f,.14f)*(1f-f.contact);
        float tremor=.006f*(.25f+.75f*g)*(1f-f.contact)*Mth.sin(clock*.42f);
        pose(leadArm,leadSleeve,w,stage(f,-.96f-.20f*g,-1.66f,-.22f-.015f*f.compression)+look+tremor,
                -side*stage(f,.11f,.12f,0f),-side*stage(f,.19f+.045f*g,.19f,.025f));
        pose(otherArm,otherSleeve,w,stage(f,-.54f-.11f*g,-.34f,.46f)-tremor,
                side*stage(f,.08f,.05f,0f),side*stage(f,.24f,.12f,-.20f));
        return true;
    }

    private static float hipForSole(float sole,float pitch,float roll){
        // Real 4-pixel-wide rigid lower limb: orient its entire lowest edge,
        // not only the center of the distal joint.
        return sole-(12f*Mth.cos(pitch)*Mth.cos(roll)
                +2f*Math.abs(Mth.sin(pitch)*Mth.cos(roll))+2f*Math.abs(Mth.sin(roll)));
    }

    private static void followSurgeShoulder(ModelPart arm,ModelPart torso,float oldY,float oldZ,float pitch,float weight){
        arm.y=torso.y+Mth.lerp(weight,arm.y-oldY,2f*Mth.cos(pitch));
        arm.z=torso.z+Mth.lerp(weight,arm.z-oldZ,2f*Mth.sin(pitch));
    }

    // Called by the existing ground-impact effect packet, not by the windup.
    static void confirmGroundImpact(int sourceId,boolean surge,float scale) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.player.getId() != sourceId) return;
        impactWorld = mc.level;
        impactActor = sourceId;
        impactTick = mc.level.getGameTime();
        impactSurge=surge;
        impactStrength=surge?1.08f+.27f*Mth.clamp((scale-1f)/.65f,0f,1f):1f;
    }

    static boolean hand(Minecraft mc, Player player, RenderHandEvent event) {
        float time = time(player, event.getPartialTick());
        boolean surge=IceStatus.clientSurge(player);
        if(time<0f || surge)return surgeHand(mc,player,event,time);
        if (!event.getItemStack().isEmpty() || player.isUsingItem()) return false;
        Frame frame = frame(time);
        float weight=frame.weight;
        if (weight < .003f) return false;

        HumanoidArm arm = player.getMainArm();
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        var renderer = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            // The hands are just a low balance brace; the foot supplies the original attack.
            pose.translate(side * .021f * frame.weight, -.135f * frame.brace, .023f * frame.weight);
            pose.translate(side * .71f, -.52f, -1.10f);
            pose.mulPose(Axis.ZP.rotationDegrees(side * 2.6f * frame.weight));
            pose.mulPose(Axis.XP.rotationDegrees(10f * frame.brace));
            pose.translate(-side * .71f, .52f, 1.10f);
            renderer.xgeneration$renderPlayerArm(pose, event.getMultiBufferSource(), event.getPackedLight(),
                event.getEquipProgress(), event.getSwingProgress() * (1f - weight), arm);
            event.setCanceled(true);
            return true;
        } finally {
            pose.popPose();
        }
    }
    static void camera(ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        if (mc.level != impactWorld) {
            impactWorld = null;
            impactActor = -1;
            impactTick = Long.MIN_VALUE;
            impactSurge=false;
            impactStrength=1f;
        }
        if (mc.player == null || mc.level == null || event.getCamera().getEntity() != mc.player) return;
        float partial = (float) event.getPartialTick();
        float tilt = (float) (double) mc.options.damageTiltStrength().get();
        if (tilt <= 0f) return;

        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        float time = time(mc.player, partial);
        float pitch = time >= 0f && time < Iceman.PUNCH_IMPACT && firstPerson ? frame(time).brace * 1.4f : 0f;
        boolean surge=time>=0 && IceStatus.clientSurge(mc.player);
        if(surge && firstPerson){
            SurgeFrame f=surgeFrame(mc.player,partial,time);
            pitch=f.weight*stage(f,0,-1.1f,4.5f);
        }
        if (impactActor == mc.player.getId() && impactTick != Long.MIN_VALUE) {
            float sinceImpact = mc.level.getGameTime() - impactTick + partial;
            pitch += (impactSurge?surgeImpactKick(sinceImpact):impactKick(sinceImpact)) * (firstPerson ? 1f : .63f)*impactStrength;
            if(impactSurge && sinceImpact>=0f && sinceImpact<4.6f){
                pitch=Mth.clamp(pitch,-8f,12.5f);
                if(firstPerson){
                    float pulse=Mth.sin(sinceImpact*1.9f)*(1f-smooth(sinceImpact/4.6f));
                    float side=mc.player.getMainArm()==HumanoidArm.RIGHT?1f:-1f;
                    event.setRoll(event.getRoll()+side*(1.15f+.50f*impactStrength)*pulse*tilt);
                }
            }
        }
        // Affect only the rendered camera, never player rotation, cursor input or the server.
        if (pitch != 0f) event.setPitch(event.getPitch() + pitch * tilt);
    }

    private static float surgeImpactKick(float age) {
        if(age<0f || age>=4.6f)return 0f;
        if(age<.23f)return 7.0f*smooth(age/.23f);
        if(age<1.80f)return Mth.lerp(smooth((age-.23f)/1.57f),7f,-1.7f);
        return -1.7f*(1f-smooth((age-1.80f)/2.8f));
    }

    private static float impactKick(float age) {
        if (age < 0f || age >= 5.6f) return 0f;
        if (age < .48f) return 4.6f * smooth(age / .48f);
        if (age < 2.45f) return Mth.lerp(smooth((age - .48f) / 1.97f), 4.6f, -.94f);
        return -.94f * (1f - smooth((age - 2.45f) / 3.15f));
    }

    static boolean model(PlayerModel<?> model, Player player, float partialTick) {
        float time = time(player, partialTick);
        if(time<0f || IceStatus.clientSurge(player)) return surgeModel(model,player,partialTick,time);
        Frame frame = frame(time);
        if (frame.weight < .003f) return false;

        boolean right = player.getMainArm() == HumanoidArm.RIGHT;
        int side = right ? 1 : -1;
        var lead = right ? model.rightLeg : model.leftLeg;
        var support = right ? model.leftLeg : model.rightLeg;
        var leadBoot = right ? model.rightPants : model.leftPants;
        var supportBoot = right ? model.leftPants : model.rightPants;
        var leadArm = right ? model.rightArm : model.leftArm;
        var balanceArm = right ? model.leftArm : model.rightArm;
        var leadSleeve = right ? model.rightSleeve : model.leftSleeve;
        var balanceSleeve = right ? model.leftSleeve : model.rightSleeve;

        // Vanilla has no knee. Raising the hip pivot by a few pixels keeps the boot below
        // the body instead of pointing it forward. The supporting foot never leaves the ground.
        lead.y -= frame.bootLift;
        lead.z += frame.bootLift * .53f;
        pose(lead, leadBoot, frame.weight, frame.lead, side * .025f, side * .025f);
        pose(support, supportBoot, frame.weight, 0f, 0f, 0f);
        pose(leadArm, leadSleeve, frame.weight, frame.armBrace * .70f, 0f, side * .075f);
        pose(balanceArm, balanceSleeve, frame.weight, frame.armBrace, 0f, -side * .095f);
        model.body.xRot = Mth.lerp(frame.weight, model.body.xRot, frame.torso);
        model.body.yRot = Mth.lerp(frame.weight, model.body.yRot, side * frame.shift * .75f);
        model.jacket.copyFrom(model.body);
        return true;
    }

    private static void pose(ModelPart part, ModelPart layer, float weight, float x, float y, float z) {
        part.xRot = Mth.lerp(weight, part.xRot, x);
        part.yRot = Mth.lerp(weight, part.yRot, y);
        part.zRot = Mth.lerp(weight, part.zRot, z);
        layer.copyFrom(part);
    }

    private static float time(Player player, float partialTick) {
        float progress = IceStatus.clientPunchProgress(player, partialTick);
        return progress < 0f || progress >= 1f ? -1f : progress * (IceStatus.clientSurge(player) ? Iceman.SURGE_DURATION : Iceman.PUNCH_DURATION);
    }

    private static Frame frame(float t) {
        float impact = Iceman.PUNCH_IMPACT;
        float peak = impact - 2f, rebound = impact + 3f;
        if (t < 2f) return mix(IDLE, COIL, smooth(t / 2f));
        if (t < peak) return mix(COIL, LIFT, smooth((t - 2f) / (peak - 2f)));
        if (t < impact) {
            float drop = (t - peak) / (impact - peak);
            return mix(LIFT, CONTACT, drop * drop * (2f - drop)); // accelerate into hard contact
        }
        if (t < rebound) return mix(CONTACT, REBOUND, smooth((t - impact) / (rebound - impact)));
        return mix(REBOUND, IDLE, smooth((t - rebound) / (Iceman.PUNCH_DURATION - rebound)));
    }

    private static Frame mix(Frame a, Frame b, float t) {
        return new Frame(Mth.lerp(t, a.weight, b.weight), Mth.lerp(t, a.lead, b.lead),
            Mth.lerp(t, a.bootLift, b.bootLift), Mth.lerp(t, a.torso, b.torso),
            Mth.lerp(t, a.shift, b.shift), Mth.lerp(t, a.armBrace, b.armBrace), Mth.lerp(t, a.brace, b.brace));
    }

    private static float smooth(float x) {
        x = Mth.clamp(x, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    private record Frame(float weight, float lead, float bootLift, float torso, float shift, float armBrace, float brace) {}
}
