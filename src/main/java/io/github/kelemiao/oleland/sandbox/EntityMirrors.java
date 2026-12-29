package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.NativeEntityBook;
import net.minecraft.world.level.Level;
import io.github.kelemiao.oleland.mixin.session.CreeperAccessor;
import io.github.kelemiao.oleland.mixin.session.EntityAccessor;
import io.github.kelemiao.oleland.mixin.session.SynchedEntityDataAccessor;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The entities of the real world as the screen has them when the sandbox takes over.
 *
 * <p>The screen keeps its own objects for them all through the sandbox. The sandbox's server is given
 * one of each, by the same id, made from what the client has: every value of its synced data, what a
 * living one has in each slot, its attributes as far as the real server told the client of them, what
 * it rides and what it is leashed to. From then on the server's word about them reaches the client's
 * objects as any server's would, for it speaks of the ids they have. The one thing not shown is the
 * server's spawning them, see {@code SandboxSession.show}: the screen has them already.
 *
 * <p>What the client is not told stays unknown, and the mirror has what a fresh entity has: what a
 * villager has for sale, whom a mob is after, and whether a mob is to stay when far away. Of the effects
 * a living one is under the client is told what the server sends of them, and that is given to the
 * mirror as it is. An attribute the real server never touched is not told either, and there the fresh
 * one's is the same. Only what the server sends is here, and it sends its own selection of what an
 * entity is. Of what is not told, three things are shown all the same, and are read off the screen as
 * the game reads them off what it saves: {@link Untold}.
 *
 * <p>On leaving, the client's objects are put back as they were taken down: the sandbox's changes to
 * them are not the real server's, and what the real server said of them in the meantime comes after.
 *
 * <p>Players other than the player are left out: the sandbox's server has no one to be them, and their
 * images stand still on the screen.
 */
final class EntityMirrors {
    private static final Identifier MEDIA_AGENT = Identifier.fromNamespaceAndPath("mcedia", "player_agent");

    // MCedia allocates an OpenGL texture in the constructor. Even a mirror made on the
    // render thread would be persisted on chunk unload and recreated on the server
    // thread when teleporting back. Keep this client-side agent out of server storage.
    private static boolean canMirror(Entity entity) {
        return !entity.isRemoved() && !(entity instanceof Player) && !(entity instanceof EnderDragonPart)
                && !(entity instanceof Marker) && !MEDIA_AGENT.equals(EntityType.getKey(entity.getType()));
    }

    /** How the game writes "no entity" as the owner in a spawn packet. */
    private static final int NO_ENTITY = 0;
    private static final EquipmentSlot[] EQUIPMENT_SLOTS = EquipmentSlot.values();

    private final List<Mirror> mirrors;
    private final ClientLevel originalLevel;
    /** Taken down as the sandbox took over: what the real server made between the key and then, see {@link #catchUp}. Put back like the rest on leaving. */
    private final List<Mirror> late = new ArrayList<>();
    // Original screen identity by native source id; null values are deliberately kept
    // as tombstones for sources removed before takeover (late local spawns stay refused).
    private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Entity> sourceById;
    // Only actual replacements created by native re-tracking on the client, never source objects.
    private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Entity> retracked =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    /** What the player rode at the key, if that is one of them, else {@link #NO_ENTITY}. */
    private NativeEntityBook.Source<Entity,Level,EntityType<?>> playersVehicle;
    private final NativeEntityBook.Source<Entity,Level,EntityType<?>> originalPlayer;
    private final NativeEntityBook<Entity,Entity,Level,EntityType<?>> book;
    private volatile ServerLevel hostLevel;
    private record WireIdentity(int id,java.util.UUID uuid,EntityType<?> type){}
    private final Set<WireIdentity> retiredWire=new HashSet<>();
    private final IntSet waitingForIncarnationSpawn=new IntOpenHashSet();
    private final java.util.Set<Integer> retiredSourceIds=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static NativeEntityBook.Source<Entity,Level,EntityType<?>> sourceKey(Entity entity){
        return entity==null?null:new NativeEntityBook.Source<>(entity,entity.level(),entity.getId(),entity.getUUID(),entity.getType());
    }
    private static NativeEntityBook.HostIdentity<Level,EntityType<?>> hostIdentity(Entity entity){
        return new NativeEntityBook.HostIdentity<>(entity.level(),entity.getId(),entity.getUUID(),entity.getType());
    }
    static boolean physicalOwner(ServerLevel target,Entity entity){
        if(target==null||!target.getServer().isSameThread()||entity.level()!=target||entity.isRemoved())return false;
        Entity indexed=target.getEntity(entity.getId()),uuid=target.getEntity(entity.getUUID());
        if(indexed!=null&&indexed!=entity || uuid!=null&&uuid!=entity)return false;
        if(indexed==entity&&uuid==entity)return true;
        // Entities in held/native not-tracked chunks still belong to the actual registered
        // PersistentEntitySectionManager. Prove object membership in its exact section;
        // absence from visible indices alone is not authority, and never look up by ID only.
        var manager=((io.github.kelemiao.oleland.mixin.session.ServerLevelAccessor)(Object)target).oleland$entityManager();
        if(!manager.isLoaded(entity.getUUID()))return false;
        // NativeEntityBook additionally compares the exact registration callback that
        // was installed during our successful add. Checking UUID membership plus that
        // callback does not walk a crowded native section per entity.
        return nativeRegistration(entity)!=null;
    }
    static Object nativeRegistration(Entity entity){
        var callback=((EntityAccessor)(Object)entity).oleland$registrationCallback();
        return callback==net.minecraft.world.level.entity.EntityInLevelCallback.NULL?null:callback;
    }
    private Entity related(NativeEntityBook.Source<Entity,Level,EntityType<?>> key,Entity player,boolean allowPlayer){
        if(key==null)return null;
        var target=hostLevel;
        if(allowPlayer&&key.entity()==originalPlayer.entity()&&key.id()==originalPlayer.id()
                &&key.uuid().equals(originalPlayer.uuid())&&key.world()==originalPlayer.world())
            return player!=null&&player.level()==target&&!player.isRemoved()&&target.getServer().isSameThread()?player:null;
        return book.bySource(key,target,entity->physicalOwner(target,entity));
    }
    /** Those made on the client's thread for the sandbox, by id, before its server puts them in: see {@link #makeSome}. */
    private final IntSet prepared = new IntOpenHashSet();
    /** How many of the mirrors have been made, and in what terms; used on the client's thread only, see {@link #makeSome}. */
    private int makingAt;
    private SandboxTerms makingTerms;
    private boolean makingLogged;
    /** The same for those the real server made in the meantime, see {@link #catchUp}. */
    private final IntSet preparedLate = new IntOpenHashSet();
    /** How many of the late mirrors have been made; used on the client's thread only. */
    private int lateMakingAt;
    /** The registries as the client has them, which are the real server's: what was taken down is said in their terms. */
    private final HolderLookup.Provider clientRegistries;

