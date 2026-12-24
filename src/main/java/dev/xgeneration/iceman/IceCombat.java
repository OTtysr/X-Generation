package dev.xgeneration.iceman;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class IceCombat {
    static final byte PRESS = 0, RELEASE = 1, KEEP = 2, CANCEL = 3, FOCUS = 4;
    private static final int WINDUP=8, MAX_HOLD=160, LEASE=32;
    private static final float SHELL_FOCUS_LIMIT=20f, ELITE_FOCUS_TAPER=.55f, ELITE_DAMAGE_BONUS=.22f;
    private static final int ELITE_CHILL_BONUS=7;
    private static final int ARC_GATHER=6, ARC_DURATION=46, ARC_COST=14, ARC_COOLDOWN=45;
    private static final int ARC_EXTRA_COST=5, ARC_MAX_SHIELDS=3, AIM_STEADY=2;
    static final double ARC_DEPTH=2.55;
    private static final double ARC_SEED=.19, ARC_RADIUS=1.66, ARC_STEP=.115;
    private static final int WALL_STAGES=7;
    private static final double LIFT_DEPTH=ARC_DEPTH-.70;
    private static final double WALL_HALF_WIDTH=2.40, WALL_CURVE=.83, WALL_HEIGHT=1.96;
    private static final double WALL_BAND=1.16, WALL_SEED_HALF=.08;
    private static final double JOIN_REACH=2.65, QUICK_JOIN_REACH=.83;
    private static final double RETARGET_COS=.848; // Roughly a 32 degree deliberate change.
    private static final Map<ServerPlayer, Input> INPUTS = new WeakHashMap<>();

    private static final class Input {
        long pressed=-1, lastSignal, ready, arcArmed=-1, arcReady, nextRepair;
        boolean maintaining;
        int focus=40;
        int sprayColdCarry; // hundredths, retained across spray releases
        float currentFocus=40, focusFrom=40;
        float focusElapsedMs=95;
        Arc arc, resting;
    }

    private record ShieldAim(Vec3 center,Vec3 normal,double surface,boolean lifted) {
        boolean grounded() { return Double.isFinite(surface); }

        Vec3 wallPoint(double across) {
            Vec3 side=new Vec3(-normal.z,0,normal.x);
            return new Vec3(center.x,surface,center.z).add(side.scale(WALL_HALF_WIDTH*across))
                    .subtract(normal.scale(WALL_CURVE*across*across));
        }
    }

    private record WallEnd(Vec3 at,Vec3 outside) {}
    private record Link(Vec3 from,Vec3 to) {}
    private record JoinOption(WallEnd end,double alignment,double startAt,int sweep,double cost) {}

    private static final class Formation {
        final ShieldAim aim;
        final long started;
        final ArrayList<IceWallEntity> panels=new ArrayList<>(WALL_STAGES*2);
        IceWallEntity disc;
        List<Link> continuation=List.of();
        int nextStage;
        long lastProgress;
        boolean paid;

        Formation(ShieldAim aim,long now) {
            this.aim=aim;
            started=lastProgress=now;
        }
    }

    private static final class Arc {
        final ServerLevel level;
        final Vec3 feet;
        final long started;
        final ArrayList<ShieldAim> sites=new ArrayList<>(ARC_MAX_SHIELDS);
        Vec3 heading;
        Formation active;
        ShieldAim pending, joinAim;
        List<IceWallEntity> joinFrom=List.of();
        long pendingSince, retryJoinAt;

        Arc(ServerPlayer p,long now) {
            level=p.serverLevel();
            feet=p.position();
            heading=Vec3.directionFromRotation(0,p.getYRot()).normalize();
            started=pendingSince=now;
        }

        ShieldAim aim(ServerPlayer p) {
            Vec3 look=p.getLookAngle();
            double horizontal=look.horizontalDistanceSqr();
            if (Double.isFinite(horizontal) && horizontal>=.0009) {
                double inv=1/Math.sqrt(horizontal);
                heading=new Vec3(look.x*inv,0,look.z*inv);
            }
            // Test the actual pitch, not the quantised sine in getLookAngle(). Even a
            // slight upward tilt aims a disc; its fixed plane is perpendicular to the ray.
            // Its own sight and clearance checks are authoritative, not the floor below.
            if (p.getXRot()<0f)
                return new ShieldAim(p.getEyePosition().add(look.scale(LIFT_DEPTH)),look,Double.NaN,true);
            Vec3 footprint=feet.add(heading.scale(ARC_DEPTH));
            Double supported=IceTerrain.arcSurface(p,feet,footprint,heading);
            if (supported==null) return null;
            if (Double.isFinite(supported))
                return new ShieldAim(new Vec3(footprint.x,supported+WALL_BAND,footprint.z),heading,supported,false);
            // A gap has no wall base. Freeze the disc on the original gaze ray as well.
            return new ShieldAim(p.getEyePosition().add(look.scale(ARC_DEPTH)),look,Double.NaN,false);
        }
    }

    static boolean empty(net.minecraft.world.entity.player.Player p) {
        return p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty() && !p.isUsingItem();
    }

    private static boolean valid(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.isSleeping() && !p.isPassenger() &&
            Iceman.powered(p) && Iceman.iceForm(p) && !Iceman.groundPunching(p) && empty(p);
    }

    static boolean formingWall(ServerPlayer p) {
        Input s=INPUTS.get(p);
        return s!=null && s.arc!=null;
    }

    static void forget(ServerPlayer p) {
        Input s=INPUTS.remove(p);
        if (s!=null) stop(p,s,p.level().getGameTime());
    }

    private static void stop(ServerPlayer p,Input s,long now) {
        if (s.arc!=null) {
            // There is no queued growth: the existing band and its exact collider stay as-is.
            if (!s.arc.sites.isEmpty()) s.arcReady=now+ARC_COOLDOWN;
            s.arc=null;
            IceStatus.channelArc(p,false);
        }
        // A fresh press is required after either input is released. The old spray must
        // not take over a still-held right button when the crouched cast ends.
        s.maintaining=false;
        s.resting=null;
        s.pressed=s.arcArmed=-1;
    }

    static void input(ServerPlayer p,byte action,int requestedFocus) {
        if (action<PRESS || action>FOCUS) return;
        if (!valid(p)) { forget(p); return; }
        Input s=INPUTS.get(p);
        long now=p.level().getGameTime();
        if (action==PRESS) {
            if (s==null) {
                s=new Input();
                INPUTS.put(p,s);
            }
            if (s.pressed<0 && now>=s.ready) {
                s.focus=Mth.clamp(requestedFocus,0,100);
                s.currentFocus=s.focusFrom=s.focus;
                s.focusElapsedMs=95;
                s.pressed=s.lastSignal=now;
                s.ready=now+WINDUP;
                if (p.isShiftKeyDown() && !Iceman.gliding(p)) s.arcArmed=now;
            }
            return;
        }
        if (s==null || s.pressed<0) return;
        if (action==KEEP || action==FOCUS) {
            int target=Mth.clamp(requestedFocus,0,100);
            if (s.focus!=target) {
                s.focusFrom=s.currentFocus;
                s.focusElapsedMs=0;
                s.focus=target;
            }
            if (action==KEEP) s.lastSignal=now;
        } else {
            stop(p,s,now);
        }
    }

    static boolean tick(ServerPlayer p) {
        Input s=INPUTS.get(p);
        if (s==null || s.pressed<0) return false;
        long now=p.level().getGameTime(), elapsed=now-s.pressed;
        if (!valid(p) || elapsed<0 || elapsed>MAX_HOLD || now-s.lastSignal>LEASE) {
            stop(p,s,now);
            return false;
        }
        // Flight consumes crouch as thrust. The player's manual spray must not
        // become an airborne wall windup while the vanilla sneak packet catches up.
        if (Iceman.gliding(p)) {
            if (s.arc==null) s.arcArmed=-1;
        } else if (p.isShiftKeyDown() && s.arcArmed<0) {
            s.arcArmed=now;
        }
        if (s.arcArmed>=0) {
            if (!p.isShiftKeyDown()) stop(p,s,now);
            else if (s.maintaining) {
                Arc resting=s.resting;
                // One held cast may change mode or aim a new disc after the first finishes.
                // Looking back at an existing site repairs it rather than rearming the cast.
                if (resting!=null && (now-resting.started>=ARC_DURATION || resting.level!=p.serverLevel() ||
                        p.position().distanceToSqr(resting.feet)>.0025)) s.resting=resting=null;
                ShieldAim next=resting==null ? null : resting.aim(p);
                if (next!=null && resting.active!=null && (!next.grounded() || !resting.active.aim.grounded()) &&
                        leaving(resting.active.aim,next) && !usedSite(resting,next) &&
                        resting.sites.size()<ARC_MAX_SHIELDS && p.onGround() && canBrace(p,resting.feet)) {
                    s.arc=resting;
                    s.resting=null;
                    s.maintaining=false;
                    tickArc(p,s,now);
                } else maintainShield(p,s,now);
            }
            else if (now-s.arcArmed>=WINDUP) tickArc(p,s,now);
            return false; // The independent wall state owns both-hand posture, not spray.
        }
        // Match the reticle's 95 ms ease-out over the two authoritative server ticks.
        // A KEEP heartbeat with the same target never restarts the transition.
        s.focusElapsedMs=Math.min(95,s.focusElapsedMs+50);
        s.currentFocus=IceStatus.easeFocus(s.focusFrom,s.focus,s.focusElapsedMs);
        if (elapsed<WINDUP) return false;
        if ((elapsed-WINDUP)%8==0) {
            // Use the interpolated focus for consumption as well as damage.
            // Store fractions across bursts so tapping cannot lose half a point.
            int bill=s.sprayColdCarry+Math.round(Mth.lerp(s.currentFocus/100f,250,100));
            if (!Iceman.useCombatCold(p,bill/100)) {
                stop(p,s,now);
                return false;
            }
            s.sprayColdCarry=bill%100;
        }
        if(elapsed==WINDUP) IceAttackVisuals.skillCue(p,4);
        spray(p,s,elapsed);
        return true;
    }

    private static boolean canBrace(ServerPlayer p,Vec3 anchor) {
        if (p.getAbilities().flying || p.isFallFlying() || p.isInWater() || p.isInLava() || p.isAutoSpinAttack())
            return false;
        if (!IceTerrain.arcFooting(p,anchor)) return false;
        AABB box=p.getBoundingBox().move(anchor.subtract(p.position())).deflate(.001);
        return !p.serverLevel().getBlockCollisions(p,box).iterator().hasNext();
    }

    private static void holdStill(ServerPlayer p,Vec3 anchor) {
        boolean shifted=p.position().distanceToSqr(anchor)>1e-10;
        Vec3 movement=p.getDeltaMovement();
        p.setDeltaMovement(Vec3.ZERO);
        p.setSprinting(false);
        if (shifted) {
            // Correct both server position and client prediction, without locking look input.
            if (p.connection!=null) p.connection.teleport(anchor.x,anchor.y,anchor.z,p.getYRot(),p.getXRot());
            else p.setPos(anchor);
        }
        p.setOnGround(true);
        p.resetFallDistance();
        if (p.connection!=null && (shifted || movement.horizontalDistanceSqr()>.0001 || movement.y>.035))
            p.connection.send(new ClientboundSetEntityMotionPacket(p));
    }

    private static void tickArc(ServerPlayer p,Input s,long now) {
        Arc arc=s.arc;
        if (arc==null) {
            if (now<s.arcReady || !p.onGround() || !canBrace(p,p.position())) {
                stop(p,s,now);
                return;
            }
            if (Iceman.cold(p)<ARC_COST) {
                Iceman.useCombatCold(p,ARC_COST);
                stop(p,s,now);
                return;
            }
            arc=s.arc=new Arc(p,now);
        }
        long age=now-arc.started;
        if (age>=ARC_DURATION || arc.level!=p.serverLevel() || p.position().distanceToSqr(arc.feet)>2.25 ||
                !canBrace(p,arc.feet)) {
            // In particular, never pull a dimension change or separate server teleport back.
            stop(p,s,now);
            return;
        }
        holdStill(p,arc.feet);
        IceStatus.channelArc(p,true);
        ShieldAim aim=arc.aim(p);
        if (aim==null) return; // Never guess open air in a chunk we cannot check.
        if (age>=4 && (age&1)==0) arcJets(p,arc,aim);

        Formation formation=arc.active;
        if (formation!=null && leaving(formation.aim,aim)) {
            // Mid-cast changes only redirect new material. Neither a grounded
            // band nor an airy disc is moved or raised again after we leave it.
            if (formation.aim.grounded() && aim.grounded() && !formation.panels.isEmpty()) {
                arc.joinAim=formation.aim;
                arc.joinFrom=List.copyOf(formation.panels);
            } else if (!aim.grounded() || !formation.aim.grounded()) {
                arc.joinFrom=List.of();
                arc.joinAim=null;
            }
            arc.active=formation=null;
            arc.pending=aim;
            arc.pendingSince=arc.retryJoinAt=now;
            if (arc.sites.size()>=ARC_MAX_SHIELDS) { stop(p,s,now); return; }
        }
        if (formation==null) {
            if (arc.pending==null || arc.pending.grounded()!=aim.grounded() ||
                    arc.pending.normal.dot(aim.normal)<.985 || Math.abs(arc.pending.center.y-aim.center.y)>.12) {
                arc.pending=aim;
                arc.pendingSince=arc.retryJoinAt=now;
            }
            if (age<ARC_GATHER || now-arc.pendingSince<AIM_STEADY || (age&1)!=0 || usedSite(arc,aim)) return;
            List<Link> join=List.of();
            if (aim.grounded() && !arc.joinFrom.isEmpty()) {
                if (now<arc.retryJoinAt) return;
                join=planJoinedWall(p,aim,arc.joinAim,arc.joinFrom,JOIN_REACH);
                // Same held turn is an extension, not permission to place a disconnected wall
                // beyond a trench, occupied crest, protected face or abrupt change in height.
                if (join.isEmpty()) { arc.retryJoinAt=now+6; return; }
            } else if (aim.grounded() && arc.sites.isEmpty()) {
                List<IceWallEntity> near=arc.level.getEntitiesOfClass(IceWallEntity.class,
                        new AABB(aim.center,aim.center).inflate(3,2,3),
                        wall->wall.arcStroke() && wall.isOwner(p) && !wall.isRemoved() &&
                                Math.abs(wall.getY()-aim.surface)<.012);
                if (!near.isEmpty()) join=planJoinedWall(p,aim,null,near,QUICK_JOIN_REACH);
            }
            formation=new Formation(aim,now);
            formation.continuation=join;
            arc.active=formation;
        }

        int cost=arc.sites.isEmpty() ? ARC_COST : ARC_EXTRA_COST;
        if (!formation.paid && Iceman.cold(p)<cost) {
            Iceman.useCombatCold(p,cost);
            stop(p,s,now);
            return;
        }
        if (formation.aim.grounded()) {
            buildGroundWall(p,s,arc,formation,now,cost);
        } else {
            buildAirDisc(p,s,arc,formation,now,cost);
        }
    }

    private static boolean usedSite(Arc arc,ShieldAim aim) {
        return arc.sites.stream().anyMatch(site->site.grounded()==aim.grounded() &&
                (aim.grounded() ? site.center.subtract(aim.center).horizontalDistanceSqr() :
                        site.center.distanceToSqr(aim.center))<.70*.70);
    }

    private static boolean leaving(ShieldAim from,ShieldAim to) {
        if (from.normal.dot(to.normal)<RETARGET_COS) return true;
        if (from.grounded()!=to.grounded()) return true;
        // Raising the same airborne aim a little farther must not abandon a paid seed.
        return !from.grounded() && !from.lifted && !to.lifted && Math.abs(from.center.y-to.center.y)>.48;
    }

    private static boolean firstMaterial(ServerPlayer p,Input s,Arc arc,Formation formation,
                                         IceWallEntity piece,long now,int cost) {
        if (!formation.paid) {
            if (!Iceman.useCombatCold(p,cost)) { piece.discard(); stop(p,s,now); return false; }
            formation.paid=true;
            arc.sites.add(formation.aim);
            if (formation.aim.grounded()) {
                arc.level.playSound(null,BlockPos.containing(piece.position()),
                    net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                    net.minecraft.sounds.SoundSource.BLOCKS,.54f,.79f);
            }
        }
        formation.lastProgress=now;
        return true;
    }

    private static void buildAirDisc(ServerPlayer p,Input s,Arc arc,Formation formation,long now,int cost) {
        if (formation.disc==null) {
            if (((now-formation.started)&1)!=0) return;
            ShieldAim aim=formation.aim;
            IceWallEntity shield=IceTerrain.placeRoundShield(p,arc.feet,aim.center,aim.normal,ARC_SEED,aim.lifted);
            if (shield==null || !firstMaterial(p,s,arc,formation,shield,now,cost)) return;
            formation.disc=shield;
            IceAttackVisuals.shieldFlash(arc.level,aim.center,aim.normal,(float)ARC_SEED,p.getId());
            return;
        }
        IceWallEntity disc=formation.disc;
        double radius=Math.min(ARC_RADIUS,disc.shieldRadius()+ARC_STEP);
        if (IceTerrain.growRoundShield(p,arc.feet,disc,radius,formation.aim.lifted)) formation.lastProgress=now;
        if (disc.isRemoved() || disc.shieldRadius()>=ARC_RADIUS-.002 || now-formation.lastProgress>10) {
            finishFormation(p,s,now);
        }
    }

    private static void buildGroundWall(ServerPlayer p,Input s,Arc arc,Formation formation,long now,int cost) {
        if (!formation.continuation.isEmpty()) {
            int end=Math.min(formation.nextStage+2,formation.continuation.size());
            while (formation.nextStage<end) {
                Link link=formation.continuation.get(formation.nextStage++);
                IceWallEntity wall=IceTerrain.placeArcStroke(p,link.from,link.to,WALL_BAND-WALL_SEED_HALF,WALL_BAND+WALL_SEED_HALF);
                if (wall==null) {
                    // A late protection listener or moved actor can invalidate a preflight.
                    // Never skip a link and create an orphan on the far side.
                    formation.nextStage=formation.continuation.size();
                    break;
                }
                if (!firstMaterial(p,s,arc,formation,wall,now,cost)) return;
                formation.panels.add(wall);
            }
        } else if (formation.nextStage<WALL_STAGES && now-formation.started>=formation.nextStage*2L) {
            int stage=formation.nextStage++;
            for (int sign=-1;sign<=1;sign+=2) {
                Vec3 start=formation.aim.wallPoint(sign*stage/(double)WALL_STAGES);
                Vec3 end=formation.aim.wallPoint(sign*(stage+1)/(double)WALL_STAGES);
                IceWallEntity wall=IceTerrain.placeArcStroke(p,start,end,WALL_BAND-WALL_SEED_HALF,WALL_BAND+WALL_SEED_HALF);
                if (wall==null) continue; // Real support and free volume for each piece, not a fallback disc.
                if (!firstMaterial(p,s,arc,formation,wall,now,cost)) return;
                formation.panels.add(wall);
            }
        }
        boolean unfinished=false;
        for (IceWallEntity wall:formation.panels) {
            if (wall.isRemoved()) continue;
            if (IceTerrain.growArcStroke(p,wall,WALL_HEIGHT)) formation.lastProgress=now;
            if (wall.strokeHeight()<WALL_HEIGHT-.002) unfinished=true;
        }
        int planned=formation.continuation.isEmpty() ? WALL_STAGES : formation.continuation.size();
        if (formation.paid && formation.nextStage>=planned &&
                (!unfinished || now-formation.lastProgress>10)) finishFormation(p,s,now);
    }

    /** A short joined patch, planned from an exact existing endpoint, not a second overlapping fan. */
    private static List<Link> planJoinedWall(ServerPlayer player,ShieldAim aim,ShieldAim previous,
                                             List<IceWallEntity> old,double reach) {
        Vec3 side=new Vec3(-aim.normal.z,0,aim.normal.x);
        Vec3 oldSide=previous==null ? null : new Vec3(-previous.normal.z,0,previous.normal.x);
        var options=new ArrayList<JoinOption>();
        for (IceWallEntity panel:old) {
            if (panel.isRemoved() || Math.abs(panel.getY()-aim.surface)>.012) continue;
            Vec3 delta=panel.strokeDelta();
            if (delta.horizontalDistanceSqr()<.0016) continue;
            for (int sign=-1;sign<=1;sign+=2) {
                Vec3 point=panel.position().add(delta.scale(.5*sign));
                boolean interior=old.stream().anyMatch(other->other!=panel && !other.isRemoved() &&
                    (other.position().add(other.strokeDelta().scale(.5)).distanceToSqr(point)<.0016 ||
                     other.position().subtract(other.strokeDelta().scale(.5)).distanceToSqr(point)<.0016));
                if (interior) continue;
                WallEnd end=new WallEnd(new Vec3(point.x,aim.surface,point.z),delta.scale(sign).normalize());
                int sweep=oldSide!=null ? (oldSide.dot(aim.normal)>=0 ? 1 : -1) :
                    (point.subtract(aim.center).dot(side)>0 ? -1 : 1);
                for (double offset:new double[]{0,.18,.36,.56,-.18,-.36}) {
                    double start=offset*sweep;
                    Vec3 jump=aim.wallPoint(start).subtract(end.at);
                    double gap=jump.horizontalDistance();
                    if (gap>reach) continue;
                    double alignment=gap<.060 ? 1 : end.outside.dot(jump.scale(1/gap));
                    if (alignment<-.22) continue;
                    options.add(new JoinOption(end,alignment,start,sweep,gap+Math.abs(start)*.85+(1-alignment)*.34));
                }
            }
        }
        options.sort(Comparator.comparingDouble(JoinOption::cost));
        for (int n=0;n<Math.min(18,options.size());n++) {
            JoinOption option=options.get(n);
            Vec3 at=option.end.at, target=aim.wallPoint(option.startAt);
            double gap=at.distanceTo(target);
            var route=new ArrayList<Link>();
            if (gap>=.060) {
                Vec3 control=at.add(option.end.outside.scale(Math.min(.44,gap*.30)));
                int sections=Math.max(1,(int)Math.ceil((at.distanceTo(control)+control.distanceTo(target))/.33));
                Vec3 last=at;
                for (int i=1;i<=sections;i++) {
                    double t=i/(double)sections;
                    Vec3 point=at.lerp(control,t).lerp(control.lerp(target,t),t);
                    if (!IceTerrain.arcJoinClear(player,last,point,WALL_BAND,WALL_SEED_HALF)) break;
                    route.add(new Link(last,point));
                    last=point;
                }
                // Preflight the whole connector first. No speculative unsupported bridge.
                if (route.size()!=sections) continue;
                at=target;
            }
            // Extend only onward in the direction of the turn. Don't rebuild the
            // opposite half of a full fan through earlier pieces.
            double across=option.startAt;
            while (route.size()<16 && Math.abs(across-option.sweep)>.0001) {
                double next=Mth.clamp(across+option.sweep/(double)WALL_STAGES,-1,1);
                Vec3 point=aim.wallPoint(next);
                if (at.distanceToSqr(point)<.045*.045) break;
                if (!IceTerrain.arcJoinClear(player,at,point,WALL_BAND,WALL_SEED_HALF)) break;
                route.add(new Link(at,point));
                at=point;
                across=next;
            }
            if (!route.isEmpty()) return List.copyOf(route);
        }
        return List.of();
    }

    private static void finishFormation(ServerPlayer p,Input s,long now) {
        s.arcReady=now+ARC_COOLDOWN;
        s.resting=s.arc;
        s.arc=null;
        IceStatus.channelArc(p,false);
        // Same held buttons may repair; a deliberate change of mode can resume this cast.
        s.maintaining=true;
        s.nextRepair=now;
    }

    private static void arcJets(ServerPlayer player,Arc arc,ShieldAim aim) {
        Vec3 hands=player.getEyePosition().add(aim.normal.scale(.48)).add(0,-.25,0);
        Vec3 convergence=aim.center;
        if (!arc.level.hasChunkAt(BlockPos.containing(convergence))) return;
        var obstruction=arc.level.clip(new ClipContext(hands,convergence,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,player));
        Vec3 contact=obstruction.getLocation();
        if (hands.distanceToSqr(contact)>.08)
            IceAttackVisuals.arcHands(arc.level,hands,contact,player.getId());
    }

    private static EntityHitResult sprayObstruction(ServerPlayer p,Vec3 eye,Vec3 end) {
        return ProjectileUtil.getEntityHitResult(p,eye,end,
                p.getBoundingBox().expandTowards(end.subtract(eye)).inflate(1),
                entity->!entity.isSpectator() && entity.isPickable() &&
                    (entity instanceof LivingEntity || entity instanceof IceWallEntity wall && !wall.isOwner(p)),
                eye.distanceToSqr(end));
    }

    private static EntityHitResult repairContact(ServerPlayer p,Vec3 eye,Vec3 end) {
        if (!IceWallEntity.hasRoundShields(p.serverLevel()) || eye.distanceToSqr(end)<1e-5) return null;
        // The native ray hook clips the actual round surface. Restrict the segment to
        // the previous block/creature hit, and allow only the first owned disc.
        return ProjectileUtil.getEntityHitResult(p,eye,end,new AABB(eye,end).inflate(.20),
                target->target instanceof IceWallEntity wall && wall.roundShield() &&
                    wall.isOwner(p) && wall.isPickable(),eye.distanceToSqr(end));
    }

    private static boolean replenish(ServerPlayer p,EntityHitResult contact) {
        if (contact==null || !(contact.getEntity() instanceof IceWallEntity shield) ||
                !shield.isOwner(p) || shield.shieldDurability()>=IceWallEntity.MAX_SHIELD_DURABILITY ||
                Iceman.cold(p)<1 || !shield.repairRoundShield(2)) return false;
        Iceman.useCombatCold(p,1);
        return true;
    }

    private static void maintainShield(ServerPlayer p,Input s,long now) {
        var world=p.serverLevel();
        if (!IceWallEntity.hasRoundShields(world) || (now&1)!=0 || Iceman.cold(p)<1) return;
        Vec3 eye=p.getEyePosition(), heading=p.getLookAngle();
        Vec3 range=eye.add(heading.scale(IceStatus.focusRange(s.currentFocus)));
        Vec3 end=world.clip(new ClipContext(eye,range,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getLocation();
        var screen=sprayObstruction(p,eye,end);
        var contact=repairContact(p,eye,screen==null ? end : screen.getLocation());
        if (contact==null || ((IceWallEntity)contact.getEntity()).shieldDurability()>=IceWallEntity.MAX_SHIELD_DURABILITY)
            return;
        if (now>=s.nextRepair && replenish(p,contact)) s.nextRepair=now+8;
        Vec3 source=eye.add(heading.scale(.48)).add(0,-.25,0);
        if (source.distanceToSqr(contact.getLocation())>.08)
            IceAttackVisuals.arcHands(world,source,contact.getLocation(),p.getId());
    }

    private static void spray(ServerPlayer p,Input s,long elapsed) {
        var world=p.serverLevel();
        Vec3 direction=p.getLookAngle(), eye=p.getEyePosition();
        float focus=s.currentFocus, spread=focus/100;
        double range=IceStatus.focusRange(focus);
        Vec3 far=eye.add(direction.scale(range));
        var block=world.clip(new ClipContext(eye,far,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        Vec3 end=block.getLocation();
        var hit=sprayObstruction(p,eye,end);
        Vec3 frostEnd=end;
        if (hit!=null) {
            end=hit.getLocation();
            if (hit.getEntity() instanceof IceWallEntity) frostEnd=end;
        }
        if ((elapsed&1)==0) {
            Vec3 side=Vec3.directionFromRotation(0,p.getYRot()+90);
            Vec3 hand=eye.add(side.scale(p.getMainArm()==HumanoidArm.RIGHT ? .31 : -.31))
                .add(0,-.28,0).add(direction.scale(.25));
            IceAttackVisuals.spray(world,eye.distanceToSqr(end)>.4 ? hand : eye,end,true,p.getId(),spread);
        }
        if ((elapsed-WINDUP)%8==0) {
            replenish(p,repairContact(p,eye,end));
            if (spread>=.62f) {
                IceTerrain.sprayFrost(p,eye,frostEnd,Mth.lerp((spread-.62f)/.38f,1.05f,2.75f));
            } else if (hit==null && block.getType()==HitResult.Type.BLOCK && block.getDirection()==Direction.UP) {
                IceTerrain.sprayFloorSpot(p,eye,block);
            }
            // A creature or nearer ice barrier must not freeze the wall behind it.
            if (hit==null && block.getType()==HitResult.Type.BLOCK && block.getDirection().getAxis().isHorizontal()) {
                IceTerrain.sprayWallFrost(p,eye,block,Mth.lerp(spread,.52f,2.55f));
            }
        }
        if ((elapsed-WINDUP)%10==0) sprayDamage(p,eye,direction,focus,range);
    }

    private record Candidate(LivingEntity target, Vec3 contact, double angle, double distance) {}

    private static void sprayDamage(ServerPlayer player, Vec3 eye, Vec3 aim, float focus, double range) {
        var world = player.serverLevel();
        double slope = Math.tan(Math.toRadians(IceStatus.focusHalfAngle(focus)));
        float spread = focus / 100;
        int level = Iceman.level(player);
        float power = sprayPower(level,spread);
        float eliteFocus = eliteFocus(level,spread);
        int limit = 1 + Mth.floor(4*spread+.0001f);
        Vec3 far = eye.add(aim.scale(range));
        AABB bounds = new AABB(eye,far).inflate(range*slope+.75);
        var victims = new ArrayList<Candidate>();
        for (LivingEntity target : world.getEntitiesOfClass(LivingEntity.class,bounds,
                e -> e.isPickable() && !e.isSpectator() && canDamage(player,e))) {
            AABB box = target.getBoundingBox();
            double along = box.getCenter().subtract(eye).dot(aim);
            if (along <= 0 || along > range + .8) continue;
            Vec3 nearAxis = eye.add(aim.scale(Math.min(range,along)));
            Vec3 point = new Vec3(Mth.clamp(nearAxis.x,box.minX+.001,box.maxX-.001),
                Mth.clamp(nearAxis.y,box.minY+.001,box.maxY-.001),
                Mth.clamp(nearAxis.z,box.minZ+.001,box.maxZ-.001));
            Vec3 offset = point.subtract(eye);
            double axial = offset.dot(aim), distance = offset.lengthSqr();
            if (axial <= 0 || distance > range*range) continue;
            double angle = Math.max(0,distance/(axial*axial)-1);
            if (angle <= slope*slope) victims.add(new Candidate(target,point,angle,distance));
        }
        victims.sort(Comparator.comparingDouble(Candidate::angle).thenComparingDouble(Candidate::distance));
        int tested=0, hitCount=0;
        for (Candidate target : victims) {
            if (++tested > 16 || hitCount >= limit) break;
            Vec3 point=target.contact;
            if (world.clip(new ClipContext(eye,point,ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,player)).getType() != HitResult.Type.MISS) continue;
            var screen = ProjectileUtil.getEntityHitResult(player,eye,point,new AABB(eye,point).inflate(.2),
                e -> e instanceof IceWallEntity wall && wall.isPickable() &&
                    !player.getUUID().equals(wall.ownerId()),target.distance);
            if (screen != null) continue;
            if (target.target.hurt(player.damageSources().playerAttack(player),power)) {
                if (chill(target.target,spread,eliteFocus)) IceAttackVisuals.freeze(world,point);
                if (focus<=SHELL_FOCUS_LIMIT && target.target.isAlive() && target.target.canFreeze()) {
                    IceShatter.coatFromSpray(player,target.target,level>=3);
                    Iceman.recordFocusedShell(player,target.target);
                }
                IceAttackVisuals.impact(world,point,true);
                hitCount++;
            }
        }
    }

    static boolean canDamage(ServerPlayer p, LivingEntity target) {
        return target != p && target.isAlive() && !p.isAlliedTo(target) &&
                (!(target instanceof net.minecraft.world.entity.player.Player other) || p.canHarmPlayer(other));
    }

    /** Mastery rewards aim without increasing the wide cone's crowd control. */
    private static float eliteFocus(int level,float spread) {
        return level>=3 ? 1f-Mth.clamp(spread/ELITE_FOCUS_TAPER,0f,1f) : 0f;
    }

    static float sprayPower(int level,float spread) {
        return Mth.lerp(spread,5.5f,2f)*(1f+ELITE_DAMAGE_BONUS*eliteFocus(level,spread));
    }

    /** Wider frost focuses on group control instead of single-target damage. */
    private static boolean chill(LivingEntity e, float spread,float eliteFocus) {
        int amplifier = spread >= .85f ? 2 : spread >= .55f ? 1 : 0;
        e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,
            Math.round(Mth.lerp(spread,20,64) + ELITE_CHILL_BONUS*eliteFocus),amplifier));
        if (!e.canFreeze() || spread < .32f) return false;
        int before=e.getTicksFrozen(), threshold=e.getTicksRequiredToFreeze();
        int gain=Math.round(Mth.lerp((spread-.32f)/.68f,6,62));
        int cap=Math.round(threshold*Mth.lerp(spread,.25f,1.15f));
        int after=Math.max(before,Math.min(cap,before+gain));
        if (after != before) e.setTicksFrozen(after);
        return before<threshold && after>=threshold;
    }
}
