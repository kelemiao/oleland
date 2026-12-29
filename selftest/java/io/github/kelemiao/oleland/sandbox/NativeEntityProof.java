package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.kernel.NativeEntityBook;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import java.util.concurrent.CompletableFuture;

/** Two truly installed disposable native entities reuse an ID in a running real
 * Minecraft host. Never inject a duplicate into the native manager, or touch the
 * real source world. All actual spawn/relationship/removal operations are native. */
public final class NativeEntityProof {
    private static NativeEntityBook.Source<Entity,Level,EntityType<?>> source(Entity e) {
        return new NativeEntityBook.Source<>(e,e.level(),e.getId(),e.getUUID(),e.getType());
    }
    private static NativeEntityBook.HostIdentity<Level,EntityType<?>> identity(Entity e) {
        return new NativeEntityBook.HostIdentity<>(e.level(),e.getId(),e.getUUID(),e.getType());
    }
    private static final int TEST_ID=1_503_600_091;
    private static Entity makeSource(ClientLevel source){
        Entity e=EntityType.MINECART.create(source,EntitySpawnReason.LOAD);
        if(e==null)throw new AssertionError("Native client source constructor unavailable");
        e.setId(TEST_ID);return e;
    }
    private static Entity makeHost(ServerLevel level,NativeEntityBook.Source<Entity,Level,EntityType<?>> source,BlockPos pos){
        Entity e=EntityType.MINECART.create(level,EntitySpawnReason.LOAD);
        if(e==null)throw new AssertionError("Native host constructor unavailable");
        e.setId(source.id());e.setUUID(source.uuid());e.snapTo(pos.getX()+0.5,pos.getY()+0.5,pos.getZ()+0.5);
        return e;
    }
    private static final class Proof {
        int count;void check(boolean value,String name){if(!value)throw new AssertionError(name);count++;}
    }
    public static CompletableFuture<Integer> run(ClientLevel real,SandboxServer host,BlockPos position) {
        var proof=new Proof();var first=source(makeSource(real));var second=source(makeSource(real));
        proof.check(!first.uuid().equals(second.uuid()),"distinct native source UUIDs");
        return host.submit(()->{
            ServerLevel target=host.sandboxLevel();var different=host.getLevel(Level.NETHER);
            if(different==target)different=host.getLevel(Level.OVERWORLD);
            if(different==null||different==target)throw new AssertionError("distinct actual native dimension required");
            var book=new NativeEntityBook<Entity,Entity,Level,EntityType<?>>(real,NativeEntityProof::identity,EntityMirrors::nativeRegistration);
            java.util.function.Predicate<Entity> actual=e->EntityMirrors.physicalOwner(target,e);
            proof.check(book.capture(first),"first real source");proof.check(!book.capture(second),"same ID does not overwrite existing source");
            var old=makeHost(target,first,position);
            proof.check(book.prepare(first,old,target,old.getId(),old.getUUID(),old.getType()),"prepare actual host minecart");
            var insert=book.claim(old,target);
            proof.check(insert!=null&&target.addFreshEntity(old)&&actual.test(old)&&book.finish(insert,true),"old native entity registered");
            proof.check(book.bySource(first,target,actual)==old,"exact native source mapped to installed host object");
            var oldToken=book.revoke(first);
            old.discard(); // native legitimate removal precedes the delayed old-source cleanup
            proof.check(target.getEntity(TEST_ID)!=old,"old native entity left");
            proof.check(book.capture(second),"same numeric ID captures fresh source incarnation");
            var newer=makeHost(target,second,position);proof.check(book.prepare(second,newer,target,newer.getId(),newer.getUUID(),newer.getType()),"prepare new incarnation");
            var add=book.claim(newer,target);
            proof.check(add!=null&&target.addFreshEntity(newer)&&actual.test(newer)&&book.finish(add,true),"register actual new same-ID entity");
            proof.check(!book.discard(oldToken,target,actual,Entity::discard)&&!newer.isRemoved()&&actual.test(newer),"late old cleanup could not delete new native entity");
            proof.check(!book.retirementStillRegistered(oldToken,target),"old native registration ended legitimately");
            Snowball projectile=EntityType.SNOWBALL.create(target,EntitySpawnReason.LOAD);
            if(projectile==null)throw new AssertionError("native projectile unavailable");
            Entity noOwner=book.bySource(first,target,actual);
            if(noOwner!=null)projectile.setOwner(noOwner);
            proof.check(projectile.getOwner()==null,"stale source does not link projectile");
            projectile.setOwner(book.bySource(second,target,actual));
            proof.check(projectile.getOwner()==newer,"real projectile links exact current host");
            proof.check(book.bySource(second,different,actual)==null,"actual foreign dimension cannot borrow identity");
            var last=book.revoke(second);
            proof.check(!book.discard(last,different,actual,Entity::discard)&&!newer.isRemoved(),"wrong native dimension cleanup refused");
            proof.check(book.discard(last,target,actual,Entity::discard)&&newer.isRemoved(),"correct actual native cleanup");
            proof.check(!book.discard(last,target,actual,Entity::discard),"one shot cleanup");
            return proof.count;
        });
    }
    private NativeEntityProof(){}
}