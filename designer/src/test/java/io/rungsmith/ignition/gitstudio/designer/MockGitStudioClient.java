package io.rungsmith.ignition.gitstudio.designer;

import io.rungsmith.ignition.gitstudio.common.graph.CommitGraphLayoutEngine;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentClaimResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentManifestResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeMeta;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitDetailResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictFile;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictListResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DesignerSessionInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffLine;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.EngineCapabilities;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.KnownHostEntry;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.MergePreviewResult;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.OverviewResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.PrLinkInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RefBadge;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RemoteInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RepoSummary;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ResourceGroup;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticDiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SshKeyInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StashEntry;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StatusResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationIssue;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationReport;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewCapture;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewImageData;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewMetrics;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeResourceInfo;
import io.rungsmith.ignition.gitstudio.common.ignition.SemanticIgnitionDiff;
import io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/** Rich in-memory Ignition 8.3 repository used for headless Designer UI tests and snapshots. */
final class MockGitStudioClient implements GitStudioClient {

    static final String PROJECT_REPO = "project:Demo";
    static final String LEGACY_REPO = "project:Legacy";

    static final String VIEW_OVERVIEW = "projects/Demo/com.inductiveautomation.perspective/views/Dashboards/Overview/view.json";
    static final String VIEW_OVERVIEW_META = "projects/Demo/com.inductiveautomation.perspective/views/Dashboards/Overview/resource.json";
    static final String VIEW_KPI = "projects/Demo/com.inductiveautomation.perspective/views/Dashboards/KPI/view.json";
    static final String SCRIPT_ALARMS = "projects/Demo/ignition/script-python/shared/alarms/code.py";
    static final String QUERY_HANDOVER = "projects/Demo/ignition/named-query/Shift/HandoverSummary/query.sql";
    static final String STYLE_MAIN = "projects/Demo/com.inductiveautomation.perspective/stylesheet/style.css";
    static final String CONFIG_HISTORIAN = "config/resources/core/ignition/database-connection/Historian/config.json";
    static final String VIEW_ALARM_BANNER = "projects/Demo/com.inductiveautomation.perspective/views/Dashboards/AlarmBanner/view.json";
    static final String WORKTREES_BASE = "/usr/local/bin/ignition/data/git-worktrees/Demo/";
    static final String CLAUDE_PATH = WORKTREES_BASE + "agent-claude-alarm-banner";
    static final String CODEX_PATH = WORKTREES_BASE + "agent-codex-oee-query";
    static final String SECRET_CREDENTIALS = "config/resources/local/ignition/database-connection/Historian/credentials.json";

    static final String ALARM_BANNER_OLD = "{\n"
        + "  \"custom\": {},\n"
        + "  \"params\": { \"severity\": \"Critical\" },\n"
        + "  \"props\": { \"defaultSize\": { \"width\": 1280, \"height\": 96 } },\n"
        + "  \"root\": {\n"
        + "    \"type\": \"ia.container.flex\",\n"
        + "    \"meta\": { \"name\": \"root\" },\n"
        + "    \"props\": { \"direction\": \"row\", \"style\": { \"backgroundColor\": \"#1e2127\" } },\n"
        + "    \"children\": [\n"
        + "      { \"type\": \"ia.display.label\", \"meta\": { \"name\": \"Title\" }, \"props\": { \"text\": \"Active Alarms\" } },\n"
        + "      { \"type\": \"ia.display.label\", \"meta\": { \"name\": \"CriticalKpi\" },\n"
        + "        \"props\": { \"text\": \"0\", \"style\": { \"fontSize\": \"24px\" } } },\n"
        + "      { \"type\": \"ia.display.label\", \"meta\": { \"name\": \"Legacy\" }, \"props\": { \"text\": \"Legacy counter\" } }\n"
        + "    ]\n"
        + "  }\n"
        + "}";

    static final String ALARM_BANNER_NEW = "{\n"
        + "  \"custom\": { \"refreshSeconds\": 5 },\n"
        + "  \"params\": { \"severity\": \"Critical\" },\n"
        + "  \"props\": { \"defaultSize\": { \"width\": 1920, \"height\": 120 } },\n"
        + "  \"root\": {\n"
        + "    \"type\": \"ia.container.flex\",\n"
        + "    \"meta\": { \"name\": \"root\" },\n"
        + "    \"props\": { \"direction\": \"row\", \"style\": { \"backgroundColor\": \"var(--neutral-10)\" } },\n"
        + "    \"children\": [\n"
        + "      { \"type\": \"ia.display.label\", \"meta\": { \"name\": \"Title\" }, \"props\": { \"text\": \"Critical Alarms\" } },\n"
        + "      { \"type\": \"ia.display.label\", \"meta\": { \"name\": \"CriticalKpi\" },\n"
        + "        \"propConfig\": { \"props.text\": { \"binding\": { \"type\": \"tag\", \"config\": { \"path\": \"[default]Plant/Alarms/CriticalCount\" } } } },\n"
        + "        \"props\": { \"text\": \"0\", \"style\": { \"fontSize\": \"32px\", \"color\": \"var(--error)\" } } },\n"
        + "      { \"type\": \"ia.input.button\", \"meta\": { \"name\": \"AckAll\" }, \"props\": { \"text\": \"Acknowledge all\" } }\n"
        + "    ]\n"
        + "  }\n"
        + "}";

    private static final long NOW = System.currentTimeMillis() / 1000L;

    final String m1 = sha('a', 1);
    final String m2 = sha('b', 2);
    final String f3 = sha('c', 3);
    final String h1 = sha('d', 4);
    final String f2 = sha('e', 5);
    final String m3 = sha('f', 6);
    final String h0 = sha('1', 7);
    final String f1 = sha('2', 8);
    final String m4 = sha('3', 9);
    final String m5 = sha('4', 10);

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<DesignerSessionInfo> designers = List.of(
        new DesignerSessionInfo("sess-8f31a2c4", "maria.gonzalez", "Demo", "10.20.4.17"),
        new DesignerSessionInfo("sess-1b77e90d", "dev.patel", "Demo", "10.20.4.31"));
    private final Supplier<Boolean> protectedMode;
    private final List<SshKeyInfo> sshKeys = new CopyOnWriteArrayList<>(List.of(
        new SshKeyInfo("key-plant-gitlab", "Plant GitLab Ed25519", "ssh-ed25519",
            "SHA256:Qm3xk1V0nT9ZyH2cWfP7aLr8uBd4EoJ5sNtG6hXiYvA",
            "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIHk2f9Zs0YQp3m7vXcJ1nB8LrT4wEoUaD5gKyP6hNq2V git-studio@plant-gateway",
            false, NOW - 86400L * 41),
        new SshKeyInfo("key-github-ci", "GitHub CI deploy key", "ssh-ed25519",
            "SHA256:7dPq0bWcL2vNf9ZkXr1TgHy5oUe3AsJm8iQnC4lVtBY",
            "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPq8Rk4xYb2NfLw0JhTz6CmVd1sUeA9oGi7nXrB3tQyH ci@acme-ignition",
            true, NOW - 86400L * 9)));
    private final List<KnownHostEntry> knownHosts = new CopyOnWriteArrayList<>(List.of(
        new KnownHostEntry("gitlab.plant.example.com", "ssh-ed25519",
            "SHA256:tQ8kLp2vN9ZyH3cWfP7aLr8uBd4EoJ5sNtG6hXiYvB")));
    private volatile boolean conflictScenario;
    private volatile boolean merging;
    private final List<ConflictFile> openConflicts = new CopyOnWriteArrayList<>();

    MockGitStudioClient() {
        this(() -> false);
    }

    MockGitStudioClient(Supplier<Boolean> protectedMode) {
        this.protectedMode = protectedMode;
    }

    List<String> calls() {
        return calls;
    }

    /** Merging / promoting returns {@code MERGE_CONFLICT} and leaves the sample conflicts open. */
    void setConflictScenario(boolean enabled) {
        this.conflictScenario = enabled;
    }