    private EntityMirrors(List<Mirror> mirrors, ClientLevel originalLevel,Entity player) {
        this.mirrors = mirrors;
        this.originalLevel = originalLevel;
        this.clientRegistries = originalLevel.registryAccess();
        this.originalPlayer=sourceKey(player);
        this.book=new NativeEntityBook<>(originalLevel,EntityMirrors::hostIdentity,EntityMirrors::nativeRegistration);
        this.sourceById = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(mirrors.size());
        for (Mirror mirror : mirrors) {
            if(!book.capture(mirror.identity()))throw new IllegalStateException("Duplicate or foreign source entity "+mirror.id());
            sourceById.put(mirror.id(), mirror.onScreen());
        }
    }

    /**
     * Takes down every entity of the level but the player and the other players, as they are now. One
     * that cannot be is left as the screen has it, and is not in the sandbox.
     */
    static EntityMirrors capture(ClientLevel level, Entity player) {
        List<Mirror> found = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (!canMirror(entity)) {
                continue;
            }
            try {
                found.add(Mirror.of(entity));
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: the {} with id {} is left as the screen has it, and is not in the sandbox",
                        entity.getType(), entity.getId(), failure);
            }
        }
        EntityMirrors mirrors = new EntityMirrors(found, level,player);
        Entity vehicle = player.getVehicle();
        if (vehicle != null && mirrors.has(vehicle.getId())) {
            mirrors.playersVehicle=sourceKey(vehicle);
        }
        return mirrors;
    }

    /**
     * On the sandbox server's thread, once its player is where the body was, and last: a teleport takes
     * a player out of what they rode. The player was in one of them when the key was pressed, and on the
     * screen is in it still; the sandbox's player is too then, and the server says so.
     */
    void mount(Entity sandboxPlayer) {
        Entity vehicle=related(playersVehicle,sandboxPlayer,false);
        if (vehicle != null) {
            sandboxPlayer.startRiding(vehicle, true, false);
        }
    }

    /** How many entities were taken down, at the key or as the sandbox took over. */
    int size() {
        return mirrors.size() + late.size();
    }

    /** Whether the entity with this id is one of them. */
    boolean has(int id) {
        return sourceById.containsKey(id);
    }

    /** Client thread; the actual borrowed screen object, or null for a retired source ID. */
    Entity originalScreen(int id) { return sourceById.get(id); }

    boolean isKnownScreenObject(int id, Entity current) {
        return current != null && (current == sourceById.get(id) || current == retracked.get(id));
    }

    void rememberRetracked(int id, Entity replacement) {
        if (replacement != null && replacement != sourceById.get(id)) retracked.put(id,replacement);
    }

    /**
     * On the sandbox server's thread: what was made there of the entity of the real world with this
     * id, or {@code null} if nothing was yet, or nothing could be. Unlike the level's, this finds one
     * whose chunk the level is not tracking yet.
     */
    Entity made(int id) {
        var target=hostLevel;return book.byId(id,target,entity->physicalOwner(target,entity));
    }
    NativeEntityBook.Source<Entity,Level,EntityType<?>> capturedSource(Entity source) {
        var key=sourceKey(source);return book.owns(key)?key:null;
    }
    boolean sourceStillOwned(NativeEntityBook.Source<Entity,Level,EntityType<?>> key){return book.owns(key);}
    Entity madeFor(NativeEntityBook.Source<Entity,Level,EntityType<?>> key,ServerLevel target){
        return key==null?null:book.bySource(key,target,entity->physicalOwner(target,entity));
    }
    boolean wasRetired(int id,java.util.UUID uuid,EntityType<?> type){
        return retiredWire.contains(new WireIdentity(id,uuid,type));
    }
    boolean awaitingNativeIncarnation(int id){return waitingForIncarnationSpawn.contains(id);}
    boolean sourceIdWasRetired(int id){return retiredSourceIds.contains(id);}
    void recognizedNativeIncarnation(int id){waitingForIncarnationSpawn.remove(id);}


    /**
     * On the client's thread, as the sandbox takes over. The real server went on until this moment, and
     * the screen shows what it did: an entity it did away with is not the sandbox's either, and is
     * taken off the list; one it made meanwhile is taken down like the rest, see {@link #putTheLateOnesOn}.
     * The ids of the ones done away with are returned, for their mirrors to be too. Without this an
     * entity the real server removed in the few ticks of the way in would be put back on leaving, and
     * the server would not have it (run 205).
     *
     * <p>Every entity that is still there is refreshed from the screen as it is now, not as it was at
     * the key. The screen kept advancing during the entry, so a mirror still carrying the key-time
     * fused TNT fuse, position, motion or synced data would start the sandbox several ticks behind.
     */
    CatchUp catchUp(ClientLevel level, Entity player) {
        if(level!=originalLevel)throw new IllegalStateException("Native mirror source world changed");
        List<NativeEntityBook<Entity,Entity,Level,EntityType<?>>.Retired> gone = new ArrayList<>();
        var nowOnScreen = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Entity>(mirrors.size());
        for (Entity entity : level.entitiesForRendering()) {
            if (canMirror(entity)) {
                nowOnScreen.put(entity.getId(), entity);
            }
        }
        int kept = 0;
        for (int at = 0; at < mirrors.size(); at++) {
            Mirror mirror = mirrors.get(at);
            Entity now = nowOnScreen.get(mirror.id());
            if(now!=mirror.onScreen() || !book.owns(sourceKey(now))) {
                if(now!=null && now!=mirror.onScreen() && now.getUUID().equals(mirror.identity().uuid()) && now.getType()==mirror.type())
                    throw new IllegalStateException("Native source retracked the same wire identity during capture; retry entry");
                // Same numeric ID is not the same incarnation. Retire the previous exact
                // source/host pair, then capture a replacement in the late native lane.
                var retired=book.revoke(mirror.identity());if(retired!=null)gone.add(retired);
                retiredWire.add(new WireIdentity(mirror.id(),mirror.identity().uuid(),mirror.type()));
                waitingForIncarnationSpawn.add(mirror.id());retiredSourceIds.add(mirror.id());
                sourceById.put(mirror.id(),null);retracked.remove(mirror.id());
                continue;
            }
            try {
                mirror = Mirror.of(now);
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: could not refresh the {} with id {} from the screen",
                        mirror.type(), mirror.id(), failure);
            }
            mirrors.set(kept++, mirror);
            sourceById.put(mirror.id(),mirror.onScreen());
        }
        mirrors.subList(kept, mirrors.size()).clear();
        for (Entity entity : level.entitiesForRendering()) {
            if (sourceById.get(entity.getId())!=null || !canMirror(entity)) {
                continue;
            }
            try {
                Mirror mirror = Mirror.of(entity);
                if(!book.capture(mirror.identity()))throw new IllegalStateException("Conflicting late native source");
                late.add(mirror);
                sourceById.put(mirror.id(),mirror.onScreen());
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: the {} with id {} is left as the screen has it, and is not in the sandbox",
                        entity.getType(), entity.getId(), failure);
            }
        }
        playersVehicle=capturedSource(player.getVehicle());
        return new CatchUp(List.copyOf(gone));
    }

    void rememberMobs(Consumer<java.util.UUID> remember) {
        for (var group : List.of(mirrors, late)) {
            for (var mirror : group) {
                if (mirror.onScreen() instanceof net.minecraft.world.entity.Mob) remember.accept(mirror.spawn().getUUID());
            }
        }
    }

    /** One takeover catch-up: the mirrors the real server removed. */
    record CatchUp(List<NativeEntityBook<Entity,Entity,Level,EntityType<?>>.Retired> gone) {}
    void discardGone(ServerLevel level,CatchUp caught) {
        for(var old:caught.gone()){
            boolean removed=book.discard(old,level,entity->physicalOwner(level,entity),Entity::discard);
            if(!removed&&book.retirementStillRegistered(old,level))
                throw new IllegalStateException("Old native mirror still registered but lacks exact index removal authority");
        }
    }

    /**
     * On the sandbox server's thread, before its first simulated tick after takeover: puts every
     * mirror, including the late arrivals, at the state {@link #catchUp} took from the screen as the
     * sandbox took over.
     */
    void refreshAll(ServerLevel level) {
        SandboxTerms terms = new SandboxTerms(clientRegistries, level.registryAccess());
        refreshOnServer(mirrors, terms);
        refreshOnServer(late, terms);
    }

    private void refreshOnServer(List<Mirror> records, SandboxTerms terms) {
        int visibleLate=0,activeLate=0;
        for (Mirror mirror : records) {
            Entity entity=related(mirror.identity(),null,false);
            if (entity == null || entity.isRemoved()) {
                if(records==late)OlelandClient.LOGGER.warn("Sandbox: late mirror {} absent or removed in native refresh (saved={})",
                        mirror.id(),entity!=null);
                continue;
            }
            try {
                mirror.refresh(entity, terms);
                if(records==late&&entity.level() instanceof ServerLevel nativeLevel){
                    var owner=entity.chunkPosition();
                    if(nativeLevel.getEntity(entity.getId())==entity)visibleLate++;
                    if(nativeLevel.areEntitiesActuallyLoadedAndTicking(owner))activeLate++;
                }
                if (entity instanceof PrimedTnt tnt) {
                    alignWithChannel(tnt);
                    // The tracking client may still have the fuse sent when this mirror
                    // first spawned. Restoring synced data does not mark it dirty.
                    tnt.needsSync = true;
                    if (tnt.level() instanceof ServerLevel level) {
                        level.getChunkSource().sendToTrackingPlayers(tnt,
                                new ClientboundSetEntityDataPacket(tnt.getId(), everyValue(tnt.getEntityData())));
                    }
                }
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: its server could not refresh the {} with id {}",
                        mirror.type(), mirror.id(), failure);
            }
        }
        if(records==late&&!late.isEmpty())
            OlelandClient.LOGGER.info("Sandbox: late native refresh {} registered, {} active, {} captured",visibleLate,activeLate,late.size());
    }

    // A position packet can put predicted TNT a fraction of a block into a channel wall.
    // Vanilla clips movement starting outside the wall, so a charge already overlapping it
    // can travel straight through. Only undo shallow, unambiguous horizontal overlaps.
    private static void alignWithChannel(PrimedTnt tnt) {
        AABB box = tnt.getBoundingBox();
        // Relative movement packets are quantised to 1/4096. While falling
        // through a wall block the charge can already overlap its centre, yet
        // clip the rim of the opening below by just one network unit.
        if (tnt.getDeltaMovement().y < 0) {
            double x = edgeCorrection(box.minX, box.maxX);
            double z = edgeCorrection(box.minZ, box.maxZ);
            if (x != 0 || z != 0) {
                tnt.setPos(tnt.getX() + x, tnt.getY(), tnt.getZ() + z);
                box = tnt.getBoundingBox();
            }
        }
        double dx = 0, dz = 0;
        for (VoxelShape shape : tnt.level().getBlockCollisions(tnt, box)) {
            for (AABB wall : shape.toAabbs()) {
                if (!wall.intersects(box)) {
                    continue;
                }
                double x = wall.minX - box.maxX;
                double z = wall.minZ - box.maxZ;
                if (wall.maxX - box.minX < -x) x = wall.maxX - box.minX;
                if (wall.maxZ - box.minZ < -z) z = wall.maxZ - box.minZ;
                if (Math.min(Math.abs(x), Math.abs(z)) > 1.0 / 16.0) {
                    return;
                }
                if (Math.abs(x) < Math.abs(z)) {
                    if (Math.abs(x) > Math.abs(dx)) dx = x;
                } else if (Math.abs(z) > Math.abs(dz)) {
                    dz = z;
                }
            }
        }
        if ((dx == 0 && dz == 0)
                || tnt.level().getBlockCollisions(tnt, box.move(dx, 0, dz)).iterator().hasNext()) {
            return;
        }
        tnt.setPos(tnt.getX() + dx, tnt.getY(), tnt.getZ() + dz);
        Vec3 motion = tnt.getDeltaMovement();
        tnt.setDeltaMovement(dx * motion.x < 0 ? 0 : motion.x, motion.y, dz * motion.z < 0 ? 0 : motion.z);
    }

    private static double edgeCorrection(double min, double max) {
        double lower = Math.ceil(min) - min;
        double upper = max - Math.floor(max);
        if (lower <= 1.0 / 4096.0) return lower;
        if (upper <= 1.0 / 4096.0) return -upper;
        return 0;
    }

    boolean hasLateOnes() {
        return !late.isEmpty();
    }

    /**
     * On the client's thread, as the sandbox takes the player in: makes as many of them here as fit in
     * the time given, each by its own id, and not on the sandbox server's thread. The constructor of an
     * entity may need what only a client's thread has: mcedia's media player makes an OpenGL texture of
     * its own in it, and made on the server's thread it ended the whole game, for there is no GL context
     * there (run 1243: a server with 315 entities around the player). Made a few at a time so that a
     * frame is not held back for a world full of entities; each one made is given to {@code made}.
     *
     * @return whether all are made (or could not be, and were said of)
     */
    boolean makeSome(ServerLevel level, long budgetNanos, Consumer<Entity> made) {
        if (makingAt >= mirrors.size()) {
            if (!makingLogged) {
                makingLogged = true;
                OlelandClient.LOGGER.info("Sandbox: {} entities are made for the sandbox on the {}", prepared.size(), Thread.currentThread().getName());
            }
            return true;
        }
        if (makingTerms == null) {
            // In the terms of the sandbox's own registries, or its server cannot write a word of what was taken down.
            makingTerms = new SandboxTerms(clientRegistries, level.registryAccess());
        }
        long until = System.nanoTime() + budgetNanos;
        while (makingAt < mirrors.size()) {
            int at = makingAt++;
            Mirror mirror = mirrors.get(at);
            if (!prepared.contains(mirror.id())) {
                try {
                    Mirror current = mirror.refreshedFromScreen();
                    mirrors.set(at, current);
                    Entity entity = current.makeFromSnapshot(level, makingTerms);
                    if(hostLevel!=null&&hostLevel!=level)throw new IllegalStateException("Native mirror host world changed");
                    hostLevel=level;
                    if(!book.prepare(current.identity(),entity,level,entity.getId(),entity.getUUID(),entity.getType()))
                        throw new IllegalStateException("Unowned native mirror construction");

                    prepared.add(mirror.id());
                    made.accept(entity);
                } catch (RuntimeException failure) {
                    OlelandClient.LOGGER.warn("Sandbox: the sandbox's server has no {} with id {}: {}", mirror.type(), mirror.id(),
                            failure.toString());
                }
            }
            if (System.nanoTime() >= until) {
                break;
            }
        }
        if (makingAt >= mirrors.size()) {
            if (!makingLogged) {
                makingLogged = true;
                OlelandClient.LOGGER.info("Sandbox: {} entities are made for the sandbox on the {}", prepared.size(), Thread.currentThread().getName());
            }
            return true;
        }
        return false;
    }

    /**
     * On the client's thread, as the sandbox takes over: makes a bounded batch of the entities the
     * real server added between the key and the takeover, see {@link #catchUp}. Like the first ones
     * these stay on the client's thread, in bounded batches, so a busy server cannot hold a frame
     * with thousands of late arrivals.
     *
     * @return whether all late entities have been made (or could not be, and were said of)
     */
    boolean makeSomeLate(ServerLevel level, long budgetNanos, Consumer<Entity> made) {
        if (lateMakingAt >= late.size()) {
            return true;
        }
        if (makingTerms == null) {
            makingTerms = new SandboxTerms(clientRegistries, level.registryAccess());
        }
        long until = System.nanoTime() + budgetNanos;
        while (lateMakingAt < late.size()) {
            int at = lateMakingAt++;
            Mirror mirror = late.get(at);
            if (!preparedLate.contains(mirror.id())) {
                try {
                    // catchUp captured the exact ownership boundary. The screen may
                    // already be sandbox-owned when a later frame reaches this batch.
                    Entity entity = mirror.makeFromSnapshot(level, makingTerms);
                    if(hostLevel!=null&&hostLevel!=level)throw new IllegalStateException("Native mirror host world changed");
                    hostLevel=level;
                    if(!book.prepare(mirror.identity(),entity,level,entity.getId(),entity.getUUID(),entity.getType()))
                        throw new IllegalStateException("Unowned native mirror construction");

                    preparedLate.add(mirror.id());
                    made.accept(entity);
                } catch (RuntimeException failure) {
                    OlelandClient.LOGGER.warn("Sandbox: the sandbox's server has no {} with id {}: {}", mirror.type(), mirror.id(),
                            failure.toString());
                }
            }
            if (System.nanoTime() >= until) {
                break;
            }
        }
        return lateMakingAt >= late.size();
    }

    /** On the sandbox server's thread, once all late mirrors are in its level: their owners, leashes and vehicles. */
    void linkTheLateOnes(Entity sandboxPlayer) {
        for (Mirror mirror : late) {
            Entity entity=related(mirror.identity(),null,false);
            if (entity != null) {
                mirror.link(entity, this, sandboxPlayer);
            }
        }
    }

    /** How many late entities were made, for the log. */
    int lateMade() {
        return preparedLate.size();
    }

    /**
     * On the sandbox server's thread, as the mirrors are made: puts a batch of those just made into the
     * level at once, so that making them and putting them in go on side by side. What one is to another,
     * who threw what and what rides what, is set once they all are, see {@link #linkThemAll}.
     */
    void putOnTheWayIn(List<Entity> fresh, ServerLevel level) { putOnTheWayIn(fresh,level,false); }

    void putOnTheWayIn(List<Entity> fresh, ServerLevel level,boolean lateArrival) {
        int acceptedLate=0,visibleLate=0,activeLate=0;
        for (Entity entity : fresh) {
            var claim=book.claim(entity,level);
            if(claim==null)continue;
            boolean installed=false;
            try {
                if(entity.level()!=level||entity.isRemoved()||level.getEntity(entity.getId())!=null||level.getEntity(entity.getUUID())!=null)
                    throw new IllegalStateException("Native destination entity slot is not free");
                if(nativeRegistration(entity)!=null)throw new IllegalStateException("Prepared native entity was already registered");
                boolean added = level.addFreshEntity(entity);
                if (!added || !(installed=physicalOwner(level,entity)&&nativeRegistration(entity)!=null)) {
                    OlelandClient.LOGGER.warn("Sandbox: native add rejected {} id {} at {} (UUID present={})",
                            entity.getType(), entity.getId(), entity.blockPosition(), level.getEntity(entity.getUUID()) != null);
                    continue;
                }
                if (lateArrival) {
                    var owner=entity.chunkPosition();
                    acceptedLate++;
                    if(level.getEntity(entity.getId())==entity)visibleLate++;
                    if(level.areEntitiesActuallyLoadedAndTicking(owner))activeLate++;
                }
            } catch (RuntimeException | Error failure) {
                OlelandClient.LOGGER.error("Sandbox: its server could not be given the {} with id {} of the real world",
                        entity.getType(), entity.getId(), failure);
            } finally { book.finish(claim,installed); }
        }
        if(lateArrival&&!fresh.isEmpty())
            OlelandClient.LOGGER.info("Sandbox: late native add {} accepted, {} registered, {} active of {}",
                    acceptedLate,visibleLate,activeLate,fresh.size());
    }

    /** On the sandbox server's thread, once all are made and in the level: who threw what, what is leashed to what, and what rides what. */
    void linkThemAll(Entity sandboxPlayer) {
        for (Mirror mirror : mirrors) {
            Entity entity=related(mirror.identity(),null,false);
            if (entity != null) {
                mirror.link(entity, this, sandboxPlayer);
            }
        }
    }

    /**
     * On the client's thread, on leaving: each object is where it was and as it was when the sandbox
     * took over. One the sandbox did away with is among the level's again, for the real server did not.
     * How many were is returned.
     */
    int restore(ClientLevel level) {
        return restore(level, () -> net.minecraft.client.Minecraft.getInstance().level == originalLevel);
    }
    // The outer native display transaction can revoke this lease reentrantly from a mod callback.
    int restore(ClientLevel level, java.util.function.BooleanSupplier owns) {
        if (level != originalLevel) throw new IllegalStateException("Entity rollback is bound to the original client world");
        List<Mirror> all = new ArrayList<>(mirrors.size() + late.size());
        all.addAll(mirrors);
        all.addAll(late);
        // A mod callback failing on one entity must not abandon every remaining source object.
        // Only bodies actually put back may be linked; never remount a recycled numeric id.
        var failures = new io.github.kelemiao.oleland.kernel.NativeRestoreBatch.Failures();
        var rejected = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Entity,Boolean>());
        int back = 0;
        for (Mirror mirror : all) {
            requireRestoreOwner(owns);
            try {
                if (restoreBody(level, mirror, owns)) back++;
            } catch (RuntimeException error) {
                rejected.add(mirror.onScreen());
                failures.add("entity body", mirror.id(), error);
            }
        }
        for (Mirror mirror : all) {
            Entity entity = mirror.onScreen();
            requireRestoreOwner(owns);
            if (rejected.contains(entity)) continue;
            try {
                if (level.getEntity(mirror.id()) != entity) throw new IllegalStateException("rider no longer belongs to this source");
                Entity intended = mirror.originalVehicle();
                Entity actual = entity.getVehicle();
                if (intended == null) {
                    if (actual != null) entity.stopRiding();
                } else {
                    if (level.getEntity(mirror.vehicleId()) != intended || intended == entity || rejected.contains(intended))
                        throw new IllegalStateException("original vehicle unavailable; numeric id not sufficient");
                    if (actual != intended && !entity.startRiding(intended, true, false))
                        throw new IllegalStateException("native source vehicle reattachment refused");
                }
            } catch (RuntimeException error) {
                failures.add("entity mount", mirror.id(), error);
            }
        }
        requireRestoreOwner(owns);
        failures.throwIfAny();
        return back;
    }

    private static void requireRestoreOwner(java.util.function.BooleanSupplier owns) {
        if (!owns.getAsBoolean()) throw new IllegalStateException("Original native display was retired during entity restoration");
    }
    private boolean restoreBody(ClientLevel level, Mirror mirror, java.util.function.BooleanSupplier owns) {
        Entity entity = mirror.onScreen(), current = level.getEntity(mirror.id());
        if (entity.level() != level || originalScreen(mirror.id()) != entity)
            throw new IllegalStateException("original entity no longer authorized");
        if (current != null && current != entity) {
            if (current != retracked.get(mirror.id())) throw new IllegalStateException("foreign occupant at original entity id");
            level.removeEntity(mirror.id(), Entity.RemovalReason.DISCARDED);
            requireRestoreOwner(owns);
            if (level.getEntity(mirror.id()) != null) throw new IllegalStateException("native replacement did not retire");
        }
        boolean back = entity.isRemoved();
        if (back) {
            ((EntityAccessor) entity).oleland$unsetRemoved();
            requireRestoreOwner(owns);
            level.addEntity(entity);
            requireRestoreOwner(owns);
        }
        if (level.getEntity(mirror.id()) != entity) throw new IllegalStateException("native registry did not return original entity");
        entity.getEntityData().assignValues(mirror.data());
        requireRestoreOwner(owns);
        if (entity instanceof LivingEntity living) {
            mirror.living().takeBack(living);
            requireRestoreOwner(owns);
            living.deathTime = mirror.living().sourceDeathTime();
            living.hurtTime = mirror.living().sourceHurtTime();
            living.hurtDuration = mirror.living().sourceHurtDuration();
        }
        mirror.stood().putBack(entity);
        return back;
    }

    /**
     * Every value the synced data holds, the default ones among them, in the order they are defined.
     * {@code getNonDefaultValues} leaves out what is the default: given to another entity's data, that
     * entity keeps whatever it has of its own there.
     */
    static List<SynchedEntityData.DataValue<?>> everyValue(SynchedEntityData data) {
        SynchedEntityData.DataItem<?>[] items = ((SynchedEntityDataAccessor) data).oleland$items();
        List<SynchedEntityData.DataValue<?>> values = new ArrayList<>(items.length);
        for (SynchedEntityData.DataItem<?> item : items) {
            if (item != null) {
                SynchedEntityData.DataValue<?> value = item.value();
                // A stack is copied, as what a living one has in a slot is: what is held here is what was on the
                // screen at the key, whatever is made of it since.
                values.add(value.value() instanceof ItemStack stack ? withACopyOf(value, stack) : value);
            }
        }
        return values;
    }

    /** The value with a copy of the stack in it, said by the same serializer. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static SynchedEntityData.DataValue<?> withACopyOf(SynchedEntityData.DataValue<?> value, ItemStack stack) {
        return new SynchedEntityData.DataValue(value.id(), value.serializer(), stack.copy());
    }

    /** The values of an entity's synced data as the sandbox's server can write them; one it has nothing by the name of is left out. */
    static List<SynchedEntityData.DataValue<?>> saidIn(List<SynchedEntityData.DataValue<?>> values, SandboxTerms terms) {
        List<SynchedEntityData.DataValue<?>> said = new ArrayList<>(values.size());
        for (SynchedEntityData.DataValue<?> value : values) {
            SynchedEntityData.DataValue<?> inItsTerms = saidIn(value, terms);
            if (inItsTerms.value() != null) {
                said.add(inItsTerms);
            }
        }
        return said;
    }

    private static <T> SynchedEntityData.DataValue<T> saidIn(SynchedEntityData.DataValue<T> value, SandboxTerms terms) {
        T converted = terms.said(value.value());
        return converted == value.value() ? value
                : new SynchedEntityData.DataValue<>(value.id(), value.serializer(), converted);
    }

    /** Where an entity is put as it stands, without its subclass taking a hand in: what {@code Entity.recreateFromPacket} does. */
    private static void place(Entity entity, ClientboundAddEntityPacket spawn) {
        entity.syncPacketPositionCodec(spawn.getX(), spawn.getY(), spawn.getZ());
        entity.snapTo(spawn.getX(), spawn.getY(), spawn.getZ(), spawn.getYRot(), spawn.getXRot());
        entity.setId(spawn.getId());
        entity.setUUID(spawn.getUUID());
        entity.setDeltaMovement(spawn.getMovement());
    }

    /**
     * An entity as it stood: where, which way, how it was on its way, and all of that a tick earlier,
     * from which the screen works out where to draw it. Of one that hangs on a block, the block too: its
     * place is worked out from the block, and not every point can be given back to it.
     */
    private record AsItStood(double x, double y, double z, double xo, double yo, double zo, double xOld, double yOld, double zOld,
                             float yRot, float xRot, float yRotO, float xRotO,
                             float yHeadRot, float yHeadRotO, float yBodyRot, float yBodyRotO,
                             Vec3 movement, boolean onGround, BlockPos hangsAt) {
        static AsItStood of(Entity entity) {
            boolean living = entity instanceof LivingEntity;
            LivingEntity that = living ? (LivingEntity) entity : null;
            return new AsItStood(entity.getX(), entity.getY(), entity.getZ(), entity.xo, entity.yo, entity.zo,
                    entity.xOld, entity.yOld, entity.zOld, entity.getYRot(), entity.getXRot(), entity.yRotO, entity.xRotO,
                    living ? that.yHeadRot : 0.0F, living ? that.yHeadRotO : 0.0F, living ? that.yBodyRot : 0.0F,
                    living ? that.yBodyRotO : 0.0F, entity.getDeltaMovement(), entity.onGround(),
                    entity instanceof BlockAttachedEntity hanging ? hanging.getPos() : null);
        }

        /** Puts the entity back there. Where it looks is set apart from where it stands: the game's own way of both at once takes the angle round. */
        void putBack(Entity entity) {
            if (hangsAt != null && entity instanceof BlockAttachedEntity hanging) {
                // By the block, and not by the point: of a painting of even size the point lies on the edge between two blocks,
                // and given that it is hung in the next block up and the next one round (run 241).
                hanging.setPos(hangsAt.getX() + 0.5, hangsAt.getY() + 0.5, hangsAt.getZ() + 0.5);
            } else {
                entity.absSnapTo(x, y, z);
            }
            entity.setYRot(yRot);
            entity.setXRot(xRot);
            entity.xo = xo;
            entity.yo = yo;
            entity.zo = zo;
            entity.xOld = xOld;
            entity.yOld = yOld;
            entity.zOld = zOld;
            entity.yRotO = yRotO;
            entity.xRotO = xRotO;
            if (entity instanceof LivingEntity living) {
                living.yHeadRot = yHeadRot;
                living.yHeadRotO = yHeadRotO;
                living.yBodyRot = yBodyRot;
                living.yBodyRotO = yBodyRotO;
            }
            entity.setDeltaMovement(movement);
            entity.setOnGround(onGround);
        }
    }

    /**
     * Snapshot of a native attribute. The game's Packed record already owns an immutable base and
     * permanent modifier list. Where there are no modifiers at all, retaining a second mutable
     * AttributeInstance (and its internal maps) is unnecessary during the frame-boundary capture.
     * A nonempty modifier set still takes the complete native copy, including transient modifiers.
     */
    record AttributeSnapshot(AttributeInstance.Packed packed, AttributeInstance completeCopy) {
        static AttributeSnapshot capture(AttributeInstance.Packed packed, AttributeInstance source) {
            if (packed.modifiers().isEmpty() && source.getModifiers().isEmpty()) {
                return new AttributeSnapshot(packed, null);
            }
            var copy = new AttributeInstance(packed.attribute(), instance -> {});
            copy.replaceFrom(source);
            return new AttributeSnapshot(copy.pack(), copy);
        }

        void applyToServer(AttributeInstance target) {
            // As before: only the base and permanent modifiers; native effects are handled separately.
            target.removeModifiers();
            target.apply(packed);
        }

        void restoreScreen(AttributeInstance target) {
            if (completeCopy != null) {
                target.replaceFrom(completeCopy);
            } else if (target.getModifiers().isEmpty()) {
                // Exactly the empty native state, with a single dirty notification.
                target.apply(packed);
            } else {
                // The sandbox added modifiers. Clear the entire native state atomically as before,
                // including the operation maps, not just the visible modifier values.
                var clean = new AttributeInstance(packed.attribute(), instance -> {});
                clean.apply(packed);
                target.replaceFrom(clean);
            }
        }
    }

    /**
     * What a living one is besides its synced data: how its body was turned, its attributes as the client
     * had them, each a copy with every modifier, and what it wore and held in each slot.
     */
    private record Living(float yBodyRot, Map<Holder<Attribute>, AttributeSnapshot> attributes, Map<EquipmentSlot, ItemStack> equipment,
                          List<MobEffectInstance> effects, int sourceDeathTime, int sourceHurtTime, int sourceHurtDuration) {
        static Living of(LivingEntity entity) {
            Map<Holder<Attribute>, AttributeSnapshot> asTheyWere = new HashMap<>();
            for (AttributeInstance.Packed packed : entity.getAttributes().pack()) {
                asTheyWere.put(packed.attribute(), AttributeSnapshot.capture(packed,
                        entity.getAttributes().getInstance(packed.attribute())));
            }
            Map<EquipmentSlot, ItemStack> worn = null;
            for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
                ItemStack stack = entity.getItemBySlot(slot);
                if (!stack.isEmpty()) {
                    if (worn == null) worn = new EnumMap<>(EquipmentSlot.class);
                    worn.put(slot, stack.copy());
                }
            }
            List<MobEffectInstance> under = new ArrayList<>();
            for (MobEffectInstance effect : entity.getActiveEffects()) {
                under.add(new MobEffectInstance(effect));
            }
            return new Living(entity.yBodyRot, Map.copyOf(asTheyWere), worn == null ? Map.of() : worn, List.copyOf(under),
                    entity.deathTime, entity.hurtTime, entity.hurtDuration);
        }

        /**
         * On the sandbox server's thread, to the entity just made. What it holds is said in the terms of
         * the sandbox's registries. Of each attribute the base and what is permanent: what an effect did
         * to it on the real server is the effect's, and of that the client is not told.
         */
        void giveTo(LivingEntity entity, SandboxTerms terms) {
            // The screen is told of every effect a living one is under. Without them a mirror that had
            // invisibility is told it has none the first time its data is put together for sending, see
            // LivingEntity.updateInvisibilityStatus, and it comes into view. They go on before the
            // attributes, so the attributes the screen has, effect and all, are the ones left standing.
            for (MobEffectInstance effect : effects) {
                Holder<MobEffect> mapped = terms.entry(effect.getEffect()).orElse(null);
                if (mapped != null) {
                    entity.addEffect(new MobEffectInstance(mapped, effect.getDuration(), effect.getAmplifier(),
                            effect.isAmbient(), effect.isVisible(), effect.showIcon()));
                }
            }
            AttributeMap target = entity.getAttributes();
            for (AttributeSnapshot snapshot : attributes.values()) {
                if (target.hasAttribute(snapshot.packed().attribute())) {
                    snapshot.applyToServer(target.getInstance(snapshot.packed().attribute()));
                }
            }
            for (Map.Entry<EquipmentSlot, ItemStack> slot : equipment.entrySet()) {
                entity.setItemSlot(slot.getKey(), terms.stack(slot.getValue()));
            }
        }

        /** On the client's thread, to the screen's object: all of it as it was, down to every modifier. */
        void takeBack(LivingEntity entity) {
            AttributeMap target = entity.getAttributes();
            for (AttributeSnapshot snapshot : attributes.values()) {
                AttributeInstance instance = target.getInstance(snapshot.packed().attribute());
                if (instance != null) {
                    snapshot.restoreScreen(instance);
                }
            }
            for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
                ItemStack asItWas = equipment.getOrDefault(slot, ItemStack.EMPTY);
                if (!ItemStack.matches(entity.getItemBySlot(slot), asItWas)) {
                    entity.setItemSlot(slot, asItWas.copy());
                }
            }
        }
    }

    /**
     * What the screen shows of what is not told of an entity, read off it as the game reads the like off what
     * it saves of one. What is not read here is not known, and the mirror has what a fresh one has.
     *
     * @param toldToSit a tamed animal sits: one sits as it was told to, and stands again for its owner only if it was
     * @param burning it is shown on fire. For how long is not told, and it burns for as long as the game lights one up in the sun
     * @param swelling how far a creeper's swelling had gone, in ticks, as the screen counts it along with the server
     */
    private record Untold(boolean toldToSit, boolean burning, int swelling) {
        /** How long a creeper made by the game takes from lighting to bursting, and so the most of one the screen ever sees. */
        private static final int A_CREEPER_TAKES = 30;
        /** How long the game lights an undead one up for in the sun, and so as long as any seen burning may be given. */
        private static final int ON_FIRE_FOR = 160;

        static Untold of(Entity entity) {
            Creeper lit = entity instanceof Creeper one ? one : null;
            return new Untold(entity instanceof TamableAnimal tamed && tamed.isInSittingPose(), entity.isOnFire(),
                    lit == null ? 0 : Math.round(lit.getSwelling(1.0F) * (A_CREEPER_TAKES - 2)));
        }

        /** On the sandbox server's thread, to the entity just made, which has what was told of it already. */
        void giveTo(Entity entity) {
            if (entity instanceof TamableAnimal tamed) {
                // That it was told to sit is said to no client, only that it sits; and only one that was told to stands again
                // when its owner uses it. Of one that sits the game itself says so, loading it from "Sitting".
                tamed.setOrderedToSit(toldToSit);
            }
            if (burning) {
                // That it burns is told, as a flag; how much fire is left on it is not, and the flag would go out as it ticked.
                entity.igniteForTicks(ON_FIRE_FOR);
            } else {
                entity.clearFire();
            }
            if (entity instanceof Creeper made) {
                CreeperAccessor creeper = (CreeperAccessor) made;
                creeper.oleland$setSwell(swelling);
                creeper.oleland$setOldSwell(swelling);
                // A creeper bursts when its swelling is full. How long the fuse is is not told, and one the screen had seen swell
                // further than a creeper made by the game ever gets has a longer one: it is given the game's own from here.
                creeper.oleland$setMaxSwell(Math.max(A_CREEPER_TAKES, swelling + A_CREEPER_TAKES));
            }
        }
    }

    /**
     * One entity of the real world as the screen has it.
     *
     * @param onScreen the client's object. Only looked at on the client's thread
     * @param spawn what the real server would have said to spawn it with, made here
     * @param data every value of its synced data as the client's own data held it, stacks among them as copies, which is what it is put back to
     * @param vehicleId what it rides, if that is one of them too, else {@link #NO_ENTITY}
     * @param leashHolderId what it is leashed to, else {@link #NO_ENTITY}
     * @param ownerId who threw or shot or hooked it, else {@link #NO_ENTITY}
     * @param untold what the screen shows of what is not told, see {@link Untold}
     */
    private record Mirror(int id, EntityType<?> type, Entity onScreen, ClientboundAddEntityPacket spawn,
                          NativeEntityBook.Source<Entity,Level,EntityType<?>> identity,
                          NativeEntityBook.Source<Entity,Level,EntityType<?>> vehicleIdentity,
                          NativeEntityBook.Source<Entity,Level,EntityType<?>> leashIdentity,
                          NativeEntityBook.Source<Entity,Level,EntityType<?>> ownerIdentity,
                          List<SynchedEntityData.DataValue<?>> data,
                          Living living, int vehicleId, Entity originalVehicle, int leashHolderId, int ownerId, AsItStood stood, Untold untold,
                          net.minecraft.world.item.DyeColor cushion) {
        static Mirror of(Entity entity) {
            ClientboundAddEntityPacket spawn = spawnPacketOf(entity);
            List<SynchedEntityData.DataValue<?>> data = everyValue(entity.getEntityData());
            Living living = entity instanceof LivingEntity livingEntity ? Living.of(livingEntity) : null;
            Entity vehicle = entity.getVehicle();
            Entity holder = entity instanceof Leashable leashed ? leashed.getLeashHolder() : null;
            Entity owner = ownerOf(entity);
            var cushion = entity instanceof FallingBlockEntity falling && falling.isNoGravity()
                    && entity.level() instanceof ClientLevel client
                    ? ViaEntities.capturedColor(client, falling) : null;
            return new Mirror(entity.getId(), entity.getType(), entity, spawn,sourceKey(entity),sourceKey(vehicle),sourceKey(holder),sourceKey(owner),data, living,
                    vehicle == null ? NO_ENTITY : vehicle.getId(), vehicle, holder == null ? NO_ENTITY : holder.getId(),
                    owner == null ? NO_ENTITY : owner.getId(), AsItStood.of(entity), Untold.of(entity), cushion);
        }

        /** What the server sends to spawn one: where and which way, and the number each kind gives a meaning. */
        private static ClientboundAddEntityPacket spawnPacketOf(Entity entity) {
            if (entity instanceof HangingEntity hanging) {
                // Hanging on a block: by the block and by which way it faces, from which the entity finds its own place.
                return new ClientboundAddEntityPacket(entity, hanging.getDirection().get3DDataValue(), hanging.getPos());
            }
            return new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), entity.getX(), entity.getY(), entity.getZ(),
                    entity.getXRot(), entity.getYRot(), entity.getType(), spawnDataOf(entity), entity.getDeltaMovement(),
                    entity.getYHeadRot());
        }

        /** The number a spawn packet carries besides the place, as the game's own {@code getAddEntityPacket} of each kind fills it in. */
        private static int spawnDataOf(Entity entity) {
            if (entity instanceof FishingHook hook) {
                Entity player = hook.getPlayerOwner();
                return player == null ? NO_ENTITY : player.getId();
            }
            if (entity instanceof Projectile projectile) {
                Entity owner = projectile.getOwner();
                return owner == null ? NO_ENTITY : owner.getId();
            }
            if (entity instanceof FallingBlockEntity falling) {
                return Block.getId(falling.getBlockState());
            }
            if (entity instanceof Warden warden) {
                if (warden.hasPose(Pose.EMERGING)) {
                    return 1;
                }
                return warden.hasPose(Pose.DIGGING) ? 2 : 0;
            }
            return 0;
        }

        /** Who a projectile is owed to, as the client knows. */
        private static Entity ownerOf(Entity entity) {
            if (entity instanceof FishingHook hook) {
                return hook.getPlayerOwner();
            }
            return entity instanceof Projectile projectile ? projectile.getOwner() : null;
        }

        /** On the client's thread: this mirror as the screen has it now, still at the key if the screen object is gone. */
        Mirror refreshedFromScreen() {
            if (onScreen.isRemoved()) {
                return this;
            }
            try {
                return Mirror.of(onScreen);
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: could not read the current {} with id {} while making its mirror",
                        type(), id(), failure);
                return this;
            }
        }

        /** The same, from this snapshot without refreshing it from the screen again. */
        private Entity makeFromSnapshot(ServerLevel level, SandboxTerms terms) {
            Entity entity = type.create(level, EntitySpawnReason.LOAD);
            if (entity == null) {
                throw new IllegalStateException("it cannot be made");
            }
            if (onScreen instanceof FishingHook) {
                // Recreated from a spawn packet, a fishing hook is thrown away at once unless its owner is found in
                // the level, and is a player. The owner is found for it below instead.
                place(entity, spawn);
            } else {
                // As the client does with what the server sends: the place, the look, the id, and what the kind makes of the data.
                entity.recreateFromPacket(spawn);
            }
            if (living != null) {
                // From the packet a living entity's body is turned as its head is, as it is to the eye on spawning.
                ((LivingEntity) entity).yBodyRot = living.yBodyRot();
                living.giveTo((LivingEntity) entity, terms);
            }
            entity.getEntityData().assignValues(saidIn(data, terms));
            if (cushion != null && entity instanceof FallingBlockEntity block) ViaCushions.restore(block, cushion);
            // An armor stand keeps whether it is invisible to itself as well (ArmorStand.invisible),
            // not only in the flags the screen was told: the first data sync looks at its own field
            // (ArmorStand.updateInvisibilityStatus) and would put it back into view.
            // 数据里的隐身（标志位 5）先记下来：updateDataBeforeSync 会按 activeEffects 重算隐身，
            // 只靠效果隐身的（潜影贝）在没有效果时会被它 setInvisible(false)，之后要按原样补回来。
            boolean wasInvisible = entity.isInvisible();
            if (entity instanceof LivingEntity livingEntity) {
                livingEntity.updateDataBeforeSync();
            }
            if (wasInvisible) {
                entity.setInvisible(true);
            }
            untold.giveTo(entity);
            entity.setOnGround(stood.onGround());
            // From here, not from the tick before the key: the server is to see nothing moved until something does.
            entity.setOldPosAndRot();
            if (entity instanceof LivingEntity livingEntity) {
                livingEntity.yHeadRotO = livingEntity.yHeadRot;
                livingEntity.yBodyRotO = livingEntity.yBodyRot;
            }
            return entity;
        }

        /** On the sandbox server's thread: moves a surviving mirrored entity to the screen's current state. */
        void refresh(Entity entity, SandboxTerms terms) {
            entity.getEntityData().assignValues(saidIn(data, terms));
            if (cushion != null && entity instanceof FallingBlockEntity block) ViaCushions.restore(block, cushion);
            if (living != null && entity instanceof LivingEntity livingEntity) {
                livingEntity.removeAllEffects();
                living.giveTo(livingEntity, terms);
                for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
                    if (!living.equipment().containsKey(slot)) {
                        livingEntity.setItemSlot(slot, ItemStack.EMPTY);
                    }
                }
                boolean wasInvisible = entity.isInvisible();
                livingEntity.updateDataBeforeSync();
                if (wasInvisible) {
                    entity.setInvisible(true);
                }
            }
            untold.giveTo(entity);
            stood.putBack(entity);
            entity.setOnGround(stood.onGround());
            entity.setOldPosAndRot();
            if (entity instanceof LivingEntity livingEntity) {
                livingEntity.yHeadRotO = livingEntity.yHeadRot;
                livingEntity.yBodyRotO = livingEntity.yBodyRot;
            }
        }

        /** Between the entities made: who threw what, what is leashed to what, and what rides what. */
        void link(Entity entity,EntityMirrors mirrors,Entity sandboxPlayer) {
            Entity owner=mirrors.related(ownerIdentity,sandboxPlayer,true);
            if (owner != null && entity instanceof Projectile projectile) {
                projectile.setOwner(owner);
            }
            Entity holder=mirrors.related(leashIdentity,sandboxPlayer,true);
            if (holder != null && entity instanceof Leashable leashed) {
                // Without a packet: the client has the leash already.
                leashed.setLeashedTo(holder, false);
            }
            Entity vehicle=mirrors.related(vehicleIdentity,sandboxPlayer,false);
            if (vehicle != null && vehicle != entity) {
                entity.startRiding(vehicle, true, false);
            }
        }


    }

    @Override
    public String toString() {
        return size() + " entities of the real world";
    }
}
