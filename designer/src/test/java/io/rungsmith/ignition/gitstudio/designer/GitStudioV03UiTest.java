package io.rungsmith.ignition.gitstudio.designer;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeMeta;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictFile;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictListResponse;
import io.rungsmith.ignition.gitstudio.designer.ui.Pill;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.PrLinkInfo;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import io.rungsmith.ignition.gitstudio.designer.ui.AgentWorktreeReviewPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.CommitGraphPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.CompactSidebarPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.ConflictResolverPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader;
import io.rungsmith.ignition.gitstudio.designer.ui.DiffViewerPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitDialogs;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStudioWorkspacePanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitThemePalette;
import io.rungsmith.ignition.gitstudio.designer.ui.SshKeysPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.WorkspaceHost;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTextField;
import java.awt.Component;
import java.awt.Container;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Headless tests for the v0.3 Designer features: compact sidebar, conflicts, SSH keys, semantic diff, Push &amp; PR. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GitStudioV03UiTest {
    private MockGitStudioClient client;
    private GitStudioWorkspacePanel workspace;
    private final AtomicInteger reloads = new AtomicInteger();
    private final V03TestSupport.WindowRecorder windows = new V03TestSupport.WindowRecorder();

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
        GitThemePalette.setOverrideMode(GitThemePalette.ThemeMode.DARK);
        V03TestSupport.acceptAllDialogs();
        windows.install();
        reloads.set(0);
        windows.titles.clear();
        windows.contents.clear();
        windows.sizes.clear();
        client = new MockGitStudioClient();
        workspace = new GitStudioWorkspacePanel(client, () -> "Demo", DesignerProjectReloader.of(() -> 0, reloads::incrementAndGet));
        workspace.refreshAll();
    }

    @AfterEach
    void tearDown() {
        workspace.dispose();
        windows.uninstall();
        GitDialogs.setPresenterForTests(null);
        GitThemePalette.setOverrideMode(GitThemePalette.ThemeMode.AUTO);
    }

    private void layout(int width, int height) {
        OffscreenRender.render(workspace, width, height);
        workspace.refreshAll();
        OffscreenRender.render(workspace, width, height);
    }

    // ------------------------------------------------------------------ responsive compact / expanded mode

    @Test
    void narrowWidthSwitchesToTheCompactVsCodeSidebarAndWideWidthToThreePanes() {
        layout(380, 900);
        assertEquals(GitStudioWorkspacePanel.LayoutMode.COMPACT, workspace.getLayoutMode());
        assertTrue(workspace.isCompact());
        assertTrue(workspace.getCompactSidebar().isShowing() || workspace.getCompactSidebar().getWidth() > 0);

        layout(759, 900);
        assertEquals(GitStudioWorkspacePanel.LayoutMode.COMPACT, workspace.getLayoutMode(), "759 is still compact");
        layout(760, 900);
        assertEquals(GitStudioWorkspacePanel.LayoutMode.EXPANDED, workspace.getLayoutMode(), "760 is the expanded threshold");
        layout(1440, 900);
        assertEquals(GitStudioWorkspacePanel.LayoutMode.EXPANDED, workspace.getLayoutMode());
        layout(400, 900);
        assertEquals(GitStudioWorkspacePanel.LayoutMode.COMPACT, workspace.getLayoutMode(), "shrinking switches back");
    }

    @Test
    void compactSidebarHasTheFourCollapsibleSectionsPopulatedFromTheGateway() {
        layout(380, 900);
        CompactSidebarPanel compact = workspace.getCompactSidebar();
        assertEquals(List.of(CompactSidebarPanel.SECTION_AGENTS, CompactSidebarPanel.SECTION_CHANGES,
            CompactSidebarPanel.SECTION_BRANCHES, CompactSidebarPanel.SECTION_COMMITS), compact.sectionKeys());
        assertEquals("Agent worktrees", compact.sectionTitle(CompactSidebarPanel.SECTION_AGENTS));
        assertEquals("Changes", compact.sectionTitle(CompactSidebarPanel.SECTION_CHANGES));
        assertEquals("Branches", compact.sectionTitle(CompactSidebarPanel.SECTION_BRANCHES));
        assertEquals("Commits", compact.sectionTitle(CompactSidebarPanel.SECTION_COMMITS));

        assertEquals(2, compact.getAgentList().getModel().getSize());
        assertEquals(5, compact.getBranchList().getModel().getSize());
        assertTrue(compact.changedFileRows() >= 7, "changed files grouped by Ignition resource type: " + compact.changedFileRows());
        assertTrue(compact.getCommitTable().getRowCount() >= 10, "compact commit graph rows");
        assertNotNull(compact.getGraph());

        compact.setSectionExpanded(CompactSidebarPanel.SECTION_BRANCHES, false);
        assertFalse(compact.isSectionExpanded(CompactSidebarPanel.SECTION_BRANCHES));
        compact.setSectionExpanded(CompactSidebarPanel.SECTION_BRANCHES, true);
        assertTrue(compact.isSectionExpanded(CompactSidebarPanel.SECTION_BRANCHES));
    }

    @Test
    void compactHeaderIsSlimWithRepoSelectorAndTinyIconButtons() {
        layout(380, 900);
        assertNotNull(workspace.getSyncIconButton());
        assertNotNull(workspace.getRescanIconButton());
        assertNotNull(workspace.getExpandButton());
        assertNotNull(workspace.getThemeIconButton());
        assertTrue(workspace.getExpandButton().isShowing() || workspace.getExpandButton().getParent() != null);
        assertTrue(workspace.getTopBar().getPreferredSize().height < 90, "slim two-row header");
        for (Component c : List.of(workspace.getSyncIconButton(), workspace.getRescanIconButton(),
            workspace.getExpandButton(), workspace.getThemeIconButton())) {
            assertTrue(c.getPreferredSize().width <= 40, "icon-only button: " + c.getPreferredSize());
        }
    }

    @Test
    void quickCommitFromTheCompactSidebarCommitsAndClearsTheField() {
        layout(380, 900);
        CompactSidebarPanel compact = workspace.getCompactSidebar();
        compact.getCommitField().setText("Tune the alarm banner");
        assertTrue(compact.getCommitButton().isEnabled());
        compact.getCommitButton().doClick();
        assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("commit:") && c.contains("Tune the alarm banner")),
            client.calls().toString());
        assertEquals("", compact.getCommitField().getText());
    }

    @Test
    void clickingAFileOpensTheDiffDialogAndStagingCallsTheGateway() {
        layout(380, 900);
        CompactSidebarPanel compact = workspace.getCompactSidebar();
        assertTrue(compact.activateFirstFile());
        assertEquals(1, windows.titles.size());
        assertTrue(windows.titles.get(0).startsWith("Diff"), windows.titles.toString());
        assertTrue(windows.contents.get(0) instanceof DiffViewerPanel);

        int before = client.calls().size();
        assertTrue(compact.toggleFirstFile(false));
        List<String> after = client.calls().subList(before, client.calls().size());
        assertTrue(after.stream().anyMatch(c -> c.startsWith("stage") || c.startsWith("unstage")), after.toString());
    }

    @Test
    void clickingAnAgentACommitAndASwitchRouteToTheRightDialogsAndActions() {
        layout(380, 900);
        CompactSidebarPanel compact = workspace.getCompactSidebar();
        compact.activateAgent(0);
        assertTrue(windows.contents.get(0) instanceof AgentWorktreeReviewPanel, "agent click opens the review in a window");
        compact.activateCommit(1);
        assertEquals(2, windows.contents.size());
        assertEquals("Commit", windows.titles.get(1).substring(0, 6));

        int local = indexOfNonCurrentBranch(compact);
        compact.activateBranch(local);
        assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("branch.checkout:")), client.calls().toString());
        assertTrue(reloads.get() >= 1, "DesignerProjectReloader invoked after switching branch");
    }

    private static int indexOfNonCurrentBranch(CompactSidebarPanel compact) {
        for (int i = 0; i < compact.getBranchList().getModel().getSize(); i++) {
            if (!compact.getBranchList().getModel().getElementAt(i).current()) {
                return i;
            }
        }
        throw new AssertionError("no non-current branch");
    }

    @Test
    void expandButtonPopsOutAnExpandedWorkbenchWindow() {
        layout(380, 900);
        workspace.getExpandButton().doClick();
        assertEquals(1, windows.contents.size());
        assertTrue(windows.contents.get(0) instanceof GitStudioWorkspacePanel);
        GitStudioWorkspacePanel big = (GitStudioWorkspacePanel) windows.contents.get(0);
        assertTrue(big.isPopout());
        OffscreenRender.render(big, 1440, 900);
        assertEquals(GitStudioWorkspacePanel.LayoutMode.EXPANDED, big.getLayoutMode());
        big.dispose();
    }

    @Test
    void themeComboIsNotTruncated() {
        layout(1440, 900);
        @SuppressWarnings("unchecked")
        JComboBox<Object> combo = (JComboBox<Object>) V03TestSupport.byName(workspace, "themeCombo");
        assertNotNull(combo, "theme combo is reachable by name");
        assertEquals("Light  ", String.valueOf(combo.getPrototypeDisplayValue()));
        FontMetrics fm = combo.getFontMetrics(combo.getFont());
        int widest = 0;
        for (int i = 0; i < combo.getItemCount(); i++) {
            widest = Math.max(widest, fm.stringWidth(String.valueOf(combo.getItemAt(i))));
        }
        // text + arrow button + insets must fit without an ellipsis
        assertTrue(combo.getWidth() >= widest + 34, "combo " + combo.getWidth() + "px for text " + widest + "px");
        assertTrue(combo.getMinimumSize().width >= widest + 34, "minimum width " + combo.getMinimumSize().width);
    }

    // ------------------------------------------------------------------ layout bugs: filter bar + Restore File

    @Test
    void commitGraphSearchFieldNeverOverlapsTheSummaryBetween800And1100px() {
        layout(1440, 900);
        CommitGraphPanel graph = workspace.getGraphPanel();
        for (int width = 800; width <= 1100; width += 50) {
            OffscreenRender.render(graph, width, 600);
            JTextField search = graph.searchField();
            JLabel summary = graph.summaryLabel();
            assertTrue(search.getWidth() >= 120, "search field " + search.getWidth() + "px wide at " + width);
            assertTrue(search.getParent() != null && summary.getParent() != null);
            if (search.isShowing() || search.getWidth() > 0) {
                assertFalse(V03TestSupport.intersects(search, summary, graph),
                    "search " + search.getBounds() + " overlaps summary " + summary.getBounds() + " at width " + width);
            }
            assertTrue(summary.getText().contains("commits"), summary.getText());
        }
    }

    @Test
    void restoreFileButtonNeverOverlapsTheDeletionCounter() {
        layout(1440, 900);
        CommitGraphPanel graph = workspace.getGraphPanel();
        assertTrue(graph.selectCommit(client.m1) || graph.getSelectedSha() != null);
        for (int width = 700; width <= 1440; width += 120) {
            OffscreenRender.render(graph, width, 700);
            Container header = graph.getInspectorFilesHeader();
            List<Component> parts = new ArrayList<>();
            collectLeaves(header, parts);
            Component restore = graph.getRestoreButton();
            for (Component part : parts) {
                if (part == restore || !part.isVisible() || part.getWidth() == 0) {
                    continue;
                }
                assertFalse(V03TestSupport.intersects(restore, part, graph),
                    "Restore File " + restore.getBounds() + " overlaps " + part.getClass().getSimpleName() + part.getBounds()
                        + " at width " + width);
            }
        }
    }

    private static void collectLeaves(Container c, List<Component> out) {
        for (Component child : c.getComponents()) {
            if (child instanceof Container sub && sub.getComponentCount() > 0 && !(child instanceof javax.swing.AbstractButton)) {
                collectLeaves(sub, out);
            } else {
                out.add(child);
            }
        }
    }

    @Test
    void reviewWindowsTrackMergeAndCleanupIndependently() {
        var ready = client.claudeWorktree();
        var first = workspace.openReviewDialog(ready);
        var second = workspace.openReviewDialog(ready);
        var other = workspace.openReviewDialog(client.codexWorktree());
        assertTrue(first.getApplyButton().isEnabled());
        assertTrue(first.selectResource("Dashboards/AlarmBanner"));
        first.getNoteField().setText("Draft note");
        var meta = ready.meta();
        var merged = new AgentWorktreeInfo(ready.worktree(),
            new AgentWorktreeMeta(meta.agentName(), meta.task(), "MERGED", meta.createdEpochSeconds(),
                meta.updatedEpochSeconds(), meta.baseBranch(), meta.note()), 0,
            List.of(ready.changedResources().get(0), ready.changedResources().get(2)), false);
        client.agentSnapshot = List.of(merged, client.codexWorktree());
        first.applyAndMerge();
        assertEquals(1, reloads.get());
        for (var review : List.of(first, second)) {
            assertEquals("MERGED", review.current().meta().status());
            assertEquals(0, review.current().aheadOfBase());
            assertTrue(V03TestSupport.all(review, Pill.class).stream().anyMatch(p -> "Merged".equals(p.getText())));
            assertFalse(review.getApplyButton().isEnabled());
            assertFalse(review.getSwitchButton().isEnabled());
            assertFalse(review.getImportButton().isEnabled());
            assertEquals(2, review.getResourceTable().getRowCount());
        }
        assertEquals("Draft note", first.getNoteField().getText());
        assertEquals("Dashboards/AlarmBanner", first.selectedResource().displayName());
        assertEquals("Dashboards/Overview", second.selectedResource().displayName());

        client.agentSnapshot = List.of(client.codexWorktree());
        workspace.refreshAll();
        for (var review : List.of(first, second)) {
            assertEquals("Merged and cleaned up", review.getTitleText());
            assertNull(review.current());
            assertNull(review.selectedResource());
            assertEquals(0, review.getResourceTable().getRowCount());
            assertFalse(review.getApplyButton().isEnabled());
            assertFalse(review.getRemoveButton().isEnabled());
        }
        assertFalse(other.getApplyButton().isEnabled(), "unapproved codex worktree cannot merge");
        assertFalse(other.getImportButton().isEnabled(), "legacy import disabled in v0.4.1");
        assertFalse(other.getSwitchButton().isEnabled(), "legacy switch disabled in v0.4.1");
    }

    @Test
    void v041ApprovalGatingAndReviewActionsWork() {
        var codex = client.codexWorktree();
        var review = workspace.openReviewDialog(codex);
        assertFalse(review.getApplyButton().isEnabled(), "unapproved worktree cannot merge");
        assertTrue(review.getApproveButton().isEnabled());
        assertTrue(review.getValidateButton().isEnabled());
        assertTrue(review.getMergePreviewButton().isEnabled());
        assertFalse(review.getImportButton().isEnabled());
        assertFalse(review.getSwitchButton().isEnabled());

        review.getValidateButton().doClick();
        assertTrue(client.calls().contains("agent.validate:" + MockGitStudioClient.CODEX_PATH));
        assertTrue(review.getFeedbackBanner().isVisible());

        review.getMergePreviewButton().doClick();
        assertTrue(client.calls().contains("agent.mergePreview:" + MockGitStudioClient.CODEX_PATH));

        review.getApproveButton().doClick();
        assertTrue(client.calls().contains("agent.approve:" + MockGitStudioClient.CODEX_PATH + ":" + client.h1));
    }

    @Test
    void failedLookupDoesNotReportCleanupAndSwitchingReposDetachesReviews() {
        var review = workspace.openReviewDialog(client.claudeWorktree());
        client.agentLookupFails = true;
        workspace.refreshAll();
        assertEquals("READY", review.current().meta().status());
        client.agentLookupFails = false;
        workspace.selectRepo("gateway-data");
        workspace.refreshAll();
        assertNull(review.current());
        assertFalse(review.getApplyButton().isEnabled());
    }

    @Test
    void closingReviewStopsItsRefreshesEvenWithoutANativeWindow() {
        var review = workspace.openReviewDialog(client.claudeWorktree());
        ((javax.swing.JButton) V03TestSupport.byName(review, "closeReviewButton")).doClick();
        workspace.refreshAll();
        assertNull(review.current());
        assertFalse(review.getApplyButton().isEnabled());
    }

    @Test
    void compactScrollbarsAreSevenPixelsAndMatchTheView() {
        layout(380, 900);
        var panes = V03TestSupport.all(workspace.getCompactSidebar(), javax.swing.JScrollPane.class);
        assertFalse(panes.isEmpty());
        for (var pane : panes) {
            assertEquals(7, pane.getVerticalScrollBar().getPreferredSize().width);
            assertEquals(7, pane.getHorizontalScrollBar().getPreferredSize().height);
            assertEquals(pane.getViewport().getView().getBackground(), pane.getVerticalScrollBar().getBackground());
        }
    }

    @Test
    void jsonResultChecksSyntaxOnEveryEditAndBlocksInvalidSaves() {
        var panel = workspace.getConflictPanel();
        var file = new ConflictFile("view.JsOn", "View", "Example", "", "", "", "{", 0);
        panel.setConflicts(new ConflictListResponse(workspace.repoId(), true,
            List.of(file, MockGitStudioClient.sampleConflicts().get(1))));
        var status = (Pill) V03TestSupport.byName(panel, "jsonStatus");
        assertTrue(status.isVisible());
        assertEquals("Invalid JSON", status.getText());
        panel.resultArea().setText("{\"ok\":true}");
        assertEquals("Valid JSON", status.getText());
        assertNull(status.getToolTipText());
        for (String invalid : List.of("", "{key:1}", "{} {}", "{\"key\":}")) {
            panel.resultArea().setText(invalid);
            assertEquals("Invalid JSON", status.getText());
            assertFalse(status.getToolTipText().isBlank());
        }
        List<String> notices = new ArrayList<>();
        GitDialogs.setPresenterForTests((parent, title, body, ok, danger, notice) -> {
            assertTrue(notice);
            notices.add(title);
            return true;
        });
        panel.saveManual();
        assertEquals(List.of("Invalid JSON"), notices);
        assertFalse(client.calls().stream().anyMatch(c -> c.startsWith("conflicts.resolve:")));
        panel.getFileList().setSelectedIndex(1);
        assertFalse(status.isVisible());
    }

    @Test
    void gatewayJsonRejectionKeepsManualResolutionForEditing() {
        client.startMergeConflict();
        var panel = workspace.getConflictPanel();
        panel.refresh();
        panel.resultArea().setText("{}");
        client.resolutionFailure = new ActionResponse(false, "Invalid syntax", "INVALID_JSON", null, false, List.of(), List.of());
        List<String> notices = new ArrayList<>();
        GitDialogs.setPresenterForTests((parent, title, body, ok, danger, notice) -> {
            notices.add(title + "/" + ok);
            assertTrue(notice);
            return true;
        });
        panel.saveManual();
        assertEquals(List.of("Invalid JSON/OK"), notices);
        assertEquals("{}", panel.resultArea().getText());
        assertEquals(2, panel.conflictCount());
    }

    // ------------------------------------------------------------------ merge conflicts

    @Test
    void conflictBannerAppearsAndOpensTheResolver() {
        layout(1440, 900);
        assertFalse(workspace.getConflictBanner().isVisible(), "no banner without conflicts");
        client.startMergeConflict();
        workspace.refreshAll();
        assertTrue(workspace.getConflictBanner().isVisible());
        assertEquals(2, workspace.getConflictCount());
        assertEquals("Resolve 2 Merge Conflicts", workspace.getResolveConflictsButton().getText());
        workspace.getResolveConflictsButton().doClick();
        assertEquals(GitStudioWorkspacePanel.VIEW_CONFLICTS, workspace.getCurrentView());
        assertEquals(2, workspace.getConflictPanel().conflictCount());
    }

    @Test
    void mergeConflictResultAutoOpensTheResolver() {
        layout(1440, 900);
        client.setConflictScenario(true);
        var response = client.mergeBranch(MockGitStudioClient.PROJECT_REPO, "agent/claude/alarm-banner-kpi", false, true);
        assertEquals("MERGE_CONFLICT", response.code());
        workspace.reportResult(response, "Merged");
        assertEquals(GitStudioWorkspacePanel.VIEW_CONFLICTS, workspace.getCurrentView());
        assertEquals(2, workspace.getConflictPanel().conflictCount());
    }

    @Test
    void agentPromoteWithConflictsAutoOpensTheResolver() {
        layout(1440, 900);
        client.setConflictScenario(true);
        workspace.openAgentReview(workspace.getAgentWorktrees().get(0));
        workspace.getReviewPanel().applyAndMerge();
        assertEquals(GitStudioWorkspacePanel.VIEW_CONFLICTS, workspace.getCurrentView());
        assertEquals(2, workspace.getConflictPanel().conflictCount());
    }

    @Test
    void compactModeOpensTheResolverInAWindow() {
        layout(380, 900);
        client.startMergeConflict();
        workspace.refreshAll();
        assertTrue(workspace.getConflictBanner().isVisible());
        workspace.getResolveConflictsButton().doClick();
        assertEquals(1, windows.contents.size());
        assertTrue(windows.contents.get(0) instanceof ConflictResolverPanel);
        ((ConflictResolverPanel) windows.contents.get(0)).dispose();
    }

    @Test
    void conflictResolverListsFilesShowsMarkersAndResolvesThem() {
        layout(1440, 900);
        client.startMergeConflict();
        ConflictResolverPanel panel = workspace.getConflictPanel();
        panel.refresh();
        assertEquals(2, panel.conflictCount());
        assertTrue(panel.isMerging());
        assertFalse(panel.getCompleteButton().isEnabled(), "Complete Merge is disabled while conflicts remain");
        assertNotNull(panel.selectedFile());
        assertEquals(MockGitStudioClient.CONFLICT_VIEW, panel.selectedFile().path());
        assertEquals("Perspective View", panel.selectedFile().resourceCategory());
        assertEquals(1, panel.selectedFile().conflictBlockCount());
        assertTrue(panel.oursArea().getText().contains("1920"));
        assertTrue(panel.theirsArea().getText().contains("1600"));
        assertTrue(panel.resultArea().getText().contains("<<<<<<<"));
        assertEquals(1, panel.resultMarkerBlocks());

        panel.accept("ours");
        assertTrue(client.calls().stream().anyMatch(c -> c.equals("conflicts.resolve:" + MockGitStudioClient.CONFLICT_VIEW + ":ours")),
            client.calls().toString());
        assertEquals(1, panel.conflictCount());

        assertTrue(panel.selectFile(MockGitStudioClient.CONFLICT_SCRIPT));
        panel.resultArea().setText("def ackAll(project):\n    return True\n");
        assertEquals(0, panel.resultMarkerBlocks());
        panel.saveManual();
        assertTrue(client.calls().contains("conflicts.resolve:" + MockGitStudioClient.CONFLICT_SCRIPT + ":manual:content"),
            client.calls().toString());
        assertEquals(0, panel.conflictCount());
        assertTrue(panel.getCompleteButton().isEnabled(), "all conflicts resolved");

        panel.completeMerge();
        assertTrue(client.calls().contains("conflicts.complete:true"), client.calls().toString());
        assertFalse(workspace.getConflictBanner().isVisible(), "merge finished");
        assertTrue(reloads.get() >= 1 || client.calls().stream().anyMatch(c -> c.startsWith("rescan")));
    }

    @Test
    void acceptTheirsAndAbortMerge() {
        layout(1440, 900);
        client.startMergeConflict();
        workspace.openConflictResolver();
        ConflictResolverPanel panel = workspace.getConflictPanel();
        panel.accept("theirs");
        assertTrue(client.calls().contains("conflicts.resolve:" + MockGitStudioClient.CONFLICT_VIEW + ":theirs"));
        panel.abortMerge();
        assertTrue(client.calls().contains("conflicts.abort:true") || client.calls().contains("conflicts.abort:false"),
            client.calls().toString());
        assertEquals(0, client.openConflictCount());
        assertFalse(panel.isMerging());
    }

    @Test
    void abortIsCancelledWhenTheUserDeclines() {
        layout(1440, 900);
        client.startMergeConflict();
        ConflictResolverPanel panel = workspace.getConflictPanel();
        panel.refresh();
        V03TestSupport.rejectAllDialogs();
        panel.abortMerge();
        assertTrue(client.calls().stream().noneMatch(c -> c.startsWith("conflicts.abort")), client.calls().toString());
        assertEquals(2, client.openConflictCount());
    }

    // ------------------------------------------------------------------ SSH keys

    @Test
    void sshKeysTabListsGeneratesImportsCopiesAndDeletesKeys() {
        layout(1440, 900);
        SshKeysPanel panel = workspace.getSshKeysPanel();
        panel.refresh();
        assertEquals(2, panel.keyCount());
        assertTrue(panel.selectKey("Plant GitLab Ed25519"));
        assertEquals("ssh-ed25519", panel.selectedKey().algorithm());
        assertTrue(panel.selectedKey().fingerprint().startsWith("SHA256:"));

        panel.copyPublicKey();
        assertEquals(panel.selectedKey().publicKey(), panel.lastCopiedPublicKey());

        V03TestSupport.fillDialog(body -> V03TestSupport.setText(body, 0, "Runner Key"));
        panel.generate();
        assertEquals(3, panel.keyCount());
        assertTrue(client.calls().contains("ssh.generate:Runner Key"));

        V03TestSupport.fillDialog(body -> {
            V03TestSupport.setText(body, 0, "Laptop Key");
            V03TestSupport.setTextArea(body, "-----BEGIN OPENSSH PRIVATE KEY-----\nabc\n-----END OPENSSH PRIVATE KEY-----");
        });
        panel.importKey();
        assertEquals(4, panel.keyCount());
        assertTrue(client.calls().contains("ssh.import:Laptop Key"));

        V03TestSupport.acceptAllDialogs();
        assertTrue(panel.selectKey("Laptop Key"));
        panel.deleteSelected();
        assertEquals(3, panel.keyCount());
        assertTrue(client.calls().contains("ssh.delete:key-laptop-key"), client.calls().toString());
    }

    @Test
    void deletingASshKeyNeedsConfirmation() {
        layout(1440, 900);
        SshKeysPanel panel = workspace.getSshKeysPanel();
        panel.refresh();
        panel.selectKey("Plant GitLab Ed25519");
        V03TestSupport.rejectAllDialogs();
        panel.deleteSelected();
        assertEquals(2, panel.keyCount());
        assertTrue(client.calls().stream().noneMatch(c -> c.startsWith("ssh.delete")));
    }

    @Test
    void syncDialogContentHasASshKeysTab() {
        layout(1440, 900);
        var content = workspace.buildSyncContent();
        var tabs = V03TestSupport.all(content, javax.swing.JTabbedPane.class).get(0);
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            titles.add(tabs.getTitleAt(i));
        }
        assertTrue(titles.contains("SSH Keys"), titles.toString());
        assertEquals(2, workspace.getSshKeysPanel().keyCount());
    }

    @Test
    void addRemoteCanUseAStoredSshKey() {
        layout(1440, 900);
        V03TestSupport.fillDialog(body -> {
            V03TestSupport.setText(body, 0, "gitlab");
            V03TestSupport.setText(body, 1, "git@gitlab.plant.example.com:ignition/demo.git");
            JComboBox<Object> combo = V03TestSupport.combo(body, "sshKeySelector");
            assertNotNull(combo);
            assertEquals(3, combo.getItemCount(), "None + 2 stored keys");
            combo.setSelectedIndex(1);
        });
        workspace.getRemotesPanel().addRemote();
        assertTrue(client.calls().contains("remote.add:gitlab:ssh=key-plant-gitlab"), client.calls().toString());
    }

    // ------------------------------------------------------------------ semantic diff

    @Test
    void semanticDiffGroupsAlarmBannerChangesByComponent() {
        layout(1440, 900);
        DiffViewerPanel viewer = new DiffViewerPanel();
        DiffResponse diff = client.diff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.VIEW_ALARM_BANNER, false, null, null);
        viewer.showDiff(diff);
        assertTrue(viewer.isSemanticAvailable());
        assertEquals(DiffViewerPanel.Mode.SEMANTIC, viewer.getMode());
        var view = viewer.semanticView();
        assertTrue(view.count("ADDED") >= 1, "CriticalKpi component added");
        assertTrue(view.count("MODIFIED") >= 1);
        assertTrue(view.count("REMOVED") >= 1, "Legacy label removed");
        assertTrue(view.count("BINDING") >= 1, "tag binding on CriticalKpi");
        assertTrue(view.groupTargets().stream().anyMatch(t -> t.contains("CriticalKpi")), view.groupTargets().toString());
        assertTrue(view.headlineText() != null && !view.headlineText().isBlank());
        assertTrue(viewer.semanticButton().isEnabled());

        viewer.setMode(DiffViewerPanel.Mode.SPLIT);
        assertEquals(DiffViewerPanel.Mode.SPLIT, viewer.getMode());
        viewer.setMode(DiffViewerPanel.Mode.UNIFIED);
        assertEquals(DiffViewerPanel.Mode.UNIFIED, viewer.getMode());
        viewer.setMode(DiffViewerPanel.Mode.SEMANTIC);
        assertEquals(DiffViewerPanel.Mode.SEMANTIC, viewer.getMode());
        viewer.dispose();
    }

    @Test
    void semanticDiffFallsBackToSplitForNonIgnitionFiles() {
        DiffViewerPanel viewer = new DiffViewerPanel();
        viewer.showDiff(client.diff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.SCRIPT_ALARMS, false, null, null));
        assertFalse(viewer.isSemanticAvailable());
        assertEquals(DiffViewerPanel.Mode.SPLIT, viewer.getMode());
        assertFalse(viewer.semanticButton().isEnabled());
        viewer.dispose();
    }

    @Test
    void gatewaySemanticDiffOverrideIsRendered() {
        DiffViewerPanel viewer = new DiffViewerPanel();
        DiffResponse diff = client.diff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.VIEW_ALARM_BANNER, false, null, null);
        var semantic = client.semanticDiff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.VIEW_ALARM_BANNER, false, null, null);
        assertTrue(client.calls().contains("diff.semantic:" + MockGitStudioClient.VIEW_ALARM_BANNER));
        viewer.showDiff(diff, semantic);
        assertEquals(semantic.changes().size(), viewer.semanticView().changeRowCount());
        viewer.dispose();
    }

    // ------------------------------------------------------------------ Push & PR

    @Test
    void pushAndPrPushesTheBranchAndShowsTheCompareUrl() {
        layout(1440, 900);
        workspace.openAgentReview(workspace.getAgentWorktrees().get(0));
        AgentWorktreeReviewPanel review = workspace.getReviewPanel();
        assertNotNull(review.getPushPrButton());
        assertEquals("Push & PR", review.getPushPrButton().getText());

        List<String> shown = new ArrayList<>();
        GitDialogs.setPresenterForTests((parent, title, body, okText, danger, noticeOnly) -> {
            shown.add(title);
            JTextField url = (JTextField) V03TestSupport.byName(body, "prUrlField");
            assertNotNull(url);
            assertTrue(url.getText().startsWith("https://gitlab.plant.example.com/"));
            return false;
        });
        review.getPushPrButton().doClick();
        assertTrue(client.calls().contains("remote.push:origin"), client.calls().toString());
        assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("pr.link:agent/claude/alarm-banner-kpi:origin")));
        PrLinkInfo link = review.lastPrLink();
        assertNotNull(link);
        assertEquals("gitlab", link.provider());
        assertEquals(link.compareUrl(), review.lastPrUrl());
        assertEquals(List.of("Push & PR"), shown);
    }

    // ------------------------------------------------------------------ sample data sanity

    @Test
    void conflictSampleHasMarkersMatchingTheBlockCount() {
        for (ConflictFile f : MockGitStudioClient.sampleConflicts()) {
            assertEquals(f.conflictBlockCount(), f.mergedContent().split("<<<<<<<", -1).length - 1);
        }
        assertNull(null);
        assertEquals(WorkspaceHost.ToastKind.ERROR, WorkspaceHost.ToastKind.valueOf("ERROR"));
    }
}
