package io.rungsmith.ignition.gitstudio.designer;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewCapture;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewMetrics;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader;
import io.rungsmith.ignition.gitstudio.designer.ui.DiffViewerPanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitDialogs;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStudioWorkspacePanel;
import io.rungsmith.ignition.gitstudio.designer.ui.GitThemePalette;
import io.rungsmith.ignition.gitstudio.designer.ui.PerspectiveVisualDiffPanel;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.imageio.ImageIO;
import javax.swing.JLabel;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Headless tests for v0.5 Perspective Visual Diff (PNG capture modes, stale banner, QA metrics, wireframe fallback). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PerspectiveVisualDiffPanelTest {

    private MockGitStudioClient client;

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
    }

    @AfterEach
    void tearDown() {
        GitDialogs.setPresenterForTests(null);
        GitThemePalette.setOverrideMode(GitThemePalette.ThemeMode.AUTO);
    }

    @Test
    void visualPanelRendersRealCapturesModesViewportSwitchStaleBannerAndMetrics() throws Exception {
        DiffResponse diff = client.diff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.VIEW_ALARM_BANNER, false, null, null);
        client.setVisualPreviewStale(true);
        List<VisualPreviewCapture> captures = client.listVisualPreviews(
            MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.CLAUDE_PATH,
            "com.inductiveautomation.perspective/views/Dashboards/AlarmBanner/view.json").captures();
        assertEquals(2, captures.size());

        PerspectiveVisualDiffPanel panel = new PerspectiveVisualDiffPanel();
        panel.setState(diff, captures);
        assertFalse(panel.isWireframeMode());
        assertEquals("desktop", panel.getActiveCapture().viewport());
        assertEquals(2, panel.getViewportButtons().size());
        assertEquals("Desktop", panel.getViewportButtons().get(0).getText());
        assertEquals("Mobile", panel.getViewportButtons().get(1).getText());
        assertTrue(panel.getStaleBanner().isVisible(), "stale preview shows amber banner");
        assertTrue(panel.getMetricsStrip().isVisible());
        assertFalse(panel.getWireframeHintBar().isVisible());

        // No counters inside segmented buttons
        assertEquals("Side by side", panel.getSideBySideButton().getText());
        assertEquals("Slider", panel.getSliderButton().getText());
        assertEquals("Pixel diff", panel.getPixelDiffButton().getText());

        // Load real decoded PNGs and render all three comparison modes
        VisualPreviewCapture cap = panel.getActiveCapture();
        panel.setCaptureImages(cap.id(),
            decode(client.getVisualPreviewImage(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.CLAUDE_PATH, cap.id(), "before").base64()),
            decode(client.getVisualPreviewImage(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.CLAUDE_PATH, cap.id(), "after").base64()),
            decode(client.getVisualPreviewImage(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.CLAUDE_PATH, cap.id(), "diff").base64()));

        BufferedImage sideBySide = OffscreenRender.render(panel, 1000, 560);
        assertTrue(OffscreenRender.distinctColors(sideBySide) > 40);

        panel.setCompareMode(PerspectiveVisualDiffPanel.CompareMode.SLIDER);
        assertEquals(PerspectiveVisualDiffPanel.CompareMode.SLIDER, panel.getCompareMode());
        panel.setSliderPosition(0.35);
        assertEquals(0.35, panel.getSliderPosition(), 0.001);
        BufferedImage slider = OffscreenRender.render(panel, 1000, 560);
        assertTrue(OffscreenRender.distinctColors(slider) > 40);

        panel.setCompareMode(PerspectiveVisualDiffPanel.CompareMode.PIXEL_DIFF);
        assertEquals(PerspectiveVisualDiffPanel.CompareMode.PIXEL_DIFF, panel.getCompareMode());
        BufferedImage pixelDiff = OffscreenRender.render(panel, 1000, 560);
        assertTrue(OffscreenRender.distinctColors(pixelDiff) > 25);

        // Metrics strip reflects desktop metrics
        JLabel diffPct = (JLabel) V03TestSupport.byName(panel, "visualDiffPctLabel");
        JLabel overflow = (JLabel) V03TestSupport.byName(panel, "visualOverflowLabel");
        JLabel errors = (JLabel) V03TestSupport.byName(panel, "visualConsoleErrorsLabel");
        JLabel renderer = (JLabel) V03TestSupport.byName(panel, "visualRendererLabel");
        assertEquals("14.2% changed", diffPct.getText());
        assertEquals("0px overflow", overflow.getText());
        assertEquals("0 console errors", errors.getText());
        assertEquals("playwright-chromium", renderer.getText());

        // Switching to mobile updates metrics strip
        panel.selectViewport("mobile");
        assertEquals("mobile", panel.getActiveCapture().viewport());
        assertEquals("18.6% changed", diffPct.getText());
        assertEquals("12px overflow", overflow.getText());

        // Non-stale capture hides banner
        VisualPreviewCapture fresh = new VisualPreviewCapture(
            "c3d4e5f607182930", "Dashboards/AlarmBanner",
            "com.inductiveautomation.perspective/views/Dashboards/AlarmBanner/view.json",
            "desktop", "abcdef1234567890", "0123456789abcdef", false, "playwright-chromium",
            System.currentTimeMillis() / 1000L, "agent", true, true, false,
            new VisualPreviewMetrics(960, 540, 0, 0, 0, 0, 100),
            new VisualPreviewMetrics(960, 540, 2, 1, 0, 3.5, 110),
            List.of("TypeError: undefined"), null);
        panel.setCaptures(List.of(fresh));
        assertFalse(panel.getStaleBanner().isVisible());
        assertFalse(panel.getPixelDiffButton().isEnabled(), "pixel diff disabled when hasDiffPng is false");
        assertEquals("2 console errors", errors.getText());
    }

    @Test
    void structuralWireframeFallbackRendersWhenNoPngCapturesExist() {
        DiffResponse diff = client.diff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.VIEW_ALARM_BANNER, false, null, null);
        PerspectiveVisualDiffPanel panel = new PerspectiveVisualDiffPanel();
        panel.setState(diff, List.of());

        assertTrue(panel.isWireframeMode());
        assertFalse(panel.getStaleBanner().isVisible());
        assertFalse(panel.getMetricsStrip().isVisible());
        assertTrue(panel.getWireframeHintBar().isVisible());
        assertFalse(panel.getSideBySideButton().isEnabled());
        assertFalse(panel.getSliderButton().isEnabled());
        assertFalse(panel.getPixelDiffButton().isEnabled());

        BufferedImage img = OffscreenRender.render(panel, 1000, 520);
        assertTrue(OffscreenRender.distinctColors(img) > 20, "wireframe fallback paints visible structure");
    }

    @Test
    void diffViewerShowsVisualButtonForPerspectiveViewsAndHidesForScripts() {
        DiffViewerPanel viewer = new DiffViewerPanel();

        // Perspective view.json -> visual button visible & enabled
        DiffResponse viewDiff = client.diff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.VIEW_ALARM_BANNER, false, null, null);
        viewer.showDiff(viewDiff);
        assertTrue(viewer.isVisualAvailable());
        assertTrue(viewer.visualButton().isVisible());
        assertTrue(viewer.visualButton().isEnabled());
        assertEquals("Visual", viewer.visualButton().getText());

        // Switching to Visual works in wireframe mode too
        viewer.setMode(DiffViewerPanel.Mode.VISUAL);
        assertEquals(DiffViewerPanel.Mode.VISUAL, viewer.getMode());
        assertTrue(viewer.visualButton().isActive());

        // Setting real captures auto-activates Visual mode
        List<VisualPreviewCapture> captures = client.listVisualPreviews(
            MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.CLAUDE_PATH,
            "com.inductiveautomation.perspective/views/Dashboards/AlarmBanner/view.json").captures();
        viewer.showDiff(viewDiff);
        viewer.setVisualPreviews(captures);
        assertEquals(DiffViewerPanel.Mode.VISUAL, viewer.getMode());

        // Non-Perspective Python script -> visual button hidden
        DiffResponse pyDiff = client.diff(MockGitStudioClient.PROJECT_REPO, MockGitStudioClient.SCRIPT_ALARMS, false, null, null);
        viewer.showDiff(pyDiff);
        assertFalse(viewer.isVisualAvailable());
        assertFalse(viewer.visualButton().isVisible());
        assertEquals(DiffViewerPanel.Mode.SPLIT, viewer.getMode());

        viewer.dispose();
    }

    @Test
    void agentWorktreeReviewLoadsVisualPreviewsAndSupportsFallback() {
        GitStudioWorkspacePanel workspace = new GitStudioWorkspacePanel(
            client, () -> "Demo", DesignerProjectReloader.of(() -> 0, () -> {}));
        try {
            workspace.refreshAll();
            workspace.getSidebar().activateAgent(0);
            var review = workspace.getReviewPanel();
            assertTrue(review.selectResource("Dashboards/AlarmBanner"));
            assertTrue(review.getDiffViewer().isVisualAvailable());
            assertEquals(DiffViewerPanel.Mode.VISUAL, review.getDiffViewer().getMode());
            assertNotNull(review.getDiffViewer().visualPanel().getActiveCapture());
            assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("agent.listPreviews:")));
            assertTrue(client.calls().stream().anyMatch(c -> c.startsWith("agent.previewImage:")));

            // Now simulate no captures -> wireframe fallback cleanly works on refresh
            client.setVisualPreviewsEnabled(false);
            review.refreshVisualPreviews();
            assertTrue(review.getDiffViewer().visualPanel().isWireframeMode());
            assertTrue(review.getDiffViewer().visualPanel().getWireframeHintBar().isVisible());
        } finally {
            workspace.dispose();
        }
    }

    private static BufferedImage decode(String base64) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(base64)));
    }
}
