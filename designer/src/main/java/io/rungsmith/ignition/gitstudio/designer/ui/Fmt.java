package io.rungsmith.ignition.gitstudio.designer.ui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Small formatting helpers shared by the Git Studio Swing panels. */
public final class Fmt {
    private static final DateTimeFormatter ABSOLUTE =
        DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter SHORT =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter CLOCK =
        DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault());

    private Fmt() {
    }

    public static String relativeTime(long epochSeconds) {
        return relativeTime(epochSeconds, System.currentTimeMillis() / 1000L);
    }

    public static String relativeTime(long epochSeconds, long nowSeconds) {
        if (epochSeconds <= 0) {
            return "";
        }
        long delta = Math.max(0, nowSeconds - epochSeconds);
        if (delta < 45) return "just now";
        if (delta < 90) return "1 min ago";
        long minutes = delta / 60;
        if (minutes < 60) return minutes + " min ago";
        long hours = minutes / 60;
        if (hours < 24) return hours == 1 ? "1 hour ago" : hours + " hours ago";
        long days = hours / 24;
        if (days == 1) return "yesterday";
        if (days < 14) return days + " days ago";
        if (days < 60) return (days / 7) + " weeks ago";
        if (days < 365) return (days / 30) + " months ago";
        return SHORT.format(Instant.ofEpochSecond(epochSeconds));
    }

    public static String absoluteTime(long epochSeconds) {
        return epochSeconds <= 0 ? "" : ABSOLUTE.format(Instant.ofEpochSecond(epochSeconds));
    }

    public static String clock(long epochMillis) {
        return CLOCK.format(Instant.ofEpochMilli(epochMillis));
    }

    public static String fileName(String path) {
        if (path == null) return "";
        String p = path.replace('\\', '/');
        while (p.endsWith("/") && p.length() > 1) p = p.substring(0, p.length() - 1);
        int slash = p.lastIndexOf('/');
        return slash >= 0 ? p.substring(slash + 1) : p;
    }

    public static String parentPath(String path) {
        if (path == null) return "";
        String p = path.replace('\\', '/');
        int slash = p.lastIndexOf('/');
        return slash > 0 ? p.substring(0, slash) : "";
    }

    public static String plural(int count, String singular) {
        return count + " " + singular + (count == 1 ? "" : "s");
    }

    public static String shortSha(String sha) {
        if (sha == null) return "";
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
    }

    public static String firstLine(String text) {
        if (text == null) return "";
        int nl = text.indexOf('\n');
        return (nl >= 0 ? text.substring(0, nl) : text).trim();
    }

    public static String join(List<String> parts, String separator) {
        return parts == null ? "" : String.join(separator, parts);
    }

    static String sentenceCase(String text) {
        return text == null || text.isEmpty() ? "" : text.substring(0, 1) + text.substring(1).toLowerCase(Locale.ROOT);
    }

    public static String statusLetter(String status) {
        if (status == null) return "?";
        return switch (status) {
            case "ADDED" -> "A";
            case "MODIFIED" -> "M";
            case "DELETED" -> "D";
            case "RENAMED" -> "R";
            case "UNTRACKED" -> "U";
            case "CONFLICT" -> "!";
            default -> "?";
        };
    }

    public static String engineLabel(String engineType, String gitVersion) {
        if ("NATIVE_CLI".equals(engineType)) {
            return gitVersion == null || gitVersion.isBlank() ? "Native Git" : "Native Git " + gitVersion;
        }
        if ("JGIT_EMBEDDED".equals(engineType)) {
            return "JGit (embedded)";
        }
        return engineType == null ? "Git" : engineType;
    }
}
