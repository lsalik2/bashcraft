package net.slk.bashcraft.exec;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shell builtins recognised inside chains (spec C1 §4), on the command's text before expansion. */
public final class Builtins {
    public enum Kind { ASSIGN, UNSET, ECHO, TEST, GREP, STORE, EACH, SURFACE, ALIAS, UNALIAS, HISTORY, SLEEP, JOBS, KILL, NONE }

    /** For ASSIGN: name and raw value; UNSET: name; TEST: the text after {@code [ }, closing {@code ]} included; ECHO, GREP, STORE, EACH, SURFACE, SLEEP, JOBS: the text after the word; KILL: the arguments from the first %; NONE: the whole command. */
    public record Call(Kind kind, String name, String argument) {}

    private static final Pattern ASSIGN = Pattern.compile("((?:my\\.|global\\.)?[A-Za-z_][A-Za-z0-9_]*)=(.*)", Pattern.DOTALL);
    private static final Pattern KILL = Pattern.compile("kill\\s+(%.*)", Pattern.DOTALL);

    private Builtins() {}

    public static Call classify(String command) {
        Matcher m = ASSIGN.matcher(command);
        if (m.matches()) {
            return new Call(Kind.ASSIGN, m.group(1), m.group(2));
        }
        if (command.equals("unset") || command.startsWith("unset ")) {
            return new Call(Kind.UNSET, command.substring(5).strip(), "");
        }
        // [ … ] only: the word test is vanilla's /test (GameTest), so BashCraft never shadows it.
        if (command.equals("[") || command.startsWith("[ ")) {
            return new Call(Kind.TEST, "", command.length() > 2 ? command.substring(2) : "");
        }
        if (command.equals("echo") || command.startsWith("echo ")) {
            return new Call(Kind.ECHO, "", command.length() > 5 ? command.substring(5) : "");
        }
        for (Kind kind : List.of(Kind.GREP, Kind.STORE, Kind.EACH, Kind.SURFACE, Kind.ALIAS, Kind.UNALIAS, Kind.HISTORY, Kind.SLEEP, Kind.JOBS)) {
            String word = kind.name().toLowerCase(java.util.Locale.ROOT);
            if (command.equals(word) || command.startsWith(word + " ")) {
                return new Call(kind, "", command.length() > word.length() + 1 ? command.substring(word.length() + 1) : "");
            }
        }
        // Only kill %N is BashCraft's: any other kill is vanilla's.
        Matcher kill = KILL.matcher(command);
        if (kill.matches()) {
            return new Call(Kind.KILL, "", kill.group(1));
        }
        return new Call(Kind.NONE, "", command);
    }

    /**
     * Where the command each runs starts in {@code command}: past every leading {@code each } word and the spaces after
     * it (each can run each); 0 when the command doesn't start with one.
     */
    public static int eachBody(String command) {
        int start = 0;
        while (command.startsWith("each ", start)) {
            start += 5;
            while (start < command.length() && command.charAt(start) == ' ') {
                start++;
            }
        }
        return start;
    }

    /** Removes one pair of matching surrounding quotes. */
    public static String unquote(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            if ((first == '"' || first == '\'') && value.charAt(value.length() - 1) == first) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
