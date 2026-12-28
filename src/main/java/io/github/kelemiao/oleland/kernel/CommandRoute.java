package io.github.kelemiao.oleland.kernel;

import java.util.*;
import java.util.function.BooleanSupplier;

/** Source/sandbox/client intent policy, independent from either Minecraft
 * listener or command dispatcher. Native adapters supply the actual parsed
 * redirect roots and source permission; this class never executes a command.
 */
public final class CommandRoute {
    public enum Action { CLIENT_ONLY, LEAVE, LOCAL, FILTERED, REMOTE_CHAT, REMOTE_ONLY, REMOTE_AND_MIRROR }
    private static final Set<String> NO_MIRROR=Set.of(
            "tp","teleport","spreadplayers","stop","reload","op","deop","kick",
            "ban","ban-ip","pardon","pardon-ip","whitelist","banlist","save-all","save-off","save-on","forceload",
            "say","me","tell","msg","w","message","tellraw","teammsg","tm","title","list","help","?","seed");
    private static final Set<String> STOP=Set.of("stop"),ADVANCEMENT=Set.of("advancement"),CARPET=Set.of("player","carpet:player");
    private static final Set<String> MESSAGE_ROOTS=Set.of("say","me","tell","msg","w","message","tellraw","teammsg","tm","title");
    private CommandRoute(){}

    public static String text(String command){return command.startsWith("/")?command.substring(1):command;}
    public static boolean clientOnly(String command){
        String words=text(command);
        return words.equals("oleland")||words.startsWith("oleland")&&words.length()>7&&Character.isWhitespace(words.charAt(7));
    }
    private static String vanilla(String root){
        String lower=root.toLowerCase(Locale.ROOT);
        return lower.startsWith("minecraft:")?lower.substring(10):lower;
    }
    public static String root(String command){
        String value=text(command).stripLeading();
        int end=0;
        while(end<value.length()&&!Character.isWhitespace(value.charAt(end)))end++;
        return vanilla(value.substring(0,end));
    }

    /** No interpretation of quoted or compound argument contents. This fallback
     * only protects potential nested commands while a native tree is unavailable;
     * once a real Brigadier redirect path exists it is the authority. */
    private static List<String> unquotedWords(String command){
        var words=new ArrayList<String>();var token=new StringBuilder();
        char quote=0;boolean escaped=false;int depth=0;
        for(char ch:text(command).toCharArray()){
            if(quote!=0){
                if(escaped){escaped=false;continue;}
                if(ch=='\\'){escaped=true;continue;}
                if(ch==quote)quote=0;
                continue;
            }
            if(ch=='"'||ch=='\''){quote=ch;continue;}
            if(ch=='{'||ch=='['||ch=='('){depth++;continue;}
            if(ch=='}'||ch==']'||ch==')'){if(depth>0)depth--;continue;}
            if(depth>0)continue;
            if(Character.isWhitespace(ch)){
                if(!token.isEmpty()){words.add(token.toString());token.setLength(0);}
            }else token.append(ch);
        }
        if(!token.isEmpty())words.add(token.toString());
        return words;
    }
    private static boolean reaches(String command,List<String> nativeRoots,Set<String> targets){
        if(targets.contains(root(command)))return true;
        if(!nativeRoots.isEmpty()){
            var roots=nativeRoots.stream().map(CommandRoute::vanilla).toList();
            if(roots.stream().anyMatch(targets::contains))return true;
            // Some incomplete redirect contexts expose only execute/run.
            // Do not treat such a partial path as proof a protected command
            // is absent; use the quote-aware conservative fallback.
            if(roots.stream().anyMatch(part->!part.equals("execute")&&!part.equals("run")))return false;
        }
        if(!root(command).equals("execute"))return false;
        var words=unquotedWords(command);
        for(int i=1;i+1<words.size();i++){
            if(!"run".equals(words.get(i)))continue;
            String next=vanilla(words.get(i+1));
            if(targets.contains(next))return true;
            if(MESSAGE_ROOTS.contains(next))return false;
        }
        return false;
    }
    public static boolean leaves(String command,List<String> nativeRoots){
        return reaches(command,nativeRoots,STOP);
    }
    public static Action resolve(boolean command,String words,List<String> nativeRoots,
                                 boolean syncCommands,boolean syncChat,boolean localCarpet,
                                 BooleanSupplier nativeSourceAllows){
        if(!command)return syncChat?Action.REMOTE_CHAT:Action.LOCAL;
        if(clientOnly(words))return Action.CLIENT_ONLY;
        if(leaves(words,nativeRoots))return Action.LEAVE;
        if(!syncCommands||reaches(words,nativeRoots,ADVANCEMENT)
                ||localCarpet&&reaches(words,nativeRoots,CARPET))return Action.LOCAL;
        if(!nativeSourceAllows.getAsBoolean())return Action.FILTERED;
        if(reaches(words,nativeRoots,NO_MIRROR))
            return Action.REMOTE_ONLY;
        return Action.REMOTE_AND_MIRROR;
    }
}
