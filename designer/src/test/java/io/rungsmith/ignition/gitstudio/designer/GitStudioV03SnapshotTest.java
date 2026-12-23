package io.rungsmith.ignition.gitstudio.designer;

import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader;
import io.rungsmith.ignition.gitstudio.designer.ui.DiffViewerPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitDialogs;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStudioWorkspacePanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitThemePalette;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Renders the Git Studio v0.4 UI offscreen: LEFT-docked compact sidebar, expanded workbench, merge-conflict resolver. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GitStudioV03SnapshotTest {
    private static final Path OUTPUT = Path.of(System.getProperty("user.dir"), "build", "ui-snapshots");

    private MockGitStudioClient client;
    private GitStudioWorkspacePanel workspace;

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
        GitDialogs.setPresenterForTests((parent, title, body, okText, danger, noticeOnly) -> true);
        client = new MockGitStudioClient();
        workspace = new GitStudioWorkspacePanel(client, () -> "Demo", DesignerProjectReloader.of(() -> 0, () -> { }));
        workspace.refreshAll();
    }

    @AfterEach
    void tearDown() {
        workspace.dispose();
        GitDialogs.setPresenterForTests(null);
        GitThemePalette.setOverrideMode(GitThemePalette.ThemeMode.AUTO);
    }

    private BufferedImage snapshot(String name, int width, int height) throws Exception {
        return snapshot(name, width, height, true);
    }

    private BufferedImage snapshot(String name, int width, int height, boolean reload) throws Exception {
        // first render sizes the workspace (switching to the right layout mode and loading its data), second paints it
        OffscreenRender.render(workspace, width, height);
        if (reload) {
            workspace.refreshAll();
        }
        BufferedImage image = OffscreenRender.render(workspace, width, height);
        Path file = OffscreenRender.save(image, OUTPUT, name);
        assertTrue(Files.size(file) > 5_000, name + " should not be tiny");
        assertEquals(width, image.getWidth());
        assertEquals(height, image.getHeight());
        assertTrue(OffscreenRender.distinctColors(image) > 60, name + " must have non-uniform content");
        return image;
    }

    @Test
    void compactSidebarDarkAndLight() throws Exception {
        client.startMergeConflict();
        workspace.setThemeMode(GitThemePalette.ThemeMode.DARK);
        BufferedImage dark = snapshot("v4-sidebar-dark.png", 380, 900);
        assertTrue(workspace.isCompact());
        assertTrue(workspace.getConflictBanner().isVisible(), "red Resolve N Merge Conflicts banner");

        workspace.setThemeMode(GitThemePalette.ThemeMode.LIGHT);
        BufferedImage light = snapshot("v4-sidebar-light.png", 380, 900);
        assertTrue(OffscreenRender.averageLuminance(light) - OffscreenRender.averageLuminance(dark) > 60,
            "light sidebar must be clearly brighter than the dark one");
    }

    @Test
    void expandedWorkbenchWithSemanticDiff() throws Exception {
        workspace.setThemeMode(GitThemePalette.ThemeMode.DARK);
        OffscreenRender.render(workspace, 1600, 900);
        workspace.openAgentReview(workspace.getAgentWorktrees().get(0));
        assertTrue(workspace.getReviewPanel().selectResource("Dashboards/AlarmBanner"));
        workspace.getReviewPanel().diffSelectedResource();
        assertEquals("Dashboards/AlarmBanner", workspace.getReviewPanel().selectedResource().displayName());
        DiffViewerPanel viewer = workspace.getReviewPanel().getDiffViewer();
        // v0.5 defaults to Visual when captures are present; switch to Semantic for the v4 semantic diff snapshot.
        viewer.setMode(DiffViewerPanel.Mode.SEMANTIC);
        assertEquals(DiffViewerPanel.Mode.SEMANTIC, viewer.getMode());
        assertTrue(viewer.semanticView().count("ADDED") >= 1);
        assertTrue(viewer.semanticView().count("BINDING") >= 1);
        snapshot("v4-workbench-dark.png", 1600, 900, false);
        assertEquals(GitStudioWorkspacePanel.LayoutMode.EXPANDED, workspace.getLayoutMode());
    }

    @Test
    void conflictResolverDark() throws Exception {
        workspace.setThemeMode(GitThemePalette.ThemeMode.DARK);
        OffscreenRender.render(workspace, 1600, 900);
        client.startMergeConflict();
        workspace.refreshAll();
        workspace.openConflictResolver();
        assertEquals(GitStudioWorkspacePanel.VIEW_CONFLICTS, workspace.getCurrentView());
        assertEquals(2, workspace.getConflictPanel().conflictCount());
        snapshot("v4-conflict-resolver-dark.png", 1600, 900);
    }
}
