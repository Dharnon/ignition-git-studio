package io.rungsmith.ignition.gitstudio.gateway.service;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.PrLinkInfo;

import org.eclipse.jgit.transport.URIish;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class PullRequestLinks {
    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static PrLinkInfo build(String remote, String url, String branch, String base) {
        var unsupported = new PrLinkInfo(false, "unknown", remote, branch, base, null,
                "Select a branch and configure a supported hosted Git remote.");
        if (branch == null || url == null) return unsupported;
        try {
            var uri = new URIish(url);
            if (uri.getHost() == null || uri.getPath() == null) return unsupported;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (!host.matches("[a-z0-9.-]+")) return unsupported;
            String path = uri.getPath().replaceFirst("^/+", "").replaceFirst("/?$", "")
                    .replaceFirst("\\.git$", "");
            if (!path.contains("/") || Arrays.stream(path.split("/", -1))
                    .anyMatch(part -> part.isBlank() || part.equals("..") || part.equals(".")))
                return unsupported;
            if (host.equals("ssh.dev.azure.com")) {
                host = "dev.azure.com";
                path = path.replaceFirst("^v3/([^/]+)/([^/]+)/", "$1/$2/_git/");
            }
            String port = "https".equals(uri.getScheme()) && uri.getPort() > 0
                    ? ":" + uri.getPort() : "";
            String root = "https://" + host + port + "/" + String.join("/",
                    Arrays.stream(path.split("/")).map(PullRequestLinks::encode).toList());
            String from = encode(branch), to = encode(base);
            String provider, suffix;
            if (host.contains("github")) {
                provider = "github";
                suffix = "/compare/" + to + "..." + from + "?expand=1";
            } else if (host.contains("gitlab")) {
                provider = "gitlab";
                suffix = "/-/merge_requests/new?merge_request[source_branch]=" + from
                        + "&merge_request[target_branch]=" + to;
            } else if (host.contains("bitbucket")) {
                provider = "bitbucket";
                suffix = "/pull-requests/new?source=" + from + "&dest=" + to;
            } else if (host.equals("dev.azure.com") || host.endsWith(".visualstudio.com")) {
                provider = "azure";
                suffix = "/pullrequestcreate?sourceRef=" + from + "&targetRef=" + to;
            } else if (host.contains("gitea") || host.equals("codeberg.org") || host.contains("forgejo")) {
                provider = "gitea";
                suffix = "/compare/" + to + "..." + from;
            } else return unsupported;
            return new PrLinkInfo(true, provider, remote, branch, base, root + suffix, null);
        } catch (URISyntaxException invalid) {
            return unsupported;
        }
    }
}