    /** Puts the repository directly into the "merge in progress with conflicts" state. */
    void startMergeConflict() {
        merging = true;
        openConflicts.clear();
        openConflicts.addAll(sampleConflicts());
    }

    int openConflictCount() {
        return openConflicts.size();
    }

    List<SshKeyInfo> storedSshKeys() {
        return sshKeys;
    }

    static final String CONFLICT_VIEW = "projects/Demo/com.inductiveautomation.perspective/views/Dashboards/Overview/view.json";
    static final String CONFLICT_SCRIPT = "projects/Demo/ignition/script-python/shared/alarms/code.py";

    static List<ConflictFile> sampleConflicts() {
        String viewBase = "{\n  \"props\": {\n    \"defaultSize\": { \"width\": 1280, \"height\": 720 }\n  },\n  \"root\": {\n    \"type\": \"ia.container.flex\",\n    \"props\": { \"direction\": \"column\" }\n  }\n}";
        String viewOurs = "{\n  \"props\": {\n    \"defaultSize\": { \"width\": 1920, \"height\": 1080 }\n  },\n  \"root\": {\n    \"type\": \"ia.container.flex\",\n    \"props\": { \"direction\": \"column\" }\n  }\n}";
        String viewTheirs = "{\n  \"props\": {\n    \"defaultSize\": { \"width\": 1600, \"height\": 900 }\n  },\n  \"root\": {\n    \"type\": \"ia.container.flex\",\n    \"props\": { \"direction\": \"column\" }\n  }\n}";
        String viewMerged = "{\n  \"props\": {\n<<<<<<< HEAD\n    \"defaultSize\": { \"width\": 1920, \"height\": 1080 }\n=======\n    \"defaultSize\": { \"width\": 1600, \"height\": 900 }\n>>>>>>> agent/claude/alarm-banner-kpi\n  },\n  \"root\": {\n    \"type\": \"ia.container.flex\",\n    \"props\": { \"direction\": \"column\" }\n  }\n}";
        String pyBase = "def ackAll(project):\n    for path in system.alarm.queryStatus(state=[\"ActiveUnacked\"]).getValues():\n        system.alarm.acknowledge([path.getValue(\"id\")], \"auto\")\n    return True\n";
        String pyOurs = "def ackAll(project):\n    for path in system.alarm.queryStatus(state=[\"ActiveUnacked\"]).getValues():\n        system.alarm.acknowledge([path.getValue(\"id\")], system.security.getUsername())\n    return True\n";
        String pyTheirs = "def ackAll(project):\n    for path in system.alarm.queryStatus(state=[\"ActiveUnacked\"]).getValues():\n        system.alarm.acknowledge([path.getValue(\"id\")], \"operator\", \"ack-all\")\n    return True\n";
        String pyMerged = "def ackAll(project):\n    for path in system.alarm.queryStatus(state=[\"ActiveUnacked\"]).getValues():\n<<<<<<< HEAD\n        system.alarm.acknowledge([path.getValue(\"id\")], system.security.getUsername())\n=======\n        system.alarm.acknowledge([path.getValue(\"id\")], \"operator\", \"ack-all\")\n>>>>>>> agent/claude/alarm-banner-kpi\n    return True\n";
        return List.of(
            new ConflictFile(CONFLICT_VIEW, "Perspective View", "Dashboards/Overview", viewBase, viewOurs, viewTheirs, viewMerged, 1),
            new ConflictFile(CONFLICT_SCRIPT, "Script", "shared.alarms", pyBase, pyOurs, pyTheirs, pyMerged, 1));
    }

