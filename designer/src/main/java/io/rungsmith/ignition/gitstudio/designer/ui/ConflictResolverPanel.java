package io.rungsmith.ignition.gitstudio.designer.ui;

import com.inductiveautomation.ignition.common.gson.JsonParseException;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import com.inductiveautomation.ignition.common.gson.stream.JsonReader;
import com.inductiveautomation.ignition.common.gson.stream.JsonToken;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictFile;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictListResponse;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Locale;

/**
 * Visual Merge Conflict Resolver. Left: conflicting files (category pill + conflict block count). Right: the
 * <b>Ours (Current)</b> and <b>Theirs (Incoming)</b> versions side by side and an editable <b>Result</b> editor with the
 * git conflict markers highlighted. Per file: <b>Accept Ours</b>, <b>Accept Theirs</b> or <b>Save Manual</b>; the header
 * offers <b>Complete Merge</b> and <b>Abort Merge</b>.
 */
public final class ConflictResolverPanel extends JPanel implements Themed {

    static final String MARK_OURS = "<<<<<<<";
    static final String MARK_SEP = "=======";
    static final String MARK_THEIRS = ">>>>>>>";

    private final WorkspaceHost host;
    private final Runnable onClose;

    private final JLabel titleLabel = Ui.title("Resolve merge conflicts");
    private final Pill countPill = Pill.danger("0 conflicts", null);
    private final GitButton completeButton;
    private final GitButton abortButton;
    private final GitButton acceptOursButton;
    private final GitButton acceptTheirsButton;
    private final GitButton saveManualButton;
    private final Banner stateBanner = new Banner(Banner.Kind.DANGER);
    private final JPanel header = Ui.panel(new BorderLayout(10, 0), Ui.Surface.ELEVATED);

    private final DefaultListModel<ConflictFile> listModel = new DefaultListModel<>();
    private final JList<ConflictFile> fileList = new JList<>(listModel);
    private final JLabel fileTitle = Ui.mono(Ui.bold(Ui.label("")));
    private final JPanel fileMeta = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
    private final JPanel detailHeader = Ui.panel(new BorderLayout(10, 0), Ui.Surface.ELEVATED);
    private final JLabel oursTitle = Ui.bold(Ui.label("Ours (Current)"));
    private final JLabel theirsTitle = Ui.bold(Ui.label("Theirs (Incoming)"));
    private final JLabel resultTitle = Ui.bold(Ui.label("Result"));
    private String jsonError;
    private final Pill jsonStatus = new Pill("", null, () -> {
        GitThemePalette p = GitThemePalette.current();
        return jsonError == null ? AgentUi.statusPill(p, "READY")
            : new GitThemePalette.PillColors(p.dangerBg(), p.dangerBorder(), p.danger());
    });
    private final JLabel markerHint = Ui.muted("");
    private final JPanel oursBar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final JPanel theirsBar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final JPanel resultBar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final RSyntaxTextArea oursArea = DiffViewerPanel.createArea();
    private final RSyntaxTextArea theirsArea = DiffViewerPanel.createArea();
    private final RSyntaxTextArea resultArea = DiffViewerPanel.createArea();
    private final JScrollPane oursScroll = scroll(oursArea);
    private final JScrollPane theirsScroll = scroll(theirsArea);
    private final JScrollPane resultScroll = scroll(resultArea);
    private final JPanel emptyState = Ui.panel(new java.awt.GridBagLayout(), Ui.Surface.BG);
    private final JLabel emptyTitle = Ui.title("No merge conflicts");
    private final JLabel emptyDetail = Ui.muted("");
    private final java.awt.CardLayout detailCards = new java.awt.CardLayout();
    private final JPanel detailBody = Ui.panel(detailCards, Ui.Surface.BG);

    private boolean merging;
    private ConflictFile selected;
    private int generation;
    private boolean updatingSelection;

    public ConflictResolverPanel(WorkspaceHost host) {
        this(host, null);
    }

