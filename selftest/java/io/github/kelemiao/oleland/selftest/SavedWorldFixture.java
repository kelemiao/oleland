package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;

/** Dev fixture only. Moves GAME DATA (never launch settings) between two distinct
 * test-owned native installations. The production stage remains online throughout. */
public final class SavedWorldFixture {
    private SavedWorldFixture(){}
    public static int copyPersisted(Path lab,Path onlineStage,UUID expected)throws IOException{
        lab=lab.toRealPath();onlineStage=onlineStage.toRealPath();
        if(!lab.getFileName().toString().matches("fabric-fork-[0-9a-f]{32}")||!onlineStage.startsWith(lab.resolve("source/oleland/independent/runs"))
                ||!Files.readString(onlineStage.resolve("server.properties")).contains("online-mode=true"))throw new IOException("Not the synthetic online native stage");
        var receiver=lab.resolve("receiver").toRealPath();
        if(!Files.readString(receiver.resolve("server.properties")).contains("online-mode=false")||!receiver.getParent().equals(lab))throw new IOException("Not the separate offline fixture");
        var image=SavedWorldImage.capture(onlineStage,onlineStage.resolve("world"),lab.resolve("offline-game-data"),expected,()->false);
        try{image.install(receiver.resolve("world"));return image.entries().size();}finally{image.discard();}
    }
}