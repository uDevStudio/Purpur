package net.minecraft.server.v1_16_R3;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Standalone differential tests against the exact vanilla JSON rules in the input core. */
public final class CheckInventory {
    private static final PrintStream LOG = System.out;
    private static final PrintStream ERR = System.err;
    private static final String NS = "data/minecraft/";
    private static final Random random = new Random(0x456897L);
    private static final Map<String,Set<Item>> tags = new HashMap<>();
    private static int checks, comparisons, serial;
    private static Advancement advancement;
    private static PlayerInventory inventory;
    private static CriterionTriggerInventoryChanged trigger;
    private static final ArrayList<CriterionTrigger.a<?>> rules = new ArrayList<>();
    private static final ArrayList<ItemStack> stacks = new ArrayList<>();

    private static void require(boolean ok, String error) {
        ++checks;
        if (!ok) throw new AssertionError(error);
    }
    private static JsonObject json(ZipFile jar, String name) throws Exception {
        try (InputStream in = jar.getInputStream(jar.getEntry(name))) {
            return new JsonParser().parse(new InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
    private static Set<Item> expand(ZipFile jar, String name) throws Exception {
        if (tags.containsKey(name)) return tags.get(name);
        Set<Item> result = new LinkedHashSet<>();
        JsonObject source = json(jar, NS + "tags/items/" + name + ".json");
        for (var elem : source.getAsJsonArray("values")) {
            String id = elem.getAsString();
            if (id.startsWith("#minecraft:")) result.addAll(expand(jar, id.substring("#minecraft:".length())));
            else result.add(IRegistry.ITEM.getOptional(new MinecraftKey(id)).orElseThrow());
        }
        tags.put(name, result);
        return result;
    }

    private static CriterionTrigger.a<?> entry(CriterionTriggerInventoryChanged.a rule) {
        return new CriterionTrigger.a<>(rule, advancement, "r" + ++serial);
    }
    private static CriterionTrigger.a<?> parse(JsonObject condition) {
        return entry(trigger.a(condition, (LootDeserializationContext) null));
    }
    private static CriterionTrigger.a<?> parse(String condition) {
        return parse(new JsonParser().parse(condition).getAsJsonObject());
    }
    private static void load(ZipFile jar) throws Exception {
        DispenserRegistry.init();
        trigger = CriterionTriggers.e;
        inventory = new PlayerInventory(null);
        advancement = new Advancement(new MinecraftKey("inventorytest","rule"),null,null,AdvancementRewards.a, Map.of(),new String[0][]);
        var all = jar.stream().map(e -> e.getName()).sorted().toList();
        var merged = new HashMap<MinecraftKey,Tag<Item>>();
        for (String file : all) {
            String dir = NS + "tags/items/";
            if (file.startsWith(dir) && file.endsWith(".json")) {
                String name = file.substring(dir.length(), file.length() - 5);
                merged.put(new MinecraftKey("minecraft", name), Tag.b(expand(jar, name)));
            }
        }
        TagsInstance.a(ITagRegistry.a(Tags.c(), Tags.a(merged), Tags.c(), Tags.c()));
        for (String file : all) {
            if (!file.startsWith(NS + "advancements/") || !file.endsWith(".json")) continue;
            JsonObject obj = json(jar, file);
            for (var e : obj.getAsJsonObject("criteria").entrySet()) {
                var crit = e.getValue().getAsJsonObject();
                if (crit.get("trigger").getAsString().equals("minecraft:inventory_changed"))
                    rules.add(parse(crit.getAsJsonObject("conditions")));
            }
        }
        require(rules.size() == 1004, "vanilla rules count");
        stacks.add(ItemStack.b);
        for (Item material : IRegistry.ITEM) stacks.add(new ItemStack(material));
        require(stacks.size() > 900, "registry");
        LOG.printf("Rules %d items %d tags %d%n",rules.size(),stacks.size(),tags.size());
    }

    private static HwInventorySet<CriterionTrigger.a<?>> listenerSet() {
        var s = new HwInventorySet<CriterionTrigger.a<?>>();
        s.addAll(rules);
        return s;
    }
    private static Iterator<?> query(HwInventorySet<?> set, ItemStack stack) {
        return set.candidates(stack);
    }
    private static void warm(HwInventorySet<?> set) {
        for (int i=0; i<5; ++i) query(set,ItemStack.b);
    }
    private static int count(Iterator<?> iterator) {
        int n=0;
        while (iterator.hasNext()) { iterator.next(); ++n; }
        return n;
    }
    private static int[] totals() {
        int full=0, empty=0, occupied=0;
        for(int i=0; i<inventory.getSize(); ++i){
            ItemStack stack=inventory.getItem(i);
            if(stack.isEmpty()) ++empty;
            else { ++occupied; if(stack.getCount() >= stack.getMaxStackSize()) ++full; }
        }
        return new int[]{full,empty,occupied};
    }
    private static boolean passes(Object entry, ItemStack stack, int[] t) {
        var rule=(CriterionTriggerInventoryChanged.a)((CriterionTrigger.a<?>) entry).a();
        return rule.b().a((LootTableInfo)null) && rule.a(inventory,stack,t[0],t[1],t[2]);
    }
    private static void compare(HwInventorySet<?> set, ItemStack stack) {
        ++comparisons;
        int[] t = totals();
        ArrayList<Object> expected = new ArrayList<>();
        IdentityHashMap<Object,Integer> positions = new IdentityHashMap<>();
        int originalPosition=0;
        for (Object x : set) {
            positions.put(x, originalPosition++);
            if (passes(x, stack, t)) expected.add(x);
        }
        int p=0, last=-1;
        Iterator<?> it=query(set,stack);
        while(it.hasNext()) {
            Object value=it.next();
            require(positions.get(value)>last,"candidate order");
            last=positions.get(value);
            if (passes(value, stack, t))
                require(p<expected.size() && expected.get(p++)==value, "lost order or false positive");
        }
        require(p==expected.size(), "lost rule");
        require(!it.hasNext(), "iterator end");
    }
    private static void exercise(HwInventorySet<?> set) {
        compare(set,new ItemStack(Items.IRON_INGOT));
        compare(set,new ItemStack(Blocks.GLASS));
        compare(set,ItemStack.b);
        compare(set,new ItemStack(Blocks.OAK_PLANKS));
        compare(set,new ItemStack(Items.NETHERITE_CHESTPLATE));
        compare(set,new ItemStack(Blocks.STONE));
    }
    @SuppressWarnings("unchecked")
    private static void mutations() throws Exception {
        require(HwInventorySet.create(trigger).getClass() == HwInventorySet.class, "factory");
        require(HwInventorySet.create(CriterionTriggers.d).getClass() == HashSet.class, "non-inventory trigger");
        require(HwInventorySet.create(new CriterionTriggerInventoryChanged(){}).getClass() == HashSet.class, "custom trigger");
        var set=listenerSet();
        Iterator<?> fresh=query(set,ItemStack.b);
        require(count(fresh)==1004,"slow path first");
        warm(set);
        require(count(query(set,ItemStack.b))==33,"index size for empty vs 1004");
        require(count(query(set,new ItemStack(Items.IRON_INGOT)))==58,"index size for iron");
        Iterator<?> noChangeQuery=query(set,ItemStack.b);
        require(!set.add(rules.get(0)) && !set.remove("x"),"no-op mutation status");
        require(count(noChangeQuery)==33, "no-op mutation invalidated iterator");

        var other=parse("{\"items\":[{\"item\":\"minecraft:iron_ingot\"}]}");
        require(set.remove(rules.get(0)) && set.add(other),"same size replacement");
        require(count(query(set,ItemStack.b))==set.size(),"same size invalidation");
        exercise(set);
        // Select a fixed rule while still exercising Iterator.remove(). The first
        // HashSet entry varies with identity hashes and changes the number of matches.
        Iterator<?> it=set.iterator();
        while (it.next() != rules.get(1)) { }
        it.remove();
        require(count(query(set,ItemStack.b))==set.size(),"iterator remove invalidation");
        exercise(set);
        set.removeIf(x -> x==other);
        require(count(query(set,ItemStack.b))==set.size(),"removeIf invalidation");
        exercise(set);
        set.addAll(rules);
        exercise(set);
        set.removeAll(rules.subList(34,58));exercise(set);
        set.retainAll(rules.subList(80,420));exercise(set);
        set.clear(); exercise(set);
        set.addAll(rules);exercise(set);
        var clone=(HwInventorySet<CriterionTrigger.a<?>>)set.clone();
        require(count(query(clone,ItemStack.b))==1004,"clone index reset");
        exercise(clone); clone.clear();
        require(count(query(set,ItemStack.b))==33,"clone alias");
        var active=query(set,ItemStack.b);active.next();
        set.add(other);
        try {active.next(); throw new AssertionError("fail-fast");}
        catch(ConcurrentModificationException expected){ ++checks; }
        set.remove(other);exercise(set);

        // A public constructor array may still be changed by the caller.
        var ingredients = new CriterionConditionItem[]{
            CriterionConditionItem.a(new JsonParser().parse("{\"item\":\"minecraft:iron_ingot\"}"))};
        var custom=entry(CriterionTriggerInventoryChanged.a.a(ingredients));
        set.add(custom);warm(set);
        require(count(query(set,ItemStack.b))==set.size(),"external constructor must fall back");
        ingredients[0]=CriterionConditionItem.a(new JsonParser().parse("{\"item\":\"minecraft:glass\"}"));
        exercise(set);
        set.remove(custom);exercise(set);

        var condition = CriterionConditionEntity.b.a(new LootItemCondition[]{new LootItemCondition() {
            public LootItemConditionType b(){return null;}
            public boolean test(LootTableInfo info){throw new AssertionError("probe evaluated custom predicate");}
        }});
        var predicateRule = entry(trigger.b(new JsonParser().parse("{\"items\":[{\"item\":\"minecraft:glass\"}]}").getAsJsonObject(),condition,null));
        set.add(predicateRule);warm(set);
        require(count(query(set,ItemStack.b))==set.size(),"custom condition must fall back");
        set.remove(predicateRule);exercise(set);
        var ext = new CriterionTrigger.a<>((CriterionTriggerInventoryChanged.a)rules.get(0).a(),advancement,"custom") {
            @Override public CriterionTriggerInventoryChanged.a a(){throw new AssertionError("probe read subclass");}
        };
        set.add(ext); warm(set);
        require(count(query(set,ItemStack.b))==set.size(), "custom listener");
        set.remove(ext); exercise(set);
        set.add(null);
        warm(set);
        require(count(query(set,ItemStack.b))==set.size(),"null listener");
        set.remove(null);exercise(set);
        var thread=new Thread(()->set.add(other));
        thread.start();thread.join();warm(set);
        require(count(query(set,ItemStack.b))==set.size(), "foreign modification");
        exercise(set);
        var fallback=listenerSet();
        warm(fallback);
        java.util.concurrent.FutureTask<Integer> test=new java.util.concurrent.FutureTask<>(()->count(query(fallback, ItemStack.b)));
        new Thread(test).start();
        require(test.get()==fallback.size(),"foreign query");
        var customSet=new LinkedHashSet<>(rules);
        require(count(HwInventorySet.select(customSet,x->true))==1004,"non-indexed listeners");
        require(count(HwInventorySet.select(fallback,x->true))==1004,"custom predicate");
    }

    private static void all() throws Exception {
        mutations();
        var set=listenerSet();warm(set);
        int smallest=Integer.MAX_VALUE, largest=0;
        long candidates=0;
        for (var stack : stacks) {
            int length=count(query(set,stack));
            smallest=Math.min(smallest,length);largest=Math.max(largest,length);candidates+=length;
            compare(set,stack);
        }
        LOG.printf(Locale.ROOT,"Vanilla %d candidate count min=%d avg=%.2f max=%d%n",set.size(),smallest,candidates/(double)stacks.size(),largest);
        // Additional JSON coverage including wildcard, multi-item, count, tag, NBT and durability.
        for (String condition : List.of(
            "{}", "{\"slots\":{\"occupied\":{\"min\":2}}}", "{\"items\":[{}]}",
            "{\"items\":[{\"item\":\"minecraft:glass\",\"count\":{\"min\":2}}]}",
            "{\"items\":[{\"item\":\"minecraft:glass\",\"nbt\":\"{test:42}\"}]}",
            "{\"items\":[{\"item\":\"minecraft:glass\",\"tag\":\"minecraft:wool\"}]}",
            "{\"items\":[{\"tag\":\"minecraft:wool\"}]}",
            "{\"items\":[{\"item\":\"minecraft:iron_ingot\"},{\"item\":\"minecraft:glass\"}]}",
            "{\"items\":[{\"item\":\"minecraft:diamond_sword\",\"durability\":{\"min\":2}}]}")) {
            set.add(parse(condition));
        }
        warm(set);
        require(count(query(set,ItemStack.b))<50,"extended parsed support");
        var glass=new ItemStack(Blocks.GLASS,7);glass.getOrCreateTag().setInt("test",42);
        var iron=new ItemStack(Items.IRON_INGOT,18);
        inventory.items.set(7,iron);inventory.items.set(26,glass);
        exercise(set); compare(set,glass);
        glass.getTag().setInt("test",41);compare(set,glass);
        var sword=new ItemStack(Items.DIAMOND_SWORD);compare(set,sword);
        sword.setDamage(sword.getMaxDamage()-1);compare(set,sword);
        ItemStack[] netherite={new ItemStack(Items.NETHERITE_BOOTS),new ItemStack(Items.NETHERITE_LEGGINGS),new ItemStack(Items.NETHERITE_CHESTPLATE),new ItemStack(Items.NETHERITE_HELMET)};
        for(int i=0;i<netherite.length;i++)inventory.armor.set(i,netherite[i]);
        exercise(set);
        Set<Item> coals=tags.get("coals");
        require(!coals.contains(Items.APPLE), "unusual tags");
        coals.add(Items.APPLE);compare(set,new ItemStack(Items.APPLE));
        coals.remove(Items.APPLE);compare(set,new ItemStack(Items.APPLE));
        for (int i=0; i<3500; ++i) {
            if (i%37==0) {
                var entry=rules.get(random.nextInt(rules.size()));
                if (!set.remove(entry)) set.add(entry);
            }
            ItemStack randomStack=stacks.get(random.nextInt(stacks.size()));
            inventory.items.set(random.nextInt(36),randomStack);
            compare(set,randomStack);
        }
    }

    public static void main(String[] args) {
        try (ZipFile jar = new ZipFile(args[0])) {
            load(jar);
            all();
            LOG.printf("INVENTORY PASS checks=%d orderedComparisons=%d%n",checks,comparisons);
        } catch(Throwable failure) {failure.printStackTrace(ERR); System.exit(2);}
    }
}
