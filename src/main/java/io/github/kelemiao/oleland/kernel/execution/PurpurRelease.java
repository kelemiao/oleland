package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;

/** Single reviewed official Purpur release. Never accept an unverified Paper
 * fork merely because it speaks the Paper API. No download or license acceptance. */
public final class PurpurRelease{
    public static final String GAME="1.21.11",BUILD="2568";
    public static final String LAUNCHER_SHA="ee199511bf0a970ee8459fe3a351703fec37293f00bc2de1c5cb746c7e4acc34";
    public static final String RUNTIME_SHA="34ad0d95aa1210df89def3b344bd57d09a2fe497156876772103baea96d8df21";
    public static final String MOJANG_SHA="f83b8e093865806f931c7e34aae41b177d4c076335263dd124c75d6d65dd1726";
    public static final String BSTATS_PATH="plugins/bStats/config.yml";
    public static final String BSTATS_SHA="ddf487cc1f8c0a5a61601e5d0fce737b82231f8071030b22bb5c58a15d7ad06b";
    public static final String BSTATS_CONTENT="enabled: false\nserverUuid: 00000000-0000-0000-0000-000000000000\nlogFailedRequests: false\nlogSentData: false\nlogResponseStatusText: false\n";
    private PurpurRelease(){}
    public static void verifyTelemetry(Path file)throws IOException{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file)||Files.size(file)>1024
                ||!Files.readString(file).replace("\r\n","\n").equals(BSTATS_CONTENT))
            throw new IOException("Purpur requires exact disabled bStats configuration");
    }
    public static void verify(Path file,String expected)throws IOException{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file))throw new IOException("Missing reviewed Purpur file");
        try{
            var sha=MessageDigest.getInstance("SHA-256");
            try(var in=new DigestInputStream(Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS),sha)){in.transferTo(OutputStream.nullOutputStream());}
            if(!HexFormat.of().formatHex(sha.digest()).equals(expected))throw new IOException("Reviewed Purpur artifact digest mismatch: "+file.getFileName());
        }catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