    public ConflictResolverPanel(WorkspaceHost host, Runnable onClose) {
        super(new BorderLayout());
        this.host = host;
        this.onClose = onClose == null ? () -> { } : onClose;

        completeButton = Ui.button("Complete Merge", c -> GitIcons.commit(13, c), GitButton.Variant.PRIMARY, e -> completeMerge());
        abortButton = Ui.button("Abort Merge", c -> GitIcons.trash(13, c), GitButton.Variant.DANGER, e -> abortMerge());
        acceptOursButton = Ui.button("Accept Ours", GitButton.Variant.DEFAULT, e -> accept("ours"));
        acceptTheirsButton = Ui.button("Accept Theirs", GitButton.Variant.DEFAULT, e -> accept("theirs"));
        saveManualButton = Ui.button("Save Manual", c -> GitIcons.commit(13, c), GitButton.Variant.PRIMARY, e -> saveManual());
        completeButton.setName("completeMergeButton");
        abortButton.setName("abortMergeButton");
        acceptOursButton.setName("acceptOursButton");
        acceptTheirsButton.setName("acceptTheirsButton");
        saveManualButton.setName("saveManualButton");
        acceptOursButton.setToolTipText("Keep the current branch's version of this file");
        acceptTheirsButton.setToolTipText("Take the incoming branch's version of this file");
        saveManualButton.setToolTipText("Save the edited Result as the resolution of this file");

        // header: title + count | Complete / Abort
        JPanel titleBox = Ui.panel(new FlowLayout(FlowLayout.LEFT, 10, 0), Ui.Surface.NONE);
        titleBox.add(new JLabel(GitIcons.warning(18, GitThemePalette.current().danger())));
        titleBox.add(titleLabel);
        titleBox.add(countPill);
        JPanel headButtons = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        headButtons.add(abortButton);
        headButtons.add(completeButton);
        header.add(titleBox, BorderLayout.WEST);
        header.add(headButtons, BorderLayout.EAST);

        // left: file list
        fileList.setName("conflictFileList");
        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.setFixedCellHeight(52);
        fileList.setCellRenderer(new FileRenderer());
        fileList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !updatingSelection) {
                showFile(fileList.getSelectedValue());
            }
        });
        JScrollPane listScroll = Ui.scroll(fileList);
        Ui.borderless(listScroll);
        JPanel listHead = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
        listHead.add(Ui.bold(Ui.label("Conflicting files")), BorderLayout.WEST);
        listHead.setBorder(Ui.pad(8, 12, 8, 12));
        JPanel listPanel = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        listPanel.add(listHead, BorderLayout.NORTH);
        listPanel.add(listScroll, BorderLayout.CENTER);
        listPanel.setMinimumSize(new Dimension(220, 140));

        // right: detail
        JPanel fileTitleBox = Ui.panel(new BorderLayout(0, 4), Ui.Surface.NONE);
        fileTitleBox.add(fileTitle, BorderLayout.NORTH);
        fileTitleBox.add(fileMeta, BorderLayout.CENTER);
        JPanel actions = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        actions.add(acceptOursButton);
        actions.add(acceptTheirsButton);
        actions.add(saveManualButton);
        detailHeader.setLayout(new WrapRowLayout(12, 8));
        detailHeader.add(fileTitleBox, "start");
        detailHeader.add(actions, "end");

        oursBar.add(titleWithStripe(oursTitle, true), BorderLayout.CENTER);
        theirsBar.add(titleWithStripe(theirsTitle, false), BorderLayout.CENTER);
        JPanel oursPane = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        oursPane.add(oursBar, BorderLayout.NORTH);
        oursPane.add(oursScroll, BorderLayout.CENTER);
        JPanel theirsPane = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        theirsPane.add(theirsBar, BorderLayout.NORTH);
        theirsPane.add(theirsScroll, BorderLayout.CENTER);
        JPanel sides = Ui.panel(new GridLayout(1, 2, 1, 0), Ui.Surface.BG);
        sides.add(oursPane);
        sides.add(theirsPane);

        JPanel resultLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        resultLeft.add(resultTitle);
        jsonStatus.setName("jsonStatus");
        resultLeft.add(jsonStatus);
        resultLeft.add(markerHint);
        resultBar.add(resultLeft, BorderLayout.WEST);
        JPanel resultPane = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        resultPane.add(resultBar, BorderLayout.NORTH);
        resultPane.add(resultScroll, BorderLayout.CENTER);

        sides.setMinimumSize(new Dimension(300, 110));
        resultPane.setMinimumSize(new Dimension(300, 110));
        ProportionalSplitPane editors = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, sides, resultPane, 0.46);
        JPanel detail = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        detail.add(detailHeader, BorderLayout.NORTH);
        detail.add(editors, BorderLayout.CENTER);

        java.awt.GridBagConstraints gbc = new java.awt.GridBagConstraints();
        JPanel emptyStack = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
        emptyTitle.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        emptyDetail.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        emptyStack.add(emptyTitle, BorderLayout.NORTH);
        emptyStack.add(emptyDetail, BorderLayout.CENTER);
        emptyState.add(emptyStack, gbc);
        detailBody.add(detail, "detail");
        detailBody.add(emptyState, "empty");

        ProportionalSplitPane split = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, listPanel, detailBody, 0.22);

        stateBanner.setVisible(false);
        JPanel north = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        north.add(header, BorderLayout.NORTH);
        north.add(stateBanner, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);

        resultArea.setEditable(true);
        resultArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onResultEdited(); }
            @Override public void removeUpdate(DocumentEvent e) { onResultEdited(); }
            @Override public void changedUpdate(DocumentEvent e) { onResultEdited(); }
        });
        link(oursScroll, theirsScroll);

        showEmpty();
        updateButtons();
        applyTheme();
    }

    private static JScrollPane scroll(RSyntaxTextArea area) {
        JScrollPane sp = new JScrollPane(area, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        sp.getVerticalScrollBar().setUnitIncrement(18);
        sp.getHorizontalScrollBar().setUnitIncrement(18);
        Ui.borderless(sp);
        return sp;
    }

    private static void link(JScrollPane a, JScrollPane b) {
        boolean[] busy = {false};
        a.getVerticalScrollBar().addAdjustmentListener(e -> {
            if (!busy[0]) {
                busy[0] = true;
                try {
                    b.getVerticalScrollBar().setValue(a.getVerticalScrollBar().getValue());
                } finally {
                    busy[0] = false;
                }
            }
        });
        b.getVerticalScrollBar().addAdjustmentListener(e -> {
            if (!busy[0]) {
                busy[0] = true;
                try {
                    a.getVerticalScrollBar().setValue(b.getVerticalScrollBar().getValue());
                } finally {
                    busy[0] = false;
                }
            }
        });
    }

    private JComponent titleWithStripe(JLabel label, boolean ours) {
        JPanel row = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        row.add(new JLabel(AgentUi.dot(ours ? GitThemePalette.current().success() : GitThemePalette.current().accent(), 9)));
        row.add(label);
        row.putClientProperty("git.conflictSide", ours ? "ours" : "theirs");
        return row;
    }

    // ------------------------------------------------------------------ data

    /** Reloads the conflicts of the selected repository from the Gateway. */
    public void refresh() {
        final String repo = host.repoId();
        if (repo == null) {
            return;
        }
        final int gen = ++generation;
        AsyncRunner.run(() -> host.client().conflicts(repo), res -> {
            if (gen == generation) {
                setConflicts(res);
            }
        }, err -> {
            if (gen == generation) {
                host.onError(err);
            }
        });
    }

    /** Displays {@code response} (also used by tests). */
    public void setConflicts(ConflictListResponse response) {
        String keep = selected == null ? null : selected.path();
        merging = response != null && response.merging();
        listModel.clear();
        List<ConflictFile> files = response == null || response.conflicts() == null ? List.of() : response.conflicts();
        files.forEach(listModel::addElement);
        int n = listModel.size();
        countPill.setText(n == 1 ? "1 conflict" : n + " conflicts");
        countPill.setVisible(n > 0);
        if (n > 0) {
            int target = 0;
            for (int i = 0; i < n; i++) {
                if (listModel.get(i).path().equals(keep)) {
                    target = i;
                }
            }
            updatingSelection = true;
            try {
                fileList.setSelectedIndex(target);
            } finally {
                updatingSelection = false;
            }
            showFile(listModel.get(target));
            stateBanner.setKind(Banner.Kind.NEUTRAL);
            stateBanner.setText("Resolve each file, then complete the merge. Aborting restores the branch to its pre-merge state.");
            stateBanner.setVisible(true);
        } else {
            selected = null;
            showEmpty();
            stateBanner.setKind(merging ? Banner.Kind.SUCCESS : Banner.Kind.NEUTRAL);
            stateBanner.setText(merging ? "All conflicts are resolved \u2014 Complete Merge to create the merge commit."
                : "No merge in progress.");
            stateBanner.setVisible(true);
        }
        updateButtons();
        revalidate();
        repaint();
    }

    private void showEmpty() {
        selected = null;
        updateJsonStatus();
        emptyTitle.setText(merging ? "All conflicts resolved" : "No merge conflicts");
        emptyDetail.setText(merging ? "Press Complete Merge to commit the merge." : "There is nothing to resolve right now.");
        detailCards.show(detailBody, "empty");
    }

    private void showFile(ConflictFile file) {
        selected = file;
        if (file == null) {
            showEmpty();
            updateButtons();
            return;
        }
        detailCards.show(detailBody, "detail");
        fileTitle.setText(file.path());
        fileTitle.setToolTipText(file.path());
        fileMeta.removeAll();
        fileMeta.add(new Pill(file.resourceCategory() == null ? "File" : file.resourceCategory(), null, () -> {
            GitThemePalette pal = GitThemePalette.current();
            Color c = FileTree.categoryColor(pal, file.resourceCategory());
            return new GitThemePalette.PillColors(Ui.blend(c, pal.surface(), 0.16f), c, c);
        }));
        if (file.resourceDisplayName() != null && !file.resourceDisplayName().isBlank()) {
            fileMeta.add(Ui.muted(file.resourceDisplayName()));
        }
        fileMeta.add(Pill.danger(file.conflictBlockCount() + (file.conflictBlockCount() == 1 ? " conflict block" : " conflict blocks"), null));
        String style = styleFor(file.path());
        for (RSyntaxTextArea area : new RSyntaxTextArea[] {oursArea, theirsArea, resultArea}) {
            area.setSyntaxEditingStyle(style);
        }
        setText(oursArea, file.oursContent());
        setText(theirsArea, file.theirsContent());
        setText(resultArea, file.mergedContent() != null ? file.mergedContent() : file.oursContent());
        updateJsonStatus();
        applyEditorTheme();
        for (JScrollPane sp : new JScrollPane[] {oursScroll, theirsScroll, resultScroll}) {
            sp.getVerticalScrollBar().setValue(0);
            sp.getHorizontalScrollBar().setValue(0);
        }
        updateButtons();
        Ui.applyChildren(fileMeta);   // freshly added labels take the active palette (dark-mode muted text)
        fileMeta.revalidate();
        fileMeta.repaint();
    }

    private static void setText(RSyntaxTextArea area, String text) {
        area.setText(text == null ? "" : text);
        area.setCaretPosition(0);
        area.discardAllEdits();
    }

    static String styleFor(String path) {
        String lower = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".json")) return SyntaxConstants.SYNTAX_STYLE_JSON;
        if (lower.endsWith(".py")) return SyntaxConstants.SYNTAX_STYLE_PYTHON;
        if (lower.endsWith(".sql")) return SyntaxConstants.SYNTAX_STYLE_SQL;
        if (lower.endsWith(".xml") || lower.endsWith(".html")) return SyntaxConstants.SYNTAX_STYLE_XML;
        if (lower.endsWith(".css") || lower.endsWith(".scss")) return SyntaxConstants.SYNTAX_STYLE_CSS;
        return SyntaxConstants.SYNTAX_STYLE_NONE;
    }

    // ------------------------------------------------------------------ conflict markers

    /** Number of {@code <<<<<<<} markers in {@code text}. */
    static int countMarkers(String text) {
        if (text == null) {
            return 0;
        }
        int n = 0;
        for (String line : text.split("\\R", -1)) {
            if (line.startsWith(MARK_OURS)) {
                n++;
            }
        }
        return n;
    }

    private void updateJsonStatus() {
        boolean json = selected != null && SyntaxConstants.SYNTAX_STYLE_JSON.equals(styleFor(selected.path()));
        jsonStatus.setVisible(json);
        jsonError = json ? jsonError(resultArea.getText()) : null;
        jsonStatus.setText(jsonError == null ? "Valid JSON" : "Invalid JSON");
        jsonStatus.setToolTipText(jsonError);
    }

    private static String jsonError(String content) {
        if (content.isBlank()) return "The JSON document is empty.";
        // Match Gateway validation. parseString alone accepts unquoted keys and comments.
        try (JsonReader reader = new JsonReader(new StringReader(content))) {
            reader.skipValue();
            if (reader.peek() != JsonToken.END_DOCUMENT) return "Unexpected data after JSON value.";
            JsonParser.parseString(content);
            return null;
        } catch (IOException | JsonParseException ex) {
            return ex.getMessage() == null ? "Invalid JSON syntax." : ex.getMessage();
        }
    }

    private void onResultEdited() {
        updateJsonStatus();
        SwingUtilities.invokeLater(this::highlightMarkers);
        updateButtons();
    }

    private void highlightMarkers() {
        GitThemePalette p = GitThemePalette.current();
        resultArea.removeAllLineHighlights();
        String[] lines = resultArea.getText().split("\\R", -1);
        int section = 0;     // 0 outside, 1 ours, 2 theirs
        int blocks = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Color c = null;
            if (line.startsWith(MARK_OURS)) {
                section = 1;
                blocks++;
                c = p.warningBorder();
            } else if (line.startsWith(MARK_SEP) && section == 1) {
                section = 2;
                c = p.warningBorder();
            } else if (line.startsWith(MARK_THEIRS) && section == 2) {
                section = 0;
                c = p.warningBorder();
            } else if (section == 1) {
                c = p.diffAddLineBg();
            } else if (section == 2) {
                c = p.accentBg();
            }
            if (c != null) {
                try {
                    resultArea.addLineHighlight(i, c);
                } catch (BadLocationException ignored) {
                    // line vanished while editing
                }
            }
        }
        markerHint.setText(blocks == 0 ? "no conflict markers left" : blocks + (blocks == 1 ? " conflict marker block" : " conflict marker blocks"));
        markerHint.setForeground(blocks == 0 ? p.success() : p.warning());
    }

    /** Number of unresolved marker blocks currently in the Result editor. */
    public int resultMarkerBlocks() {
        return countMarkers(resultArea.getText());
    }

    // ------------------------------------------------------------------ actions

    private void updateButtons() {
        boolean has = selected != null;
        acceptOursButton.setEnabled(has);
        acceptTheirsButton.setEnabled(has);
        saveManualButton.setEnabled(has);
        completeButton.setEnabled(merging && listModel.isEmpty());
        abortButton.setEnabled(merging || !listModel.isEmpty());
    }

    private void afterResolve(ActionResponse r, String what) {
        SafetyDialogHelper.showBlock(this, r);
        if (r != null && !r.ok() && r.code() != null) {
            String code = r.code();
            if (SafetyDialogHelper.INVALID_JSON.equals(code)
                    || SafetyDialogHelper.SECRET_DETECTED.equals(code)
                    || SafetyDialogHelper.VALIDATION_FAILED.equals(code)) {
                stateBanner.setKind(Banner.Kind.DANGER);
                stateBanner.setText(code + ": " + (r.message() == null ? "Fix the issue before saving." : r.message()));
                stateBanner.setVisible(true);
            }
        }
        host.reportResult(r, what);
        if (r != null && r.ok()) {
            refresh();
            host.refreshAll();
        }
    }

    /** {@code ours} or {@code theirs}: takes that side wholesale. */
    public void accept(String strategy) {
        ConflictFile file = selected;
        if (file == null) {
            return;
        }
        final String repo = host.repoId();
        AsyncRunner.run(() -> host.client().resolveConflict(repo, file.path(), strategy, null),
            r -> afterResolve(r, "Resolved " + Fmt.fileName(file.path()) + " with " + strategy), host::onError);
    }

    /** Saves the edited Result as the manual resolution. */
    public void saveManual() {
        ConflictFile file = selected;
        if (file == null) {
            return;
        }
        if (jsonError != null) {
            GitDialogs.notice(this, "Invalid JSON", Ui.wrapped("Fix the Result before saving. " + jsonError, 400, Ui.Tone.TEXT));
            resultArea.requestFocusInWindow();
            return;
        }
        String content = resultArea.getText();
        if (countMarkers(content) > 0 && !GitDialogs.confirmText(host.dialogParent(), "Conflict markers remain",
            "The Result still contains conflict markers (" + Fmt.plural(countMarkers(content), "block")
                + "). Save it as the resolution anyway?", "Save Anyway", true)) {
            return;
        }
        final String repo = host.repoId();
        AsyncRunner.run(() -> host.client().resolveConflict(repo, file.path(), "manual", content),
            r -> afterResolve(r, "Saved manual resolution of " + Fmt.fileName(file.path())), host::onError);
    }

    /** Creates the merge commit once every conflict is resolved. */
    public void completeMerge() {
        if (!completeButton.isEnabled()) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Resolve every conflicting file first");
            return;
        }
        final String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().completeMerge(repo, null, force), r -> {
            host.afterLiveFilesChanged(r, "Merge completed");
            if (r != null && r.ok()) {
                onClose.run();
            }
        }, host::onError);
    }

    /** Aborts the merge after confirmation. */
    public void abortMerge() {
        if (!GitDialogs.confirmText(host.dialogParent(), "Abort Merge",
            "Abort the merge and discard every conflict resolution? The branch returns to its pre-merge state.",
            "Abort Merge", true)) {
            return;
        }
        final String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().abortMerge(repo, force), r -> {
            host.afterLiveFilesChanged(r, "Merge aborted");
            if (r != null && r.ok()) {
                onClose.run();
            }
        }, host::onError);
    }

    // ------------------------------------------------------------------ accessors

    public JList<ConflictFile> getFileList() {
        return fileList;
    }

    public int conflictCount() {
        return listModel.size();
    }

    public ConflictFile selectedFile() {
        return selected;
    }

    public boolean selectFile(String path) {
        for (int i = 0; i < listModel.size(); i++) {
            if (listModel.get(i).path().equals(path)) {
                fileList.setSelectedIndex(i);
                return true;
            }
        }
        return false;
    }

    public RSyntaxTextArea oursArea() {
        return oursArea;
    }

    public RSyntaxTextArea theirsArea() {
        return theirsArea;
    }

    public RSyntaxTextArea resultArea() {
        return resultArea;
    }

    public GitButton getCompleteButton() {
        return completeButton;
    }

    public GitButton getAbortButton() {
        return abortButton;
    }

    public GitButton getAcceptOursButton() {
        return acceptOursButton;
    }

    public GitButton getAcceptTheirsButton() {
        return acceptTheirsButton;
    }

    public GitButton getSaveManualButton() {
        return saveManualButton;
    }

    public boolean isMerging() {
        return merging;
    }

    // ------------------------------------------------------------------ theming

    private void applyEditorTheme() {
        GitThemePalette p = GitThemePalette.current();
        String style = styleFor(selected == null ? null : selected.path());
        for (RSyntaxTextArea area : new RSyntaxTextArea[] {oursArea, theirsArea, resultArea}) {
            p.applyToTextArea(area);
            area.setSyntaxEditingStyle(style);
            area.setBackground(p.surface());
            area.setCaretColor(p.text());
            area.setHighlightCurrentLine(false);
        }
        oursArea.setEditable(false);
        theirsArea.setEditable(false);
        resultArea.setEditable(true);
        highlightMarkers();
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        header.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(9, 14, 9, 14)));
        detailHeader.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(8, 14, 8, 14)));
        for (JPanel bar : new JPanel[] {oursBar, theirsBar, resultBar}) {
            bar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.borderSubtle()), Ui.pad(4, 12, 4, 12)));
        }
        Ui.applyChildren(this);
        fileList.setBackground(p.surface());
        applyEditorTheme();
        repaint();
    }

    public void dispose() {
        oursArea.removeAllLineHighlights();
        theirsArea.removeAllLineHighlights();
        resultArea.removeAllLineHighlights();
    }

    // ------------------------------------------------------------------ renderer

    private static final class FileRenderer extends JComponent implements ListCellRenderer<ConflictFile> {
        private ConflictFile file;
        private boolean selected;

        @Override
        public Component getListCellRendererComponent(JList<? extends ConflictFile> list, ConflictFile value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            this.file = value;
            this.selected = isSelected;
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(240, 52);
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                int w = getWidth();
                int h = getHeight();
                g2.setColor(selected ? p.selectionBg() : p.surface());
                g2.fillRect(0, 0, w, h);
                if (file == null) {
                    return;
                }
                g2.setColor(p.borderSubtle());
                g2.drawLine(10, h - 1, w - 10, h - 1);
                // conflict marker dot
                g2.setColor(p.danger());
                g2.fillOval(12, 12, 8, 8);
                Color fg = selected ? p.selectionFg() : p.text();
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.75f) : p.textMuted();

                // right: block count pill
                String count = file.conflictBlockCount() + (file.conflictBlockCount() == 1 ? " block" : " blocks");
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10f);
                FontMetrics pfm = g2.getFontMetrics(pillFont);
                int cw = Ui.pillWidth(pfm, count, null);
                Ui.drawPill(g2, w - 10 - cw, 8, 17, count, null,
                    new GitThemePalette.PillColors(p.dangerBg(), p.dangerBorder(), p.danger()), pillFont);

                String name = file.resourceDisplayName() != null && !file.resourceDisplayName().isBlank()
                    ? file.resourceDisplayName() : Fmt.fileName(file.path());
                g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(fg);
                g2.drawString(Ui.ellipsizeEnd(fm, name, Math.max(30, w - 28 - cw - 18)), 28, 8 + (17 - fm.getHeight()) / 2 + fm.getAscent());

                // line 2: category pill + file name
                int x = 28;
                String cat = file.resourceCategory() == null ? "" : file.resourceCategory();
                if (!cat.isEmpty()) {
                    Color c = FileTree.categoryColor(p, cat);
                    x += Ui.drawPill(g2, x, 29, 16, cat, null,
                        new GitThemePalette.PillColors(Ui.blend(c, p.surface(), 0.16f), c, c), GitThemePalette.uiFont(Font.BOLD, 9.5f)) + 6;
                }
                g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 10.5f));
                FontMetrics mfm = g2.getFontMetrics();
                g2.setColor(muted);
                g2.drawString(Ui.ellipsizeEnd(mfm, Fmt.fileName(file.path()), Math.max(20, w - x - 10)), x,
                    29 + (16 - mfm.getHeight()) / 2 + mfm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }
}
