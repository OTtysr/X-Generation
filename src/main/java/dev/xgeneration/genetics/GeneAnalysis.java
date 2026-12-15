package dev.xgeneration.genetics;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Server-owned specimen graph. Anything disconnected from the assay root is washed away. */
final class GeneAnalysis {
    static final int GREEN=8, ORANGE=8, NODES=GREEN+ORANGE, LINKS=12;
    static final int CUT_BASE=64, REMOVE_BASE=48, SCAN=76, RESCAN=77, BOTTLE=78;
    private static final int ALL=(1<<NODES)-1, GREENS=(1<<GREEN)-1, VERSION=2;
    private static final String TAG="XGenerationAnalysis";
    static final int[][] POINTS={{26,142},{61,139},{103,142},{140,137},{179,140},{64,178},{102,174},{166,177},{50,111},{93,119},{153,110},{34,161},{20,182},{108,159},{129,181},{181,161}};
    static final int[][] SPINE={{0,1},{1,2},{2,3},{3,4},{8,9},{9,10},{11,12},{13,14}};
    static final int[][] EDGES={{1,8},{3,10},{0,11},{2,13},{4,15},{11,5},{13,6},{15,7},{1,5},{2,6},{4,7},{10,15}};
    /** One conserved green core, with genuinely different branch routes and loops.
     * Index 0 is reserved for previously scanned specimens so their saved cuts stay meaningful.
     */
    static final int MORPH_COUNT=5;
    private static final int[][][] PLATES={POINTS,
        {{29,145},{58,143},{89,136},{108,158},{149,149},{50,174},{122,180},{173,176},{75,109},{125,111},{149,126},{23,165},{20,181},{95,160},{77,179},{179,139}},
        {{27,147},{64,128},{113,123},{157,138},{115,158},{53,106},{106,104},{168,172},{94,179},{67,160},{145,178},{35,168},{18,181},{130,105},{168,107},{180,150}},
        {{29,122},{67,151},{135,130},{100,120},{171,148},{50,180},{144,175},{187,176},{88,109},{150,110},{169,124},{25,146},{71,108},{130,153},{36,166},{174,169}},
        {{30,142},{51,112},{95,146},{124,120},{153,156},{70,175},{107,183},{172,181},{70,106},{104,109},{157,108},{25,165},{180,116},{108,166},{40,180},{182,141}}
    };
    private static final int[][][] CORE={SPINE,
        {{0,1},{1,2},{1,3},{3,4},{8,9},{8,10},{11,12},{13,14}},
        {{0,1},{1,2},{2,3},{3,4},{4,0},{8,9},{9,10},{10,8},{11,12},{13,14}},
        {{0,1},{1,3},{3,2},{2,4},{8,10},{10,9},{13,12},{11,14}},
        {{0,2},{2,1},{2,3},{2,4},{8,9},{9,10},{15,12},{11,14}}
    };
    private static final int[][] CORE_ANCHORS={{1,3,0,2,4,1,2,4,15},{2,4,0,3,4,1,3,4,13},
        {2,3,0,2,3,1,2,3,11},{3,4,0,2,4,1,2,4,15},{1,3,0,2,4,2,3,4,11}};
    private static final int[][][] CONNECTORS=makeConnectors();
    private static int[][][] makeConnectors(){
        int[][][] all=new int[MORPH_COUNT][LINKS][2];
        for(int m=0;m<MORPH_COUNT;m++){
            for(int i=0;i<LINKS;i++)all[m][i]=EDGES[i].clone();
            for(int i=0;i<5;i++)all[m][i][0]=CORE_ANCHORS[m][i];
            for(int i=8;i<=10;i++)all[m][i][0]=CORE_ANCHORS[m][i-3];
            all[m][11][1]=CORE_ANCHORS[m][8];
        }
        return all;
    }
    int morphology(){return Math.floorMod(tag.getInt("Morphology"),MORPH_COUNT);}
    int[][] spine(){return CORE[morphology()];}
    int[] edge(int id){return CONNECTORS[morphology()][id];}
    int pointX(int id){
        int x=PLATES[morphology()][id][0];
        int seed=tag.getInt("SpatialSeed");
        if(seed!=0){
            x+=jitter(seed,id);
            if((seed&1)!=0)x=206-x;
        }
        return Math.max(16,Math.min(190,x));
    }
    int pointY(int id){
        int y=PLATES[morphology()][id][1];
        int seed=tag.getInt("SpatialSeed");
        if(seed!=0)y+=jitter(seed^0x613b4d93,id);
        return Math.max(103,Math.min(185,flipped()?290-y:y));
    }
    private static int jitter(int seed,int id){
        int salt=seed^(id*0x9e3779b9);
        salt^=salt>>>16;salt*=0x7feb352d;salt^=salt>>>15;
        return Math.floorMod(salt,7)-3;
    }
    int survivingNodes(){return NODES-Integer.bitCount(deleted());}
    private final CompoundTag tag;

