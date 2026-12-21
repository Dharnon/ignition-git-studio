package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitDetailResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphEdge;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphRow;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RefBadge;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Commit Graph tab: multi-lane Bezier graph table with ref pills, filter bar, context menu and a
 * commit inspector (Ignition-grouped files + live diff).
 */
public final class CommitGraphPanel extends JPanel implements Themed {

    static final int LANE_WIDTH = 16;
    static final int ROW_HEIGHT = 28;
    private static final String ALL_BRANCHES = "All branches";
    private static final int COMMIT_LIMIT = 200;

    private final WorkspaceHost host;

    private final JComboBox<String> branchFilter = Ui.customRenderer(new JComboBox<>());
    private final PlaceholderTextField searchField = new PlaceholderTextField("Search commits, authors, sha\u2026", 8);
    private final GitButton newBranchButton;
    private final GitButton newWorktreeButton;
    private final JLabel summaryLabel = Ui.muted("");
    /** Width below which the summary + action buttons move to their own second row (never overlapping). */
    static final int FILTER_WRAP_WIDTH = 760;
    private final JPanel filterTop = Ui.panel(new BorderLayout(8, 0), Ui.Surface.NONE);
    private final JPanel filterTail = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 6, 0), Ui.Surface.NONE);
    private final JPanel filterBar = new FilterBar();

    private final GraphTableModel tableModel = new GraphTableModel();
    private final JTable table;
    private final JScrollPane tableScroll;
    private final CommitInspector inspector = new CommitInspector();
    private final DiffViewerPanel diffViewer = new DiffViewerPanel();
    private final ProportionalSplitPane mainSplit;
    private final ProportionalSplitPane bottomSplit;
    private final Timer searchTimer;

    private final GraphCellRenderer graphRenderer = new GraphCellRenderer();
    private final SubjectCellRenderer subjectRenderer = new SubjectCellRenderer();

    private GraphResponse graph;
    private List<BranchInfo> branches = List.of();
    private String selectedSha;
    private String pendingDetailSha;
    private int generation;
    private boolean updatingFilters;

    public CommitGraphPanel(WorkspaceHost host) {
        super(new BorderLayout());
        this.host = host;

        newBranchButton = Ui.button("Branch", c -> GitIcons.plus(13, c), GitButton.Variant.DEFAULT, e -> newBranchHere(null));
        newWorktreeButton = Ui.button("Worktree", c -> GitIcons.plus(13, c), GitButton.Variant.DEFAULT, e -> newWorktreeHere(null));
        newBranchButton.setText("+ Branch");
        newBranchButton.tinted(c -> GitIcons.branch(13, c));
        newWorktreeButton.setText("+ Worktree");
        newWorktreeButton.tinted(c -> GitIcons.worktree(13, c));

        branchFilter.setPrototypeDisplayValue("feature/perspective-dash\u2026");
        branchFilter.addActionListener(e -> {
            if (!updatingFilters) {
                refresh();
            }
        });
        searchTimer = new Timer(350, e -> refresh());
        searchTimer.setRepeats(false);
        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { searchTimer.restart(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { searchTimer.restart(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { searchTimer.restart(); }
        });
        searchField.addActionListener(e -> {
            searchTimer.stop();
            refresh();
        });

        // Branch selector (fixed) | search field (stretches in CENTER, never a fixed column count) | tail (wraps below
        // the search row on narrow panels instead of overlapping "N commits \u00b7 N lanes").
        JPanel filterLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 6, 0), Ui.Surface.NONE);
        filterLeft.add(Ui.muted("Branch"));
        filterLeft.add(branchFilter);
        searchField.setMinimumSize(new Dimension(40, 24));
        filterTop.add(filterLeft, BorderLayout.WEST);
        filterTop.add(searchField, BorderLayout.CENTER);
        filterTail.add(summaryLabel);
        filterTail.add(newBranchButton);
        filterTail.add(newWorktreeButton);
        filterBar.add(filterTop, BorderLayout.NORTH);
        layoutFilterTail(false);

        table = new JTable() {
            @Override
            public String getToolTipText(MouseEvent event) {
                int row = rowAtPoint(event.getPoint());
                if (row < 0 || row >= tableModel.rows.size()) {
                    return null;
                }
                CommitInfo c = tableModel.rows.get(row).commit();
                return c.shortSha() + " \u2014 " + c.subject() + " (" + c.authorName() + ")";
            }
        };
        table.setAutoCreateColumnsFromModel(false);
        table.setModel(tableModel);
        table.setRowHeight(ROW_HEIGHT);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        table.setRowSelectionAllowed(true);
        table.setColumnSelectionAllowed(false);
        table.setFocusable(true);
        table.setName("commitGraphTable");
        buildColumns();
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                onRowSelected();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { maybePopup(e); }
            @Override public void mouseReleased(MouseEvent e) { maybePopup(e); }
        });
        tableScroll = Ui.scroll(table);
        Ui.borderless(tableScroll);

        JPanel top = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        top.add(filterBar, BorderLayout.NORTH);
        top.add(tableScroll, BorderLayout.CENTER);
        top.setMinimumSize(new Dimension(200, 120));

        inspector.setMinimumSize(new Dimension(200, 100));
        diffViewer.setMinimumSize(new Dimension(200, 100));
        bottomSplit = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, inspector, diffViewer, 0.30);
        bottomSplit.setMinimumSize(new Dimension(300, 140));
        mainSplit = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottomSplit, 0.52);
        add(mainSplit, BorderLayout.CENTER);

        inspector.setOnFileSelected(this::openFile);
        inspector.setOnRestore(this::restoreSelectedFile);
        applyTheme();
    }

    // ------------------------------------------------------------------ filter bar

    /** Filter bar that moves the summary/actions tail below the search row when it gets narrow. */
    private final class FilterBar extends JPanel {
        private boolean wrapped;

        FilterBar() {
            super(new BorderLayout(0, 4));
            Ui.surface(this, Ui.Surface.ELEVATED);
        }

        @Override
        public void doLayout() {
            boolean narrow = getWidth() > 0 && getWidth() < FILTER_WRAP_WIDTH;
            if (narrow != wrapped) {
                layoutFilterTail(narrow);
            }
            super.doLayout();
        }
    }

    /** Places the tail (summary + buttons) beside the search field (wide) or on its own row below (narrow). */
    private void layoutFilterTail(boolean narrow) {
        filterTop.remove(filterTail);
        filterBar.remove(filterTail);
        if (narrow) {
            filterBar.add(filterTail, BorderLayout.SOUTH);
        } else {
            filterTop.add(filterTail, BorderLayout.EAST);
        }
        if (filterBar instanceof FilterBar fb) {
            fb.wrapped = narrow;
        }
        filterBar.revalidate();
    }

    /** True when the summary/actions tail sits on its own second row (test accessor). */
    public boolean isFilterTailWrapped() {
        return filterBar instanceof FilterBar fb && fb.wrapped;
    }

    public JPanel filterBar() {
        return filterBar;
    }

    public PlaceholderTextField searchField() {
        return searchField;
    }

    public JLabel summaryLabel() {
        return summaryLabel;
    }

    // ------------------------------------------------------------------ columns

    private void buildColumns() {
        String[] titles = {"Graph", "Description", "Author", "Date", "Commit"};
        int[] widths = {110, 620, 150, 120, 90};
        for (int i = 0; i < titles.length; i++) {
            TableColumn col = new TableColumn(i, widths[i]);
            col.setHeaderValue(titles[i]);
            col.setPreferredWidth(widths[i]);
            switch (i) {
                case 0 -> col.setCellRenderer(graphRenderer);
                case 1 -> col.setCellRenderer(subjectRenderer);
                case 4 -> col.setCellRenderer(new TextRenderer(true, false));
                case 3 -> col.setCellRenderer(new TextRenderer(false, true));
                default -> col.setCellRenderer(new TextRenderer(false, false));
            }
            table.addColumn(col);
        }
    }

    private void updateGraphColumnWidth() {
        int lanes = graph == null ? 1 : Math.max(1, graph.maxLanes());
        int w = Math.max(72, Math.min(280, 20 + lanes * LANE_WIDTH));
        TableColumn col = table.getColumnModel().getColumn(0);
        col.setMinWidth(60);
        col.setMaxWidth(320);
        col.setPreferredWidth(w);
        col.setWidth(w);
        graphRenderer.maxLanes = lanes;
    }

    // ------------------------------------------------------------------ loading

    public void refresh() {
        final String repo = host.repoId();
        if (repo == null) {
            return;
        }
        final int gen = ++generation;
        final String branch = selectedBranchFilter();
        final String search = searchField.getText() == null ? "" : searchField.getText().trim();
        AsyncRunner.run(() -> new Loaded(host.client().branches(repo),
                host.client().graph(repo, COMMIT_LIMIT, branch, search)),
            loaded -> {
                if (gen != generation) {
                    return;
                }
                applyLoaded(loaded);
            }, host::onError);
    }

    private record Loaded(List<BranchInfo> branches, GraphResponse graph) {}

    private String selectedBranchFilter() {
        Object item = branchFilter.getSelectedItem();
        if (item == null || ALL_BRANCHES.equals(item)) {
            return null;
        }
        return item.toString();
    }

    private void applyLoaded(Loaded loaded) {
        branches = loaded.branches() == null ? List.of() : loaded.branches();
        graph = loaded.graph();
        updateBranchFilter();
        tableModel.setRows(graph == null || graph.rows() == null ? List.of() : graph.rows());
        updateGraphColumnWidth();
        int total = graph == null ? 0 : graph.totalCommits();
        int lanes = graph == null ? 0 : graph.maxLanes();
        summaryLabel.setText(Fmt.plural(total, "commit") + " \u00b7 " + Fmt.plural(lanes, "lane"));
        // restore selection
        String keep = selectedSha;
        int target = -1;
        if (keep != null) {
            target = tableModel.indexOf(keep);
        }
        if (target < 0) {
            target = tableModel.headIndex();
        }
        if (target < 0 && tableModel.getRowCount() > 0) {
            target = 0;
        }
        if (target >= 0) {
            table.getSelectionModel().setSelectionInterval(target, target);
            Ui.scrollToVisible(table, table.getCellRect(target, 0, true));
            // selection listener may not fire when index unchanged: force detail load
            if (!java.util.Objects.equals(selectedSha, tableModel.rows.get(target).commit().sha()) || inspector.isEmpty()) {
                onRowSelected();
            }
        } else {
            selectedSha = null;
            inspector.clear();
            diffViewer.showEmpty();
        }
        table.revalidate();
        table.repaint();
    }

    private void updateBranchFilter() {
        updatingFilters = true;
        try {
            Object previous = branchFilter.getSelectedItem();
            List<String> items = new ArrayList<>();
            items.add(ALL_BRANCHES);
            for (BranchInfo b : branches) {
                if (!b.remote()) items.add(b.name());
            }
            for (BranchInfo b : branches) {
                if (b.remote()) items.add(b.name());
            }
            branchFilter.setModel(new DefaultComboBoxModel<>(items.toArray(new String[0])));
            branchFilter.setSelectedItem(previous != null && items.contains(previous.toString()) ? previous : ALL_BRANCHES);
        } finally {
            updatingFilters = false;
        }
    }

    // ------------------------------------------------------------------ selection

    private void onRowSelected() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= tableModel.rows.size()) {
            return;
        }
        String sha = tableModel.rows.get(row).commit().sha();
        selectedSha = sha;
        pendingDetailSha = sha;
        final String repo = host.repoId();
        AsyncRunner.run(() -> host.client().commitDetail(repo, sha), detail -> {
            if (!sha.equals(pendingDetailSha)) {
                return;
            }
            inspector.showCommit(detail);
            FileChange first = FileTree.firstFile(inspector.tree());
            if (first != null) {
                inspector.selectFile(first.path());
            } else {
                diffViewer.showMessage("empty", "No file changes", "This commit does not change any tracked files.", Ui.Tone.MUTED);
            }
        }, host::onError);
    }

    private void openFile(FileChange file) {
        if (file == null) {
            return;
        }
        final String repo = host.repoId();
        final String sha = selectedSha;
        if (file.sensitive()) {
            diffViewer.showMessage("sensitive", "Sensitive file", "Content of " + file.path()
                + " is hidden (" + (file.sensitiveReason() == null ? "may contain secrets" : file.sensitiveReason()) + ").",
                Ui.Tone.WARNING);
            return;
        }
        diffViewer.showLoading(file.path());
        AsyncRunner.run(() -> host.client().diff(repo, file.path(), false, sha, null),
            diffViewer::showDiff,
            err -> diffViewer.showError(file.path(), err.getMessage()));
    }

    // ------------------------------------------------------------------ context menu

    private void maybePopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int row = table.rowAtPoint(e.getPoint());
        if (row < 0) {
            return;
        }
        if (!table.isRowSelected(row)) {
            table.getSelectionModel().setSelectionInterval(row, row);
        }
        buildPopup(row).show(table, e.getX(), e.getY());
    }

    JPopupMenu buildPopup(int row) {
        GraphRow gr = tableModel.rows.get(row);
        CommitInfo c = gr.commit();
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("Checkout", !gr.head() || checkoutTarget(c) != null, () -> checkout(c)));
        menu.add(menuItem("New Branch Here\u2026", true, () -> newBranchHere(c.sha())));
        menu.add(menuItem("New Worktree Here\u2026", true, () -> newWorktreeHere(c.sha())));
        menu.addSeparator();
        menu.add(menuItem("Merge Into Current", !gr.head(), () -> mergeIntoCurrent(c)));
        menu.add(menuItem("Cherry-Pick", !gr.head(), () -> cherryPick(c)));
        menu.add(menuItem("Revert", true, () -> revert(c)));
        menu.addSeparator();
        menu.add(menuItem("Create Tag\u2026", true, () -> createTag(c)));
        menu.add(menuItem("Copy SHA", true, () -> copySha(c)));
        Ui.stylePopup(menu);
        return menu;
    }

    private JMenuItem menuItem(String text, boolean enabled, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.setEnabled(enabled);
        item.addActionListener(e -> action.run());
        return item;
    }

    private static String checkoutTarget(CommitInfo c) {
        if (c.refs() != null) {
            for (RefBadge b : c.refs()) {
                if ("LOCAL_BRANCH".equals(b.type())) {
                    return b.name();
                }
            }
        }
        return null;
    }

    private static String mergeSource(CommitInfo c) {
        if (c.refs() != null) {
            for (RefBadge b : c.refs()) {
                if ("LOCAL_BRANCH".equals(b.type())) return b.name();
            }
            for (RefBadge b : c.refs()) {
                if ("REMOTE_BRANCH".equals(b.type())) return b.name();
            }
        }
        return c.sha();
    }

    private void checkout(CommitInfo c) {
        String local = checkoutTarget(c);
        String target = local != null ? local : c.sha();
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().checkoutBranch(repo, target, force),
            r -> host.afterLiveFilesChanged(r, "Checked out " + (local != null ? local : c.shortSha())), host::onError);
    }

    /** Restores the file selected in the inspector from the selected commit into the live files. */
    public void restoreSelectedFile() {
        FileChange file = inspector.selectedFile();
        String sha = selectedSha;
        if (file == null || sha == null) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Select a changed file to restore");
            return;
        }
        String shortSha = Fmt.shortSha(sha);
        if (!GitDialogs.confirmText(host.dialogParent(), "Restore File",
            "Restore " + file.path() + " to its content at " + shortSha + "? The live file is overwritten and the "
                + "Gateway rescans.", "Restore File", true)) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().restoreCommitFile(repo, sha, file.path(), force),
            r -> host.afterLiveFilesChanged(r, "Restored " + Fmt.fileName(file.path()) + " from " + shortSha), host::onError);
    }

    /** Opens the New Branch dialog; {@code startSha} null uses the selected commit or HEAD. */
    public void newBranchHere(String startSha) {
        String start = startSha != null ? startSha : (selectedSha != null ? selectedSha : "HEAD");
        GitDialogs.BranchRequest req = GitDialogs.promptNewBranch(host.dialogParent(), start);
        if (req == null) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(),
            force -> host.client().createBranch(repo, req.name(), req.startPoint(), req.checkout(), force),
            r -> afterAction(r, "Created branch " + req.name()), host::onError);
    }

    /** Opens the New Worktree dialog; {@code baseSha} null uses the selected commit or HEAD. */
    public void newWorktreeHere(String baseSha) {
        String base = baseSha != null ? baseSha : (selectedSha != null ? selectedSha : "HEAD");
        GitDialogs.WorktreeRequest req = GitDialogs.promptNewWorktree(host.dialogParent(), branches, base);
        if (req == null) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().addWorktree(repo, req.name(), req.branch(), req.baseRef(), req.createBranch()),
            r -> afterAction(r, "Created worktree " + req.name()), host::onError);
    }

    private void mergeIntoCurrent(CommitInfo c) {
        String source = mergeSource(c);
        String current = graph == null ? "current branch" : graph.currentBranch();
        if (!GitDialogs.confirmText(host.dialogParent(), "Merge", "Merge " + source + " into " + current + "?", "Merge", false)) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().mergeBranch(repo, source, false, force),
            r -> afterAction(r, "Merged " + source), host::onError);
    }

    private void cherryPick(CommitInfo c) {
        if (!GitDialogs.confirmText(host.dialogParent(), "Cherry-Pick",
            "Cherry-pick " + c.shortSha() + " \u201c" + c.subject() + "\u201d onto the current branch?", "Cherry-Pick", false)) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().cherryPick(repo, c.sha(), force),
            r -> afterAction(r, "Cherry-picked " + c.shortSha()), host::onError);
    }

    private void revert(CommitInfo c) {
        if (!GitDialogs.confirmText(host.dialogParent(), "Revert",
            "Create a new commit reverting " + c.shortSha() + " \u201c" + c.subject() + "\u201d?", "Revert", true)) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().revertCommit(repo, c.sha(), force),
            r -> afterAction(r, "Reverted " + c.shortSha()), host::onError);
    }

    private void createTag(CommitInfo c) {
        GitDialogs.TagRequest req = GitDialogs.promptTag(host.dialogParent(), c.shortSha());
        if (req == null) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().createTag(repo, req.name(), c.sha(), req.message()),
            r -> afterAction(r, "Created tag " + req.name()), host::onError);
    }

    private void copySha(CommitInfo c) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(c.sha()), null);
            host.toast(WorkspaceHost.ToastKind.INFO, "Copied " + c.shortSha());
        } catch (RuntimeException ex) {
            host.toast(WorkspaceHost.ToastKind.WARNING, "Clipboard unavailable");
        }
    }

    private void afterAction(io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse r, String ok) {
        host.reportResult(r, ok);
        if (r != null && r.ok()) {
            host.refreshAll();
        }
    }

    // ------------------------------------------------------------------ test / host helpers

    public JTable getTable() {
        return table;
    }

    public int rowCount() {
        return tableModel.getRowCount();
    }

    public GraphResponse getGraph() {
        return graph;
    }

    public String getSelectedSha() {
        return selectedSha;
    }

    public DiffViewerPanel getDiffViewer() {
        return diffViewer;
    }

    public JComboBox<String> getBranchFilter() {
        return branchFilter;
    }

    public JTable table() {
        return table;
    }

    /** Forgets the remembered selection (used when switching repositories). */
    public void clearSelection() {
        selectedSha = null;
        pendingDetailSha = null;
        table.clearSelection();
        inspector.clear();
        diffViewer.showEmpty();
    }

    /** Selects the row with the given full sha; returns false when absent. */
    public boolean selectCommit(String sha) {
        int idx = tableModel.indexOf(sha);
        if (idx < 0) {
            return false;
        }
        table.getSelectionModel().setSelectionInterval(idx, idx);
        Ui.scrollToVisible(table, table.getCellRect(idx, 0, true));
        onRowSelected();
        return true;
    }

    public boolean selectRow(int row) {
        if (row < 0 || row >= tableModel.getRowCount()) {
            return false;
        }
        table.getSelectionModel().setSelectionInterval(row, row);
        onRowSelected();
        return true;
    }

    public boolean selectFile(String path) {
        return inspector.selectFile(path);
    }

    public GitButton getRestoreButton() {
        return inspector.restoreButton();
    }

    /** The "Changed files  +N -N  [Restore File]" header row of the Commit Inspector. */
    public JPanel getInspectorFilesHeader() {
        return inspector.filesHeader();
    }

    /** Re-applies the palette (alias used by tests and the workspace). */
    public void refreshTheme() {
        applyTheme();
    }

    public void dispose() {
        searchTimer.stop();
        diffViewer.dispose();
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        filterBar.setBorder(javax.swing.BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 12)));
        Ui.applyChildren(this);
        table.setRowHeight(ROW_HEIGHT);
        table.setBackground(p.surface());
        table.getTableHeader().setPreferredSize(new Dimension(table.getTableHeader().getPreferredSize().width, 26));
        repaint();
    }

    // ------------------------------------------------------------------ model

    private static final class GraphTableModel extends AbstractTableModel {
        private List<GraphRow> rows = List.of();

        void setRows(List<GraphRow> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        int indexOf(String sha) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).commit().sha().equals(sha)) {
                    return i;
                }
            }
            return -1;
        }

        int headIndex() {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).head()) {
                    return i;
                }
            }
            return -1;
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 5;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            GraphRow row = rows.get(rowIndex);
            CommitInfo c = row.commit();
            return switch (columnIndex) {
                case 0, 1 -> row;
                case 2 -> c.authorName();
                case 3 -> Fmt.relativeTime(c.authorEpochSeconds());
                default -> c.shortSha();
            };
        }
    }

    // ------------------------------------------------------------------ renderers

    static Color rowBackground(JTable table, int row, boolean selected, GraphRow gr, GitThemePalette p) {
        if (selected) {
            return p.selectionBg();
        }
        if (gr != null && gr.head()) {
            return Ui.blend(p.accentBg(), p.surface(), 0.55f);
        }
        return row % 2 == 0 ? p.surface() : Ui.blend(p.bg(), p.surface(), 0.4f);
    }

    /** Multi-lane Bezier graph cell. */
    static final class GraphCellRenderer extends JComponent implements javax.swing.table.TableCellRenderer {
        int maxLanes = 1;
        private GraphRow row;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int rowIndex, int column) {
            this.row = value instanceof GraphRow gr ? gr : null;
            this.background = rowBackground(table, rowIndex, isSelected, row, GitThemePalette.current());
            return this;
        }

        static float laneX(int lane) {
            return 12f + lane * LANE_WIDTH + LANE_WIDTH / 2f - 4f;
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(background);
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (row == null) {
                    return;
                }
                int h = getHeight();
                float mid = h / 2f;
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                for (GraphEdge e : row.edgesAbove()) {
                    drawEdge(g2, p, e, 0f, mid);
                }
                for (GraphEdge e : row.edgesBelow()) {
                    drawEdge(g2, p, e, mid, h);
                }
                drawNode(g2, p, laneX(row.lane()), mid);
            } finally {
                g2.dispose();
            }
        }

        private void drawEdge(Graphics2D g2, GitThemePalette p, GraphEdge e, float y0, float y1) {
            g2.setColor(p.laneColor(e.colorIndex()));
            float x0 = laneX(e.fromLane());
            float x1 = laneX(e.toLane());
            Path2D path = new Path2D.Float();
            path.moveTo(x0, y0);
            if (e.fromLane() == e.toLane()) {
                path.lineTo(x1, y1);
            } else {
                float ym = (y0 + y1) / 2f;
                path.curveTo(x0, ym, x1, ym, x1, y1);
            }
            g2.draw(path);
        }

        private void drawNode(Graphics2D g2, GitThemePalette p, float cx, float cy) {
            Color lane = p.laneColor(row.colorIndex());
            // separation halo so lines never touch the node
            g2.setColor(background);
            g2.fill(new Ellipse2D.Float(cx - 8.5f, cy - 8.5f, 17f, 17f));
            boolean head = row.head();
            boolean merge = row.mergeCommit();
            if (merge) {
                g2.setColor(lane);
                g2.setStroke(new BasicStroke(1.7f));
                g2.draw(new Ellipse2D.Float(cx - 7f, cy - 7f, 14f, 14f));
                g2.draw(new Ellipse2D.Float(cx - 3.6f, cy - 3.6f, 7.2f, 7.2f));
                if (head) {
                    g2.fill(new Ellipse2D.Float(cx - 1.6f, cy - 1.6f, 3.2f, 3.2f));
                }
            } else {
                g2.setColor(lane);
                g2.fill(new Ellipse2D.Float(cx - 4.5f, cy - 4.5f, 9f, 9f));
                if (head) {
                    g2.setStroke(new BasicStroke(1.8f));
                    g2.draw(new Ellipse2D.Float(cx - 7.5f, cy - 7.5f, 15f, 15f));
                }
            }
        }
    }

    /** Ref pills followed by the commit subject. */
    static final class SubjectCellRenderer extends JComponent implements javax.swing.table.TableCellRenderer {
        private GraphRow row;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int rowIndex, int column) {
            this.row = value instanceof GraphRow gr ? gr : null;
            this.selected = isSelected;
            this.background = rowBackground(table, rowIndex, isSelected, row, GitThemePalette.current());
            return this;
        }

        private static int rank(String type) {
            return switch (type == null ? "" : type) {
                case "HEAD" -> 0;
                case "LOCAL_BRANCH" -> 1;
                case "REMOTE_BRANCH" -> 2;
                case "TAG" -> 3;
                case "WORKTREE" -> 4;
                default -> 5;
            };
        }

        static List<RefBadge> orderedBadges(CommitInfo c) {
            List<RefBadge> out = new ArrayList<>(c.refs() == null ? List.of() : c.refs());
            out.sort((a, b) -> Integer.compare(rank(a.type()), rank(b.type())));
            return out;
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(background);
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (row == null) {
                    return;
                }
                int h = getHeight();
                int x = 6;
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10.5f);
                int pillH = 18;
                int budget = Math.max(80, getWidth() - 160);
                List<RefBadge> badges = orderedBadges(row.commit());
                int shown = 0;
                for (RefBadge b : badges) {
                    GitThemePalette.PillColors colors = p.pillColors(b.type());
                    javax.swing.Icon ic = switch (b.type() == null ? "" : b.type()) {
                        case "LOCAL_BRANCH", "REMOTE_BRANCH" -> GitIcons.branch(11, colors.foreground());
                        case "TAG" -> GitIcons.tag(11, colors.foreground());
                        case "WORKTREE" -> b.locked() ? GitIcons.lock(11, colors.foreground())
                            : GitIcons.worktree(11, colors.foreground());
                        default -> null;
                    };
                    String label = "HEAD".equals(b.type()) ? "HEAD" : b.name();
                    FontMetrics fm = g2.getFontMetrics(pillFont);
                    int w = Ui.pillWidth(fm, label, ic);
                    if (x + w > budget && shown > 0) {
                        g2.setFont(pillFont);
                        g2.setColor(selected ? p.selectionFg() : p.textMuted());
                        g2.drawString("+" + (badges.size() - shown), x, (h - fm.getHeight()) / 2 + fm.getAscent());
                        x += fm.stringWidth("+" + (badges.size() - shown)) + 8;
                        break;
                    }
                    Ui.drawPill(g2, x, (h - pillH) / 2, pillH, label, ic, colors, pillFont);
                    x += w + 5;
                    shown++;
                }
                if (shown > 0) {
                    x += 3;
                }
                Font font = GitThemePalette.uiFont(Font.PLAIN, 12.5f);
                g2.setFont(font);
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(selected ? p.selectionFg() : p.text());
                String subject = Ui.ellipsizeEnd(fm, row.commit().subject(), Math.max(20, getWidth() - x - 8));
                g2.drawString(subject, x, (h - fm.getHeight()) / 2 + fm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }

    /** Plain text cells (author, date, sha). */
    static final class TextRenderer extends DefaultTableCellRenderer {
        private final boolean mono;
        private final boolean muted;

        TextRenderer(boolean mono, boolean muted) {
            this.mono = mono;
            this.muted = muted;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, false, row, column);
            GitThemePalette p = GitThemePalette.current();
            GraphRow gr = null;
            try {
                Object v = table.getModel().getValueAt(row, 0);
                gr = v instanceof GraphRow g ? g : null;
            } catch (RuntimeException ignored) {
                // row removed concurrently
            }
            setBackground(rowBackground(table, row, isSelected, gr, p));
            setOpaque(true);
            if (isSelected) {
                setForeground(p.selectionFg());
            } else {
                setForeground(mono ? p.accent() : muted ? p.textMuted() : p.text());
            }
            setFont(mono ? GitThemePalette.monoFont(Font.PLAIN, 12f) : GitThemePalette.uiFont(Font.PLAIN, 12f));
            setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 8, 0, 8));
            return this;
        }
    }

    // ------------------------------------------------------------------ inspector

    /** Commit details + Ignition-grouped changed files. */
    static final class CommitInspector extends JPanel implements Themed {
        private final JPanel pills = Ui.panel(new FlowLayout(FlowLayout.LEFT, 5, 0), Ui.Surface.NONE);
        private final JTextArea subject = Ui.transparent(new JTextArea());
        private final JLabel meta = Ui.muted("");
        private final JTextArea bodyText = Ui.transparent(new JTextArea());
        private final JLabel filesTitle = Ui.bold(Ui.label("Files"));
        private final Pill filesPill = Pill.neutral("0 files", null);
        private final Pill addPill = Pill.success("+0", null);
        private final Pill delPill = Pill.danger("\u22120", null);
        private final GitTree tree = new GitTree(FileTree.model(List.of(), List.of(), null, true));
        private final JScrollPane treeScroll;
        // Files + counts on the start slot, "Restore File" on the end slot: wraps onto its own right-aligned row
        // when the inspector is narrow so it can never overlap the "+N / \u2212N" pills.
        private final JPanel filesHeader = Ui.panel(new WrapRowLayout(8, 6), Ui.Surface.ELEVATED);
        private final GitButton restoreButton = Ui.button("Restore File", c -> GitIcons.refresh(12, c), GitButton.Variant.DEFAULT, e -> this.onRestore.run());
        private Runnable onRestore = () -> { };
        private FileChange selected;
        private final JPanel header = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        private Consumer<FileChange> onFileSelected = f -> { };
        private boolean empty = true;
        private boolean selecting;

        CommitInspector() {
            super(new BorderLayout());
            subject.setEditable(false);
            subject.setLineWrap(true);
            subject.setWrapStyleWord(true);
            Ui.bold(subject);
            Ui.size(subject, Ui.Size.LARGE);
            bodyText.setEditable(false);
            bodyText.setLineWrap(true);
            bodyText.setWrapStyleWord(true);

            JPanel top = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
            top.setBorder(Ui.pad(12, 14, 8, 14));
            top.add(pills, BorderLayout.NORTH);
            JPanel mid = Ui.panel(new BorderLayout(0, 4), Ui.Surface.NONE);
            mid.add(subject, BorderLayout.NORTH);
            mid.add(meta, BorderLayout.CENTER);
            mid.add(bodyText, BorderLayout.SOUTH);
            top.add(mid, BorderLayout.CENTER);
            header.add(top, BorderLayout.CENTER);

            JPanel titleRow = Ui.panel(new FlowLayout(FlowLayout.LEFT, 6, 0), Ui.Surface.NONE);
            titleRow.add(filesTitle);
            titleRow.add(filesPill);
            titleRow.add(addPill);
            titleRow.add(delPill);
            restoreButton.setName("restoreFileButton");
            restoreButton.setEnabled(false);
            restoreButton.setToolTipText("Overwrite the live file with its content from this commit");
            filesHeader.add(titleRow, "start");
            filesHeader.add(restoreButton, "end");

            tree.setCellRenderer(new FileTree.Renderer());
            tree.setName("commitFilesTree");
            treeScroll = Ui.scroll(tree);
            Ui.borderless(treeScroll);
            tree.addTreeSelectionListener(e -> {
                if (selecting) {
                    return;
                }
                Object last = tree.getLastSelectedPathComponent();
                if (last instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof FileChange f) {
                    selected = f;
                    restoreButton.setEnabled(!f.sensitive());
                    onFileSelected.accept(f);
                }
            });

            JPanel files = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
            files.add(filesHeader, BorderLayout.NORTH);
            files.add(treeScroll, BorderLayout.CENTER);
            add(header, BorderLayout.NORTH);
            add(files, BorderLayout.CENTER);
            applyTheme();
        }

        void setOnRestore(Runnable r) {
            this.onRestore = r == null ? () -> { } : r;
        }

        FileChange selectedFile() {
            return selected;
        }

        GitButton restoreButton() {
            return restoreButton;
        }

        void setOnFileSelected(Consumer<FileChange> c) {
            this.onFileSelected = c == null ? f -> { } : c;
        }

        boolean isEmpty() {
            return empty;
        }

        JPanel filesHeader() {
            return filesHeader;
        }

        GitTree tree() {
            return tree;
        }

        void clear() {
            empty = true;
            selected = null;
            restoreButton.setEnabled(false);
            pills.removeAll();
            subject.setText("");
            meta.setText("");
            bodyText.setText("");
            bodyText.setVisible(false);
            tree.setModel(FileTree.model(List.of(), List.of(), null, true));
            filesPill.setText("0 files");
            addPill.setText("+0");
            delPill.setText("\u22120");
            revalidate();
            repaint();
        }

        void showCommit(CommitDetailResponse d) {
            empty = false;
            CommitInfo c = d.commit();
            pills.removeAll();
            pills.add(new Pill(c.shortSha(), null, () -> {
                GitThemePalette p = GitThemePalette.current();
                return new GitThemePalette.PillColors(p.surfaceElevated(), p.border(), p.accent());
            }));
            for (RefBadge b : SubjectCellRenderer.orderedBadges(c)) {
                GitThemePalette.PillColors colors = GitThemePalette.current().pillColors(b.type());
                javax.swing.Icon ic = switch (b.type() == null ? "" : b.type()) {
                    case "LOCAL_BRANCH", "REMOTE_BRANCH" -> GitIcons.branch(11, colors.foreground());
                    case "TAG" -> GitIcons.tag(11, colors.foreground());
                    case "WORKTREE" -> b.locked() ? GitIcons.lock(11, colors.foreground()) : GitIcons.worktree(11, colors.foreground());
                    default -> null;
                };
                pills.add(Pill.ofType(b.type(), "HEAD".equals(b.type()) ? "HEAD" : b.name(), ic));
            }
            subject.setText(c.subject());
            StringBuilder m = new StringBuilder();
            m.append(c.authorName() == null ? "" : c.authorName());
            if (c.authorEpochSeconds() > 0) {
                m.append("  \u00b7  ").append(Fmt.absoluteTime(c.authorEpochSeconds()));
            }
            if (c.parentShas() != null && !c.parentShas().isEmpty()) {
                List<String> parents = new ArrayList<>();
                for (String ps : c.parentShas()) parents.add(Fmt.shortSha(ps));
                m.append("  \u00b7  ").append(c.parentShas().size() > 1 ? "parents " : "parent ").append(String.join(", ", parents));
            }
            meta.setText(m.toString());
            String body = c.body() == null ? "" : c.body().trim();
            bodyText.setText(body);
            bodyText.setVisible(!body.isEmpty());

            List<FileChange> files = d.files() == null ? List.of() : d.files();
            tree.setModel(FileTree.model(d.groups(), files, null, true));
            tree.expandAllRows();
            int count = FileTree.countFiles(tree);
            filesPill.setText(Fmt.plural(count, "file"));
            addPill.setText("+" + d.additions());
            delPill.setText("\u2212" + d.deletions());
            pills.revalidate();
            revalidate();
            repaint();
        }

        boolean selectFile(String path) {
            return FileTree.selectFile(tree, path);
        }

        @Override
        public void applyTheme() {
            GitThemePalette p = GitThemePalette.current();
            setOpaque(true);
            setBackground(p.bg());
            filesHeader.setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createMatteBorder(1, 0, 1, 0, p.border()), Ui.pad(6, 14, 6, 10)));
            Ui.applyChildren(this);
            tree.setRowHeight(26);
            meta.setFont(GitThemePalette.uiFont(Font.PLAIN, 11.5f));
            repaint();
        }
    }

    JSplitPane mainSplit() {
        return mainSplit;
    }

    JScrollPane tableScroll() {
        return tableScroll;
    }
}
