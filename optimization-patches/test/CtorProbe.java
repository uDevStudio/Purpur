package net.minecraft.server.v1_16_R3;

import java.lang.reflect.*;
import java.util.*;
import hw.purpur.patch.TrackingPassengers;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import org.bukkit.Material;

public final class CtorProbe {
    static final java.io.PrintStream LOG=System.out;
    static int checks;
    static void req(boolean t) {++checks;if(!t)throw new AssertionError("case "+checks);}
    static class Same extends EntityItem {
        Same(){super(EntityTypes.ITEM,null);}
    }
    static class Id extends Same { @Override public int getId(){return 10;} }
    static class Pass extends Same {
        int calls;
        @Override public Collection<Entity> getAllPassengers(){++calls;return List.of(this);}
    }
    static class Both extends Pass { @Override public int getId(){return 20;} }
    static class Probe extends Item {
        int calls;
        Probe(){super(new Item.Info());}
        @Override public int hashCode(){++calls; return 981;}
    }
    @SuppressWarnings({"unchecked","deprecation"})
    static void run() throws Exception {
        DispenserRegistry.init();
        EntityItem[] all={new EntityItem(EntityTypes.ITEM,null),new Same(),new Id(),new Pass(),new Both()};
        int[] expect={3,3,1,2,0};
        Field traits=Entity.class.getField("hw$trackingTraits");
        req(traits.isSynthetic()&&Modifier.isTransient(traits.getModifiers())&&Modifier.isFinal(traits.getModifiers()));
        var fast=new Reference2BooleanOpenHashMap<EntityPlayer>();
        EntityPlayer player;
        var unsafeField=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe=(sun.misc.Unsafe)unsafeField.get(null);
        player=(EntityPlayer)unsafe.allocateInstance(EntityPlayer.class);
        HotCheck.put(player,"passengers",new ArrayList<Entity>());
        fast.put(player,false);
        for(int i=0;i<all.length;++i) {
            var e=all[i];int v=expect[i];
            req(traits.getByte(e)==v);
            req(TrackingPassengers.alreadyTracking(e,fast,player)==((v&2)!=0));
            req(!TrackingPassengers.alreadyTracking(e,new HashMap<>(),player));
            var passengers=TrackingPassengers.forTracking(e);
            if((v&1)==0)req(((Pass)e).calls==1 && passengers.size()==1 && passengers.iterator().next()==e);
            else {req(passengers.isEmpty());e.passengers.add(player);req(TrackingPassengers.forTracking(e).contains(player));e.passengers.clear();}
        }
        var world=(WorldServer)unsafe.allocateInstance(WorldServer.class);
        HotCheck.put(world,"spigotConfig",unsafe.allocateInstance(org.spigotmc.SpigotWorldConfig.class));
        HotCheck.put(world,"paperConfig",unsafe.allocateInstance(com.destroystokyo.paper.PaperWorldConfig.class));
        world.paperConfig.altItemDespawnRateMap=new EnumMap<>(Material.class);
        var watcher=(DataWatcherObject<ItemStack>)HotCheck.field(EntityItem.class,"ITEM").get(null);
        var e=all[0];e.world=world;
        Set<Class<?>> unusual=new TreeSet<>(Comparator.comparing(Class::getName));
        Set<Class<?>> types=new HashSet<>();int n=0;
        for(var item:IRegistry.ITEM){
            ++n;types.add(item.getClass());
            if(item.getClass().getMethod("hashCode").getDeclaringClass()!=Object.class ||
               item.getClass().getMethod("equals",Object.class).getDeclaringClass()!=Object.class)unusual.add(item.getClass());
            world.spigotConfig.itemDespawnRate=n;
            var val=new ItemStack(item);
            e.getDataWatcher().set(watcher,val);
            req(e.getDespawnRate()==n);
            req(e.getItemStack().getBukkitStack()==val.getBukkitStack() || val.isEmpty());
            var mat=val.getBukkitStack().getType();
            world.paperConfig.altItemDespawnRateMap.put(mat,-n);
            req(e.getDespawnRate()==-n);
            world.paperConfig.altItemDespawnRateMap.clear();
        }
        Probe probe=new Probe();var custom=new ItemStack(probe);
        e.getDataWatcher().set(watcher,custom);
        custom.getBukkitStack();
        probe.calls=0;
        req(e.getDespawnRate()==n);
        req(probe.calls == 1 && unusual.isEmpty() && n == 976 && types.size() == 79);
        LOG.println("CTOR PASS checks="+checks+" registry="+n+" types="+types.size()+" unusual="+unusual+" customHashCalls="+probe.calls);
    }
    public static void main(String[] args) {
        try{run();}
        catch(Throwable e){e.printStackTrace(LOG);System.exit(1);}
    }
}
