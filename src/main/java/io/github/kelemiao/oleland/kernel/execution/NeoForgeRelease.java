package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Exact separately provisioned and independently reviewed NeoForge server release.
 * No installer, shell wrapper, arbitrary JVM args, modpack, or downloaded code launcher. */
public final class NeoForgeRelease{
    public static final String VERSION="21.11.48",GAME="1.21.11";
    public static final String INSTALLER_SHA="1f14a4bac4aa885a497550fa5a8374451b7014cec27e1bb69ab16742fb689db0";
    public static final String UNIVERSAL_SHA="95882e7dda195b8cdf8c7fcddd69c32b9163ca1c84cd33ea47a1afc9e51960a6";
    public static final String WIN_ARGS_SHA="9f7d659753907a1bc183a8a34b7ac0ef69691aeb0c6c87112c6dc4ca53b3b3c9";
    public static final String UNIX_ARGS_SHA="3889f5ab2bd56e8cf9c0c7126936e66cce0c9760d239dc0c05dbe5474ff7a21d";
    public static final String LIB="libraries/net/neoforged/neoforge/"+VERSION+"/";
    public static final String UNIVERSAL=LIB+"neoforge-"+VERSION+"-universal.jar";
    public static final String PATCHED="libraries/net/neoforged/minecraft-server-patched/"+VERSION+"/minecraft-server-patched-"+VERSION+".jar";
    public static final String PATCHED_SHA="2ee3ea87ed9e14182411ca294bb94ded9ed1d34787688f800d6ac35c3cb9ada3";
    public static final String SERVER_CLASS_SHA="67174bc9649d93363fc968c986d3ce2f7a8897a4080b9a2c87f5983b0c310b46";
    public static final String CONFIG="config/fml.toml";
    private static final String MANIFEST="/oleland-neoforge-21.11.48.tsv";
    private NeoForgeRelease(){}
    public static boolean windows(){return System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows");}
    public static String args(){return LIB+(windows()?"win_args.txt":"unix_args.txt");}
    public static void verify(Path file,String expected)throws IOException{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file))
            throw new IOException("Missing reviewed NeoForge library: "+file.getFileName());
        try{
            var sha=MessageDigest.getInstance("SHA-256");
            try(var input=new DigestInputStream(Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS),sha)){
                input.transferTo(OutputStream.nullOutputStream());
            }
            if(!HexFormat.of().formatHex(sha.digest()).equals(expected))
                throw new IOException("NeoForge reviewed library SHA mismatch: "+file.getFileName());
        }catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    public static void verifyConfig(Path file)throws IOException{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file)||Files.size(file)>128
                ||!Files.readString(file).replace("\r\n","\n").equals("versionCheck = false\n"))
            throw new IOException("Fresh NeoForge requires the fixed disabled version checker config");
    }
    public static void verifyServerClass(Class<?> type)throws IOException{
        try{
            var sha=MessageDigest.getInstance("SHA-256");
            try(var in=type.getResourceAsStream("/net/minecraft/server/MinecraftServer.class")){
                if(in==null)throw new IOException("Actual native MinecraftServer class resource missing");
                try(var checked=new DigestInputStream(in,sha)){checked.transferTo(OutputStream.nullOutputStream());}
            }
            if(!HexFormat.of().formatHex(sha.digest()).equals(SERVER_CLASS_SHA))
                throw new IOException("Loaded patched MinecraftServer source class differs");
        }catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    public static void verifyLibraries(Map<String,Path> files)throws IOException{
        // This pinned manifest is generated from the actual reviewed official installer
        // and only verified dependencies. It is code/review controlled, not user supplied.
        var declared=new TreeSet<String>();
        try(var raw=NeoForgeRelease.class.getResourceAsStream(MANIFEST)){
            if(raw==null)throw new IOException("Exact reviewed NeoForge installed library manifest unavailable");
            try(var reader=new BufferedReader(new InputStreamReader(raw,StandardCharsets.UTF_8))){
                for(String line;(line=reader.readLine())!=null;){
                    if(line.isBlank()||line.startsWith("#"))continue;
                    var fields=line.split("\\t",-1);
                    if(fields.length!=3||!fields[0].matches("[0-9a-f]{64}")||!fields[2].startsWith("libraries/")
                            ||fields[2].contains("..")||fields[2].contains("\\")||!declared.add(fields[2]))
                        throw new IOException("Malformed fixed NeoForge library inventory");
                    var file=files.get(fields[2]);long bytes;
                    try{bytes=Long.parseLong(fields[1]);}catch(NumberFormatException invalid){throw new IOException("Library manifest size",invalid);}
                    if(bytes<1||file==null||Files.size(file)!=bytes)throw new IOException("Missing/different reviewed NeoForge library "+fields[2]);
                    verify(file,fields[0]);
                }
            }
        }
        if(!declared.contains(UNIVERSAL)||!declared.contains(LIB+"win_args.txt")||!declared.contains(LIB+"unix_args.txt")
                ||!declared.equals(new TreeSet<>(files.keySet().stream().filter(v->v.startsWith("libraries/")).toList())))
            throw new IOException("NeoForge library set differs from fixed reviewed installation");
        verify(files.get(UNIVERSAL),UNIVERSAL_SHA);verify(files.get(PATCHED),PATCHED_SHA);
        verify(files.get(LIB+"win_args.txt"),WIN_ARGS_SHA);verify(files.get(LIB+"unix_args.txt"),UNIX_ARGS_SHA);
    }
}