    private static String sha(char c, int seed) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-1")
                .digest(("git-studio-mock-" + c + seed).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ActionResponse ok(String detail, boolean rescanned) {
        return new ActionResponse(true, "OK", "OK", detail, rescanned, List.of(), List.of());
    }

    // ------------------------------------------------------------------ overview

    @Override
    public OverviewResponse overview() {
        calls.add("overview");
        List<RepoSummary> repos = List.of(
            new RepoSummary("gateway-data", "Gateway Data", "GATEWAY_DATA", "/usr/local/bin/ignition/data", true,
                "main", m1, false, 2, 4, 1, 1, 0, 3, true, false),
            new RepoSummary(PROJECT_REPO, "Demo", "PROJECT", "/usr/local/bin/ignition/data/projects/Demo", true,
                "main", m1, false, 2, 4, 1, 1, 0, 3, true, false),
            new RepoSummary(LEGACY_REPO, "Legacy", "PROJECT", "/usr/local/bin/ignition/data/projects/Legacy", false,
                null, null, false, 0, 0, 0, 0, 0, 0, false, false));
        return new OverviewResponse("plant-gw-01", "8.3.6", "dev", protectedMode.get(),
            new EngineCapabilities("NATIVE_CLI", "2.43.0", true, true, "Native git CLI with full worktree support"),
            repos, designers, "/usr/local/bin/ignition/data/git-worktrees");
    }

    // ------------------------------------------------------------------ status / staging

    private static FileChange file(String path, String status, boolean staged, boolean metadataOnly, String key,
                                   String category, String display, String scope) {
        return new FileChange(path, null, status, staged, metadataOnly, false, null, key, category, display, scope);
    }

    @Override
    public StatusResponse status(String repoId, boolean hideMetadataOnly) {
        calls.add("status:" + hideMetadataOnly);
        List<FileChange> files = new ArrayList<>();
        FileChange alarms = file(SCRIPT_ALARMS, "MODIFIED", true, false, "script:shared.alarms", "Script Library", "shared.alarms", "PROJECT");
        FileChange handover = file(QUERY_HANDOVER, "MODIFIED", true, false, "query:Shift/HandoverSummary", "Named Query", "Shift/HandoverSummary", "PROJECT");
        FileChange overview = file(VIEW_OVERVIEW, "MODIFIED", false, false, "view:Dashboards/Overview", "Perspective View", "Dashboards/Overview", "PROJECT");
        FileChange overviewMeta = file(VIEW_OVERVIEW_META, "MODIFIED", false, true, "view:Dashboards/Overview", "Perspective View", "Dashboards/Overview", "PROJECT");
        FileChange kpi = file(VIEW_KPI, "UNTRACKED", false, false, "view:Dashboards/KPI", "Perspective View", "Dashboards/KPI", "PROJECT");
        FileChange kpiMeta = file("projects/Demo/com.inductiveautomation.perspective/views/Dashboards/KPI/resource.json", "UNTRACKED", false, true,
            "view:Dashboards/KPI", "Perspective View", "Dashboards/KPI", "PROJECT");
        FileChange css = file(STYLE_MAIN, "MODIFIED", false, false, "style:main", "Perspective", "Stylesheet", "PROJECT");
        FileChange historian = file(CONFIG_HISTORIAN, "MODIFIED", false, false, "config:core:database-connection/Historian",
            "Config (core)", "database-connection / Historian", "CONFIG_CORE");
        FileChange secret = new FileChange(SECRET_CREDENTIALS, null, "UNTRACKED", false, false, true,
            "Gateway-local credentials", "config:local:database-connection/Historian", "Config (local)",
            "database-connection / Historian (local)", "CONFIG_LOCAL");

        List<FileChange> all = List.of(alarms, handover, overview, overviewMeta, kpi, kpiMeta, css, historian, secret);
        int hidden = 0;
        for (FileChange f : all) {
            if (hideMetadataOnly && f.metadataOnly()) {
                hidden++;
            } else {
                files.add(f);
            }
        }
        List<ResourceGroup> groups = new ArrayList<>();
        groups.add(group("script:shared.alarms", "Script Library", "shared.alarms", "PROJECT", files, SCRIPT_ALARMS));
        groups.add(group("query:Shift/HandoverSummary", "Named Query", "Shift/HandoverSummary", "PROJECT", files, QUERY_HANDOVER));
        groups.add(group("view:Dashboards/Overview", "Perspective View", "Dashboards/Overview", "PROJECT", files, VIEW_OVERVIEW, VIEW_OVERVIEW_META));
        groups.add(group("view:Dashboards/KPI", "Perspective View", "Dashboards/KPI", "PROJECT", files, VIEW_KPI,
            "projects/Demo/com.inductiveautomation.perspective/views/Dashboards/KPI/resource.json"));
        groups.add(group("style:main", "Perspective", "Stylesheet", "PROJECT", files, STYLE_MAIN));
        groups.add(group("config:core:database-connection/Historian", "Config (core)", "database-connection / Historian", "CONFIG_CORE", files, CONFIG_HISTORIAN));
        groups.add(group("config:local:database-connection/Historian", "Config (local)", "database-connection / Historian (local)", "CONFIG_LOCAL", files, SECRET_CREDENTIALS));
        groups.removeIf(g -> g.files().isEmpty());
        return new StatusResponse(repoId, !LEGACY_REPO.equals(repoId), "main", m1, false, "origin/main", 1, 0,
            false, false, true, protectedMode.get(), hidden,
            List.of(SECRET_CREDENTIALS + " \u2014 Gateway-local credentials are excluded by default"),
            files, groups, designers.size());
    }

    private static ResourceGroup group(String key, String category, String display, String scope, List<FileChange> files,
                                       String... paths) {
        List<FileChange> mine = new ArrayList<>();
        for (FileChange f : files) {
            for (String p : paths) {
                if (f.path().equals(p)) {
                    mine.add(f);
                }
            }
        }
        boolean metadataOnly = !mine.isEmpty() && mine.stream().allMatch(FileChange::metadataOnly);
        return new ResourceGroup(key, category, display, scope, mine.size(),
            (int) mine.stream().filter(f -> !f.metadataOnly()).count(), metadataOnly,
            mine.stream().anyMatch(FileChange::sensitive), mine.stream().anyMatch(FileChange::staged),
            mine.stream().anyMatch(f -> !f.staged()), mine);
    }

    // ------------------------------------------------------------------ graph

    private CommitInfo commit(String sha, String subject, long ageSeconds, String author, List<String> parents, RefBadge... refs) {
        return new CommitInfo(sha, sha.substring(0, 7), parents, author, author.toLowerCase().replace(' ', '.') + "@plant.example",
            NOW - ageSeconds, subject, "", new ArrayList<>(List.of(refs)));
    }

    List<CommitInfo> commits() {
        return List.of(
            commit(m1, "Merge feature/perspective-dashboard into main", 2400, "Maria Gonzalez", List.of(m2, f3),
                new RefBadge("main", "LOCAL_BRANCH", null, false)),
            commit(m2, "Harden alarm journal script error handling", 5 * 3600, "Dev Patel", List.of(m3),
                new RefBadge("origin/main", "REMOTE_BRANCH", null, false)),
            commit(f3, "Dashboard: bind live tag values to KPI cards", 7 * 3600, "Akira Tanaka", List.of(f2),
                new RefBadge("feature/perspective-dashboard", "LOCAL_BRANCH", null, false),
                new RefBadge("origin/feature/perspective-dashboard", "REMOTE_BRANCH", null, false)),
            commit(h1, "hotfix: correct OEE named query join on shift calendar", 26 * 3600, "Sam Okafor", List.of(h0),
                new RefBadge("hotfix/oee-query", "LOCAL_BRANCH", null, false)),
            commit(f2, "Dashboard: add production trend chart view", 30 * 3600, "Akira Tanaka", List.of(f1)),
            commit(m3, "Add shift handover summary Named Query", 3 * 86400, "Dev Patel", List.of(m4)),
            commit(h0, "hotfix: capture failing OEE rows in diagnostic log", 3 * 86400 + 7200, "Sam Okafor", List.of(m4)),
            commit(f1, "Dashboard: scaffold KPI overview view", 4 * 86400, "Akira Tanaka", List.of(m4)),
            commit(m4, "Config: add Historian database connection (core)", 9 * 86400, "Maria Gonzalez", List.of(m5),
                new RefBadge("v8.3.0", "TAG", null, false)),
            commit(m5, "Import baseline Ignition 8.3 project into Git", 21 * 86400, "Maria Gonzalez", List.of(),
                new RefBadge("v8.2.0", "TAG", null, false)));
    }

    @Override
    public GraphResponse graph(String repoId, int limit, String branch, String search) {
        calls.add("graph:" + branch + ":" + search);
        CommitGraphLayoutEngine.LayoutResult layout = CommitGraphLayoutEngine.layout(filtered(search), m1, worktrees(repoId));
        return new GraphResponse(repoId, m1, "main", layout.maxLanes(), layout.rows().size(), layout.rows());
    }

    private List<CommitInfo> filtered(String search) {
        if (search == null || search.isBlank()) {
            return commits();
        }
        List<CommitInfo> out = new ArrayList<>();
        for (CommitInfo c : commits()) {
            if (c.subject().toLowerCase().contains(search.toLowerCase()) || c.authorName().toLowerCase().contains(search.toLowerCase())) {
                out.add(c);
            }
        }
        return out;
    }

    @Override
    public CommitDetailResponse commitDetail(String repoId, String sha) {
        calls.add("commit.detail:" + sha.substring(0, 7));
        CommitInfo info = commits().stream().filter(c -> c.sha().equals(sha)).findFirst().orElse(commits().get(0));
        List<FileChange> files = new ArrayList<>();
        files.add(new FileChange(VIEW_OVERVIEW, null, "MODIFIED", false, false, false, null, "view:Dashboards/Overview",
            "Perspective View", "Dashboards/Overview", "PROJECT"));
        files.add(new FileChange(VIEW_OVERVIEW_META, null, "MODIFIED", false, true, false, null, "view:Dashboards/Overview",
            "Perspective View", "Dashboards/Overview", "PROJECT"));
        files.add(new FileChange(SCRIPT_ALARMS, null, "MODIFIED", false, false, false, null, "script:shared.alarms",
            "Script Library", "shared.alarms", "PROJECT"));
        files.add(new FileChange(QUERY_HANDOVER, null, "ADDED", false, false, false, null, "query:Shift/HandoverSummary",
            "Named Query", "Shift/HandoverSummary", "PROJECT"));
        files.add(new FileChange(STYLE_MAIN, null, "MODIFIED", false, false, false, null, "style:main",
            "Perspective", "Stylesheet", "PROJECT"));
        files.add(new FileChange(CONFIG_HISTORIAN, null, "ADDED", false, false, false, null,
            "config:core:database-connection/Historian", "Config (core)", "database-connection / Historian", "CONFIG_CORE"));
        List<ResourceGroup> groups = new ArrayList<>();
        groups.add(group("view:Dashboards/Overview", "Perspective View", "Dashboards/Overview", "PROJECT", files, VIEW_OVERVIEW, VIEW_OVERVIEW_META));
        groups.add(group("script:shared.alarms", "Script Library", "shared.alarms", "PROJECT", files, SCRIPT_ALARMS));
        groups.add(group("query:Shift/HandoverSummary", "Named Query", "Shift/HandoverSummary", "PROJECT", files, QUERY_HANDOVER));
        groups.add(group("style:main", "Perspective", "Stylesheet", "PROJECT", files, STYLE_MAIN));
        groups.add(group("config:core:database-connection/Historian", "Config (core)", "database-connection / Historian", "CONFIG_CORE", files, CONFIG_HISTORIAN));
        return new CommitDetailResponse(repoId, info, files, groups, 68, 21);
    }

    // ------------------------------------------------------------------ refs

    @Override
    public List<BranchInfo> branches(String repoId) {
        return List.of(
            new BranchInfo("main", "refs/heads/main", m1, m1.substring(0, 7), false, true, "origin/main", 1, 0,
                "Merge feature/perspective-dashboard into main", NOW - 2400, null),
            new BranchInfo("feature/perspective-dashboard", "refs/heads/feature/perspective-dashboard", f3, f3.substring(0, 7),
                false, false, "origin/feature/perspective-dashboard", 0, 0, "Dashboard: bind live tag values to KPI cards",
                NOW - 7 * 3600, "/usr/local/bin/ignition/data/git-worktrees/Demo/dashboard-redesign"),
            new BranchInfo("hotfix/oee-query", "refs/heads/hotfix/oee-query", h1, h1.substring(0, 7), false, false, null, 0, 0,
                "hotfix: correct OEE named query join on shift calendar", NOW - 26 * 3600,
                "/usr/local/bin/ignition/data/git-worktrees/Demo/hotfix-oee"),
            new BranchInfo("agent/claude/alarm-banner-kpi", "refs/heads/agent/claude/alarm-banner-kpi", f3, f3.substring(0, 7),
                false, false, null, 2, 0, "Alarm banner: KPI header redesign", NOW - 40 * 60, CLAUDE_PATH),
            new BranchInfo("agent/codex/oee-query", "refs/heads/agent/codex/oee-query", h1, h1.substring(0, 7),
                false, false, null, 1, 0, "WIP: OEE named query index hints", NOW - 12 * 60, CODEX_PATH),
            new BranchInfo("origin/main", "refs/remotes/origin/main", m2, m2.substring(0, 7), true, false, null, 0, 0,
                "Harden alarm journal script error handling", NOW - 5 * 3600, null));
    }

    @Override
    public List<WorktreeInfo> worktrees(String repoId) {
        String base = "/usr/local/bin/ignition/data/git-worktrees/Demo/";
        return List.of(
            new WorktreeInfo("Demo (main)", "/usr/local/bin/ignition/data/projects/Demo", "main", m1, m1.substring(0, 7),
                true, false, false, null, false, 7),
            new WorktreeInfo("dashboard-redesign", base + "dashboard-redesign", "feature/perspective-dashboard", f3,
                f3.substring(0, 7), false, false, false, null, false, 3),
            new WorktreeInfo("hotfix-oee", base + "hotfix-oee", "hotfix/oee-query", h1, h1.substring(0, 7), false, false,
                true, "Hotfix under QA review", false, 0),
            new WorktreeInfo("release-8.3.1-prep", base + "release-8.3.1-prep", null, m4, m4.substring(0, 7), false, true,
                false, null, false, 0));
    }

    @Override
    public List<WorktreeResourceInfo> worktreeResources(String repoId, String worktreePath) {
        return List.of(
            new WorktreeResourceInfo("view:Dashboards/Overview", "Perspective View", "Dashboards/Overview", "PROJECT",
                VIEW_OVERVIEW.substring(0, VIEW_OVERVIEW.lastIndexOf('/')), 2, "MODIFIED"),
            new WorktreeResourceInfo("view:Dashboards/KPI", "Perspective View", "Dashboards/KPI", "PROJECT",
                VIEW_KPI.substring(0, VIEW_KPI.lastIndexOf('/')), 2, "ONLY_IN_WORKTREE"),
            new WorktreeResourceInfo("script:shared.alarms", "Script Library", "shared.alarms", "PROJECT",
                SCRIPT_ALARMS.substring(0, SCRIPT_ALARMS.lastIndexOf('/')), 2, "MODIFIED"),
            new WorktreeResourceInfo("query:Shift/HandoverSummary", "Named Query", "Shift/HandoverSummary", "PROJECT",
                QUERY_HANDOVER.substring(0, QUERY_HANDOVER.lastIndexOf('/')), 2, "SAME"),
            new WorktreeResourceInfo("config:core:database-connection/Historian", "Config (core)",
                "database-connection / Historian", "CONFIG_CORE",
                CONFIG_HISTORIAN.substring(0, CONFIG_HISTORIAN.lastIndexOf('/')), 1, "SAME"),
            new WorktreeResourceInfo("style:legacy", "Perspective", "Legacy Stylesheet", "PROJECT",
                "projects/Demo/com.inductiveautomation.perspective/stylesheet-legacy", 1, "ONLY_IN_LIVE"));
    }

    @Override
    public List<StashEntry> stashes(String repoId) {
        return List.of(
            new StashEntry(0, "stash@{0}", sha('9', 21), "WIP: KPI card layout experiments", NOW - 3 * 3600),
            new StashEntry(1, "stash@{1}", sha('8', 22), "On main: temporary alarm filter tweak", NOW - 2 * 86400));
    }

    @Override
    public List<RemoteInfo> remotes(String repoId) {
        return List.of(
            new RemoteInfo("origin", "https://git.plant.example/automation/ignition-gateway-config.git",
                "https://git.plant.example/automation/ignition-gateway-config.git", true, "ci-bot"),
            new RemoteInfo("upstream", "https://github.com/acme/ignition-standards.git",
                "https://github.com/acme/ignition-standards.git", false, null));
    }

    // ------------------------------------------------------------------ diffs

    @Override
    public DiffResponse diff(String repoId, String path, boolean staged, String commitSha, String worktreePath) {
        calls.add("diff:" + path + (worktreePath == null ? "" : "@worktree"));
        DiffResponse base = baseDiff(repoId, path, staged, commitSha, worktreePath);
        if (worktreePath == null) {
            return base;
        }
        // worktree-vs-live diffs carry full 40-character ids in their labels (the viewer shortens them)
        return new DiffResponse(base.repoId(), base.path(), "Live @ " + m1, "Worktree @ " + f3, base.language(), base.binary(),
            base.truncated(), base.additions(), base.deletions(), base.oldContent(), base.newContent(), base.lines());
    }

    private DiffResponse baseDiff(String repoId, String path, boolean staged, String commitSha, String worktreePath) {
        if (path.equals(SCRIPT_ALARMS)) {
            List<DiffLine> lines = List.of(
                new DiffLine("HEADER", null, null, "diff --git a/code.py b/code.py", null),
                new DiffLine("HUNK", null, null, "@@ -14,9 +14,17 @@ def readJournal(project, window):", null),
                new DiffLine("CONTEXT", 14, 14, "def readJournal(project, window):", null),
                new DiffLine("CONTEXT", 15, 15, "    logger = system.util.getLogger(\"shared.alarms\")", null),
                new DiffLine("DELETE", 16, null, "    rows = system.db.runNamedQuery(project, \"Alarms/Journal\", {\"window\": window})", null),
                new DiffLine("DELETE", 17, null, "    return rows", null),
                new DiffLine("ADD", null, 16, "    try:", null),
                new DiffLine("ADD", null, 17, "        rows = system.db.runNamedQuery(project, \"Alarms/Journal\", {\"window\": window})", null),
                new DiffLine("ADD", null, 18, "    except Exception as err:", null),
                new DiffLine("ADD", null, 19, "        logger.error(\"journal query failed: %s\" % err)", null),
                new DiffLine("ADD", null, 20, "        return system.dataset.toDataSet([\"t_stamp\", \"source\"], [])", null),
                new DiffLine("ADD", null, 21, "    return rows", null),
                new DiffLine("CONTEXT", 18, 22, "", null),
                new DiffLine("CONTEXT", 19, 23, "def ackAll(project):", null),
                new DiffLine("HUNK", null, null, "@@ -42,4 +50,6 @@ def ackAll(project):", null),
                new DiffLine("CONTEXT", 42, 50, "    for path in system.alarm.queryStatus(state=[\"ActiveUnacked\"]).getValues():", null),
                new DiffLine("DELETE", 43, null, "        system.alarm.acknowledge([path.getValue(\"id\")], \"auto\")", null),
                new DiffLine("ADD", null, 51, "        # acknowledge with the calling user so the journal stays auditable", null),
                new DiffLine("ADD", null, 52, "        system.alarm.acknowledge([path.getValue(\"id\")], system.security.getUsername())", null),
                new DiffLine("CONTEXT", 44, 53, "    return True", null));
            return new DiffResponse(repoId, path, commitSha == null ? "HEAD" : commitSha.substring(0, 7) + "^",
                commitSha == null ? "Working tree" : commitSha.substring(0, 7), "python", false, false, 8, 3, null, null, lines);
        }
        if (path.equals(QUERY_HANDOVER)) {
            String oldSql = "SELECT shift_id, line, SUM(good_count) AS good\nFROM production_log\nWHERE shift_start >= :start\nGROUP BY shift_id, line\nORDER BY line";
            String newSql = "SELECT s.shift_id, s.line, SUM(p.good_count) AS good, SUM(p.scrap_count) AS scrap\nFROM production_log p\nJOIN shift_calendar s ON s.shift_id = p.shift_id\nWHERE s.shift_start >= :start\nGROUP BY s.shift_id, s.line\nORDER BY s.line";
            return new DiffResponse(repoId, path, "HEAD", "Working tree", "sql", false, false, 5, 4, oldSql, newSql, List.of());
        }
        if (path.equals(STYLE_MAIN)) {
            String oldCss = ".kpi-card {\n  background: #1e2127;\n  border-radius: 4px;\n  padding: 8px;\n}\n.kpi-card .value {\n  font-size: 28px;\n}";
            String newCss = ".kpi-card {\n  background: var(--neutral-10);\n  border-radius: 8px;\n  padding: 12px;\n  box-shadow: 0 1px 2px rgba(0,0,0,.2);\n}\n.kpi-card .value {\n  font-size: 32px;\n  font-weight: 600;\n}";
            return new DiffResponse(repoId, path, "HEAD", "Working tree", "css", false, false, 6, 4, oldCss, newCss, List.of());
        }
        if (path.equals(CONFIG_HISTORIAN)) {
            String oldJson = "{\n  \"driver\": \"PostgreSQL\",\n  \"connectUrl\": \"jdbc:postgresql://hist-db:5432/historian\",\n  \"maxConnections\": 8\n}";
            String newJson = "{\n  \"driver\": \"PostgreSQL\",\n  \"connectUrl\": \"jdbc:postgresql://hist-db.plant.local:5432/historian\",\n  \"maxConnections\": 16,\n  \"validationQuery\": \"SELECT 1\"\n}";
            return new DiffResponse(repoId, path, "HEAD", "Working tree", "json", false, false, 4, 2, oldJson, newJson, List.of());
        }
        if (path.equals(VIEW_ALARM_BANNER)) {
            return new DiffResponse(repoId, path, "HEAD", "Working tree", "json", false, false, 31, 9,
                ALARM_BANNER_OLD, ALARM_BANNER_NEW, List.of());
        }
        if (path.endsWith("thumbnail.png")) {
            return new DiffResponse(repoId, path, "HEAD", "Working tree", "text", true, false, 0, 0, null, null, List.of());
        }
        // default: Perspective view JSON (word-for-word computed by the viewer from old/new content)
        String oldView = "{\n  \"custom\": {},\n  \"params\": {},\n  \"props\": {\n    \"defaultSize\": { \"width\": 1280, \"height\": 720 }\n  },\n  \"root\": {\n    \"type\": \"ia.container.flex\",\n    \"meta\": { \"name\": \"root\" },\n    \"children\": [\n      { \"type\": \"ia.display.label\", \"props\": { \"text\": \"Plant Overview\" } }\n    ]\n  }\n}";
        String newView = "{\n  \"custom\": { \"refreshSeconds\": 5 },\n  \"params\": {},\n  \"props\": {\n    \"defaultSize\": { \"width\": 1920, \"height\": 1080 }\n  },\n  \"root\": {\n    \"type\": \"ia.container.flex\",\n    \"meta\": { \"name\": \"root\" },\n    \"children\": [\n      { \"type\": \"ia.display.label\", \"props\": { \"text\": \"Plant Overview\" } },\n      { \"type\": \"ia.display.view\", \"props\": { \"path\": \"Dashboards/KPI\" } }\n    ]\n  }\n}";
        return new DiffResponse(repoId, path, "HEAD", "Working tree", "json", false, false, 5, 2, oldView, newView, List.of());
    }

    // ------------------------------------------------------------------ actions (recorded, always OK)

    private ActionResponse act(String name) {
        calls.add(name);
        return ok(null, false);
    }

    @Override
    public ActionResponse initRepo(String repoId, boolean createGitignore, boolean initialCommit) {
        return act("repo.init:" + repoId);
    }

    @Override
    public ActionResponse stage(String repoId, List<String> paths, boolean all, boolean forceSensitive) {
        return act("stage:" + paths + ":" + all + ":" + forceSensitive);
    }

    @Override
    public ActionResponse unstage(String repoId, List<String> paths, boolean all) {
        return act("unstage:" + paths + ":" + all);
    }

    @Override
    public ActionResponse discard(String repoId, List<String> paths, boolean forceActiveDesigners) {
        return act("discard:" + paths + ":" + forceActiveDesigners);
    }

    @Override
    public ActionResponse commit(String repoId, String message, boolean amend, String authorName, String authorEmail) {
        return act("commit:" + message + ":" + amend);
    }

    @Override
    public ActionResponse createBranch(String repoId, String name, String startPoint, boolean checkout, boolean forceActiveDesigners) {
        return act("branch.create:" + name);
    }

    @Override
    public ActionResponse checkoutBranch(String repoId, String name, boolean forceActiveDesigners) {
        calls.add("branch.checkout:" + name + ":" + forceActiveDesigners);
        return ok(null, true);
    }

    @Override
    public ActionResponse deleteBranch(String repoId, String name, boolean force) {
        return act("branch.delete:" + name);
    }

    @Override
    public ActionResponse mergeBranch(String repoId, String sourceBranch, boolean noFf, boolean forceActiveDesigners) {
        if (conflictScenario) {
            calls.add("branch.merge:" + sourceBranch);
            startMergeConflict();
            return new ActionResponse(false, "Merge stopped: 2 files have conflicts", "MERGE_CONFLICT",
                CONFLICT_VIEW + "\n" + CONFLICT_SCRIPT, false, List.of(), List.of());
        }
        return act("branch.merge:" + sourceBranch);
    }

    @Override
    public ActionResponse cherryPick(String repoId, String sha, boolean forceActiveDesigners) {
        return act("commit.cherryPick:" + sha);
    }

    @Override
    public ActionResponse revertCommit(String repoId, String sha, boolean forceActiveDesigners) {
        return act("commit.revert:" + sha);
    }

    @Override
    public ActionResponse createTag(String repoId, String name, String targetSha, String message) {
        return act("tag.create:" + name);
    }

    @Override
    public ActionResponse addWorktree(String repoId, String name, String branch, String baseRef, boolean createBranch) {
        return act("worktree.add:" + name);
    }

    @Override
    public ActionResponse removeWorktree(String repoId, String path, boolean force) {
        return act("worktree.remove:" + path);
    }

    @Override
    public ActionResponse lockWorktree(String repoId, String path, String reason) {
        return act("worktree.lock:" + path);
    }

    @Override
    public ActionResponse unlockWorktree(String repoId, String path) {
        return act("worktree.unlock:" + path);
    }

    @Override
    public ActionResponse pruneWorktrees(String repoId) {
        return act("worktree.prune");
    }

    @Override
    public ActionResponse importWorktreeResource(String repoId, String worktreePath, String resourceRelativePath, boolean forceActiveDesigners) {
        calls.add("worktree.importResource:" + resourceRelativePath + ":" + forceActiveDesigners);
        if (!forceActiveDesigners) {
            return new ActionResponse(false, "Designers connected", "WARNING_DESIGNERS_CONNECTED", null, false, designers, List.of());
        }
        return ok(null, true);
    }

    @Override
    public ActionResponse pushStash(String repoId, String message, boolean includeUntracked) {
        return act("stash.push:" + message);
    }

    @Override
    public ActionResponse popStash(String repoId, int index, boolean forceActiveDesigners) {
        return act("stash.pop:" + index);
    }

    @Override
    public ActionResponse dropStash(String repoId, int index) {
        return act("stash.drop:" + index);
    }

    @Override
    public ActionResponse addRemote(String repoId, String name, String url, String username, String token) {
        return act("remote.add:" + name);
    }

    @Override
    public ActionResponse addRemote(String repoId, String name, String url, String username, String token, String sshKeyId) {
        return act("remote.add:" + name + (sshKeyId == null ? "" : ":ssh=" + sshKeyId));
    }

    @Override
    public ActionResponse removeRemote(String repoId, String name) {
        return act("remote.remove:" + name);
    }

    @Override
    public ActionResponse fetch(String repoId, String remote) {
        return act("remote.fetch:" + remote);
    }

    @Override
    public ActionResponse pull(String repoId, String remote, String branch, boolean forceActiveDesigners) {
        return act("remote.pull:" + remote);
    }

    @Override
    public ActionResponse push(String repoId, String remote, String branch, boolean setUpstream, boolean forceWithLease) {
        return act("remote.push:" + remote);
    }

    // ------------------------------------------------------------------ agent worktrees (v0.2)

    private static WorktreeResourceInfo agentResource(String key, String category, String display, String path, int files,
                                                      String comparison) {
        return new WorktreeResourceInfo(key, category, display, "PROJECT", path, files, comparison);
    }

    /** claude: READY, approved @ HEAD, 2 modified + 1 new resource, 2 commits ahead. */
    AgentWorktreeInfo claudeWorktree() {
        return new AgentWorktreeInfo(
            new WorktreeInfo("agent-claude-alarm-banner", CLAUDE_PATH, "agent/claude/alarm-banner-kpi", f3, f3.substring(0, 7),
                false, false, false, null, false, 0),
            new AgentWorktreeMeta("claude", "Alarm Banner KPI redesign", "READY", NOW - 3 * 3600, NOW - 40 * 60, "main",
                "Redesigned the alarm banner with live KPI counters; ready for review.",
                "claude-agent", "wt-claude-1", m2, NOW + 7200, f3, "maria.gonzalez", NOW - 300, m2, List.of()),
            2,
            List.of(
                agentResource("view:Dashboards/Overview", "Perspective View", "Dashboards/Overview", VIEW_OVERVIEW, 2, "MODIFIED"),
                agentResource("script:shared.alarms", "Script Library", "shared.alarms", SCRIPT_ALARMS, 2, "MODIFIED"),
                agentResource("view:Dashboards/AlarmBanner", "Perspective View", "Dashboards/AlarmBanner", VIEW_ALARM_BANNER, 2,
                    "ONLY_IN_WORKTREE")),
            false);
    }

    /** codex: WORKING, 1 modified resource, 1 commit ahead. */
    AgentWorktreeInfo codexWorktree() {
        return new AgentWorktreeInfo(
            new WorktreeInfo("agent-codex-oee-query", CODEX_PATH, "agent/codex/oee-query", h1, h1.substring(0, 7),
                false, false, false, null, false, 2),
            new AgentWorktreeMeta("codex", "OEE Named Query optimization", "WORKING", NOW - 2 * 3600, NOW - 12 * 60, "main",
                "Adding index hints; benchmarking against production_log."),
            1,
            List.of(agentResource("query:Shift/HandoverSummary", "Named Query", "Shift/HandoverSummary", QUERY_HANDOVER, 2,
                "MODIFIED")),
            false);
    }

    @Override
    public AgentManifestResponse agentManifest() {
        calls.add("agent.manifest");
        return new AgentManifestResponse("0.2.0", "/system/webdev/git-studio/api", "X-Git-Studio-Token",
            "/usr/local/bin/ignition/data/git-worktrees", List.of("gateway-data", PROJECT_REPO),
            List.of("GET /agent/manifest", "GET /agent/worktrees", "POST /agent/claim", "POST /agent/status",
                "POST /agent/commit", "POST /agent/promote"),
            "1. claim a worktree  2. edit resources inside it  3. commit  4. mark READY for human review");
    }

    boolean agentLookupFails;
    List<AgentWorktreeInfo> agentSnapshot;
    ActionResponse resolutionFailure;

    @Override
    public List<AgentWorktreeInfo> agentWorktrees(String repoId) {
        calls.add("agent.worktrees:" + repoId);
        if (agentLookupFails) throw new IllegalStateException("Worktree list unavailable");
        return agentSnapshot == null ? List.of(claudeWorktree(), codexWorktree()) : agentSnapshot;
    }

    @Override
    public AgentClaimResponse claimAgentWorktree(String repoId, String agentName, String task, String name, String branch,
                                                 String baseRef) {
        calls.add("agent.claim:" + agentName + ":" + task);
        AgentWorktreeInfo claimed = new AgentWorktreeInfo(
            new WorktreeInfo("agent-" + agentName + "-new", WORKTREES_BASE + "agent-" + agentName + "-new",
                "agent/" + agentName + "/new", m1, m1.substring(0, 7), false, false, false, null, false, 0),
            new AgentWorktreeMeta(agentName, task, "WORKING", NOW, NOW, "main", null), 0, List.of(), false);
        return new AgentClaimResponse(true, "Claimed", "OK", claimed);
    }

    @Override
    public ActionResponse setAgentWorktreeStatus(String repoId, String worktreePath, String status, String note) {
        return act("agent.status:" + worktreePath + ":" + status + ":" + note);
    }

    @Override
    public ActionResponse commitAgentWorktree(String repoId, String worktreePath, String message, String authorName,
                                              String authorEmail, boolean markReady, boolean forceSensitive) {
        return act("agent.commit:" + worktreePath + ":" + message + ":" + markReady);
    }

    @Override
    public ValidationReport validateWorktree(String repoId, String worktreePath) {
        calls.add("agent.validate:" + worktreePath);
        return new ValidationReport(true, List.of());
    }

    @Override
    public MergePreviewResult mergePreview(String repoId, String worktreePath) {
        calls.add("agent.mergePreview:" + worktreePath);
        if (conflictScenario) {
            return new MergePreviewResult(false, m2, m1, f3, List.of(CONFLICT_VIEW), List.of());
        }
        return new MergePreviewResult(true, m2, m1, f3, List.of(), List.of());
    }

    @Override
    public ActionResponse renewAgentLease(String repoId, String worktreePath) {
        return act("agent.renewLease:" + worktreePath);
    }

    @Override
    public ActionResponse approveAgentWorktree(String repoId, String worktreePath, String expectedSha) {
        return act("agent.approve:" + worktreePath + ":" + expectedSha);
    }

    @Override
    public ActionResponse promoteAgentWorktree(String repoId, String worktreePath, String mode, boolean cleanup, boolean force) {
        return promoteAgentWorktree(repoId, worktreePath, mode, null, cleanup, force);
    }

    @Override
    public ActionResponse promoteAgentWorktree(String repoId, String worktreePath, String mode, String expectedSha,
                                               boolean cleanup, boolean force) {
        calls.add("agent.promote:" + worktreePath + ":" + mode + ":" + cleanup + ":" + force);
        if (conflictScenario && force) {
            startMergeConflict();
            return new ActionResponse(false, "Merge stopped: 2 files have conflicts", "MERGE_CONFLICT",
                CONFLICT_VIEW + "\n" + CONFLICT_SCRIPT, false, List.of(), List.of());
        }
        if (!force) {
            return new ActionResponse(false, "Designers connected", "WARNING_DESIGNERS_CONNECTED", null, false, designers, List.of());
        }
        return ok(null, true);
    }

    @Override
    public ActionResponse restoreCommitFile(String repoId, String sha, String path, boolean force) {
        calls.add("commit.restoreFile:" + path + ":" + force);
        if (!force) {
            return new ActionResponse(false, "Designers connected", "WARNING_DESIGNERS_CONNECTED", null, false, designers, List.of());
        }
        return ok(null, true);
    }

    @Override
    public ActionResponse rescan(String repoId) {
        calls.add("rescan:" + repoId);
        return ok(null, true);
    }

    // ------------------------------------------------------------------ v0.3: conflicts, SSH, semantic diff, PR links

    @Override
    public ConflictListResponse conflicts(String repoId) {
        calls.add("conflicts.list:" + repoId);
        return new ConflictListResponse(repoId, merging, List.copyOf(openConflicts));
    }

    @Override
    public ActionResponse resolveConflict(String repoId, String path, String strategy, String content) {
        calls.add("conflicts.resolve:" + path + ":" + strategy + (content == null ? "" : ":content"));
        if (resolutionFailure != null) return resolutionFailure;
        openConflicts.removeIf(c -> c.path().equals(path));
        return ok(null, false);
    }

    @Override
    public ActionResponse completeMerge(String repoId, String message, boolean force) {
        calls.add("conflicts.complete:" + force);
        if (!force) {
            return new ActionResponse(false, "Designers connected", "WARNING_DESIGNERS_CONNECTED", null, false, designers, List.of());
        }
        merging = false;
        return ok(null, true);
    }

    @Override
    public ActionResponse abortMerge(String repoId, boolean force) {
        calls.add("conflicts.abort:" + force);
        merging = false;
        openConflicts.clear();
        return ok(null, true);
    }

    @Override
    public List<SshKeyInfo> sshKeys() {
        calls.add("ssh.list");
        return List.copyOf(sshKeys);
    }

    @Override
    public SshKeyInfo generateSshKey(String label, String passphrase) {
        calls.add("ssh.generate:" + label);
        SshKeyInfo key = new SshKeyInfo("key-" + label.toLowerCase().replaceAll("[^a-z0-9]+", "-"), label, "ssh-ed25519",
            "SHA256:nW4cYt2LpB7vXkQe0RzUa9HmJf3DsGi6oTyN1bVlC8E",
            "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIJm5Qe8TnWx2Lr0YkVb4HcZs7DfUa1PgOi3NyB6vXtRe generated@git-studio",
            passphrase != null && !passphrase.isEmpty(), NOW);
        sshKeys.add(key);
        return key;
    }

    @Override
    public SshKeyInfo importSshKey(String label, String privateKey, String passphrase) {
        calls.add("ssh.import:" + label);
        SshKeyInfo key = new SshKeyInfo("key-" + label.toLowerCase().replaceAll("[^a-z0-9]+", "-"), label, "ssh-ed25519",
            "SHA256:Hy6oPd3WqLz0NbXv8TeKr2CuJa5GfMs1iYtQ9nVlB4E",
            "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKd7Lp2TyHw9Xq4NcZb1RvUe8FsOa3JgMi6VnY0tBrQx imported@laptop",
            passphrase != null && !passphrase.isEmpty(), NOW);
        sshKeys.add(key);
        return key;
    }

    @Override
    public ActionResponse deleteSshKey(String id) {
        calls.add("ssh.delete:" + id);
        sshKeys.removeIf(k -> k.id().equals(id));
        return ok(null, false);
    }

    @Override
    public List<KnownHostEntry> listKnownHosts() {
        calls.add("ssh.knownHosts.list");
        return List.copyOf(knownHosts);
    }

    @Override
    public ActionResponse addKnownHost(String host, String keyType, String keyBase64) {
        calls.add("ssh.knownHosts.add:" + host + ":" + keyType);
        knownHosts.removeIf(h -> h.host().equals(host));
        knownHosts.add(new KnownHostEntry(host, keyType, "SHA256:mockFingerprint"));
        return ok(null, false);
    }

    @Override
    public ActionResponse removeKnownHost(String host) {
        calls.add("ssh.knownHosts.remove:" + host);
        knownHosts.removeIf(h -> h.host().equals(host));
        return ok(null, false);
    }

    @Override
    public SemanticDiffResponse semanticDiff(String repoId, String path, boolean staged, String commitSha, String worktreePath) {
        calls.add("diff.semantic:" + path);
        DiffResponse d = baseDiff(repoId, path, staged, commitSha, worktreePath);
        if (d.oldContent() == null || d.newContent() == null) {
            return new SemanticDiffResponse(path, "Text", false, "No semantic view for this file", List.of());
        }
        return SemanticIgnitionDiff.diff(path, d.oldContent(), d.newContent());
    }

    @Override
    public PrLinkInfo prLink(String repoId, String branch, String baseBranch, String remote) {
        calls.add("pr.link:" + branch + ":" + remote);
        return new PrLinkInfo(true, "gitlab", remote == null ? "origin" : remote, branch, baseBranch == null ? "main" : baseBranch,
            "https://gitlab.plant.example.com/ignition/demo/-/merge_requests/new?merge_request%5Bsource_branch%5D="
                + branch.replace("/", "%2F") + "&merge_request%5Btarget_branch%5D=main", null);
    }

    // ------------------------------------------------------------------ v0.5: visual Perspective previews

    private static final String PREVIEW_DESKTOP_ID = "a1b2c3d4e5f60718";
    private static final String PREVIEW_MOBILE_ID = "b2c3d4e5f6071829";
    private static final Map<String, String> SAMPLE_PREVIEW_PNGS = buildSamplePreviewPngs();
    private volatile boolean visualPreviewsEnabled = true;
    private volatile boolean visualPreviewStale = false;
    private final List<String> deletedPreviews = new CopyOnWriteArrayList<>();

    void setVisualPreviewsEnabled(boolean enabled) {
        this.visualPreviewsEnabled = enabled;
    }

    void setVisualPreviewStale(boolean stale) {
        this.visualPreviewStale = stale;
    }

    @Override
    public VisualPreviewResponse listVisualPreviews(String repoId, String worktreePath, String resourcePath) {
        calls.add("agent.listPreviews:" + (resourcePath == null ? "*" : resourcePath));
        if (!visualPreviewsEnabled) {
            return new VisualPreviewResponse(repoId, worktreePath, f3, List.of());
        }
        String norm = resourcePath == null ? "" : resourcePath.replace('\\', '/');
        if (!norm.isEmpty() && !norm.endsWith("/view.json")) {
            return new VisualPreviewResponse(repoId, worktreePath, f3, List.of());
        }
        String effectiveRes = norm.isEmpty()
            ? "com.inductiveautomation.perspective/views/Dashboards/AlarmBanner/view.json"
            : norm;
        String viewPath = effectiveRes.contains("views/")
            ? effectiveRes.substring(effectiveRes.indexOf("views/") + "views/".length()).replaceAll("/view\\.json$", "")
            : "Dashboards/AlarmBanner";

        List<VisualPreviewCapture> list = new ArrayList<>();
        if (!deletedPreviews.contains(PREVIEW_DESKTOP_ID)) {
            list.add(new VisualPreviewCapture(
                PREVIEW_DESKTOP_ID,
                viewPath,
                effectiveRes,
                "desktop",
                visualPreviewStale ? m2 : f3,
                m2,
                visualPreviewStale,
                "playwright-chromium",
                NOW - 180,
                "claude-agent",
                true, true, true,
                new VisualPreviewMetrics(960, 540, 0, 0, 0, 0.0, 412),
                new VisualPreviewMetrics(960, 540, 0, 0, 0, 14.2, 386),
                List.of(),
                "Alarm banner KPI cards and Acknowledge all action"));
        }
        if (!deletedPreviews.contains(PREVIEW_MOBILE_ID)) {
            list.add(new VisualPreviewCapture(
                PREVIEW_MOBILE_ID,
                viewPath,
                effectiveRes,
                "mobile",
                visualPreviewStale ? m2 : f3,
                m2,
                visualPreviewStale,
                "playwright-chromium",
                NOW - 175,
                "claude-agent",
                true, true, true,
                new VisualPreviewMetrics(390, 680, 0, 1, 0, 0.0, 344),
                new VisualPreviewMetrics(390, 680, 0, 1, 12, 18.6, 331),
                List.of(),
                "Mobile reflow preview"));
        }
        return new VisualPreviewResponse(repoId, worktreePath, f3, list);
    }

    @Override
    public VisualPreviewImageData getVisualPreviewImage(String repoId, String worktreePath, String captureId, String kind) {
        calls.add("agent.previewImage:" + captureId + ":" + kind);
        String key = captureId + ":" + kind;
        String base64 = SAMPLE_PREVIEW_PNGS.getOrDefault(key, SAMPLE_PREVIEW_PNGS.get(PREVIEW_DESKTOP_ID + ":" + kind));
        return new VisualPreviewImageData(captureId, kind, "image/png", base64);
    }

    @Override
    public ActionResponse deleteVisualPreview(String repoId, String worktreePath, String captureId, String expectedHeadSha) {
        calls.add("agent.deletePreview:" + (captureId == null ? "all" : captureId));
        if (captureId == null || captureId.isBlank()) {
            deletedPreviews.add(PREVIEW_DESKTOP_ID);
            deletedPreviews.add(PREVIEW_MOBILE_ID);
        } else {
            deletedPreviews.add(captureId);
        }
        return ok(captureId, false);
    }

    private static Map<String, String> buildSamplePreviewPngs() {
        Map<String, String> map = new LinkedHashMap<>();
        BufferedImage desktopBefore = renderAlarmMock(960, 540, false, false);
        BufferedImage desktopAfter = renderAlarmMock(960, 540, true, false);
        BufferedImage desktopDiff = computePixelDiffImage(desktopBefore, desktopAfter);
        map.put(PREVIEW_DESKTOP_ID + ":before", encodePng(desktopBefore));
        map.put(PREVIEW_DESKTOP_ID + ":after", encodePng(desktopAfter));
        map.put(PREVIEW_DESKTOP_ID + ":diff", encodePng(desktopDiff));

        BufferedImage mobileBefore = renderAlarmMock(390, 680, false, true);
        BufferedImage mobileAfter = renderAlarmMock(390, 680, true, true);
        BufferedImage mobileDiff = computePixelDiffImage(mobileBefore, mobileAfter);
        map.put(PREVIEW_MOBILE_ID + ":before", encodePng(mobileBefore));
        map.put(PREVIEW_MOBILE_ID + ":after", encodePng(mobileAfter));
        map.put(PREVIEW_MOBILE_ID + ":diff", encodePng(mobileDiff));
        return map;
    }

    private static BufferedImage renderAlarmMock(int w, int h, boolean after, boolean mobile) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        // background
        g.setColor(new Color(0x161B1E));
        g.fillRect(0, 0, w, h);

        // top Ignition bar
        g.setColor(new Color(0x21272A));
        g.fillRect(0, 0, w, 46);
        g.setColor(new Color(0x323A3E));
        g.fillRect(0, 45, w, 1);
        g.setColor(new Color(0xE9ECEE));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        g.drawString(after ? "Critical Alarms" : "Active Alarms", 18, 29);

        if (after) {
            // subtle live dot + Acknowledge all CTA
            g.setColor(new Color(0x308CDA));
            g.fill(new RoundRectangle2D.Float(w - 152, 10, 134, 26, 6, 6));
            g.setColor(new Color(0xFFFFFF));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
            g.drawString("Acknowledge all", w - 134, 27);
        }

        // KPI banner row
        int pad = 18;
        int cols = mobile ? 1 : 3;
        int cardGap = 14;
        int cardW = (w - pad * 2 - cardGap * (cols - 1)) / cols;
        int cardH = after ? 96 : 84;
        String[] titles = {"Critical unacked", "Active warnings", "Mean ack time"};
        String[] values = after ? new String[] {"3", "11", "1m 42s"} : new String[] {"0", "11", "2m 18s"};
        Color[] accents = {
            after ? new Color(0xFF8986) : new Color(0xA7B0B5),
            new Color(0xE9BD71),
            new Color(0x72CA96)
        };
        int y = 68;
        for (int i = 0; i < (mobile ? 2 : 3); i++) {
            int cx = mobile ? pad : pad + i * (cardW + cardGap);
            int cy = mobile ? y + i * (cardH + 12) : y;
            g.setColor(after && i == 0 ? new Color(0x3B2326) : new Color(0x2B3135));
            g.fill(new RoundRectangle2D.Float(cx, cy, cardW, cardH, 8, 8));
            g.setColor(after && i == 0 ? new Color(0xFF8986) : new Color(0x41494D));
            g.setStroke(new BasicStroke(1f));
            g.draw(new RoundRectangle2D.Float(cx, cy, cardW, cardH, 8, 8));

            g.setColor(new Color(0xA7B0B5));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.drawString(titles[i], cx + 16, cy + 28);

            g.setColor(accents[i]);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, after ? 30 : 24));
            g.drawString(values[i], cx + 16, cy + (after ? 68 : 60));

