package io.rungsmith.ignition.gitstudio.designer;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphRow;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader;
import io.rungsmith.ignition.gitstudio.designer.ui.DiffViewerPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitDialogs;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStatusBarWidget;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStudioWorkspacePanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitThemePalette;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Renders the Git Studio v0.2 workbench offscreen at 1440x900 (3-pane layout, agent review, changes, status bar pill)
 * and verifies the populated UI state and the Designer reload / quick switcher behaviour.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DesignerUiSnapshotTest {
    private static final int WIDTH = 1440;
    private static final int HEIGHT = 900;
    private static final Path OUTPUT = Path.of(System.getProperty("user.dir"), "build", "ui-snapshots");

    private MockGitStudioClient client;
    private GitStudioWorkspacePanel workspace;
    private final AtomicInteger reloads = new AtomicInteger();
    private final AtomicInteger unsaved = new AtomicInteger();

    @BeforeAll
    void setUpAll() {
        System.setProperty("java.awt.headless", "true");
        AsyncRunner.setSynchronousForTests(true);
    }

    @AfterAll
    void tearDownAll() {
        AsyncRunner.setSynchronousForTests(false);
    }

    @BeforeEach
    void setUp() {
        GitThemePalette.setOverrideMode(GitThemePalette.ThemeMode.LIGHT);
        GitDialogs.setPresenterForTests((parent, title, body, okText, danger, noticeOnly) -> true);
        reloads.set(0);
        unsaved.set(0);
        client = new MockGitStudioClient();
        workspace = new GitStudioWorkspacePanel(client, () -> "Demo",
            DesignerProjectReloader.of(unsaved::get, reloads::incrementAndGet));
        workspace.refreshAll();
    }

    @AfterEach
    void tearDown() {
        workspace.dispose();
        GitDialogs.setPresenterForTests(null);
        GitThemePalette.setOverrideMode(GitThemePalette.ThemeMode.AUTO);
    }

    // ------------------------------------------------------------------ populated state

    @Test
    void autoSelectsCurrentProjectAndLoadsTheThreePanes() {
        assertEquals(MockGitStudioClient.PROJECT_REPO, workspace.getSelectedRepoId());
        assertFalse(workspace.isOnboardingVisible());
        assertEquals(GitStudioWorkspacePanel.VIEW_GRAPH, workspace.getCurrentView());

        // center: commit graph with 3+ lanes, a merge commit, HEAD and every ref pill type
        var graph = workspace.getGraphPanel().getGraph();
        assertNotNull(graph);
        assertTrue(graph.maxLanes() >= 3, "expected at least 3 parallel lanes but was " + graph.maxLanes());
        assertEquals(10, workspace.getGraphPanel().rowCount());
        assertTrue(graph.rows().stream().anyMatch(GraphRow::mergeCommit));
        Map<String, Boolean> badgeTypes = new LinkedHashMap<>();
        graph.rows().forEach(r -> r.commit().refs().forEach(b -> badgeTypes.put(b.type() + (b.locked() ? ":locked" : ""), true)));
        for (String type : new String[] {"HEAD", "LOCAL_BRANCH", "REMOTE_BRANCH", "TAG", "WORKTREE", "WORKTREE:locked"}) {
            assertTrue(badgeTypes.containsKey(type), "missing ref badge " + type + " in " + badgeTypes.keySet());
        }
        assertNotNull(workspace.getGraphPanel().getSelectedSha(), "HEAD commit is auto-selected");

        // left sidebar: working tree, agents, local branches
        var sidebar = workspace.getSidebar();
        assertEquals("7 changed", sidebar.workingTreeText());
        assertEquals(2, sidebar.agentCount());
        assertEquals(5, sidebar.branchCount(), "local branches only");
        assertEquals("claude", workspace.getAgentWorktrees().get(0).meta().agentName());
        assertEquals("READY", workspace.getAgentWorktrees().get(0).meta().status());
        assertEquals("WORKING", workspace.getAgentWorktrees().get(1).meta().status());
        assertEquals("agent.worktrees:" + MockGitStudioClient.PROJECT_REPO,
            client.calls().stream().filter(c -> c.startsWith("agent.worktrees")).findFirst().orElse(null));

        // changes view data is loaded behind the scenes
        assertEquals(2, countFiles(workspace.getChangesPanel().getStagedTree()));
        assertTrue(countFiles(workspace.getChangesPanel().getUnstagedTree()) >= 5);
        assertTrue(workspace.getChangesPanel().getSensitiveBanner().isVisible());
    }

    @Test
    void uninitializedRepositoryShowsOnboarding() {
        workspace.selectRepo(MockGitStudioClient.LEGACY_REPO);
        assertTrue(workspace.isOnboardingVisible());
        assertTrue(workspace.getOnboardingPanel().getInitButton().isEnabled());
        workspace.getOnboardingPanel().initialize();
        assertTrue(client.calls().contains("repo.init:" + MockGitStudioClient.LEGACY_REPO));
        assertEquals(null, workspace.getStatusBarWidget().getState().branch(),
            "status bar pill is empty without a Git repository");
    }

    @Test
    void showViewSwitchesTheCenterAreaAndKeepsLegacyTabSelection() {
        workspace.showView(GitStudioWorkspacePanel.VIEW_CHANGES);
        assertEquals("changes", workspace.getCurrentView());
        assertEquals(GitStudioWorkspacePanel.TAB_CHANGES, workspace.getSelectedTab());
        workspace.showView("worktree-review");
        assertEquals("worktree-review", workspace.getCurrentView());
        workspace.selectTab(GitStudioWorkspacePanel.TAB_GRAPH);
        assertEquals("graph", workspace.getCurrentView());
        workspace.selectTab(GitStudioWorkspacePanel.TAB_REVIEW);
        assertEquals("worktree-review", workspace.getCurrentView(), "falls back to the first agent worktree");
        assertEquals("Alarm Banner KPI redesign", workspace.getReviewPanel().getTitleText());
        workspace.showView("nonsense");
        assertEquals("graph", workspace.getCurrentView());
    }

    // ------------------------------------------------------------------ agent review

    @Test
    void clickingAnAgentOpensTheReviewWithLiveDiff() {
        workspace.getSidebar().activateAgent(0);
        assertEquals("worktree-review", workspace.getCurrentView());
        var review = workspace.getReviewPanel();
        assertEquals("Alarm Banner KPI redesign", review.getTitleText());
        assertEquals(3, review.getResourceTable().getRowCount());
        assertNotNull(review.selectedResource());
        assertTrue(review.getDiffViewer().highlightedRowCount() > 0, "Diff vs Live is rendered");
        assertTrue(review.getApplyButton().isEnabled());
        assertFalse(review.getImportButton().isEnabled(), "legacy import disabled by default in v0.4.1");
        assertFalse(review.getSwitchButton().isEnabled(), "legacy switch disabled by default in v0.4.1");
        assertEquals("Lock", review.getLockButton().getText());
        assertTrue(client.calls().stream().anyMatch(c -> c.endsWith("@worktree") && c.startsWith("diff:")));
    }

    @Test
    void diffLabelsShortenFullCommitIds() {
        String full = "a3f2c9d1b7e84f60a1c2d3e4f5061728394a5b6c";
        assertEquals("Live @ a3f2c9d", DiffViewerPanel.shortenShas("Live @ " + full));
        assertEquals("a3f2c9d^", DiffViewerPanel.shortenShas(full + "^"));
        assertEquals("HEAD", DiffViewerPanel.shortenShas("HEAD"));
        assertEquals(null, DiffViewerPanel.shortenShas(null));
    }

    @Test
    void promoteIssuesTheGatewayActionsAndReloadsTheCleanDesignerProject() {
        workspace.getSidebar().activateAgent(0);
        String claude = MockGitStudioClient.CLAUDE_PATH;

        workspace.getReviewPanel().applyAndMerge();
        assertTrue(client.calls().contains("agent.promote:" + claude + ":merge:false:false"), client.calls().toString());
        assertTrue(client.calls().contains("agent.promote:" + claude + ":merge:false:true"),
            "re-issued with force after the Designers-connected confirmation");
        assertEquals(1, reloads.get(), "clean Designer project reloads right after the promote");
        assertFalse(workspace.getReloadBanner().isVisible());
        assertTrue(workspace.getRescanPill().isVisible());

        // Legacy import & switch modes are disabled by default in v0.4.1
        int beforeLegacy = client.calls().size();
        workspace.getReviewPanel().importResources();
        workspace.getReviewPanel().switchDesigner();
        assertEquals(beforeLegacy, client.calls().size(), "legacy modes must not call promote");
        assertEquals(1, reloads.get());
    }

    @Test
    void unsavedDesignerEditsShowTheReloadBannerUntilTheUserReloads() {
        unsaved.set(2);
        workspace.getSidebar().activateBranch(indexOfBranch("feature/perspective-dashboard"));
        assertTrue(client.calls().contains("branch.checkout:feature/perspective-dashboard:false"), client.calls().toString());
        assertEquals(0, reloads.get(), "must not discard unsaved edits");
        assertTrue(workspace.getReloadBanner().isVisible());
        assertTrue(workspace.getReloadBanner().getText().contains("Unsaved local changes"));
        assertEquals(2, workspace.getLastReload().unsavedCount());

        unsaved.set(0);
        workspace.getReloadProjectButton().doClick();
        assertEquals(1, reloads.get());
        assertFalse(workspace.getReloadBanner().isVisible());
        assertTrue(workspace.getLastReload().reloaded());
    }

    @Test
    void agentReviewActionsUseTheAgentRpcActions() {
        workspace.getSidebar().activateAgent(1);   // codex, WORKING
        var review = workspace.getReviewPanel();
        assertEquals("OEE Named Query optimization", review.getTitleText());
        review.getNoteField().setText("Index hints verified");
        review.saveNote();
        assertTrue(client.calls().contains("agent.status:" + MockGitStudioClient.CODEX_PATH + ":WORKING:Index hints verified"));
        review.commit(true);
        assertTrue(client.calls().contains("agent.commit:" + MockGitStudioClient.CODEX_PATH + ":Index hints verified:true"));
        review.toggleLock();
        assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("worktree.lock:" + MockGitStudioClient.CODEX_PATH)));
        review.remove();
        assertTrue(client.calls().contains("worktree.remove:" + MockGitStudioClient.CODEX_PATH));
        assertEquals("graph", workspace.getCurrentView(), "removing the worktree leaves the review");
    }

    @Test
    void claimingAnAgentWorktreeOpensItsReview() {
        workspace.claimAgent("gemini", "Tag provider cleanup");
        assertTrue(client.calls().contains("agent.claim:gemini:Tag provider cleanup"));
        assertEquals("worktree-review", workspace.getCurrentView());
        assertEquals("Tag provider cleanup", workspace.getReviewPanel().getTitleText());
    }

    // ------------------------------------------------------------------ sidebar actions

    @Test
    void sidebarQuickCommitStagesEverythingAndCommits() {
        var sidebar = workspace.getSidebar();
        assertFalse(sidebar.getCommitButton().isEnabled(), "needs a message");
        sidebar.getCommitField().setText("Tune alarm banner");
        assertTrue(sidebar.getCommitButton().isEnabled());
        sidebar.getCommitButton().doClick();
        assertTrue(client.calls().contains("stage:[]:true:false"), client.calls().toString());
        assertTrue(client.calls().contains("commit:Tune alarm banner:false"));
        assertEquals("", sidebar.getCommitField().getText());
    }

    @Test
    void branchSwitchChecksOutRescansAndReloadsTheProject() {
        int idx = indexOfBranch("hotfix/oee-query");
        workspace.getSidebar().activateBranch(idx);
        assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("branch.checkout:hotfix/oee-query")));
        assertTrue(workspace.getRescanPill().isVisible(), "Gateway rescan confirmation");
        assertEquals(1, reloads.get());
        // the current branch has no switch action
        int before = client.calls().size();
        workspace.getSidebar().activateBranch(indexOfBranch("main"));
        assertEquals(before, client.calls().size());
    }

    @Test
    void restoreFileFromACommitUsesRestoreFileAndReloads() {
        var graphPanel = workspace.getGraphPanel();
        graphPanel.selectCommit(client.f3);
        assertTrue(graphPanel.selectFile(MockGitStudioClient.SCRIPT_ALARMS));
        assertTrue(graphPanel.getRestoreButton().isEnabled());
        graphPanel.restoreSelectedFile();
        assertTrue(client.calls().contains("commit.restoreFile:" + MockGitStudioClient.SCRIPT_ALARMS + ":false"));
        assertTrue(client.calls().contains("commit.restoreFile:" + MockGitStudioClient.SCRIPT_ALARMS + ":true"));
        assertEquals(1, reloads.get());
    }

    @Test
    void syncDialogHostsRemotesStashesAndDesigners() {
        JPanel content = workspace.buildSyncContent();
        assertNotNull(content);
        assertEquals(2, workspace.getRemotesPanel().remoteCount());
        assertEquals(2, workspace.getRemotesPanel().sessionCount());
        assertEquals(2, workspace.getStashesPanel().stashCount());
        assertEquals(4, workspace.getWorktreesPanel().getWorktreeTable().getRowCount());
    }

    // ------------------------------------------------------------------ status bar widget

    @Test
    void statusBarPillShowsBranchChangesAndReadyAgents() {
        GitStatusBarWidget widget = workspace.getStatusBarWidget();
        assertEquals("main \u21911 \u00b7 7 changed \u00b7 1 agent ready", widget.getDisplayText());

        widget.update(new GitStatusBarWidget.State("main", false, 0, 0, 0, widget.getState().branches(), java.util.List.of()));
        assertEquals("main \u00b7 clean", widget.getDisplayText());
        workspace.refreshAll();
    }

    @Test
    void quickSwitcherListsBranchesAgentsAndActions() {
        GitStatusBarWidget widget = workspace.getStatusBarWidget();
        JPopupMenu menu = widget.buildPopup();
        for (String title : java.util.List.of("Switch branch", "Agent worktrees")) {
            assertTrue(V03TestSupport.all(menu, JMenuItem.class).stream()
                .anyMatch(entry -> !entry.isEnabled() && title.equals(entry.getText())));
        }
        JMenuItem main = item(menu, "branch:main");
        assertFalse(main.isEnabled(), "current branch");
        JMenuItem hotfix = item(menu, "branch:hotfix/oee-query");
        assertTrue(hotfix.isEnabled());
        JMenuItem claude = item(menu, "agent:claude");
        assertTrue(claude.getText().contains("Alarm Banner KPI redesign") && claude.getText().contains("Ready"));
        assertTrue(item(menu, "agent:codex").getText().contains("Working"));
        assertNotNull(item(menu, "quickCommit"));
        assertNotNull(item(menu, "openStudio"));

        // 1-click switch -> checkout + rescan + reload
        hotfix.doClick();
        assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("branch.checkout:hotfix/oee-query")));
        assertEquals(1, reloads.get());

        // agent item opens Git Studio straight on that worktree's review
        AtomicInteger opened = new AtomicInteger();
        workspace.setOpenStudioAction(opened::incrementAndGet);
        item(widget.buildPopup(), "agent:claude").doClick();
        assertEquals(1, opened.get());
        assertEquals("worktree-review", workspace.getCurrentView());
        assertEquals("Alarm Banner KPI redesign", workspace.getReviewPanel().getTitleText());

        item(widget.buildPopup(), "openStudio").doClick();
        assertEquals(2, opened.get());
    }

    // ------------------------------------------------------------------ snapshots

    @Test
    void renderV2Snapshots() throws Exception {
        workspace.getGraphPanel().selectCommit(client.f3);
        workspace.getGraphPanel().selectFile(MockGitStudioClient.SCRIPT_ALARMS);
        workspace.getChangesPanel().selectUnstagedFile(MockGitStudioClient.VIEW_OVERVIEW);
        workspace.triggerRescan();
        assertTrue(workspace.getRescanPill().isVisible(), "Gateway 8.3 Rescanned indicator");
        assertTrue(workspace.getGraphPanel().getDiffViewer().highlightedRowCount() > 0);
        assertTrue(workspace.getChangesPanel().getDiffViewer().highlightedRowCount() > 0);

        BufferedImage dark = null;
        BufferedImage light = null;

        workspace.setThemeMode(GitThemePalette.ThemeMode.LIGHT);
        workspace.showView("graph");
        light = snapshot("v2-workbench-light.png");

        workspace.setThemeMode(GitThemePalette.ThemeMode.DARK);
        assertTrue(GitThemePalette.isDark());
        workspace.showView("graph");
        dark = snapshot("v2-workbench-dark.png");

        workspace.getSidebar().activateAgent(0);
        assertTrue(workspace.getReviewPanel().getDiffViewer().highlightedRowCount() > 0);
        snapshot("v2-agent-review-dark.png");

        // v0.5 visual Perspective diff snapshot (1600x900)
        assertTrue(workspace.getReviewPanel().selectResource("Dashboards/AlarmBanner"));
        workspace.getReviewPanel().getDiffViewer().setMode(DiffViewerPanel.Mode.VISUAL);
        BufferedImage v5 = OffscreenRender.render(workspace, 1600, 900);
        Path v5File = OffscreenRender.save(v5, OUTPUT, "v5-visual-diff-dark.png");
        assertTrue(Files.size(v5File) > 5_000, "v5-visual-diff-dark.png should not be tiny");
        assertEquals(1600, v5.getWidth());
        assertEquals(900, v5.getHeight());
        assertTrue(OffscreenRender.distinctColors(v5) > 60, "v5 visual diff must have rich content");

        workspace.showView("changes");
        workspace.getChangesPanel().selectUnstagedFile(MockGitStudioClient.VIEW_OVERVIEW);
        snapshot("v2-changes-dark.png");

        // compact status bar crop (2x density)
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(GitThemePalette.current().bg());
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        row.setOpaque(false);
        row.add(workspace.getStatusBarWidget());
        bar.add(row, BorderLayout.CENTER);
        workspace.getStatusBarWidget().setSize(workspace.getStatusBarWidget().getPreferredSize());
        BufferedImage pill = OffscreenRender.renderScaled(bar, 360, 34, 2.0);
        Path file = OffscreenRender.save(pill, OUTPUT, "v2-statusbar-dark.png");
        assertTrue(Files.size(file) > 1_000, "status bar crop must not be empty");
        assertTrue(OffscreenRender.distinctColors(pill) > 12, "status bar pill content");

        assertTrue(OffscreenRender.averageLuminance(light) - OffscreenRender.averageLuminance(dark) > 60,
            "light workbench must be clearly brighter than dark");
    }

    private BufferedImage snapshot(String name) throws Exception {
        BufferedImage image = OffscreenRender.render(workspace, WIDTH, HEIGHT);
        Path file = OffscreenRender.save(image, OUTPUT, name);
        assertTrue(Files.size(file) > 5_000, name + " should not be tiny");
        assertEquals(WIDTH, image.getWidth());
        assertEquals(HEIGHT, image.getHeight());
        assertTrue(OffscreenRender.distinctColors(image) > 60, name + " must have non-uniform content");
        return image;
    }

    @Test
    void themeSwitchingDoesNotInstallALookAndFeel() {
        var before = javax.swing.UIManager.getLookAndFeel();
        workspace.setThemeMode(GitThemePalette.ThemeMode.DARK);
        workspace.setThemeMode(GitThemePalette.ThemeMode.LIGHT);
        assertEquals(before, javax.swing.UIManager.getLookAndFeel());
    }

    // ------------------------------------------------------------------ helpers

    private int indexOfBranch(String name) {
        var list = workspace.getSidebar().getBranchList();
        for (int i = 0; i < list.getModel().getSize(); i++) {
            if (list.getModel().getElementAt(i).name().equals(name)) {
                return i;
            }
        }
        throw new AssertionError("branch not in sidebar: " + name);
    }

    private static JMenuItem item(JPopupMenu menu, String name) {
        for (Component c : menu.getComponents()) {
            if (c instanceof JMenuItem mi && name.equals(mi.getName())) {
                return mi;
            }
        }
        throw new AssertionError("menu item not found: " + name);
    }

    private static int countFiles(javax.swing.JTree tree) {
        return io.rungsmith.ignition.gitstudio.designer.ui.FileTree.countFiles(tree);
    }
}
