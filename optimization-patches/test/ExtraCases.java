import java.util.*;
import it.unimi.dsi.fastutil.objects.*;
/**
 * Exercise the retained lookup path while callbacks change the map.
 * Differential test against the original class, including both comparison directions.
 */
public final class ExtraCases {
    static int checked;
    static final Random random=new Random(513287902L);
    static final String[] keys = {"lvl", "id", "Name", "Lore", "Aa", "BB", "AaBB", "BBAa", "foo", "bar", null};
    static class Mutable {
        final String id;
        Object2ObjectOpenHashMap<String,Object> a,b;
        Object absent;
        String log="";
        boolean entered;
        final int mode;
        final String key;
        Mutable(int mode,int target,String id){
            this.mode=mode;this.id=id;this.key=keys[target];
        }
        void act(){
            if(entered)return;
            entered=true;
            switch(mode){
                case 0 -> a.remove(key);
                case 1 -> b.remove(key);
                case 2 -> a.put(key,"changed");
                case 3 -> b.put(key,"changed");
                case 4 -> a.clear();
                case 5 -> b.clear();
                case 6 -> {for(int i=0;i<20;i++) a.put("a"+i,i);}
                case 7 -> {for(int i=0;i<20;i++) b.put("b"+i,i);}
                case 8 -> {a.remove(key);a.defaultReturnValue(absent);}
                case 9 -> {b.remove(key);b.defaultReturnValue(absent);}
                case 10 -> {a.put(key,null);a.trim();}
                case 11 -> {b.put(key,null);b.trim();}
                case 12 -> {a.remove(key);b.remove(key);a.put(key,null);b.put(key,null);}
                case 13 -> {a.remove(key);b.remove(key);a.put(key,absent);b.put(key,absent);}
                case 14 -> {a.remove(key);b.remove(key);a.put(key,0);b.put(key,1);}
                case 15 -> {a.replaceAll((k,v)->"replaced");}
                case 16 -> {b.replaceAll((k,v)->"replaced");}
                default -> {}
            }
        }
        final class Value {
            int k;
            Value(int k){this.k=k;}
            @Override public boolean equals(Object other) {
                log+=":"+id+k;
                act();
                return mode!=18 && other instanceof Value v && v.k==k;
            }
            @Override public int hashCode(){return k;}
        }
        String run(boolean control,int left,int right,int count,int offset,int sameMask,boolean reverse){
            a=new Object2ObjectOpenHashMap<>(left,.8f);
            b=new Object2ObjectOpenHashMap<>(right,.8f);
            absent="default";
            for(int i=0;i<count;i++){
                int k=(i+offset)%keys.length;
                Value one=new Value(k);
                Value two=((sameMask>>i)&1)!=0?one:new Value(k);
                a.put(keys[k],one);b.put(keys[k],two);
            }
            if(mode==17)a.defaultReturnValue("default");
            var x=reverse?b:a;
            var y=reverse?a:b;
            try{
                boolean ok=control?HwNbtControl.equal(x,y):HwNbtEntries.equal(x,y);
                return String.valueOf(ok)+log;
            }catch(RuntimeException e){return e.getClass().getName()+log;}
        }
    }
    static void cross(int action,int target,int left,int right,int count,int offset,int mask,boolean rev){
        String x=new Mutable(action,target,"A").run(true,left,right,count,offset,mask,rev);
        String y=new Mutable(action,target,"A").run(false,left,right,count,offset,mask,rev);
        ++checked;
        if(!x.equals(y))throw new AssertionError(Arrays.asList(checked,action,target,left,right,count,offset,mask,rev,x,y).toString());
    }
    public static void main(String[] args) {
        for(int action=0;action<19;++action)
            for(int target=0;target<keys.length;++target)
                for(int mask=0;mask<4;++mask)
                    for(int offset=0;offset<keys.length;++offset)
                        for(boolean rev:new boolean[]{false,true})
                            cross(action,target,2,2,2,offset,mask,rev);
        for(int i=0;i<150000;i++){
            int action=random.nextInt(19),target=random.nextInt(keys.length),left=random.nextInt(9),right=random.nextInt(9),count=random.nextInt(keys.length+1),offset=random.nextInt(keys.length);
            cross(action,target,left,right,count,offset,random.nextInt(),random.nextBoolean());
        }
        System.out.println("EXTRA_NBT PASS callbacks="+checked);
    }
}
