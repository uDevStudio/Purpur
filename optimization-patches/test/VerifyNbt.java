import it.unimi.dsi.fastutil.objects.*;
import net.minecraft.server.v1_16_R3.*;
import java.util.*;
import java.io.*;

/** Differential test against the previous scan and independent map/tree oracles. */
public final class VerifyNbt {
    static final Random random = new Random(927405282323L);
    static int checks, rawCases, nbtCases, mutCases, indirectCases, dispatchCases;
    static final String[] KEYS = {
        null, "id", "lvl", "Name", "Lore", "Aa", "BB", "AaAa", "BBBB", "AaBB", "BBAa",
        "AaAaAa", "BBBBBB", "AaBBAa", "m", "K", "n", "r", "v", "Damage", "test:key", "display",
        "Enchantments", "PublicBukkitValues", "d", "t", "z", "", "alpha", "beta", "gamma", "delta"
    };
    static final Object[] VALUES = {
        null, true, false, 1, 2, 0, "x", new String("x"), "Aa", "BB", NBTTagInt.a(4),
        NBTTagString.a("abc"), NBTTagString.a("abc"), NBTTagString.a("Aa"),
        NBTTagString.a("BB"), new int[]{5,6}, new int[]{5,6}, new NBTTagIntArray(new int[]{5,6}),
        new NBTTagIntArray(new int[]{5,6}), new NBTTagIntArray(new int[]{5,7})
    };
    static int r(int n){return random.nextInt(n);}
    static boolean coin(){return random.nextBoolean();}
    static String key(){return KEYS[r(KEYS.length)];}
    static Object val(){return VALUES[r(VALUES.length)];}
    static void req(boolean b) {
        ++checks;
        if(!b)throw new AssertionError("case "+checks);
    }
    static Object2ObjectOpenHashMap<String,Object> raw(int size) {
        float[] factors={.6f,.75f,.8f,.9f,1f};
        var a=new Object2ObjectOpenHashMap<String,Object>(size,factors[r(factors.length)]);
        if(coin())a.defaultReturnValue(val());
        return a;
    }
    static void rawCheck(Object2ObjectOpenHashMap<String,Object> a,Object2ObjectOpenHashMap<String,Object> b) {
        ++rawCases;
        boolean ab=HwNbtControl.equal(a,b),ba=HwNbtControl.equal(b,a);
        req(HwNbtEntries.equal(a,b)==ab);
        req(HwNbtEntries.equal(b,a)==ba);
        req(new HashMap<>(a).equals(new HashMap<>(b))==ab);
        req(new HashMap<>(b).equals(new HashMap<>(a))==ba);
    }
    static void randomMaps(){
        for(int i=0;i<80000;++i) {
            var a=raw(r(15));
            var b=raw(r(15));
            int n=r(26);
            for(int j=0;j<n;++j) a.put(key(),val());
            var keys=new ArrayList<>(a.keySet());
            if(coin())Collections.shuffle(keys,random);
            for(String key:keys)b.put(key!=null&&coin()?new String(key):key,a.get(key));
            if(coin())a.trim();
            if(coin())b.trim();
            rawCheck(a,b);
            for(int k=0;k<2;k++){
                var m=coin()?a:b;
                String key=key();
                switch(r(7)){
                    case 0 -> m.remove(key);
                    case 1 -> m.put(key,null);
                    case 2 -> m.put(key,m.defaultReturnValue());
                    case 3 -> m.defaultReturnValue(val());
                    case 4 -> m.trim();
                    case 5 -> {m.remove(key);m.put(key,val());}
                    case 6 -> m.put(key,val());
                }
                rawCheck(a,b);
            }
        }
        // Every combination of tiny table keys, nulls and collision pairs.
        for(int i=0;i<KEYS.length;i++)for(int j=0;j<KEYS.length;j++){
            for(int p=0;p<VALUES.length;p++) {
                String first=KEYS[i],last=KEYS[j];
                var a=new Object2ObjectOpenHashMap<String,Object>(2,.8f);
                var b=new Object2ObjectOpenHashMap<String,Object>(2,.8f);
                a.put(first,VALUES[p]);a.put(last,VALUES[(p+3)%VALUES.length]);
                b.put(last,a.get(last));b.put(first,a.get(first));
                rawCheck(a,b);
                b.put(first,VALUES[(p+1)%VALUES.length]);rawCheck(a,b);
                b.put(first,a.get(first));b.put(last,VALUES[(p+2)%VALUES.length]);rawCheck(a,b);
                b.remove(first);b.put("xxx",a.get(first));rawCheck(a,b);
                b.clear();b.putAll(a);rawCheck(a,b);
            }
        }
    }
    static NBTBase tag(int d) {
        int kind=r(d>3 ? 10 : 14);
        return switch(kind) {
            case 0 -> NBTTagString.a("Aa"+r(6));
            case 1 -> NBTTagString.a("BB"+r(6));
            case 2 -> NBTTagByte.a((byte)r(256));
            case 3 -> NBTTagShort.a((short)r(32000));
            case 4 -> NBTTagInt.a(random.nextInt());
            case 5 -> NBTTagLong.a(random.nextLong());
            case 6 -> NBTTagDouble.a(random.nextDouble());
            case 7 -> new NBTTagByteArray(new byte[]{1,2,(byte)r(3),4});
            case 8 -> new NBTTagIntArray(new int[]{1,2,r(3),4});
            case 9 -> new NBTTagLongArray(new long[]{1,2,r(3),4});
            case 10,11 -> compound(d+1);
            default -> list(d+1);
        };
    }
    static NBTTagList list(int d) {
        NBTTagList l=new NBTTagList();
        if(r(8)==0)return l;
        var elem = tag(d+1);
        int n=r(4)+1;
        for(int i=0;i<n;++i)l.add(coin()?elem:elem.clone());
        return l;
    }
    static NBTTagCompound compound(int d) {
        var c=new NBTTagCompound();
        int n=r(d==0?11:5);
        for(int i=0;i<n;++i) {
            String name=KEYS[1+r(KEYS.length-1)];
            c.set(coin()?name:new String(name),tag(d+1));
        }
        return c;
    }
    static boolean oracle(NBTBase a, NBTBase b) {
        if(a==b)return true;
        if(a==null || b==null || a.getClass()!=b.getClass())return false;
        if(a instanceof NBTTagCompound x && b instanceof NBTTagCompound y) {
            if(x.map.size()!=y.map.size())return false;
            for(var e:x.map.entrySet())if(!y.hasKey(e.getKey()) || !oracle(e.getValue(), y.get(e.getKey())))return false;
            return true;
        }
        if(a instanceof NBTTagList x && b instanceof NBTTagList y) {
            if(x.size()!=y.size())return false;
            for(int i=0;i<x.size();i++)if(!oracle(x.get(i),y.get(i)))return false;
            return true;
        }
        return Objects.equals(a,b);
    }
    static void nbtCheck(NBTTagCompound a, NBTTagCompound b) {
        ++nbtCases;
        boolean expected=oracle(a,b);
        req(a.equals(b)==expected); req(b.equals(a)==expected);
        if(expected)req(a.hashCode()==b.hashCode());
        var x=(Object2ObjectOpenHashMap<?,?>)a.map;
        var y=(Object2ObjectOpenHashMap<?,?>)b.map;
        req(HwNbtControl.equal(x,y)==expected); req(HwNbtControl.equal(y,x)==expected);
        req(HwNbtEntries.equal(x,y)==expected);req(HwNbtEntries.equal(y,x)==expected);
    }
    static NBTTagCompound roundTrip(NBTTagCompound a) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        NBTCompressedStreamTools.writeNBT(a, (DataOutput) new DataOutputStream(buf));
        return NBTCompressedStreamTools.readNBT((DataInput) new DataInputStream(new ByteArrayInputStream(buf.toByteArray())));
    }
    static void randomTrees()throws Exception{
        for(int i=0;i<16000;i++){
            var orig=compound(0);
            var a=coin()?orig:orig.clone();
            var b=a.clone();
            nbtCheck(a,b);
            if(i%20==0)nbtCheck(a, roundTrip(a));
            if(i%5==0)nbtCheck(a, compound(0));
            if(!b.map.isEmpty()){
                var key=b.map.keySet().iterator().next();
                var origChild=b.get(key);
                b.remove(key);nbtCheck(a,b);
                b.set(new String(key),origChild);nbtCheck(a,b);
                b.set(new String(key),tag(1));nbtCheck(a,b);
                b.set(key,origChild);nbtCheck(a,b);
            }
            b.setString("different","new");nbtCheck(a,b);
            b.remove("different");nbtCheck(a,b);
        }
    }
    static void mut(NBTTagCompound a, NBTTagCompound b,boolean expected){
        ++mutCases;
        req(a.equals(b)==expected);req(b.equals(a)==expected);req(oracle(a,b)==expected);
    }
    static void mutations(){
        var e0=new NBTTagCompound();
        e0.setString("id","minecraft:test");e0.setShort("lvl",(short)10);
        var l=new NBTTagList(); l.add(e0); l.add(e0); l.add(e0.clone());
        var orig=new NBTTagCompound();
        orig.set("Enchantments",l);
        var d=new NBTTagCompound();var lore=new NBTTagList();
        lore.add(NBTTagString.a("Aa"));lore.add(NBTTagString.a("BB"));
        d.set("Lore",lore);d.setString("Name","Aa");
        orig.set("display",d);
        var p=new NBTTagCompound();
        p.setByteArray("b",new byte[]{6,7,8}); p.setIntArray("i",new int[]{9,10,11});
        p.set("l",new NBTTagLongArray(new long[]{12,13,14}));
        orig.set("PublicBukkitValues",p);
        var a=orig.clone();var b=a.clone();
        mut(a,b,true);
        var enchant=b.getList("Enchantments",10);
        var first=enchant.getCompound(0);
        first.setString("id",new String("minecraft:test"));
        mut(a,b,true);
        first.setShort("lvl",(short)11);mut(a,b,false);first.setShort("lvl",(short)10);mut(a,b,true);
        first.setString("id","minecraft:other");mut(a,b,false);first.setString("id","minecraft:test");mut(a,b,true);
        first.remove("lvl");first.setShort("damage",(short)10);mut(a,b,false);first.remove("damage");first.setShort("lvl",(short)10);mut(a,b,true);
        first.setShort("qty",(short)10);mut(a,b,false);first.remove("qty");mut(a,b,true);
        var old=enchant.set(2,first);mut(a,b,true);first.setString("id","test");mut(a,b,false);
        first.setString("id","minecraft:test");mut(a,b,true);enchant.set(2,old);
        enchant.remove(0);mut(a,b,false);enchant.add(0,first);mut(a,b,true);
        var p2=b.getCompound("PublicBukkitValues");
        ++p2.getByteArray("b")[0];mut(a,b,false);--p2.getByteArray("b")[0];mut(a,b,true);
        ++p2.getIntArray("i")[1];mut(a,b,false);--p2.getIntArray("i")[1];mut(a,b,true);
        ++p2.getLongArray("l")[2];mut(a,b,false);--p2.getLongArray("l")[2];mut(a,b,true);
        var d2=b.getCompound("display");
        d2.setString("Name","BB");req(a.hashCode()==b.hashCode());mut(a,b,false);
        d2.setString("Name","Aa");mut(a,b,true);
        var lore2=d2.getList("Lore",8);
        Collections.swap(lore2,0,1);mut(a,b,false);Collections.swap(lore2,0,1);mut(a,b,true);
        lore2.set(1,NBTTagString.a("Aa"));mut(a,b,false);lore2.set(1,NBTTagString.a("BB"));mut(a,b,true);
        for(int i=0;i<2500;i++){
            var pick=enchant.getCompound(i%3);
            int k=i%6;
            switch(k){
                case 0 -> {pick.setShort("lvl",(short)-1);mut(a,b,false);pick.setShort("lvl",(short)10);}
                case 1 -> {pick.setString("id","x");mut(a,b,false);pick.setString("id","minecraft:test");}
                case 2 -> {byte[] bytes=p2.getByteArray("b");bytes[1]^=1;mut(a,b,false);bytes[1]^=1;}
                case 3 -> {var even=pick.map.entrySet().iterator().next();var before=even.setValue(NBTTagInt.a(100));mut(a,b,false);even.setValue(before);}
                case 4 -> {var oldKey=pick.map.keySet().iterator().next();var value=pick.get(oldKey);pick.map.keySet().remove(oldKey);mut(a,b,false);pick.set(new String(oldKey),value);}
                case 5 -> {Collections.swap(lore2,0,1);mut(a,b,false);Collections.swap(lore2,1,0);}
            }
            mut(a,b,true);
        }
        a.set("shared",p2);b.set("shared",p2);mut(a,b,true);
        ++p2.getLongArray("l")[0];mut(a,b,false);--p2.getLongArray("l")[0];mut(a,b,true);
        b.set("PublicBukkitValues",a.getCompound("PublicBukkitValues"));mut(a,b,true);
        ++p2.getLongArray("l")[0];mut(a,b,true);
        var head=a;var tail=b;
        for(int i=0;i<96;i++){
            var aa=new NBTTagCompound();var bb=new NBTTagCompound();
            aa.set("lvl",head);bb.set("lvl",tail);
            aa.setString("id","parent");bb.setString("id","parent");
            head=aa.clone();tail=bb.clone();
        }
        mut(head,tail,true);
        var bottom=tail;
        for(int i=0;i<96;i++)bottom=bottom.getCompound("lvl");
        bottom.getList("Enchantments",10).getCompound(0).setShort("lvl",(short)999);
        mut(head,tail,false);
    }
    static final class Derived extends NBTTagCompound {
        Derived(Map<String,NBTBase> map){super(map);}
    }
    static final class DerivedMap extends Object2ObjectOpenHashMap<String,NBTBase> {
        boolean answer;
        int calls;
        @Override public boolean equals(Object other){++calls;return answer;}
    }
    static final class Value extends NBTTagCompound {
        final String role;
        final boolean truth;
        final Runnable callback;
        static String trace = "";
        Value(String key,boolean expected,Runnable r){role=key;truth=expected;callback=r;}
        @Override public boolean equals(Object other) {
            trace+=role;
            if(callback!=null)callback.run();
            return truth;
        }
        @Override public int hashCode(){return 0;}
    }
    static void keyPaths(){
        var hm=new HashMap<String,NBTBase>();hm.put("id",NBTTagInt.a(1));hm.put("lvl",NBTTagInt.a(6));
        var linked=new LinkedHashMap<>(hm);
        var x=new Derived(hm);var y=new Derived(linked);
        req(x.equals(y));y.setInt("id",9);req(!x.equals(y));indirectCases+=2;
        var map=new DerivedMap();map.putAll(hm);
        var m=new Derived(map); req(!m.equals(x));req(map.calls==1);
        map.answer=true;req(m.equals(y));req(map.calls==2);indirectCases+=2;
        var list=new NBTTagList();list.add(new Value("X",false,null));
        var other=new NBTTagList();other.add(new Value("Y",true,null));
        Value.trace="";req(!list.equals(other));req(other.equals(list));req("XY".equals(Value.trace));indirectCases+=2;
        var a=new NBTTagCompound();a.set("id",list);a.setInt("lvl",1);
        var b=new NBTTagCompound();b.set("id",other);b.setInt("lvl",1);
        Value.trace="";req(!a.equals(b));req(b.equals(a));req("XY".equals(Value.trace));indirectCases+=2;
        req(!a.equals("tag"));req(!a.equals(null));req(a.equals(a));
    }
    static String trace(boolean control,int mode,boolean reverse,int left,int right){
        var a=new Object2ObjectOpenHashMap<String,Object>(left,.8f);
        var b=new Object2ObjectOpenHashMap<String,Object>(right,.8f);
        Runnable mutate=mode==0?null:mode==1?()->b.remove("lvl"):mode==2?()->a.remove("lvl"):mode==3?()->a.put("lvl","v"):mode==4?()->b.put("lvl","v"):mode==5?()->a.clear():mode==6?()->b.clear():mode==7?()->a.defaultReturnValue("x"):null;
        var first=new Value("I",mode!=8,mutate);
        var last=new Value("L",mode!=9,null);
        var other=new Value("B",mode!=10,null);
        a.put("id",first);a.put("lvl",last);
        b.put("id",mode==11?first:other);b.put("lvl",other);
        Value.trace="";
        var u=reverse?b:a;var v=reverse?a:b;
        boolean answer=control?HwNbtControl.equal(u,v):HwNbtEntries.equal(u,v);
        return answer+":"+Value.trace;
    }
    static void dispatch(){
        for(int mode=0;mode<12;mode++)for(int a:new int[]{2,3,7,16})for(int b:new int[]{2,3,7,16})for(boolean rev:new boolean[]{false,true}){
            ++dispatchCases;
            req(trace(true,mode,rev,a,b).equals(trace(false,mode,rev,a,b)));
        }
    }
    public static void main(String[] args)throws Exception{
        randomMaps();randomTrees();mutations();keyPaths();dispatch();
        System.out.println("VERIFY_NBT PASS checks="+checks+" raw="+rawCases+" compound="+nbtCases+" mutations="+mutCases+
                           " custom="+indirectCases+" callbacks="+dispatchCases);
    }
}