    GeneAnalysis(ItemStack sample){this(sample.getOrCreateTagElement(TAG));}
    private GeneAnalysis(CompoundTag tag){
        this.tag=tag;
        if(tag.getInt("GraphVersion")!=VERSION){
            tag.putInt("GraphVersion",VERSION);
            tag.remove("Deleted");tag.remove("Cut");tag.remove("Repaired");
        }
    }
    static GeneAnalysis read(ItemStack stack){
        var t=stack.getTagElement(TAG);
        return new GeneAnalysis(t==null?new CompoundTag():t.copy());
    }
    boolean scanned(){return tag.getBoolean("Scanned");}
    int pattern(){return Math.floorMod(tag.getInt("Pattern"),28);}
    boolean flipped(){return pattern()>=14;}
    void scan(ServerPlayer p){
        if(scanned())return;
        tag.putBoolean("Scanned",true);
        tag.putInt("Pattern",p.getRandom().nextInt(28));
        tag.putInt("Morphology",1+p.getRandom().nextInt(MORPH_COUNT-1));
        tag.putInt("SpatialSeed",p.getRandom().nextInt()|2);
        int band=p.getRandom().nextInt(100);
        int start=initialFor(band,p.getRandom().nextInt(25));
        int ceiling=ceilingFor(start,p.getRandom().nextInt(100),p.getRandom().nextInt(35));
        tag.putInt("InitialPurity",start);
        tag.putInt("PurityCeiling",ceiling);
    }
    static int initialFor(int band,int value){return (band<80?1:band<95?26:51)+value;}
    static int ceilingFor(int initial,int band,int value){return band<25?100:Math.max(initial+ORANGE,65+value);}
    private int tethered(){return 1+pattern()%7;}
    private int deleted(){return tag.getInt("Deleted")&ALL;}
    private int cuts(){return tag.getInt("Cut");}
    private int repairs(){return tag.getInt("Repaired");}
    boolean alive(int n){return (deleted()&(1<<n))==0;}
    private boolean baseEdge(int id,int cut,int bypass){
        if(id>=8&&id<=10)return (tethered()&(1<<(id-8)))==0||(bypass&(1<<id))!=0;
        if((cut&(1<<id))!=0)return false;
        if(id>=5&&id<=7)return (tethered()&(1<<(id-5)))!=0;
        return id!=11||(pattern()&1)!=0;
    }
    boolean linked(int i){return alive(edge(i)[0])&&alive(edge(i)[1])&&baseEdge(i,cuts(),repairs());}
    boolean bypass(int i){return i>=8&&i<=10;}
    boolean canEdit(int i){
        if(!scanned()||i<0||i>=LINKS||!alive(edge(i)[0])||!alive(edge(i)[1]))return false;
        return bypass(i)?!linked(i):linked(i);
    }
    private int connected(int gone,int cut,int bypass){
        int seen=1;
        int last;
        do{
            last=seen;
            for(var pair:spine())seen=flood(seen,gone,pair);
            for(int i=0;i<LINKS;i++)if(baseEdge(i,cut,bypass))seen=flood(seen,gone,edge(i));
        }while(last!=seen);
        return seen;
    }
    private static int flood(int seen,int gone,int[] edge){
        int both=(1<<edge[0])|(1<<edge[1]);
        return (gone&both)==0&&(seen&both)!=0?seen|both:seen;
    }
    int predictedLoss(int i){
        if(!canEdit(i)||bypass(i))return 0;
        int after=connected(deleted(),cuts()|(1<<i),repairs());
        return Integer.bitCount(GREENS&~(after|deleted()));
    }
    boolean cut(int i){
        if(!canEdit(i))return false;
        if(bypass(i))tag.putInt("Repaired",repairs()|(1<<i));
        else{
            tag.putInt("Cut",cuts()|(1<<i));
            tag.putInt("Deleted",ALL&~connected(deleted(),cuts(),repairs()));
        }
        return true;
    }
    boolean remove(int n){
        if(!scanned()||n<=0||n>=NODES||!alive(n))return false;
        tag.putInt("Deleted",ALL&~connected(deleted()|(1<<n),cuts(),repairs()));
        return true;
    }
    int initialPurity(){return scanned()?Math.max(1,Math.min(92,tag.getInt("InitialPurity"))):0;}
    int purityCeiling(){return tag.contains("PurityCeiling")?Math.max(initialPurity()+ORANGE,Math.min(100,tag.getInt("PurityCeiling"))):100;}
    int contaminantWeight(int i){
        int load=purityCeiling()-initialPurity();
        return load/ORANGE+(((i+pattern())%ORANGE)<load%ORANGE?1:0);
    }
    int purity(){
        if(!scanned())return 0;
        int total=initialPurity();
        for(int i=0;i<ORANGE;i++)if(!alive(GREEN+i))total+=contaminantWeight(i);
        return total;
    }
    int integrity(){return 100-Integer.bitCount(deleted()&GREENS)*100/GREEN;}
    boolean ready(){return scanned()&&Integer.bitCount(deleted()&GREENS)<=2;}
    static int successBasis(int purity){
        int p=Math.max(1,Math.min(100,purity));
        return p<=50?100+Math.round((p-1)*900f/49f):1000+(p-50)*60;
    }
    static String percent(int basis){
        return basis%100==0?Integer.toString(basis/100):String.format(java.util.Locale.ROOT,"%.2f",basis/100.0);
    }
    boolean perfect(){return ready()&&purity()==100&&integrity()==100;}
}