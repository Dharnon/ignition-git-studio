package io.rungsmith.ignition.gitstudio.designer.ui;

import com.github.difflib.DiffUtils;
import com.github.difflib.patch.AbstractDelta;
import com.github.difflib.patch.Patch;
import io.rungsmith.ignition.gitstudio.common.ignition.SemanticIgnitionDiff;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticDiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffLine;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewCapture;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Diff viewer with a {@code Visual | Semantic | Split | Unified} segmented toggle. Visual is shown for Perspective
 * {@code view.json} resources (PNG captures when available, structural wireframe fallback otherwise); Split / Unified
 * are built on two / one {@link RSyntaxTextArea} editors with synchronized scrolling, language syntax highlighting and
 * palette-driven line backgrounds; Semantic (JSON resources) lists Ignition-aware changes grouped by component path.
 */
public final class DiffViewerPanel extends JPanel implements Themed {

    public enum Mode { VISUAL, SEMANTIC, SPLIT, UNIFIED }

    static final byte CTX = 0;
    static final byte ADD = 1;
    static final byte DEL = 2;
    static final byte PAD = 3;
    static final byte HUNK = 4;

    private static final String CARD_VISUAL = "visual";
    private static final String CARD_SPLIT = "split";
    private static final String CARD_UNIFIED = "unified";
    private static final String CARD_SEMANTIC = "semantic";
    private static final String CARD_MESSAGE = "message";

    /** One rendered text row. */
    record Row(String text, int oldNum, int newNum, byte kind) {}

    /** Aligned model for both views. */
    static final class Model {
        final List<Row> left = new ArrayList<>();
        final List<Row> right = new ArrayList<>();
        final List<Row> unified = new ArrayList<>();
    }

    private final JLabel pathLabel = Ui.bold(Ui.label(""));
    private final JLabel pathIcon = new JLabel();
    private final Pill langPill = Pill.neutral("", null);
    private final Pill addPill = Pill.success("+0", null);
    private final Pill delPill = Pill.danger("\u22120", null);
    private final GitButton visualButton;
    private final GitButton semanticButton;
    private final GitButton splitButton;
    private final GitButton unifiedButton;
    private final PerspectiveVisualDiffPanel visualPanel = new PerspectiveVisualDiffPanel();
    private final SemanticDiffView semanticView = new SemanticDiffView();
    private final JPanel header = Ui.panel(new BorderLayout(12, 0), Ui.Surface.ELEVATED);
    private final JPanel truncatedBanner = Ui.panel(new BorderLayout(8, 0), Ui.Surface.NONE);
    private final JLabel truncatedLabel = Ui.label("");
    private final CardLayout cards = new CardLayout();
    private final JPanel body = Ui.panel(cards, Ui.Surface.BG);

    private final RSyntaxTextArea leftArea = createArea();
    private final RSyntaxTextArea rightArea = createArea();
    private final RSyntaxTextArea unifiedArea = createArea();
    private final JScrollPane leftScroll = scrollFor(leftArea);
    private final JScrollPane rightScroll = scrollFor(rightArea);
    private final JScrollPane unifiedScroll = scrollFor(unifiedArea);
    private final Gutter leftGutter = new Gutter(leftArea, false, true);
    private final Gutter rightGutter = new Gutter(rightArea, false, false);
    private final Gutter unifiedGutter = new Gutter(unifiedArea, true, false);
    private final JLabel leftTitle = Ui.mono(Ui.label(""));
    private final JLabel rightTitle = Ui.mono(Ui.label(""));
    private final JLabel messageIcon = new JLabel();
    private final JLabel messageTitle = Ui.title("");
    private final JLabel messageDetail = Ui.muted("");

