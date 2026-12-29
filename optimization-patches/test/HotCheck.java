package net.minecraft.server.v1_16_R3;

import com.destroystokyo.paper.PaperWorldConfig;
import com.destroystokyo.paper.util.misc.PlayerAreaMap;
import com.destroystokyo.paper.util.misc.PooledLinkedHashSets.PooledObjectLinkedOpenHashSet;
import hw.purpur.patch.TrackingPassengers;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import org.spigotmc.TrackingRange.TrackingRangeType;
import org.spigotmc.SpigotWorldConfig;
import org.bukkit.Material;
import java.io.*;
import java.util.*;
import java.lang.reflect.*;
import sun.misc.Unsafe;

/** Detached entities and inventories. Does not start a server or create worlds. */
@SuppressWarnings({"unchecked","rawtypes","deprecation"})
public final class HotCheck {
    static final PrintStream log=System.out;
    static Unsafe alloc;
    static int checks;
    static long signature=11;
    static final int COUNT=2592;
    static final Entity[] entities=new Entity[COUNT];
    static final EntityItem[] items=new EntityItem[1536];
    static final Map<EntityPlayer,Boolean>[] tracking=new Map[COUNT];
    static final EntityPlayer[] players=new EntityPlayer[96];
    static final IdentityHashMap<Object,Integer> identity=new IdentityHashMap<>();
    static WorldServer world;
    static PlayerChunkMap map;
    static final Random rand=new Random(424256);
    static Method vanilla;
    static Field traits;
    static void req(boolean value){checks++;if(!value)throw new AssertionError("case "+checks);}
    static <T>T mock(Class<T> c)throws Exception{return c.cast(alloc.allocateInstance(c));}
    static Field field(Class<?> owner,String name)throws Exception{
        for(Class<?> c=owner;c!=null;c=c.getSuperclass()){
            try{var f=c.getDeclaredField(name);f.setAccessible(true);return f;}catch(NoSuchFieldException ignore){}
        }
        throw new NoSuchFieldException(name);
    }
    static void put(Object o,String name,Object v)throws Exception{field(o.getClass(),name).set(o,v);}
    static class Other extends EntityItem {
        int calls,ids;
        Other(){super(EntityTypes.ITEM,null);}
        public Collection<Entity> getAllPassengers(){calls++;return List.of(players[0]);}
        public int getId(){ids++;return 1122;}
    }
    static Entity entity(Class<? extends Entity> c,int i,TrackingRangeType type)throws Exception{
        Entity e=mock(c);
        e.world=world;
        put(e,"loc",new Vec3D(rand.nextDouble()*660-330,66,rand.nextDouble()*660-330));
        put(e,"passengers",new ArrayList<Entity>());
        put(e,"trackingRangeType",type);
        put(e,"id",i+1400);
        // allocateInstance skips the constructor. CtorProbe covers actual construction.
        traits.setByte(e,((Integer)vanilla.invoke(null,c)).byteValue());
        return e;
    }
    static void setup()throws Exception{
        var f=field(Unsafe.class,"theUnsafe");alloc=(Unsafe)f.get(null);
        traits=field(Entity.class,"hw$trackingTraits");
        vanilla=TrackingPassengers.class.getDeclaredMethod("vanillaMethods",Class.class);vanilla.setAccessible(true);
        DispenserRegistry.init();
        world=mock(WorldServer.class);map=mock(PlayerChunkMap.class);
        var provider=mock(ChunkProviderServer.class);put(world,"chunkProvider",provider);put(provider,"playerChunkMap",map);
        put(world,"spigotConfig",mock(SpigotWorldConfig.class));put(world,"paperConfig",mock(PaperWorldConfig.class));
        world.paperConfig.altItemDespawnRateMap=new EnumMap<>(Material.class);world.spigotConfig.itemDespawnRate=6000;
        var types=TrackingRangeType.values();
        int[] ranges=new int[types.length];for(int i=0;i<types.length;i++)ranges[i]=100-i*10;
        put(map,"entityTrackerTrackRanges",ranges);
        var maps=new PlayerAreaMap[ranges.length];put(map,"playerEntityTrackerTrackMaps",maps);
        for(int i=0;i<players.length;i++)players[i]=(EntityPlayer)entity(EntityPlayer.class,COUNT+i,TrackingRangeType.PLAYER);
        for(int i=0;i<maps.length;i++){
            maps[i]=new PlayerAreaMap();
            var backing=(Long2ObjectOpenHashMap)field(PlayerAreaMap.class,"areaMap").get(maps[i]);
            for(int x=-21;x<=21;x++)for(int z=-21;z<=21;z++)if((x+z+i)%7!=0){
                Object set=new PooledObjectLinkedOpenHashSet<EntityPlayer>(players[rand.nextInt(players.length)]);
                backing.put(MCUtil.getCoordinateKey(x,z),set); identity.put(set,identity.size()+1);
            }
        }
        var watcher=(DataWatcherObject<ItemStack>)field(EntityItem.class,"ITEM").get(null);
        for(int i=0;i<COUNT;i++){
            Entity e;
            if(i<items.length){
                EntityItem it=(EntityItem)entity(EntityItem.class,i,TrackingRangeType.MISC);
                var w=new DataWatcher(it);put(it,"datawatcher",w);
                w.register(watcher,i%3==0?new ItemStack(Items.DIAMOND):new ItemStack(Blocks.COBBLESTONE));w.registrationLocked=true;
                items[i]=it;e=it;
            }else if(i>=COUNT-players.length)e=players[i+players.length-COUNT];
            else switch(i%6){
                case 0:e=entity(EntityArmorStand.class,i,TrackingRangeType.MISC);break;
                case 1:e=entity(EntityChicken.class,i,TrackingRangeType.ANIMAL);break;
                case 2:e=entity(EntityCow.class,i,TrackingRangeType.ANIMAL);break;
                case 3:e=entity(EntityZombie.class,i,TrackingRangeType.MONSTER);break;
                case 4:e=entity(EntitySkeleton.class,i,TrackingRangeType.MONSTER);break;
                default:e=entity(EntityPig.class,i,TrackingRangeType.ANIMAL);
            }
            entities[i]=e;
            if(i>=items.length && i<COUNT-96 && i%18==0)e.passengers.add(players[i%96]);
            var tr=new Reference2BooleanOpenHashMap<EntityPlayer>();tracking[i]=tr;
            for(int p=0;p<4;p++)if((i+p)%7!=0)tr.put(players[(p+i)%96],p%2==0);
        }
        Collections.shuffle(Arrays.asList(entities),rand);
    }
    static void compare(Entity e){
        TrackingRangeType type=e.trackingRangeType;
        for(var p:e.getAllPassengers()){
            TrackingRangeType next=p.trackingRangeType;
            if(map.getEntityTrackerRange(next.ordinal())>map.getEntityTrackerRange(type.ordinal()))type=next;
        }
        Object ref=map.playerEntityTrackerTrackMaps[type.ordinal()].getObjectsInRange(MCUtil.getCoordinateKey(e));
        Object got=e.getPlayersInTrackRange();
        req(ref==got);
        signature=signature*31+identity.getOrDefault(got,0);
    }
    static void verify()throws Exception{
        for(int i=0;i<COUNT;i++){
            Entity e=entities[i];compare(e);
            var held=new ArrayList<>(e.passengers);
            if(!(e instanceof EntityPlayer))e.passengers.add(players[5]);
            compare(e);e.passengers.clear();compare(e);e.passengers.addAll(held);
            for(int p=0;p<6;p++){
                var player=players[(i+p)%players.length];
                boolean prev=TrackingPassengers.alreadyTracking(e,tracking[i],player);
                req(prev==(!(e instanceof EntityPlayer)&&tracking[i].containsKey(player)));
                req(!TrackingPassengers.alreadyTracking(e,new HashMap<>(),player));
            }
        }
        Other custom=(Other)entity(Other.class,0,TrackingRangeType.ANIMAL);compare(custom);
        req(custom.calls==2);var rel=new Reference2BooleanOpenHashMap<EntityPlayer>();rel.put(players[0],true);
        req(!TrackingPassengers.alreadyTracking(custom,rel,players[0]));req(custom.ids==0);
        var rates=world.paperConfig.altItemDespawnRateMap;
        for(int pass=0;pass<4;pass++){
            if(pass==1)rates.put(Material.DIAMOND,605);
            if(pass==2){rates.clear();world.spigotConfig.itemDespawnRate=165;}
            if(pass==3)world.paperConfig.altItemDespawnRateMap=new HashMap<>(Map.of(Material.COBBLESTONE,54));
            for(var d:items){
                int actual=d.getDespawnRate(),expected=world.paperConfig.altItemDespawnRateMap.getOrDefault(d.getItemStack().getBukkitStack().getType(),world.spigotConfig.itemDespawnRate);
                req(actual==expected);signature=signature*31+actual;
            }
        }
        log.println("HOT PASS checks="+checks+" trace="+Long.toHexString(signature));
    }
    public static void main(String[] args)throws Exception{
        try{
            setup();verify();
            System.exit(0);
        }catch(Throwable e){e.printStackTrace(log);System.exit(1);}
    }
}
