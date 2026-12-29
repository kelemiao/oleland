package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;

public final class SavedWorldImageTest {
    interface Try { void run()throws IOException; }
    static int checks;
    static void refuse(Try action,String label)throws IOException{
        try{action.run();throw new AssertionError("expected refusal: "+label);}
        catch(IOException expected){System.out.println("PASS refused "+label);checks++;}
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory(Path.of(args[0]),"saved-check-");
        Path saves=Files.createDirectories(dir.resolve("saves")),world=Files.createDirectory(saves.resolve("fixture"));
        Path pool=dir.resolve("images");UUID id=UUID.randomUUID();
        Files.writeString(world.resolve("level.dat"),"synthetic native-data envelope; no game launch");
        Files.createDirectories(world.resolve("playerdata"));Files.writeString(world.resolve("playerdata/"+id+".dat"),"only owner");
        for(String d:new String[]{"region","DIM-1/region","DIM1/poi"})Files.write(Files.createDirectories(world.resolve(d)).resolve("r.0.0.mca"),new byte[0]);
        var image=SavedWorldImage.capture(saves,world,pool,id,()->false);
        if(image.entries().size()!=5)throw new AssertionError("three dimensions and player members expected");checks++;
        Path out=dir.resolve("target");image.install(out);
        if(!Files.readString(out.resolve("playerdata/"+id+".dat")).equals("only owner"))throw new AssertionError();checks++;
        refuse(()->image.install(out),"never overwrite world");
        Files.writeString(image.copy().resolve("level.dat"),"changed after capture");
        refuse(()->image.install(dir.resolve("tamper-test")),"image digest drift");
        if(Files.exists(dir.resolve("tamper-test")))throw new AssertionError("failed install retained private world data");checks++;
        if(SavedWorldImage.budget("data/chunks.dat",1,SavedWorldImage.MAX_BYTES-1,SavedWorldImage.MAX_FILES-1)!=SavedWorldImage.MAX_BYTES)throw new AssertionError();checks++;
        refuse(()->SavedWorldImage.budget("data/chunks.dat",1,SavedWorldImage.MAX_BYTES,SavedWorldImage.MAX_FILES-1),"sum over 512 MiB before reading bytes");
        image.discard();
        var extra=world.resolve("playerdata/"+UUID.randomUUID()+".dat");Files.writeString(extra,"other");refuse(()->SavedWorldImage.capture(saves,world,pool,id,()->false),"foreign player");Files.delete(extra);
        var pack=Files.createDirectories(world.resolve("datapacks")).resolve("pack.zip");Files.writeString(pack,"inert");
        refuse(()->SavedWorldImage.capture(saves,world,pool,id,()->false),"external data pack");Files.delete(pack);
        refuse(()->SavedWorldImage.capture(saves,world,pool,id,()->true),"cancelled copy");
        refuse(()->SavedWorldImage.capture(saves,world,world.resolve("child"),id,()->false),"output inside source");
        var oversized=world.resolve("region/r.2.2.mca");
        try(var file=new RandomAccessFile(oversized.toFile(),"rw")){file.setLength((128L<<20)+1);}
        refuse(()->SavedWorldImage.capture(saves,world,pool,id,()->false),"single file over byte limit");Files.delete(oversized);
        var data=Files.createDirectories(world.resolve("data"));for(int i=0;i<SavedWorldImage.MAX_FILES;i++)Files.write(data.resolve("map_"+i+".dat"),new byte[]{1});
        refuse(()->SavedWorldImage.capture(saves,world,pool,id,()->false),"more than declared file limit");
        // Environment can supply an already-created harmless directory junction for Windows.
        if(args.length>1){Path symlink=Path.of(args[1]);refuse(()->SavedWorldImage.capture(symlink.getParent(),symlink,pool,id,()->false),"linked source");}
        System.out.println("PASS "+checks+" saved-world image installation/refusal checks");
    }
}