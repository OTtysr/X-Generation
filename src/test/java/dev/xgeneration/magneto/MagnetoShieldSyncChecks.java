package dev.xgeneration.magneto;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import dev.xgeneration.magneto.MagnetoGatherOrbSync.Form;
import dev.xgeneration.magneto.MagnetoGatherOrbSync.State;

/** Validates the real presentation wire format without connecting a client or opening a save. */
public final class MagnetoShieldSyncChecks {
    public static void main(String... args) {
        var world=new ResourceLocation("minecraft","the_nether");
        var owner=UUID.fromString("b9850f1e-73dd-402d-abca-f9326dbe63ac");
        int checked=0;
        for(Form f:Form.values()) for(int cap:new int[]{0,300,4096,4097})
            for(int mass:new int[]{-1,0,1,65,300,4096}) for(int peak:new int[]{-1,0,65,300,4096}) {
                long seed=f==Form.SPIKES?0xcfedea12740803b5L:0L;
                var packet=new State(world,3,owner,mass,cap,f,peak,seed);
                var bytes=new FriendlyByteBuf(Unpooled.buffer());
                try {
                    packet.write(bytes); var round=State.read(bytes);
                    if (!round.equals(packet) || bytes.readableBytes()!=0)throw new AssertionError("wire");
                    boolean valid=f==Form.CLEAR ? cap==0&&mass==0&&peak==0
                        : cap>0 && cap<=4096 && mass>=0 && mass<=cap && (f!=Form.GATHERING||mass==0)
                        && (f==Form.GATHERING||f==Form.ORB_GATHERING||mass>0)
                        && (f==Form.SHIELD ? peak>=mass&&peak<=cap : peak==0);
                    if(round.valid()!=valid)throw new AssertionError("bounds: "+round);
                } finally {bytes.release();}
                checked++;
            }
        for(long seed:new long[]{0L,1L,Long.MAX_VALUE,Long.MIN_VALUE}){
            var formed=new State(world,3,owner,600,600,Form.SPIKES,0,seed);
            var raw=new FriendlyByteBuf(Unpooled.buffer());
            try {
                formed.write(raw);
                var decoded=State.read(raw);
                if(!formed.equals(decoded)||!decoded.valid()||raw.readableBytes()!=0)
                    throw new AssertionError("spike seed: "+seed);
            } finally {raw.release();}
            checked++;
        }
        if(new State(world,3,owner,60,300,Form.HELD,0,15L).valid())
            throw new AssertionError("foreign seed on retained sphere");
        var bytes=new FriendlyByteBuf(Unpooled.buffer());
        try {
            bytes.writeResourceLocation(world);bytes.writeVarInt(1);bytes.writeUUID(owner);
            bytes.writeVarInt(60);bytes.writeVarInt(300);bytes.writeByte(192);bytes.writeVarInt(0);
            if(State.read(bytes).valid())throw new AssertionError("unknown form");
        } finally {bytes.release();}
        System.out.println("OK: "+checked+" wire state combinations and invalid form; UUID, dimension, wear and formation seed preserved");
    }
}