    private final JPanel leftTitleBar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final JPanel rightTitleBar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);

    private DiffResponse current;
    private Model model;
    /** The mode the user asked for; Semantic silently falls back to Split when the file has no semantic diff. */
    private Mode preferredMode = Mode.SEMANTIC;
    private SemanticDiffResponse semantic;
    private List<VisualPreviewCapture> visualCaptures = List.of();
    private boolean autoSelectVisual = true;
    private boolean syncing;
    private Ui.Tone messageTone = Ui.Tone.MUTED;
    private boolean messageActive;
    private String messageKind = "empty";
    private int highlightedRows;

    public DiffViewerPanel() {
        super(new BorderLayout());
        visualButton = Ui.button("Visual", GitButton.Variant.SEGMENT, e -> setMode(Mode.VISUAL));
        semanticButton = Ui.button("Semantic", GitButton.Variant.SEGMENT, e -> setMode(Mode.SEMANTIC));
        splitButton = Ui.button("Split", GitButton.Variant.SEGMENT, e -> setMode(Mode.SPLIT));
        unifiedButton = Ui.button("Unified", GitButton.Variant.SEGMENT, e -> setMode(Mode.UNIFIED));
        visualButton.setName("visualModeButton");
        semanticButton.setName("semanticModeButton");
        splitButton.setName("splitModeButton");
        unifiedButton.setName("unifiedModeButton");
        visualButton.setToolTipText("Visual Perspective diff (rendered captures or structural layout preview)");
        visualButton.setVisible(false);
        semanticButton.setToolTipText("Ignition-aware changes: components, properties and bindings");
        splitButton.setActive(true);

        // header
        JPanel left = Ui.panel(new BorderLayout(8, 0), Ui.Surface.NONE);
        left.add(pathIcon, BorderLayout.WEST);
        left.add(pathLabel, BorderLayout.CENTER);
        JPanel leftTail = Ui.panel(new FlowLayout(FlowLayout.LEFT, 6, 0), Ui.Surface.NONE);
        leftTail.add(langPill);
        leftTail.add(addPill);
        leftTail.add(delPill);
        left.add(leftTail, BorderLayout.EAST);

        JPanel right = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 6, 0), Ui.Surface.NONE);
        right.add(visualButton);
        right.add(semanticButton);
        right.add(splitButton);
        right.add(unifiedButton);
        header.setBorder(BorderFactory.createCompoundBorder(
            Ui.bottomLine(GitThemePalette.current().border()), Ui.pad(6, 12, 6, 8)));
        header.add(left, BorderLayout.CENTER);
        header.add(right, BorderLayout.EAST);

        // truncated banner
        truncatedBanner.add(new JLabel(GitIcons.warning(14, GitThemePalette.current().warning())), BorderLayout.WEST);
        truncatedBanner.add(truncatedLabel, BorderLayout.CENTER);
        truncatedBanner.setVisible(false);

        // split body
        leftTitleBar.add(leftTitle, BorderLayout.CENTER);
        rightTitleBar.add(rightTitle, BorderLayout.CENTER);
        JPanel leftPane = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        leftPane.add(leftTitleBar, BorderLayout.NORTH);
        leftPane.add(leftScroll, BorderLayout.CENTER);
        JPanel rightPane = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        rightPane.add(rightTitleBar, BorderLayout.NORTH);
        rightPane.add(rightScroll, BorderLayout.CENTER);
        JPanel splitPane = Ui.panel(new GridLayout(1, 2, 1, 0), Ui.Surface.BG);
        splitPane.add(leftPane);
        splitPane.add(rightPane);

        leftScroll.setRowHeaderView(leftGutter);
        rightScroll.setRowHeaderView(rightGutter);
        unifiedScroll.setRowHeaderView(unifiedGutter);
        link(leftScroll.getVerticalScrollBar(), rightScroll.getVerticalScrollBar());
        link(leftScroll.getHorizontalScrollBar(), rightScroll.getHorizontalScrollBar());

        // message body
        JPanel message = Ui.panel(new GridBagLayout(), Ui.Surface.BG);
        JPanel stack = Ui.panel(new BorderLayout(0, 8), Ui.Surface.NONE);
        messageIcon.setHorizontalAlignment(SwingConstants.CENTER);
        messageTitle.setHorizontalAlignment(SwingConstants.CENTER);
        messageDetail.setHorizontalAlignment(SwingConstants.CENTER);
        stack.add(messageIcon, BorderLayout.NORTH);
        JPanel texts = Ui.panel(new BorderLayout(0, 4), Ui.Surface.NONE);
        texts.add(messageTitle, BorderLayout.NORTH);
        texts.add(messageDetail, BorderLayout.CENTER);
        stack.add(texts, BorderLayout.CENTER);
        GridBagConstraints gbc = new GridBagConstraints();
        message.add(stack, gbc);

        body.add(visualPanel, CARD_VISUAL);
        body.add(splitPane, CARD_SPLIT);
        body.add(unifiedScroll, CARD_UNIFIED);
        body.add(semanticView, CARD_SEMANTIC);
        body.add(message, CARD_MESSAGE);

        JPanel north = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        north.add(header, BorderLayout.NORTH);
        north.add(truncatedBanner, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);

        showEmpty();
        applyTheme();
    }

    // ------------------------------------------------------------------ construction helpers

    /**
     * RSyntaxTextArea reads its font metrics from {@code getGraphics()} on first paint, which is null for components
     * that are not displayable yet (offscreen rendering, snapshot tests). Fall back to a scratch image graphics.
     */
    static final class DiffTextArea extends RSyntaxTextArea {
        private static final java.awt.image.BufferedImage SCRATCH =
            new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);

        @Override
        public Graphics getGraphics() {
            Graphics g = super.getGraphics();
            return g != null ? g : SCRATCH.createGraphics();
        }
    }

    static RSyntaxTextArea createArea() {
        RSyntaxTextArea area = new DiffTextArea();
        area.setEditable(false);
        area.setCodeFoldingEnabled(false);
        area.setHighlightCurrentLine(false);
        area.setBracketMatchingEnabled(false);
        area.setMarkOccurrences(false);
        area.setPaintTabLines(false);
        area.setAntiAliasingEnabled(true);
        area.setAnimateBracketMatching(false);
        area.setHyperlinksEnabled(false);
        area.setLineWrap(false);
        area.setTabSize(4);
        area.setMarginLineEnabled(false);
        area.setCaretPosition(0);
        area.setMargin(new java.awt.Insets(2, 8, 2, 8));
        return area;
    }

    private static JScrollPane scrollFor(RSyntaxTextArea area) {
        JScrollPane sp = new JScrollPane(area, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        sp.getVerticalScrollBar().setUnitIncrement(18);
        sp.getHorizontalScrollBar().setUnitIncrement(18);
        Ui.borderless(sp);
        return sp;
    }

    private void link(JScrollBar a, JScrollBar b) {
        a.addAdjustmentListener(e -> {
            if (!syncing) {
                syncing = true;
                try {
                    b.setValue(a.getValue());
                } finally {
                    syncing = false;
                }
            }
        });
        b.addAdjustmentListener(e -> {
            if (!syncing) {
                syncing = true;
                try {
                    a.setValue(b.getValue());
                } finally {
                    syncing = false;
                }
            }
        });
    }

    // ------------------------------------------------------------------ public API

    public void setMode(Mode newMode) {
        if (newMode == null) {
            return;
        }
        this.preferredMode = newMode;
        this.autoSelectVisual = (newMode == Mode.VISUAL);
        updateModeButtons();
        showCurrentCard();
    }

    /** The mode actually displayed (Visual / Semantic fall back when unavailable for the current file). */
    public Mode getMode() {
        return effectiveMode();
    }

    /** The mode the user selected (kept across files). */
    public Mode getPreferredMode() {
        return preferredMode;
    }

    private boolean semanticAvailable() {
        return semantic != null && semantic.supported() && semantic.changes() != null && !semantic.changes().isEmpty()
            && !messageActive;
    }

    private boolean visualAvailable() {
        return !messageActive && isPerspectiveView(current, semantic);
    }

    static boolean isPerspectiveView(DiffResponse r, SemanticDiffResponse s) {
        if (r != null && r.path() != null) {
            String norm = r.path().replace('\\', '/').toLowerCase(Locale.ROOT);
            if (norm.contains("com.inductiveautomation.perspective/views/") && norm.endsWith("/view.json")) {
                return true;
            }
        }
        if (s != null && s.resourceType() != null) {
            String rt = s.resourceType().trim();
            if ("Perspective View".equalsIgnoreCase(rt) || "PERSPECTIVE_VIEW".equalsIgnoreCase(rt)) {
                return true;
            }
        }
        return false;
    }

    private Mode effectiveMode() {
        if (preferredMode == Mode.VISUAL) {
            if (visualAvailable()) {
                return Mode.VISUAL;
            }
            return semanticAvailable() ? Mode.SEMANTIC : Mode.SPLIT;
        }
        if (preferredMode == Mode.SEMANTIC) {
            return semanticAvailable() ? Mode.SEMANTIC : Mode.SPLIT;
        }
        return preferredMode;
    }

    private void updateModeButtons() {
        Mode eff = effectiveMode();
        boolean visual = visualAvailable();
        boolean showLineCounts = eff != Mode.SEMANTIC && eff != Mode.VISUAL
            && current != null && !messageActive && !current.binary();
        addPill.setVisible(showLineCounts);
        delPill.setVisible(showLineCounts);
        visualButton.setVisible(visual);
        visualButton.setEnabled(visual);
        visualButton.setActive(eff == Mode.VISUAL);
        semanticButton.setActive(eff == Mode.SEMANTIC);
        splitButton.setActive(eff == Mode.SPLIT);
        unifiedButton.setActive(eff == Mode.UNIFIED);
        semanticButton.setEnabled(semanticAvailable());
    }

    /** Supplies Perspective visual preview captures for the currently displayed view. */
    public void setVisualPreviews(List<VisualPreviewCapture> captures) {
        this.visualCaptures = captures == null ? List.of() : List.copyOf(captures);
        visualPanel.setState(current, this.visualCaptures);
        if (visualAvailable() && !this.visualCaptures.isEmpty() && autoSelectVisual) {
            preferredMode = Mode.VISUAL;
        }
        showCurrentCard();
    }

    /** Supplies lazily decoded PNG images for one visual preview capture. */
    public void setVisualPreviewImages(String captureId, BufferedImage before, BufferedImage after, BufferedImage diff) {
        visualPanel.setCaptureImages(captureId, before, after, diff);
    }

    public boolean isVisualAvailable() {
        return visualAvailable();
    }

    public PerspectiveVisualDiffPanel visualPanel() {
        return visualPanel;
    }

    public GitButton visualButton() {
        return visualButton;
    }

    /** The semantic diff of the current file, or null when the file is not a semantic-capable JSON resource. */
    public SemanticDiffResponse getSemantic() {
        return semantic;
    }

    public boolean isSemanticAvailable() {
        return semanticAvailable();
    }

    public SemanticDiffView semanticView() {
        return semanticView;
    }

    public GitButton semanticButton() {
        return semanticButton;
    }

    public GitButton splitButton() {
        return splitButton;
    }

    public GitButton unifiedButton() {
        return unifiedButton;
    }

    public DiffResponse getCurrent() {
        return current;
    }

    public RSyntaxTextArea leftArea() {
        return leftArea;
    }

    public RSyntaxTextArea rightArea() {
        return rightArea;
    }

    public RSyntaxTextArea unifiedArea() {
        return unifiedArea;
    }

    /** Number of highlighted (non-context) rows in the aligned split model; useful for tests. */
    public int highlightedRowCount() {
        return highlightedRows;
    }

    public boolean isShowingMessage() {
        return messageActive;
    }

    public String messageKind() {
        return messageKind;
    }

    public void showEmpty() {
        showMessage("empty", "Select a file to view its diff", "Choose a changed file to compare the old and new "
            + "versions side by side.", Ui.Tone.MUTED);
    }

    public void showLoading(String path) {
        pathLabel.setText(path == null ? "" : path);
        showMessage("loading", "Loading diff\u2026", path == null ? "" : path, Ui.Tone.MUTED);
    }

    public void showMessage(String kind, String title, String detail, Ui.Tone tone) {
        current = null;
        pathLabel.setToolTipText(null);
        model = null;
        semantic = null;
        messageActive = true;
        messageKind = kind;
        messageTone = tone == null ? Ui.Tone.MUTED : tone;
        messageTitle.setText(title);
        messageDetail.setText(detail == null ? "" : detail);
        addPill.setVisible(false);
        delPill.setVisible(false);
        langPill.setVisible(false);
        truncatedBanner.setVisible(false);
        visualButton.setVisible(false);
        visualButton.setEnabled(false);
        visualCaptures = List.of();
        visualPanel.clearImages();
        visualPanel.setState(null, List.of());
        splitButton.setEnabled(false);
        unifiedButton.setEnabled(false);
        semanticButton.setEnabled(false);
        if (!"loading".equals(kind)) {
            pathLabel.setText(kind.equals("empty") ? "Diff" : pathLabel.getText());
        }
        refreshMessageIcon();
        cards.show(body, CARD_MESSAGE);
        revalidate();
        repaint();
    }

    public void showError(String path, String detail) {
        pathLabel.setText(path == null ? "Diff" : path);
        showMessage("error", "Unable to load diff", detail, Ui.Tone.DANGER);
    }

    public void showDiff(DiffResponse r) {
        showDiff(r, null);
    }

    /**
     * Shows {@code r}. {@code semanticOverride} (e.g. fetched with {@code diff.semantic}) replaces the locally computed
     * semantic diff of JSON resources.
     */
    public void showDiff(DiffResponse r, SemanticDiffResponse semanticOverride) {
        if (r == null) {
            showEmpty();
            return;
        }
        current = r;
        messageActive = false;
        messageKind = "diff";
        String path = r.path() == null ? "" : r.path();
        pathLabel.setToolTipText(path);
        int views = path.indexOf("/views/");
        pathLabel.setText(views < 0 ? path : path.substring(views + 1));
        pathIcon.setIcon(GitIcons.diff(15, GitThemePalette.current().accent()));
        splitButton.setEnabled(true);
        unifiedButton.setEnabled(true);
        addPill.setText("+" + r.additions());
        delPill.setText("\u2212" + r.deletions());
        addPill.setVisible(false);
        delPill.setVisible(false);
        String lang = r.language() == null || r.language().isBlank() ? "text" : r.language().toLowerCase();
        langPill.setText(lang);
        langPill.setVisible(true);
        leftTitle.setText(r.oldLabel() == null ? "old" : shortenShas(r.oldLabel()));
        rightTitle.setText(r.newLabel() == null ? "new" : shortenShas(r.newLabel()));

        semantic = null;
        if (r.binary()) {
            model = null;
            showBinary(r);
            return;
        }
        semantic = semanticOverride != null ? semanticOverride : computeSemantic(r);
        semanticView.setDiff(semantic);
        visualCaptures = List.of();
        autoSelectVisual = true;
        visualPanel.clearImages();
        visualPanel.setState(r, List.of());
        List<DiffLine> lines = r.lines();
        if (lines == null || lines.isEmpty()) {
            lines = computeLines(r.oldContent(), r.newContent());
        }
        if (lines.isEmpty()) {
            model = null;
            semantic = null;
            messageActive = true;
            messageKind = "nochanges";
            messageTitle.setText("No textual changes");
            messageDetail.setText("Both sides are identical.");
            messageTone = Ui.Tone.MUTED;
            refreshMessageIcon();
            truncatedBanner.setVisible(false);
            cards.show(body, CARD_MESSAGE);
            revalidate();
            repaint();
            return;
        }
        truncatedBanner.setVisible(r.truncated());
        truncatedLabel.setText("Diff truncated for display \u2014 only the first part of this file is shown.");
        model = buildModel(lines);
        applyModel(r.language());
        showCurrentCard();
        revalidate();
        repaint();
    }

    private static final java.util.regex.Pattern FULL_SHA = java.util.regex.Pattern.compile("\\b[0-9a-fA-F]{40}\\b");

    /** Shortens every 40-character commit id in a label (e.g. "3f2a…^") to its 7-character form. */
    public static String shortenShas(String label) {
        if (label == null) {
            return null;
        }
        return FULL_SHA.matcher(label).replaceAll(m -> m.group().substring(0, 7));
    }

    private void showBinary(DiffResponse r) {
        semantic = null;
        messageActive = true;
        messageKind = "binary";
        messageTone = Ui.Tone.MUTED;
        messageTitle.setText("Binary file \u2014 no text preview");
        messageDetail.setText((r.oldLabel() == null ? "" : shortenShas(r.oldLabel())) + "  \u2192  "
            + (r.newLabel() == null ? "" : shortenShas(r.newLabel())));
        truncatedBanner.setVisible(false);
        refreshMessageIcon();
        cards.show(body, CARD_MESSAGE);
        revalidate();
        repaint();
    }

    /** Computes the Ignition semantic diff of a JSON resource from its old / new content (null otherwise). */
    static SemanticDiffResponse computeSemantic(DiffResponse r) {
        if (r == null || r.binary() || r.language() == null || !"json".equalsIgnoreCase(r.language())
            || (r.oldContent() == null && r.newContent() == null)) {
            return null;
        }
        try {
            SemanticDiffResponse res = SemanticIgnitionDiff.diff(r.path(), r.oldContent(), r.newContent());
            return res != null && res.supported() ? res : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private void showCurrentCard() {
        updateModeButtons();
        if (messageActive || model == null) {
            cards.show(body, CARD_MESSAGE);
        } else {
            cards.show(body, switch (effectiveMode()) {
                case VISUAL -> CARD_VISUAL;
                case SEMANTIC -> CARD_SEMANTIC;
                case UNIFIED -> CARD_UNIFIED;
                default -> CARD_SPLIT;
            });
        }
        revalidate();
        repaint();
    }

    private void refreshMessageIcon() {
        GitThemePalette p = GitThemePalette.current();
        Color c = messageTone == Ui.Tone.DANGER ? p.danger() : messageTone == Ui.Tone.WARNING ? p.warning() : p.textMuted();
        Icon icon = switch (messageKind) {
            case "binary" -> GitIcons.folder(34, c);
            case "error", "sensitive" -> GitIcons.lock(34, c);
            default -> GitIcons.diff(34, c);
        };
        messageIcon.setIcon(icon);
        messageTitle.setForeground(messageTone == Ui.Tone.DANGER ? p.danger() : p.text());
        messageDetail.setForeground(p.textMuted());
    }

    // ------------------------------------------------------------------ model building

    static List<DiffLine> computeLines(String oldContent, String newContent) {
        String o = oldContent == null ? "" : oldContent;
        String n = newContent == null ? "" : newContent;
        if (o.equals(n)) {
            return List.of();
        }
        List<String> a = o.isEmpty() ? List.of() : List.of(o.split("\\R", -1));
        List<String> b = n.isEmpty() ? List.of() : List.of(n.split("\\R", -1));
        Patch<String> patch = DiffUtils.diff(a, b);
        // full sequence with kinds
        List<DiffLine> all = new ArrayList<>();
        int oldIdx = 0;
        int newIdx = 0;
        for (AbstractDelta<String> delta : patch.getDeltas()) {
            int srcPos = delta.getSource().getPosition();
            while (oldIdx < srcPos) {
                all.add(new DiffLine("CONTEXT", oldIdx + 1, newIdx + 1, a.get(oldIdx), null));
                oldIdx++;
                newIdx++;
            }
            for (String line : delta.getSource().getLines()) {
                all.add(new DiffLine("DELETE", ++oldIdx, null, line, null));
            }
            for (String line : delta.getTarget().getLines()) {
                all.add(new DiffLine("ADD", null, ++newIdx, line, null));
            }
        }
        while (oldIdx < a.size()) {
            all.add(new DiffLine("CONTEXT", oldIdx + 1, newIdx + 1, a.get(oldIdx), null));
            oldIdx++;
            newIdx++;
        }
        // collapse far-away context into hunks with 3 lines of context
        int size = all.size();
        boolean[] keep = new boolean[size];
        for (int i = 0; i < size; i++) {
            if (!"CONTEXT".equals(all.get(i).kind())) {
                for (int k = Math.max(0, i - 3); k <= Math.min(size - 1, i + 3); k++) {
                    keep[k] = true;
                }
            }
        }
        List<DiffLine> out = new ArrayList<>();
        boolean inHunk = false;
        for (int i = 0; i < size; i++) {
            if (!keep[i]) {
                inHunk = false;
                continue;
            }
            DiffLine line = all.get(i);
            if (!inHunk) {
                Integer oldStart = line.oldLineNumber();
                Integer newStart = line.newLineNumber();
                out.add(new DiffLine("HUNK", null, null,
                    "@@ -" + (oldStart == null ? 0 : oldStart) + " +" + (newStart == null ? 0 : newStart) + " @@", null));
                inHunk = true;
            }
            out.add(line);
        }
        return out;
    }

    static Model buildModel(List<DiffLine> lines) {
        Model m = new Model();
        int i = 0;
        int n = lines.size();
        while (i < n) {
            DiffLine l = lines.get(i);
            String kind = l.kind() == null ? "CONTEXT" : l.kind();
            switch (kind) {
                case "HEADER" -> i++;
                case "HUNK" -> {
                    Row r = new Row(clean(l.text()), 0, 0, HUNK);
                    m.left.add(r);
                    m.right.add(r);
                    m.unified.add(r);
                    i++;
                }
                case "CONTEXT" -> {
                    int on = num(l.oldLineNumber());
                    int nn = num(l.newLineNumber());
                    String text = clean(l.text());
                    m.left.add(new Row(text, on, 0, CTX));
                    m.right.add(new Row(text, 0, nn, CTX));
                    m.unified.add(new Row(text, on, nn, CTX));
                    i++;
                }
                default -> {
                    List<DiffLine> dels = new ArrayList<>();
                    List<DiffLine> adds = new ArrayList<>();
                    while (i < n) {
                        String k = lines.get(i).kind();
                        if ("DELETE".equals(k)) {
                            dels.add(lines.get(i));
                        } else if ("ADD".equals(k)) {
                            adds.add(lines.get(i));
                        } else {
                            break;
                        }
                        i++;
                    }
                    if (dels.isEmpty() && adds.isEmpty()) {
                        i++; // unknown kind: skip to guarantee progress
                        break;
                    }
                    int rows = Math.max(dels.size(), adds.size());
                    for (int k = 0; k < rows; k++) {
                        if (k < dels.size()) {
                            DiffLine d = dels.get(k);
                            m.left.add(new Row(clean(d.text()), num(d.oldLineNumber()), 0, DEL));
                        } else {
                            m.left.add(new Row("", 0, 0, PAD));
                        }
                        if (k < adds.size()) {
                            DiffLine a = adds.get(k);
                            m.right.add(new Row(clean(a.text()), 0, num(a.newLineNumber()), ADD));
                        } else {
                            m.right.add(new Row("", 0, 0, PAD));
                        }
                    }
                    for (DiffLine d : dels) {
                        m.unified.add(new Row(clean(d.text()), num(d.oldLineNumber()), 0, DEL));
                    }
                    for (DiffLine a : adds) {
                        m.unified.add(new Row(clean(a.text()), 0, num(a.newLineNumber()), ADD));
                    }
                }
            }
        }
        return m;
    }

    private static int num(Integer value) {
        return value == null ? 0 : value;
    }

    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        String t = text;
        while (t.endsWith("\n") || t.endsWith("\r")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    static String syntaxStyleFor(String language) {
        if (language == null) {
            return SyntaxConstants.SYNTAX_STYLE_NONE;
        }
        return switch (language.toLowerCase()) {
            case "python", "py", "jython" -> SyntaxConstants.SYNTAX_STYLE_PYTHON;
            case "json" -> SyntaxConstants.SYNTAX_STYLE_JSON;
            case "sql" -> SyntaxConstants.SYNTAX_STYLE_SQL;
            case "xml", "html", "svg" -> SyntaxConstants.SYNTAX_STYLE_XML;
            case "css", "scss" -> SyntaxConstants.SYNTAX_STYLE_CSS;
            default -> SyntaxConstants.SYNTAX_STYLE_NONE;
        };
    }

    // ------------------------------------------------------------------ apply to editors

    private void applyModel(String language) {
        String style = syntaxStyleFor(language);
        fill(leftArea, model.left, style);
        fill(rightArea, model.right, style);
        fill(unifiedArea, model.unified, style);
        leftGutter.setRows(model.left);
        rightGutter.setRows(model.right);
        unifiedGutter.setRows(model.unified);
        applyThemeToEditors();
        leftScroll.getVerticalScrollBar().setValue(0);
        leftScroll.getHorizontalScrollBar().setValue(0);
        rightScroll.getVerticalScrollBar().setValue(0);
        rightScroll.getHorizontalScrollBar().setValue(0);
        unifiedScroll.getVerticalScrollBar().setValue(0);
    }

    private static void fill(RSyntaxTextArea area, List<Row> rows, String style) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(rows.get(i).text());
        }
        area.setSyntaxEditingStyle(style);
        area.setText(sb.toString());
        area.setCaretPosition(0);
        area.discardAllEdits();
    }

    private void applyThemeToEditors() {
        GitThemePalette p = GitThemePalette.current();
        String language = current == null ? null : current.language();
        for (RSyntaxTextArea area : new RSyntaxTextArea[] {leftArea, rightArea, unifiedArea}) {
            p.applyToTextArea(area);
            area.setSyntaxEditingStyle(syntaxStyleFor(language));
            area.setBackground(p.surface());
            area.setCaretColor(p.text());
            area.setHighlightCurrentLine(false);
            area.setEditable(false);
        }
        highlight(leftArea, model == null ? List.of() : model.left, p);
        highlight(rightArea, model == null ? List.of() : model.right, p);
        highlight(unifiedArea, model == null ? List.of() : model.unified, p);
        int count = 0;
        if (model != null) {
            for (Row r : model.left) if (r.kind != CTX) count++;
            for (Row r : model.right) if (r.kind != CTX) count++;
        }
        highlightedRows = count;
        leftGutter.revalidate();
        rightGutter.revalidate();
        unifiedGutter.revalidate();
    }

    private static void highlight(RSyntaxTextArea area, List<Row> rows, GitThemePalette p) {
        area.removeAllLineHighlights();
        for (int i = 0; i < rows.size(); i++) {
            Color c = lineColor(rows.get(i).kind, p);
            if (c != null) {
                try {
                    area.addLineHighlight(i, c);
                } catch (BadLocationException ignored) {
                    // row index beyond document (should not happen)
                }
            }
        }
    }

    static Color lineColor(byte kind, GitThemePalette p) {
        return switch (kind) {
            case ADD -> p.diffAddLineBg();
            case DEL -> p.diffDelLineBg();
            case PAD -> p.diffPadLineBg();
            case HUNK -> p.accentBg();
            default -> null;
        };
    }

    // ------------------------------------------------------------------ theming

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        header.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(6, 12, 6, 8)));
        truncatedBanner.setOpaque(true);
        truncatedBanner.setBackground(p.warningBg());
        truncatedBanner.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.warningBorder()), Ui.pad(5, 12, 5, 12)));
        truncatedLabel.setForeground(p.warning());
        for (JPanel bar : new JPanel[] {leftTitleBar, rightTitleBar}) {
            bar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.borderSubtle()), Ui.pad(4, 12, 4, 12)));
        }
        Ui.applyChildren(this);
        leftTitle.setForeground(p.textMuted());
        rightTitle.setForeground(p.textMuted());
        leftTitle.setFont(GitThemePalette.monoFont(Font.PLAIN, 11f));
        rightTitle.setFont(GitThemePalette.monoFont(Font.PLAIN, 11f));
        pathIcon.setIcon(GitIcons.diff(15, p.accent()));
        refreshMessageIcon();
        applyThemeToEditors();
        repaint();
    }

    public void dispose() {
        leftArea.removeAllLineHighlights();
        rightArea.removeAllLineHighlights();
        unifiedArea.removeAllLineHighlights();
    }

    // ------------------------------------------------------------------ line number gutter

    private final class Gutter extends JComponent {
        private final RSyntaxTextArea area;
        private final boolean unified;
        private final boolean oldSide;
        private List<Row> rows = List.of();

        Gutter(RSyntaxTextArea area, boolean unified, boolean oldSide) {
            this.area = area;
            this.unified = unified;
            this.oldSide = oldSide;
            setOpaque(true);
        }

        void setRows(List<Row> rows) {
            this.rows = rows;
            revalidate();
            repaint();
        }

        private Font gutterFont() {
            return GitThemePalette.monoFont(Font.PLAIN, 11f);
        }

        private int digits() {
            int max = 1;
            for (Row r : rows) {
                max = Math.max(max, Math.max(r.oldNum, r.newNum));
            }
            return Math.max(3, String.valueOf(max).length());
        }

        private int columnWidth(FontMetrics fm) {
            return digits() * fm.charWidth('0') + 14;
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(gutterFont());
            int w = unified ? columnWidth(fm) * 2 + 18 : columnWidth(fm) + 8;
            int h = Math.max(area.getPreferredSize().height, rows.size() * Math.max(1, area.getLineHeight()));
            return new Dimension(w, h);
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(p.editorGutterBg());
                g2.fillRect(0, 0, getWidth(), getHeight());
                Rectangle clip = g2.getClipBounds() == null ? new Rectangle(0, 0, getWidth(), getHeight()) : g2.getClipBounds();
                int lh = Math.max(1, area.getLineHeight());
                int top;
                try {
                    top = area.yForLine(0);
                } catch (BadLocationException ex) {
                    top = area.getInsets().top;
                }
                if (top < 0) {
                    top = area.getInsets().top;
                }
                g2.setFont(gutterFont());
                FontMetrics fm = g2.getFontMetrics();
                int colW = columnWidth(fm);
                int first = Math.max(0, (clip.y - top) / lh);
                int last = Math.min(rows.size() - 1, (clip.y + clip.height - top) / lh + 1);
                for (int i = first; i <= last; i++) {
                    Row r = rows.get(i);
                    int y = top + i * lh;
                    Color tint = gutterTint(r.kind, p);
                    if (tint != null) {
                        g2.setColor(tint);
                        g2.fillRect(0, y, getWidth(), lh);
                    }
                    int baseline = y + (lh - fm.getHeight()) / 2 + fm.getAscent();
                    g2.setColor(p.editorGutterFg());
                    if (unified) {
                        paintNumber(g2, fm, r.oldNum, colW - 8, baseline);
                        paintNumber(g2, fm, r.newNum, colW * 2 - 4, baseline);
                        if (r.kind == ADD || r.kind == DEL) {
                            g2.setColor(r.kind == ADD ? p.success() : p.danger());
                            String sign = r.kind == ADD ? "+" : "\u2212";
                            g2.drawString(sign, colW * 2 + 2, baseline);
                        }
                    } else {
                        int number = oldSide ? r.oldNum : r.newNum;
                        if (r.kind == HUNK) {
                            number = 0;
                        }
                        paintNumber(g2, fm, number, colW, baseline);
                    }
                }
                g2.setColor(p.border());
                g2.fillRect(getWidth() - 1, clip.y, 1, clip.height);
            } finally {
                g2.dispose();
            }
        }

        private void paintNumber(Graphics2D g2, FontMetrics fm, int number, int rightEdge, int baseline) {
            if (number <= 0) {
                return;
            }
            String s = String.valueOf(number);
            g2.drawString(s, rightEdge - fm.stringWidth(s), baseline);
        }

        private Color gutterTint(byte kind, GitThemePalette p) {
            return switch (kind) {
                case ADD -> Ui.blend(p.diffAddInlineBg(), p.editorGutterBg(), 0.55f);
                case DEL -> Ui.blend(p.diffDelInlineBg(), p.editorGutterBg(), 0.55f);
                case PAD -> p.diffPadLineBg();
                case HUNK -> p.accentBg();
                default -> null;
            };
        }
    }
}
