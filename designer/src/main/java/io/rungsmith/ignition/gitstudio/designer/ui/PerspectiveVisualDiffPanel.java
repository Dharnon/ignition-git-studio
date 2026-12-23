package io.rungsmith.ignition.gitstudio.designer.ui;

import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewCapture;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewMetrics;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Visual diff surface for Perspective {@code view.json} resources.
 * Displays real rendered PNG captures ({@code Side by side}, interactive {@code Slider}, {@code Pixel diff})
 * when available from the Gateway preview store, and falls back immediately to a Java2D structural layout
 * wireframe diff parsed from {@code oldContent} / {@code newContent}.
 */
public final class PerspectiveVisualDiffPanel extends JPanel implements Themed {

    public enum CompareMode { SIDE_BY_SIDE, SLIDER, PIXEL_DIFF }

    private static final int CANVAS_PAD = 14;
    private static final int FRAME_GAP = 14;
    private static final int CAPTION_H = 22;
    private static final double SLIDER_DEFAULT = 0.50;

    private final JPanel toolbar = Ui.panel(new BorderLayout(8, 0), Ui.Surface.ELEVATED);
    private final JPanel viewportBar = Ui.panel(new FlowLayout(FlowLayout.LEFT, 4, 0), Ui.Surface.NONE);
    private final JPanel modeBar = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 4, 0), Ui.Surface.NONE);
    private final GitButton sideBySideButton;
    private final GitButton sliderButton;
    private final GitButton pixelDiffButton;
    private final GitButton refreshButton;
    private final List<GitButton> viewportButtons = new ArrayList<>();

    private final Banner staleBanner = new Banner(Banner.Kind.WARNING);
    private final Canvas canvas = new Canvas();
    private final JScrollPane canvasScroll;

    private final JPanel metricsStrip = Ui.panel(new FlowLayout(FlowLayout.LEFT, 12, 0), Ui.Surface.ELEVATED);
    private final JLabel diffPctLabel = Ui.label("");
    private final JLabel overflowLabel = Ui.label("");
    private final JLabel consoleErrorsLabel = Ui.label("");
    private final JLabel qualityWarningsLabel = Ui.label("");
    private final JLabel renderTimeLabel = Ui.muted("");
    private final JLabel rendererLabel = Ui.muted("");

    private final JPanel wireframeHintBar = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.ELEVATED);
    private final JLabel wireframeHintLabel = Ui.muted(
        "Structural layout preview \u2014 run node tools/git-studio-preview.mjs for pixel-accurate Ignition rendering");

    private DiffResponse currentDiff;
    private List<VisualPreviewCapture> captures = List.of();
    private VisualPreviewCapture activeCapture;
    private final Map<String, ImageSet> imageCache = new LinkedHashMap<>();
    private CompareMode compareMode = CompareMode.SIDE_BY_SIDE;
    private double sliderRatio = SLIDER_DEFAULT;
    private Rectangle lastSliderFrame;
    private boolean draggingSlider;

    private WireframeTree oldTree;
    private WireframeTree newTree;
    private Map<String, String> componentStatuses = Map.of();

    private Runnable onRefresh;
    private Consumer<VisualPreviewCapture> onCaptureSelected;

    private record ImageSet(BufferedImage before, BufferedImage after, BufferedImage diff) {}

    public PerspectiveVisualDiffPanel() {
        super(new BorderLayout());
        setName("perspectiveVisualDiffPanel");

        sideBySideButton = Ui.button("Side by side", GitButton.Variant.SEGMENT, e -> setCompareMode(CompareMode.SIDE_BY_SIDE));
        sliderButton = Ui.button("Slider", GitButton.Variant.SEGMENT, e -> setCompareMode(CompareMode.SLIDER));
        pixelDiffButton = Ui.button("Pixel diff", GitButton.Variant.SEGMENT, e -> setCompareMode(CompareMode.PIXEL_DIFF));
        refreshButton = Ui.button("Refresh", c -> GitIcons.refresh(12, c), GitButton.Variant.GHOST, e -> {
            if (onRefresh != null) {
                onRefresh.run();
            }
        });
        sideBySideButton.setName("visualSideBySideButton");
        sliderButton.setName("visualSliderButton");
        pixelDiffButton.setName("visualPixelDiffButton");
        refreshButton.setName("refreshVisualPreviewButton");

        modeBar.add(sideBySideButton);
        modeBar.add(sliderButton);
        modeBar.add(pixelDiffButton);
        modeBar.add(refreshButton);

        toolbar.add(viewportBar, BorderLayout.WEST);
        toolbar.add(modeBar, BorderLayout.EAST);

        staleBanner.setName("visualStaleBanner");
        staleBanner.setText("Preview was captured for an older commit \u2014 re-run capture to refresh.");
        staleBanner.setVisible(false);

        JPanel north = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        north.add(toolbar, BorderLayout.NORTH);
        north.add(staleBanner, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        canvasScroll = Ui.scroll(canvas);
        Ui.borderless(canvasScroll);
        add(canvasScroll, BorderLayout.CENTER);

        metricsStrip.setName("visualMetricsStrip");
        diffPctLabel.setName("visualDiffPctLabel");
        overflowLabel.setName("visualOverflowLabel");
        consoleErrorsLabel.setName("visualConsoleErrorsLabel");
        qualityWarningsLabel.setName("visualQualityWarningsLabel");
        renderTimeLabel.setName("visualRenderTimeLabel");
        rendererLabel.setName("visualRendererLabel");

        metricsStrip.add(diffPctLabel);
        metricsStrip.add(overflowLabel);
        metricsStrip.add(consoleErrorsLabel);
        metricsStrip.add(qualityWarningsLabel);
        metricsStrip.add(renderTimeLabel);
        metricsStrip.add(rendererLabel);

        wireframeHintBar.setName("visualWireframeHintBar");
        wireframeHintBar.add(wireframeHintLabel);

        JPanel south = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        south.add(metricsStrip, BorderLayout.NORTH);
        south.add(wireframeHintBar, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);

        installSliderMouseHandlers();
        updateControls();
        applyTheme();
    }

    // ------------------------------------------------------------------ public API

    public void setOnRefresh(Runnable onRefresh) {
        this.onRefresh = onRefresh;
    }

    public void setOnCaptureSelected(Consumer<VisualPreviewCapture> onCaptureSelected) {
        this.onCaptureSelected = onCaptureSelected;
    }

    public void setState(DiffResponse diff, List<VisualPreviewCapture> newCaptures) {
        boolean sameDiff = Objects.equals(currentDiff == null ? null : currentDiff.path(),
                diff == null ? null : diff.path())
            && Objects.equals(currentDiff == null ? null : currentDiff.oldContent(),
                diff == null ? null : diff.oldContent())
            && Objects.equals(currentDiff == null ? null : currentDiff.newContent(),
                diff == null ? null : diff.newContent());
        this.currentDiff = diff;
        if (!sameDiff) {
            parseWireframes(diff);
        }
        setCaptures(newCaptures);
    }

    public void setCaptures(List<VisualPreviewCapture> newCaptures) {
        String previousViewport = activeCapture == null ? null : activeCapture.viewport();
        this.captures = newCaptures == null ? List.of() : List.copyOf(newCaptures);
        if (this.captures.isEmpty()) {
            this.activeCapture = null;
        } else {
            VisualPreviewCapture chosen = null;
            if (previousViewport != null) {
                for (VisualPreviewCapture c : this.captures) {
                    if (previousViewport.equalsIgnoreCase(c.viewport())) {
                        chosen = c;
                        break;
                    }
                }
            }
            if (chosen == null) {
                for (VisualPreviewCapture c : this.captures) {
                    if ("desktop".equalsIgnoreCase(c.viewport())) {
                        chosen = c;
                        break;
                    }
                }
            }
            this.activeCapture = chosen != null ? chosen : this.captures.get(0);
        }
        rebuildViewportButtons();
        updateControls();
        canvas.revalidate();
        canvas.repaint();
    }

    public void clearImages() {
        imageCache.clear();
        canvas.repaint();
    }

    public void setCaptureImages(String captureId, BufferedImage before, BufferedImage after, BufferedImage diff) {
        if (captureId == null || captureId.isBlank()) {
            return;
        }
        imageCache.put(captureId, new ImageSet(before, after, diff));
        canvas.repaint();
    }

    public CompareMode getCompareMode() {
        return compareMode;
    }

    public void setCompareMode(CompareMode mode) {
        if (mode == null) {
            return;
        }
        this.compareMode = mode;
        updateControls();
        canvas.repaint();
    }

    public double getSliderPosition() {
        return sliderRatio;
    }

    public void setSliderPosition(double ratio) {
        this.sliderRatio = Math.max(0.02, Math.min(0.98, ratio));
        canvas.repaint();
    }

    public void selectViewport(String viewport) {
        if (viewport == null || captures.isEmpty()) {
            return;
        }
        for (VisualPreviewCapture c : captures) {
            if (viewport.equalsIgnoreCase(c.viewport())) {
                activeCapture = c;
                updateControls();
                canvas.repaint();
                if (onCaptureSelected != null) {
                    onCaptureSelected.accept(c);
                }
                return;
            }
        }
    }

    public VisualPreviewCapture getActiveCapture() {
        return activeCapture;
    }

    public List<VisualPreviewCapture> getCaptures() {
        return captures;
    }

    public boolean isWireframeMode() {
        return activeCapture == null;
    }

    public Banner getStaleBanner() {
        return staleBanner;
    }

    public JPanel getMetricsStrip() {
        return metricsStrip;
    }

    public JPanel getWireframeHintBar() {
        return wireframeHintBar;
    }

    public GitButton getSideBySideButton() {
        return sideBySideButton;
    }

    public GitButton getSliderButton() {
        return sliderButton;
    }

    public GitButton getPixelDiffButton() {
        return pixelDiffButton;
    }

    public GitButton getRefreshButton() {
        return refreshButton;
    }

    public List<GitButton> getViewportButtons() {
        return List.copyOf(viewportButtons);
    }

    public JComponent getCanvas() {
        return canvas;
    }

    // ------------------------------------------------------------------ toolbar & metrics

    private void rebuildViewportButtons() {
        viewportBar.removeAll();
        viewportButtons.clear();
        if (captures.isEmpty()) {
            JLabel modeTag = Ui.muted("Structural preview");
            modeTag.setName("visualWireframeLabel");
            viewportBar.add(modeTag);
        } else {
            for (VisualPreviewCapture c : captures) {
                String label = formatViewportLabel(c.viewport());
                GitButton btn = Ui.button(label, GitButton.Variant.SEGMENT, e -> selectViewport(c.viewport()));
                btn.setName("viewportButton_" + c.viewport());
                viewportButtons.add(btn);
                viewportBar.add(btn);
            }
        }
        Ui.applyChildren(viewportBar);
        viewportBar.revalidate();
        viewportBar.repaint();
    }

    private static String formatViewportLabel(String viewport) {
        if (viewport == null || viewport.isBlank()) {
            return "Preview";
        }
        String lower = viewport.toLowerCase(Locale.ROOT);
        if (lower.equals("desktop")) {
            return "Desktop";
        }
        if (lower.equals("mobile")) {
            return "Mobile";
        }
        return viewport;
    }

    private void updateControls() {
        boolean hasCapture = activeCapture != null;
        for (int i = 0; i < viewportButtons.size() && i < captures.size(); i++) {
            viewportButtons.get(i).setActive(activeCapture != null
                && Objects.equals(captures.get(i).id(), activeCapture.id()));
        }

        sideBySideButton.setEnabled(hasCapture);
        sliderButton.setEnabled(hasCapture);
        pixelDiffButton.setEnabled(hasCapture && activeCapture.hasDiffPng());
        if (hasCapture && compareMode == CompareMode.PIXEL_DIFF && !activeCapture.hasDiffPng()) {
            compareMode = CompareMode.SIDE_BY_SIDE;
        }
        sideBySideButton.setActive(compareMode == CompareMode.SIDE_BY_SIDE);
        sliderButton.setActive(compareMode == CompareMode.SLIDER);
        pixelDiffButton.setActive(compareMode == CompareMode.PIXEL_DIFF);

        staleBanner.setVisible(hasCapture && activeCapture.stale());
        if (hasCapture && activeCapture.stale()) {
            String capSha = shortSha(activeCapture.headSha());
            staleBanner.setText("Preview captured at " + (capSha.isEmpty() ? "an earlier commit" : capSha)
                + " is stale for the current HEAD \u2014 re-run capture to refresh.");
        }

        metricsStrip.setVisible(hasCapture);
        wireframeHintBar.setVisible(!hasCapture);
        if (hasCapture) {
            updateMetricsStrip(activeCapture);
        }
        revalidate();
    }

    private void updateMetricsStrip(VisualPreviewCapture capture) {
        GitThemePalette p = GitThemePalette.current();
        VisualPreviewMetrics m = capture.afterMetrics() != null ? capture.afterMetrics() : capture.beforeMetrics();
        if (m == null) {
            diffPctLabel.setText("Metrics unavailable");
            diffPctLabel.setForeground(p.textMuted());
            overflowLabel.setText("");
            consoleErrorsLabel.setText("");
            qualityWarningsLabel.setText("");
            renderTimeLabel.setText("");
        } else {
            diffPctLabel.setText(String.format(Locale.ROOT, "%.1f%% changed", m.pixelDiffPercent()));
            diffPctLabel.setForeground(m.pixelDiffPercent() > 0.05 ? p.text() : p.textMuted());

            overflowLabel.setText(m.horizontalOverflowPx() + "px overflow");
            overflowLabel.setForeground(m.horizontalOverflowPx() > 0 ? p.warning() : p.textMuted());

            int errs = m.consoleErrors();
            consoleErrorsLabel.setText(errs + (errs == 1 ? " console error" : " console errors"));
            consoleErrorsLabel.setForeground(errs > 0 ? p.danger() : p.success());

            int warns = m.qualityWarnings();
            qualityWarningsLabel.setText(warns + (warns == 1 ? " quality warning" : " quality warnings"));
            qualityWarningsLabel.setForeground(warns > 0 ? p.warning() : p.textMuted());

            renderTimeLabel.setText(m.renderTimeMs() + " ms");
            renderTimeLabel.setForeground(p.textMuted());
        }
        String renderer = capture.renderer() == null || capture.renderer().isBlank() ? "unknown renderer" : capture.renderer();
        rendererLabel.setText(renderer);
        rendererLabel.setForeground(p.textMuted());
    }

    private static String shortSha(String sha) {
        if (sha == null || sha.isBlank()) {
            return "";
        }
        return sha.length() <= 7 ? sha : sha.substring(0, 7);
    }

    private void installSliderMouseHandlers() {
        MouseAdapter adapter = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (activeCapture != null && compareMode == CompareMode.SLIDER && lastSliderFrame != null
                    && lastSliderFrame.contains(e.getPoint())) {
                    draggingSlider = true;
                    updateSliderFromX(e.getX());
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (draggingSlider) {
                    updateSliderFromX(e.getX());
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                draggingSlider = false;
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                if (activeCapture != null && compareMode == CompareMode.SLIDER && lastSliderFrame != null
                    && lastSliderFrame.contains(e.getPoint())) {
                    canvas.setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
                } else {
                    canvas.setCursor(Cursor.getDefaultCursor());
                }
            }
        };
        canvas.addMouseListener(adapter);
        canvas.addMouseMotionListener(adapter);
    }

    private void updateSliderFromX(int x) {
        if (lastSliderFrame == null || lastSliderFrame.width <= 0) {
            return;
        }
        double ratio = (x - lastSliderFrame.x) / (double) lastSliderFrame.width;
        setSliderPosition(ratio);
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        toolbar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(6, 12, 6, 10)));
        metricsStrip.setBorder(BorderFactory.createCompoundBorder(Ui.topLine(p.border()), Ui.pad(6, 12, 6, 12)));
        wireframeHintBar.setBorder(BorderFactory.createCompoundBorder(Ui.topLine(p.border()), Ui.pad(6, 12, 6, 12)));
        Ui.applyChildren(this);
        if (activeCapture != null) {
            updateMetricsStrip(activeCapture);
        }
        canvas.repaint();
    }

    // ------------------------------------------------------------------ Java2D canvas

    private final class Canvas extends JComponent {
        Canvas() {
            setOpaque(true);
            setName("perspectiveVisualCanvas");
        }

        @Override
        public Dimension getPreferredSize() {
            if (activeCapture == null) {
                return new Dimension(720, 420);
            }
            return new Dimension(720, 420);
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g2.setColor(p.bg());
                g2.fillRect(0, 0, getWidth(), getHeight());
                lastSliderFrame = null;

                if (activeCapture != null) {
                    paintCapture(g2, p);
                } else {
                    paintWireframes(g2, p);
                }
            } finally {
                g2.dispose();
            }
        }

        private void paintCapture(Graphics2D g2, GitThemePalette p) {
            ImageSet set = imageCache.get(activeCapture.id());
            BufferedImage before = set == null ? null : set.before;
            BufferedImage after = set == null ? null : set.after;
            BufferedImage diff = set == null ? null : set.diff;

            int w = getWidth();
            int h = getHeight();
            if (w <= 40 || h <= 40) {
                return;
            }
            if (set == null || (before == null && after == null && diff == null)) {
                drawCenteredNote(g2, p, w, h, "Loading visual preview\u2026");
                return;
            }

            switch (compareMode) {
                case SLIDER -> paintSlider(g2, p, w, h, before, after);
                case PIXEL_DIFF -> paintPixelDiff(g2, p, w, h, diff, after);
                default -> paintSideBySide(g2, p, w, h, before, after);
            }
        }

        private void paintSideBySide(Graphics2D g2, GitThemePalette p, int w, int h,
                                     BufferedImage before, BufferedImage after) {
            int availW = Math.max(80, (w - CANVAS_PAD * 2 - FRAME_GAP) / 2);
            int availH = Math.max(60, h - CANVAS_PAD * 2 - CAPTION_H);
            int refW = firstWidth(before, after, 1280);
            int refH = firstHeight(before, after, 720);
            Dimension fitted = fit(refW, refH, availW, availH);

            int totalW = fitted.width * 2 + FRAME_GAP;
            int startX = (w - totalW) / 2;
            int frameY = Math.max(CANVAS_PAD + CAPTION_H, (h - fitted.height + CAPTION_H) / 2);

            drawImageFrame(g2, p, startX, frameY, fitted.width, fitted.height, "Before", before, p.textMuted());
            drawImageFrame(g2, p, startX + fitted.width + FRAME_GAP, frameY, fitted.width, fitted.height,
                "After", after, p.accent());
        }

        private void paintSlider(Graphics2D g2, GitThemePalette p, int w, int h,
                                 BufferedImage before, BufferedImage after) {
            int availW = Math.max(100, w - CANVAS_PAD * 2);
            int availH = Math.max(60, h - CANVAS_PAD * 2 - CAPTION_H);
            int refW = firstWidth(after, before, 1280);
            int refH = firstHeight(after, before, 720);
            Dimension fitted = fit(refW, refH, availW, availH);

            int x = (w - fitted.width) / 2;
            int y = Math.max(CANVAS_PAD + CAPTION_H, (h - fitted.height + CAPTION_H) / 2);
            lastSliderFrame = new Rectangle(x, y, fitted.width, fitted.height);

            // captions
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11.5f));
            g2.setColor(p.textMuted());
            g2.drawString("Before (drag divider)", x, y - 7);
            FontMetrics fm = g2.getFontMetrics();
            String afterLabel = "After";
            g2.setColor(p.accent());
            g2.drawString(afterLabel, x + fitted.width - fm.stringWidth(afterLabel), y - 7);

            // subtle card frame behind images
            RoundRectangle2D card = new RoundRectangle2D.Float(x - 1, y - 1, fitted.width + 2, fitted.height + 2, 8, 8);
            g2.setColor(p.surfaceElevated());
            g2.fill(card);

            Shape oldClip = g2.getClip();
            g2.clipRect(x, y, fitted.width, fitted.height);

            // right side: After
            if (after != null) {
                g2.drawImage(after, x, y, fitted.width, fitted.height, null);
            } else {
                drawMissingImage(g2, p, x, y, fitted.width, fitted.height, "No after capture");
            }

            // left side clipped: Before
            int splitX = x + (int) Math.round(fitted.width * sliderRatio);
            g2.setClip(oldClip);
            g2.clipRect(x, y, Math.max(0, splitX - x), fitted.height);
            if (before != null) {
                g2.drawImage(before, x, y, fitted.width, fitted.height, null);
            } else {
                drawMissingImage(g2, p, x, y, fitted.width, fitted.height, "No before capture");
            }
            g2.setClip(oldClip);

            // frame border
            g2.setColor(p.border());
            g2.setStroke(new BasicStroke(1f));
            g2.draw(card);

            // divider line + draggable knob
            g2.setColor(p.accent());
            g2.setStroke(new BasicStroke(2f));
            g2.draw(new Line2D.Float(splitX, y, splitX, y + fitted.height));

            int knobR = 13;
            int knobY = y + fitted.height / 2;
            Ellipse2D knob = new Ellipse2D.Float(splitX - knobR, knobY - knobR, knobR * 2, knobR * 2);
            g2.setColor(p.surfaceElevated());
            g2.fill(knob);
            g2.setColor(p.accent());
            g2.setStroke(new BasicStroke(2f));
            g2.draw(knob);

            // subtle < > chevrons inside knob
            g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(p.text());
            g2.drawLine(splitX - 3, knobY - 4, splitX - 6, knobY);
            g2.drawLine(splitX - 6, knobY, splitX - 3, knobY + 4);
            g2.drawLine(splitX + 3, knobY - 4, splitX + 6, knobY);
            g2.drawLine(splitX + 6, knobY, splitX + 3, knobY + 4);
        }

        private void paintPixelDiff(Graphics2D g2, GitThemePalette p, int w, int h,
                                    BufferedImage diff, BufferedImage after) {
            BufferedImage img = diff != null ? diff : after;
            int legendH = 26;
            int availW = Math.max(100, w - CANVAS_PAD * 2);
            int availH = Math.max(60, h - CANVAS_PAD * 2 - CAPTION_H - legendH);
            int refW = img == null ? 1280 : img.getWidth();
            int refH = img == null ? 720 : img.getHeight();
            Dimension fitted = fit(refW, refH, availW, availH);

            int x = (w - fitted.width) / 2;
            int y = Math.max(CANVAS_PAD + CAPTION_H, (h - fitted.height + CAPTION_H - legendH) / 2);

            drawImageFrame(g2, p, x, y, fitted.width, fitted.height,
                diff != null ? "Pixel diff" : "After (no diff image)", img, p.danger());

            // compact legend swatch below frame
            int ly = y + fitted.height + 12;
            g2.setColor(p.danger());
            g2.fill(new RoundRectangle2D.Float(x, ly, 12, 12, 3, 3));
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11.5f));
            g2.setColor(p.textMuted());
            g2.drawString("Changed pixels", x + 18, ly + 10);
        }

        private void drawImageFrame(Graphics2D g2, GitThemePalette p, int x, int y, int w, int h,
                                    String caption, BufferedImage img, Color captionColor) {
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11.5f));
            g2.setColor(captionColor);
            g2.drawString(caption, x, y - 7);

            RoundRectangle2D card = new RoundRectangle2D.Float(x - 1, y - 1, w + 2, h + 2, 8, 8);
            g2.setColor(p.surfaceElevated());
            g2.fill(card);
            Shape oldClip = g2.getClip();
            g2.clip(new RoundRectangle2D.Float(x, y, w, h, 7, 7));
            if (img != null) {
                g2.drawImage(img, x, y, w, h, null);
            } else {
                drawMissingImage(g2, p, x, y, w, h, "No capture");
            }
            g2.setClip(oldClip);
            g2.setColor(p.border());
            g2.setStroke(new BasicStroke(1f));
            g2.draw(card);
        }

        private void drawMissingImage(Graphics2D g2, GitThemePalette p, int x, int y, int w, int h, String label) {
            g2.setColor(p.surface());
            g2.fillRect(x, y, w, h);
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11.5f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(p.textMuted());
            g2.drawString(label, x + (w - fm.stringWidth(label)) / 2, y + h / 2 + fm.getAscent() / 2);
        }

        private void drawCenteredNote(Graphics2D g2, GitThemePalette p, int w, int h, String text) {
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 12.5f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(p.textMuted());
            g2.drawString(text, (w - fm.stringWidth(text)) / 2, h / 2 + fm.getAscent() / 2);
        }

        // -------------------------------------------------------------- wireframe fallback

        private void paintWireframes(Graphics2D g2, GitThemePalette p) {
            int w = getWidth();
            int h = getHeight();
            if (oldTree == null && newTree == null) {
                drawCenteredNote(g2, p, w, h, "No Perspective view JSON available to preview");
                return;
            }
            int availW = Math.max(120, (w - CANVAS_PAD * 2 - FRAME_GAP) / 2);
            int availH = Math.max(100, h - CANVAS_PAD * 2 - CAPTION_H - 26);

            int refW = Math.max(oldTree == null ? 0 : oldTree.width, newTree == null ? 0 : newTree.width);
            int refH = Math.max(oldTree == null ? 0 : oldTree.height, newTree == null ? 0 : newTree.height);
            if (refW <= 0) refW = 1280;
            if (refH <= 0) refH = 720;

            Dimension fitted = fit(refW, refH, availW, Math.min(availH, Math.max(220, availH)));
            int totalW = fitted.width * 2 + FRAME_GAP;
            int startX = (w - totalW) / 2;
            int frameY = Math.max(CANVAS_PAD + CAPTION_H, (h - fitted.height + CAPTION_H - 24) / 2);

            drawWireframeBox(g2, p, startX, frameY, fitted.width, fitted.height,
                "Before (" + refW + "\u00d7" + refH + ")", oldTree, false);
            drawWireframeBox(g2, p, startX + fitted.width + FRAME_GAP, frameY, fitted.width, fitted.height,
                "After (" + refW + "\u00d7" + refH + ")", newTree, true);

            // Legend row
            int ly = frameY + fitted.height + 12;
            int lx = startX;
            lx = drawLegendItem(g2, p, lx, ly, p.success(), "Added");
            lx = drawLegendItem(g2, p, lx, ly, p.warning(), "Modified");
            drawLegendItem(g2, p, lx, ly, p.danger(), "Removed");
        }

        private int drawLegendItem(Graphics2D g2, GitThemePalette p, int x, int y, Color swatch, String text) {
            g2.setColor(swatch);
            g2.fill(new RoundRectangle2D.Float(x, y + 1, 10, 10, 3, 3));
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(p.textMuted());
            g2.drawString(text, x + 15, y + 10);
            return x + 15 + fm.stringWidth(text) + 16;
        }

        private void drawWireframeBox(Graphics2D g2, GitThemePalette p, int x, int y, int w, int h,
                                      String caption, WireframeTree tree, boolean isAfter) {
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11.5f));
            g2.setColor(isAfter ? p.accent() : p.textMuted());
            g2.drawString(caption, x, y - 7);

            RoundRectangle2D card = new RoundRectangle2D.Float(x, y, w, h, 8, 8);
            g2.setColor(p.surface());
            g2.fill(card);
            g2.setColor(p.border());
            g2.setStroke(new BasicStroke(1f));
            g2.draw(card);

            if (tree == null || tree.root == null) {
                drawMissingImage(g2, p, x + 1, y + 1, w - 2, h - 2,
                    isAfter ? "View deleted" : "New view");
                return;
            }
            Shape oldClip = g2.getClip();
            g2.clip(new RoundRectangle2D.Float(x + 2, y + 2, w - 4, h - 4, 6, 6));
            paintNode(g2, p, tree.root, x + 10, y + 10, Math.max(40, w - 20), Math.max(40, h - 20), isAfter);
            g2.setClip(oldClip);
        }

        private void paintNode(Graphics2D g2, GitThemePalette p, WireNode node,
                               int x, int y, int w, int h, boolean isAfter) {
            if (w < 16 || h < 14) {
                return;
            }
            String status = componentStatuses.getOrDefault(node.path, "UNCHANGED");
            Color stroke = p.border();
            Color fill = p.surfaceElevated();
            if ("ADDED".equals(status) && isAfter) {
                stroke = p.success();
                fill = Ui.blend(p.success(), p.surface(), 0.16f);
            } else if ("REMOVED".equals(status) && !isAfter) {
                stroke = p.danger();
                fill = Ui.blend(p.danger(), p.surface(), 0.16f);
            } else if ("MODIFIED".equals(status)) {
                stroke = p.warning();
                fill = Ui.blend(p.warning(), p.surface(), 0.13f);
            }

            RoundRectangle2D rect = new RoundRectangle2D.Float(x, y, w, h, 5, 5);
            g2.setColor(fill);
            g2.fill(rect);
            g2.setColor(stroke);
            g2.setStroke(new BasicStroke("UNCHANGED".equals(status) ? 1f : 1.5f));
            g2.draw(rect);

            // label row
            g2.setFont(GitThemePalette.uiFont(Font.BOLD, 10.5f));
            FontMetrics fm = g2.getFontMetrics();
            String display = node.name == null || node.name.isBlank() ? shortType(node.type) : node.name;
            int headerH = Math.min(h, 20);
            int textMaxW = Math.max(12, w - 12);
            if (!node.bindings.isEmpty() && w > 88) {
                String badge = node.bindings.get(0);
                Font badgeFont = GitThemePalette.uiFont(Font.PLAIN, 9.5f);
                FontMetrics bfm = g2.getFontMetrics(badgeFont);
                int bw = bfm.stringWidth(badge) + 8;
                int bx = x + w - bw - 5;
                int by = y + 3;
                g2.setColor(p.accentBg());
                g2.fill(new RoundRectangle2D.Float(bx, by, bw, 13, 4, 4));
                g2.setFont(badgeFont);
                g2.setColor(p.accent());
                g2.drawString(badge, bx + 4, by + 10);
                textMaxW = Math.max(12, bx - x - 10);
                g2.setFont(GitThemePalette.uiFont(Font.BOLD, 10.5f));
            }
            g2.setColor(p.text());
            g2.drawString(Ui.ellipsizeEnd(fm, display, textMaxW), x + 6, y + 13);

            if (node.children.isEmpty()) {
                if (h >= 34 && node.subtitle != null && !node.subtitle.isBlank()) {
                    g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 10f));
                    g2.setColor(p.textMuted());
                    g2.drawString(Ui.ellipsizeEnd(g2.getFontMetrics(), node.subtitle, Math.max(12, w - 12)),
                        x + 6, y + 28);
                }
                return;
            }

            int innerX = x + 6;
            int innerY = y + headerH + 4;
            int innerW = Math.max(16, w - 12);
            int innerH = Math.max(16, h - headerH - 10);
            int count = node.children.size();
            int gap = 6;
            if (node.isRow) {
                int cw = Math.max(18, (innerW - gap * (count - 1)) / count);
                for (int i = 0; i < count; i++) {
                    paintNode(g2, p, node.children.get(i), innerX + i * (cw + gap), innerY, cw, innerH, isAfter);
                }
            } else {
                int ch = Math.max(18, (innerH - gap * (count - 1)) / count);
                for (int i = 0; i < count; i++) {
                    paintNode(g2, p, node.children.get(i), innerX, innerY + i * (ch + gap), innerW, ch, isAfter);
                }
            }
        }
    }

    private static int firstWidth(BufferedImage a, BufferedImage b, int fallback) {
        if (a != null) return a.getWidth();
        if (b != null) return b.getWidth();
        return fallback;
    }

    private static int firstHeight(BufferedImage a, BufferedImage b, int fallback) {
        if (a != null) return a.getHeight();
        if (b != null) return b.getHeight();
        return fallback;
    }

    private static Dimension fit(int srcW, int srcH, int maxW, int maxH) {
        if (srcW <= 0 || srcH <= 0) {
            return new Dimension(maxW, maxH);
        }
        double scale = Math.min(maxW / (double) srcW, maxH / (double) srcH);
        int fw = Math.max(24, (int) Math.round(srcW * scale));
        int fh = Math.max(24, (int) Math.round(srcH * scale));
        return new Dimension(fw, fh);
    }

    private static String shortType(String type) {
        if (type == null || type.isBlank()) {
            return "component";
        }
        int dot = type.lastIndexOf('.');
        return dot >= 0 && dot + 1 < type.length() ? type.substring(dot + 1) : type;
    }

    // ------------------------------------------------------------------ Perspective view.json parser

    private record WireframeTree(int width, int height, WireNode root) {}

    private static final class WireNode {
        final String path;
        final String type;
        final String name;
        final String subtitle;
        final boolean isRow;
        final List<String> bindings;
        final String signature;
        final List<WireNode> children;

        WireNode(String path, String type, String name, String subtitle, boolean isRow,
                 List<String> bindings, String signature, List<WireNode> children) {
            this.path = path;
            this.type = type;
            this.name = name;
            this.subtitle = subtitle;
            this.isRow = isRow;
            this.bindings = bindings;
            this.signature = signature;
            this.children = children;
        }
    }

    private void parseWireframes(DiffResponse diff) {
        oldTree = diff == null ? null : parseViewJson(diff.oldContent());
        newTree = diff == null ? null : parseViewJson(diff.newContent());
        Map<String, String> oldMap = new LinkedHashMap<>();
        Map<String, String> newMap = new LinkedHashMap<>();
        if (oldTree != null && oldTree.root != null) {
            collectSignatures(oldTree.root, oldMap);
        }
        if (newTree != null && newTree.root != null) {
            collectSignatures(newTree.root, newMap);
        }
        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(oldMap.keySet());
        keys.addAll(newMap.keySet());
        Map<String, String> statuses = new LinkedHashMap<>();
        for (String key : keys) {
            String o = oldMap.get(key);
            String n = newMap.get(key);
            if (o == null) {
                statuses.put(key, "ADDED");
            } else if (n == null) {
                statuses.put(key, "REMOVED");
            } else if (!o.equals(n)) {
                statuses.put(key, "MODIFIED");
            } else {
                statuses.put(key, "UNCHANGED");
            }
        }
        componentStatuses = statuses;
    }

    private static void collectSignatures(WireNode node, Map<String, String> out) {
        out.put(node.path, node.signature);
        for (WireNode child : node.children) {
            collectSignatures(child, out);
        }
    }

    private static WireframeTree parseViewJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                return null;
            }
            JsonObject view = parsed.getAsJsonObject();
            int width = 1280;
            int height = 720;
            if (view.has("props") && view.get("props").isJsonObject()) {
                JsonObject props = view.getAsJsonObject("props");
                if (props.has("defaultSize") && props.get("defaultSize").isJsonObject()) {
                    JsonObject size = props.getAsJsonObject("defaultSize");
                    width = intOr(size, "width", width);
                    height = intOr(size, "height", height);
                }
            }
            if (!view.has("root") || !view.get("root").isJsonObject()) {
                return null;
            }
            WireNode root = parseNode("root", view.getAsJsonObject("root"));
            return new WireframeTree(width, height, root);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static WireNode parseNode(String path, JsonObject obj) {
        String type = stringOr(obj, "type", "");
        String name = "";
        if (obj.has("meta") && obj.get("meta").isJsonObject()) {
            name = stringOr(obj.getAsJsonObject("meta"), "name", "");
        }
        String subtitle = "";
        boolean isRow = true;
        if (obj.has("props") && obj.get("props").isJsonObject()) {
            JsonObject props = obj.getAsJsonObject("props");
            String dir = stringOr(props, "direction", "row");
            isRow = !"column".equalsIgnoreCase(dir);
            if (props.has("text") && props.get("text").isJsonPrimitive()) {
                subtitle = props.get("text").getAsString();
            } else if (props.has("path") && props.get("path").isJsonPrimitive()) {
                subtitle = props.get("path").getAsString();
            }
        }
        if (subtitle.isBlank()) {
            subtitle = shortType(type);
        }
        List<String> bindings = new ArrayList<>();
        if (obj.has("propConfig") && obj.get("propConfig").isJsonObject()) {
            JsonObject pc = obj.getAsJsonObject("propConfig");
            for (Map.Entry<String, JsonElement> entry : pc.entrySet()) {
                if (entry.getValue().isJsonObject() && entry.getValue().getAsJsonObject().has("binding")) {
                    JsonElement bEl = entry.getValue().getAsJsonObject().get("binding");
                    if (bEl.isJsonObject()) {
                        bindings.add(stringOr(bEl.getAsJsonObject(), "type", "binding"));
                    }
                }
            }
        }
        // Signature excludes children so parent isn't marked modified just because a child changed.
        JsonObject sigObj = obj.deepCopy();
        sigObj.remove("children");
        String signature = sigObj.toString();

        List<WireNode> children = new ArrayList<>();
        if (obj.has("children") && obj.get("children").isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray("children");
            for (int i = 0; i < arr.size(); i++) {
                JsonElement el = arr.get(i);
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject child = el.getAsJsonObject();
                String childName = "";
                if (child.has("meta") && child.get("meta").isJsonObject()) {
                    childName = stringOr(child.getAsJsonObject("meta"), "name", "");
                }
                String segment = childName.isBlank() ? String.valueOf(i) : childName;
                children.add(parseNode(path + "/" + segment, child));
            }
        }
        return new WireNode(path, type, name, subtitle, isRow, bindings, signature, children);
    }

    private static int intOr(JsonObject obj, String key, int fallback) {
        try {
            if (obj.has(key) && obj.get(key).isJsonPrimitive()) {
                return obj.get(key).getAsInt();
            }
        } catch (RuntimeException ignored) {
            // keep fallback
        }
        return fallback;
    }

    private static String stringOr(JsonObject obj, String key, String fallback) {
        if (obj.has(key) && obj.get(key).isJsonPrimitive()) {
            return obj.get(key).getAsString();
        }
        return fallback;
    }
}