            if (after && i == 0) {
                g.setColor(new Color(0xA2D3FF));
                g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
                g.drawString("tag: CriticalCount", cx + cardW - 122, cy + 27);
            }
        }

        // Alarm table skeleton
        int ty = mobile ? y + 2 * (cardH + 12) + 20 : y + cardH + 24;
        int th = h - ty - 24;
        g.setColor(new Color(0x21272A));
        g.fill(new RoundRectangle2D.Float(pad, ty, w - pad * 2, th, 8, 8));
        g.setColor(new Color(0x323A3E));
        g.draw(new RoundRectangle2D.Float(pad, ty, w - pad * 2, th, 8, 8));

        int rowY = ty + 36;
        g.setColor(new Color(0xA7B0B5));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        g.drawString("Source", pad + 16, ty + 23);
        if (!mobile) {
            g.drawString("State", pad + 320, ty + 23);
            g.drawString("Priority", pad + 490, ty + 23);
            g.drawString("Timestamp", pad + 640, ty + 23);
        }
        g.setColor(new Color(0x323A3E));
        g.fillRect(pad, rowY - 4, w - pad * 2, 1);

        String[] sources = {
            "Line 2 / Boiler / OverTemp",
            "Line 1 / Pump 4 / LowPressure",
            "Utility / Chiller / FlowWarn",
            "Packaging / Conveyor / JamClear",
            "Tank Farm / Level 3 / HighWarn"
        };
        for (int r = 0; r < sources.length && rowY + 34 < ty + th; r++) {
            if (after && r == 0) {
                g.setColor(new Color(0x3B2326));
                g.fillRect(pad + 1, rowY, w - pad * 2 - 2, 34);
            }
            g.setColor(new Color(0xE9ECEE));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.drawString(sources[r], pad + 16, rowY + 21);
            if (!mobile) {
                g.setColor(r < 2 ? new Color(0xFF8986) : new Color(0xE9BD71));
                g.drawString(r < 2 ? "Active, Unacked" : "Active, Acked", pad + 320, rowY + 21);
                g.setColor(new Color(0xA7B0B5));
                g.drawString(r < 2 ? "Critical" : "Medium", pad + 490, rowY + 21);
                g.drawString("09:42:1" + r, pad + 640, rowY + 21);
            }
            rowY += 40;
        }
        g.dispose();
        return img;
    }

    private static BufferedImage computePixelDiffImage(BufferedImage before, BufferedImage after) {
        int w = before.getWidth();
        int h = before.getHeight();
        BufferedImage diff = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = before.getRGB(x, y);
                int b = after.getRGB(x, y);
                if (a == b) {
                    int r = ((b >> 16) & 0xFF) / 3;
                    int gr = ((b >> 8) & 0xFF) / 3;
                    int bl = (b & 0xFF) / 3;
                    diff.setRGB(x, y, (0xFF << 24) | (r << 16) | (gr << 8) | bl);
                } else {
                    diff.setRGB(x, y, 0xFFFF5A6E);
                }
            }
        }
        return diff;
    }

    private static String encodePng(BufferedImage img) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to encode mock PNG preview", ex);
        }
    }
}
