package io.rungsmith.ignition.gitstudio.gateway.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.difflib.DiffUtils;

import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class DiffBuilder {
    static final int LIMIT = 512 * 1024;

    static byte[] read(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return new byte[0];
        try (var stream = Files.newInputStream(file)) {
            return stream.readNBytes(LIMIT + 1);
        }
    }

    private static boolean binary(byte[] b) {
        for (byte x : b) if (x == 0) return true;
        return false;
    }

    private record Span(int start, int end) {}

    private static List<String> words(String text) {
        return java.util.regex.Pattern.compile("\\w+|\\s+|[^\\w\\s]")
                .matcher(text)
                .results()
                .map(m -> m.group())
                .toList();
    }

    private static String[] spans(String a, String b) {
        if (a.length() + b.length() > 4096) return new String[2];
        var left = words(a);
        var right = words(b);
        List<Span> old = new ArrayList<>(), now = new ArrayList<>();
        for (var d : DiffUtils.diff(left, right).getDeltas()) {
            addSpan(old, left, d.getSource().getPosition(), d.getSource().size());
            addSpan(now, right, d.getTarget().getPosition(), d.getTarget().size());
        }
        return new String[] {GitJson.toJson(old), GitJson.toJson(now)};
    }

    private static void addSpan(List<Span> out, List<String> words, int start, int length) {
        if (length == 0) return;
        int s = words.subList(0, start).stream().mapToInt(String::length).sum();
        out.add(
                new Span(
                        s,
                        s
                                + words.subList(start, start + length).stream()
                                        .mapToInt(String::length)
                                        .sum()));
    }

    public static DiffResponse build(
            String repo,
            String path,
            String oldLabel,
            String newLabel,
            byte[] before,
            byte[] after) {
        boolean binary = binary(before) || binary(after),
                truncated = before.length > LIMIT || after.length > LIMIT;
        String a = binary || truncated ? "" : new String(before, UTF_8),
                b = binary || truncated ? "" : new String(after, UTF_8);
        List<DiffLine> lines = new ArrayList<>();
        int adds = 0, deletes = 0;
        var old = a.lines().toList();
        var now = b.lines().toList();
        var deltas = DiffUtils.diff(old, now).getDeltas();
        for (int i = 0; i < deltas.size(); ) {
            var first = deltas.get(i);
            int x = Math.max(0, first.getSource().getPosition() - 3),
                    y = Math.max(0, first.getTarget().getPosition() - 3);
            int j = i;
            while (j + 1 < deltas.size()
                    && deltas.get(j + 1).getSource().getPosition()
                            <= deltas.get(j).getSource().last() + 7) j++;
            var last = deltas.get(j);
            int end = Math.min(old.size(), last.getSource().last() + 4),
                    endNew = Math.min(now.size(), last.getTarget().last() + 4);
            lines.add(
                    new DiffLine(
                            "HUNK",
                            null,
                            null,
                            "@@ -"
                                    + (end == x ? x : x + 1)
                                    + ","
                                    + (end - x)
                                    + " +"
                                    + (endNew == y ? y : y + 1)
                                    + ","
                                    + (endNew - y)
                                    + " @@",
                            null));
            while (i <= j) {
                var d = deltas.get(i++);
                while (x < d.getSource().getPosition())
                    lines.add(new DiffLine("CONTEXT", x + 1, ++y, old.get(x++), null));
                int m = d.getSource().size(), n = d.getTarget().size();
                adds += n;
                deletes += m;
                List<DiffLine> inserted = new ArrayList<>();
                for (int k = 0; k < Math.max(m, n); k++) {
                    String[] spans = k < m && k < n ? spans(old.get(x), now.get(y)) : new String[2];
                    if (k < m)
                        lines.add(new DiffLine("DELETE", x + 1, null, old.get(x++), spans[0]));
                    if (k < n)
                        inserted.add(new DiffLine("ADD", null, y + 1, now.get(y++), spans[1]));
                }
                lines.addAll(inserted);
            }
            while (x < end) lines.add(new DiffLine("CONTEXT", x + 1, ++y, old.get(x++), null));
        }
        return new DiffResponse(
                repo,
                path,
                oldLabel,
                newLabel,
                IgnitionResourceClassifier.detectLanguage(path),
                binary,
                truncated,
                adds,
                deletes,
                a,
                b,
                lines);
    }
}
