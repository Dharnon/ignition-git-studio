package io.rungsmith.ignition.gitstudio.gateway.engine;

import io.rungsmith.ignition.gitstudio.common.graph.CommitGraphLayoutEngine;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.transport.URIish;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.*;
import java.util.*;

public final class EngineSupport {
    private EngineSupport() {}

    public static String required(String value) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Required value missing");
        return value;
    }

    static String ref(String value) {
        if (required(value).startsWith("-") || !Repository.isValidRefName("refs/heads/" + value))
            throw new IllegalArgumentException("Invalid Git ref");
        return value;
    }

    public static boolean reserved(String path) {
        String name = Path.of(path).getFileName().toString().toLowerCase(Locale.ROOT);
        return name.startsWith("git-studio-credentials") || name.startsWith("git-studio-ssh")
                || name.equals("known_hosts");
    }

    public static Path safe(Path root, String value) {
        Path p = Path.of(required(value));
        if (p.isAbsolute() || value.contains("\\") || value.contains(":") || value.contains("//"))
            throw new IllegalArgumentException("Invalid relative path");
        for (Path part : p) {
            String s = part.toString();
            root = root.resolve(part);
            if (s.equals(".")
                    || s.equals("..")
                    || s.equalsIgnoreCase(".git")
                    || Files.isSymbolicLink(root))
                throw new IllegalArgumentException("Unsafe path");
        }
        return root;
    }

    public static Path worktreeDirectory(Path repo, Path base) {
        String slug = repo.getFileName().toString().replaceAll("[^A-Za-z0-9._-]", "_");
        if (Files.isSymbolicLink(base)) throw new IllegalArgumentException("Invalid worktree base");
        return safe(base, slug).toAbsolutePath().normalize();
    }

    static Path destination(Path repo, Path base, String name) throws Exception {
        if (!required(name).matches("[a-zA-Z0-9_][a-zA-Z0-9._-]*")
                || name.contains(".."))
            throw new IllegalArgumentException("Invalid worktree name");
        Path target = safe(worktreeDirectory(repo, base), name);
        if (Files.exists(target)) throw new IllegalArgumentException("Worktree already exists");
        Files.createDirectories(target.getParent());
        return target;
    }

    static String shortId(String sha) {
        return sha == null ? null : sha.substring(0, Math.min(8, sha.length()));
    }

    static String or(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s;
    }

    static String cleanUrl(String url) {
        if (url == null) return null;
        try {
            var u = new URIish(url);
            return u.setPass(null).setUser(null).toString().split("[?#]", 2)[0];
        } catch (Exception e) {
            return "[redacted]";
        }
    }

    public static String url(String url) throws Exception {
        var uri = new URIish(required(url));
        String scheme = uri.getScheme();
        if (uri.getPass() != null
                || uri.getUser() != null
                        && !"ssh".equals(scheme)
                        && scheme != null
                || url.contains("?")
                || url.contains("#")
                || url.startsWith("-")
                || url.contains("::")
                || url.contains("\n")
                || url.contains("\r")
                || scheme != null
                        && !Set.of("https", "http", "ssh", "file").contains(scheme.toLowerCase(Locale.ROOT)))
            throw new IllegalArgumentException("Unsupported remote URL or embedded credentials");
        String lowerScheme = scheme == null ? "" : scheme.toLowerCase(Locale.ROOT);
        if ("file".equals(lowerScheme)) {
            if (!Boolean.getBoolean("gitstudio.allowLocalFileRemotes"))
                throw new IllegalArgumentException("Local file:// remotes are disabled");
            return url;
        }
        if ("http".equals(lowerScheme) && !Boolean.getBoolean("gitstudio.allowInsecureHttp")) {
            throw new IllegalArgumentException("Insecure http:// remotes are disabled; use https:// or ssh://");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Remote URL must include a valid host");
        }
        validateRemoteHost(host);
        return url;
    }

    private static void validateRemoteHost(String rawHost) {
        String host = rawHost.strip().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        String allowlist = System.getProperty("gitstudio.allowedRemoteHosts", "");
        if (!allowlist.isBlank()) {
            for (String item : allowlist.split(",")) {
                if (host.equals(item.strip().toLowerCase(Locale.ROOT))) return;
            }
        }
        if (Boolean.getBoolean("gitstudio.allowPrivateRemotes")) return;
        if (host.equals("localhost") || host.endsWith(".localhost") || host.equals("metadata.google.internal")) {
            throw new IllegalArgumentException("Remote host is blocked by SSRF policy");
        }
        if (isPrivateOrLoopbackLiteral(host)) {
            throw new IllegalArgumentException("Remote host is blocked by SSRF policy");
        }
        try {
            for (InetAddress addr : InetAddress.getAllByName(host)) {
                if (isBlockedAddress(addr)) {
                    throw new IllegalArgumentException("Remote host resolves to a blocked address");
                }
            }
        } catch (UnknownHostException ignored) {
            // Allow unresolvable hostnames so offline environments/tests can configure remotes.
        }
    }

    private static boolean isPrivateOrLoopbackLiteral(String host) {
        if (host.equals("::1") || host.equals("::") || host.equals("0:0:0:0:0:0:0:1")
                || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) {
            return true;
        }
        String[] octets = host.split("\\.");
        if (octets.length == 4) {
            try {
                int a = Integer.parseInt(octets[0]);
                int b = Integer.parseInt(octets[1]);
                int c = Integer.parseInt(octets[2]);
                int d = Integer.parseInt(octets[3]);
                if (a < 0 || a > 255 || b < 0 || b > 255 || c < 0 || c > 255 || d < 0 || d > 255) {
                    return false;
                }
                return a == 127
                        || a == 0
                        || a == 10
                        || (a == 169 && b == 254)
                        || (a == 172 && b >= 16 && b <= 31)
                        || (a == 192 && b == 168);
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    private static boolean isBlockedAddress(InetAddress addr) {
        if (addr.isLoopbackAddress()
                || addr.isAnyLocalAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (bytes.length == 16) {
            int first = bytes[0] & 0xFF;
            if ((first & 0xFE) == 0xFC) return true; // IPv6 ULA fc00::/7
        }
        return false;
    }

    static FileChange change(String path, String old, String status, boolean staged) {
        return new FileChange(
                path, old, status, staged, false, false, null, null, null, null, null);
    }

    static StatusResponse status(
            Path repo,
            String id,
            boolean hide,
            boolean protect,
            int sessions,
            String branch,
            String head,
            String upstream,
            int ahead,
            int behind,
            List<FileChange> files) {
        var c = IgnitionResourceClassifier.classifyAndGroup(files, hide);
        return new StatusResponse(
                id,
                Files.exists(repo.resolve(".git")),
                branch,
                head,
                head != null && branch == null,
                upstream,
                ahead,
                behind,
                Files.exists(repo.resolve(".git/MERGE_HEAD")),
                files.stream().anyMatch(f -> f.status().equals("CONFLICT")),
                Files.exists(repo.resolve(".gitignore")),
                protect,
                c.hiddenMetadataCount(),
                c.sensitiveWarnings(),
                c.files(),
                c.groups(),
                sessions);
    }

    static GraphResponse graph(
            String id,
            String head,
            String branch,
            List<CommitInfo> commits,
            List<WorktreeInfo> trees) {
        var layout = CommitGraphLayoutEngine.layout(commits, head, trees);
        return new GraphResponse(
                id, head, branch, layout.maxLanes(), commits.size(), layout.rows());
    }

    static boolean matches(CommitInfo c, String search) {
        return search == null
                || (c.sha()
                                + " "
                                + c.subject()
                                + " "
                                + c.body()
                                + " "
                                + c.authorName()
                                + " "
                                + c.authorEmail())
                        .toLowerCase(Locale.ROOT)
                        .contains(search.toLowerCase(Locale.ROOT));
    }

    static String worktreeFor(List<WorktreeInfo> trees, String branch) {
        return trees.stream()
                .filter(t -> !t.main() && branch.equals(t.branch()))
                .map(WorktreeInfo::path)
                .findFirst()
                .orElse(null);
    }

    static RefBadge badge(String full) {
        String type =
                full.startsWith("refs/heads/")
                        ? "LOCAL_BRANCH"
                        : full.startsWith("refs/remotes/") ? "REMOTE_BRANCH" : "TAG";
        return new RefBadge(Repository.shortenRefName(full), type, null, false);
    }
}
