package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeResourceInfo;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableColumn;
import javax.swing.table.TableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;

/** Worktrees tab: linked worktree management + resource inspector with live comparison, diff and import. */
public final class WorktreesPanel extends JPanel implements Themed {

    private final WorkspaceHost host;

    private final WorktreeModel worktreeModel = new WorktreeModel();
    private final ResourceModel resourceModel = new ResourceModel();
    private final JTable worktreeTable = Ui.table(worktreeModel);
    private final JTable resourceTable = Ui.table(resourceModel);
    private final GitButton newButton;
    private final GitButton lockButton;
    private final GitButton removeButton;
    private final GitButton pruneButton;
    private final GitButton diffButton;
    private final GitButton importButton;
    private final JLabel inspectorTitle = Ui.bold(Ui.label("Worktree Resource Inspector"));
    private final Pill resourceCount = Pill.neutral("0", null);
    private final JLabel inspectorHint = Ui.muted("");
    private final JLabel worktreeHeading = Ui.bold(Ui.label("Worktrees"));
    private final Pill worktreeCount = Pill.neutral("0", null);
    private final DiffViewerPanel diffViewer = new DiffViewerPanel();
    private final ProportionalSplitPane mainSplit;
    private final ProportionalSplitPane bottomSplit;
    private final JPanel worktreeToolbar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final JPanel resourceToolbar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);

    private List<BranchInfo> branches = List.of();
    private int generation;
    private int resourceGeneration;
    private int diffGeneration;

    public WorktreesPanel(WorkspaceHost host) {
        super(new BorderLayout());
        this.host = host;

        newButton = Ui.button("New Worktree", c -> GitIcons.plus(13, c), GitButton.Variant.PRIMARY, e -> newWorktree());
        lockButton = Ui.button("Lock", c -> GitIcons.lock(13, c), GitButton.Variant.DEFAULT, e -> toggleLock());
        removeButton = Ui.button("Remove", c -> GitIcons.trash(13, c), GitButton.Variant.DANGER, e -> removeSelected());
        pruneButton = Ui.button("Prune", c -> GitIcons.refresh(13, c), GitButton.Variant.DEFAULT, e -> prune());
        diffButton = Ui.button("Diff vs Live", c -> GitIcons.diff(13, c), GitButton.Variant.DEFAULT, e -> diffSelectedResource());
        importButton = Ui.button("Import to Live", c -> GitIcons.pull(13, c), GitButton.Variant.PRIMARY, e -> importSelectedResource());

        // worktree table
        worktreeTable.setAutoCreateColumnsFromModel(false);
        worktreeTable.setRowHeight(32);
        worktreeTable.setName("worktreeTable");
        worktreeTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        worktreeTable.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        String[] wtTitles = {"Name", "Branch / SHA", "Path", "Dirty", "Locked"};
        int[] wtWidths = {190, 230, 420, 100, 220};
        WorktreeRenderer wtRenderer = new WorktreeRenderer();
        for (int i = 0; i < wtTitles.length; i++) {
            TableColumn col = new TableColumn(i, wtWidths[i]);
            col.setHeaderValue(wtTitles[i]);
            col.setCellRenderer(wtRenderer);
            worktreeTable.addColumn(col);
        }
        worktreeTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                onWorktreeSelected();
            }
        });

        // resource table
        resourceTable.setAutoCreateColumnsFromModel(false);
        resourceTable.setRowHeight(30);
        resourceTable.setName("worktreeResourceTable");
        resourceTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        resourceTable.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        String[] resTitles = {"Display Name", "Category", "Live Comparison"};
        int[] resWidths = {260, 170, 170};
        ResourceRenderer resRenderer = new ResourceRenderer();
        for (int i = 0; i < resTitles.length; i++) {
            TableColumn col = new TableColumn(i, resWidths[i]);
            col.setHeaderValue(resTitles[i]);
            col.setCellRenderer(resRenderer);
            resourceTable.addColumn(col);
        }
        resourceTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateButtons();
            }
        });

        // toolbars
        JPanel wtLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        wtLeft.add(worktreeHeading);
        wtLeft.add(worktreeCount);
        JPanel wtRight = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        wtRight.add(newButton);
        wtRight.add(lockButton);
        wtRight.add(removeButton);
        wtRight.add(pruneButton);
        worktreeToolbar.add(wtLeft, BorderLayout.WEST);
        worktreeToolbar.add(wtRight, BorderLayout.EAST);

        JPanel resLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        resLeft.add(inspectorTitle);
        resLeft.add(resourceCount);
        resLeft.add(inspectorHint);
        JPanel resRight = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        resRight.add(diffButton);
        resRight.add(importButton);
        resourceToolbar.add(resLeft, BorderLayout.WEST);
        resourceToolbar.add(resRight, BorderLayout.EAST);

        JScrollPane wtScroll = Ui.scroll(worktreeTable);
        Ui.borderless(wtScroll);
        JPanel top = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        top.add(worktreeToolbar, BorderLayout.NORTH);
        top.add(wtScroll, BorderLayout.CENTER);
        top.setMinimumSize(new Dimension(300, 120));

        JScrollPane resScroll = Ui.scroll(resourceTable);
        Ui.borderless(resScroll);
        JPanel inspector = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        inspector.add(resourceToolbar, BorderLayout.NORTH);
        inspector.add(resScroll, BorderLayout.CENTER);
        inspector.setMinimumSize(new Dimension(320, 120));
        diffViewer.setMinimumSize(new Dimension(240, 120));
        bottomSplit = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, inspector, diffViewer, 0.46);
        bottomSplit.setMinimumSize(new Dimension(300, 140));
        mainSplit = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottomSplit, 0.36);
        add(mainSplit, BorderLayout.CENTER);

        updateButtons();
        applyTheme();
    }

    // ------------------------------------------------------------------ loading

    public void refresh() {
        final String repo = host.repoId();
        if (repo == null) {
            return;
        }
        final int gen = ++generation;
        AsyncRunner.run(() -> new Loaded(host.client().worktrees(repo), host.client().branches(repo)), loaded -> {
            if (gen != generation) {
                return;
            }
            branches = loaded.branches() == null ? List.of() : loaded.branches();
            String keep = selectedWorktree() == null ? null : selectedWorktree().path();
            worktreeModel.setRows(loaded.worktrees() == null ? List.of() : loaded.worktrees());
            worktreeCount.setText(String.valueOf(worktreeModel.getRowCount()));
            int target = keep == null ? -1 : worktreeModel.indexOfPath(keep);
            if (target < 0) {
                target = worktreeModel.firstLinked();
            }
            if (target < 0 && worktreeModel.getRowCount() > 0) {
                target = 0;
            }
            if (target >= 0) {
                worktreeTable.getSelectionModel().setSelectionInterval(target, target);
            } else {
                resourceModel.setRows(List.of());
                inspectorHint.setText("No linked worktrees yet");
            }
            onWorktreeSelected();
            updateButtons();
        }, host::onError);
    }

    private record Loaded(List<WorktreeInfo> worktrees, List<BranchInfo> branches) {}

    private void onWorktreeSelected() {
        WorktreeInfo wt = selectedWorktree();
        updateButtons();
        if (wt == null) {
            resourceModel.setRows(List.of());
            resourceCount.setText("0");
            return;
        }
        if (wt.main()) {
            resourceModel.setRows(List.of());
            resourceCount.setText("0");
            inspectorHint.setText("Main worktree is the live repository \u2014 select a linked worktree to compare");
            diffViewer.showEmpty();
            return;
        }
        inspectorHint.setText("in " + wt.name());
        final String repo = host.repoId();
        final int gen = ++resourceGeneration;
        final String path = wt.path();
        AsyncRunner.run(() -> host.client().worktreeResources(repo, path), rows -> {
            if (gen != resourceGeneration) {
                return;
            }
            resourceModel.setRows(rows == null ? List.of() : rows);
            resourceCount.setText(String.valueOf(resourceModel.getRowCount()));
            if (resourceModel.getRowCount() > 0) {
                int firstDiff = resourceModel.firstNonSame();
                int sel = firstDiff >= 0 ? firstDiff : 0;
                resourceTable.getSelectionModel().setSelectionInterval(sel, sel);
            }
            updateButtons();
        }, err -> {
            resourceModel.setRows(List.of());
            host.onError(err);
        });
    }

    private void updateButtons() {
        WorktreeInfo wt = selectedWorktree();
        boolean linked = wt != null && !wt.main();
        lockButton.setEnabled(linked);
        lockButton.setText(wt != null && wt.locked() ? "Unlock" : "Lock");
        lockButton.tinted(c -> wt != null && wt.locked() ? GitIcons.unlock(13, c) : GitIcons.lock(13, c));
        removeButton.setEnabled(linked);
        WorktreeResourceInfo res = selectedResource();
        diffButton.setEnabled(linked && res != null);
        importButton.setEnabled(linked && res != null && !"SAME".equals(res.liveComparison())
            && !"ONLY_IN_LIVE".equals(res.liveComparison()));
    }

    // ------------------------------------------------------------------ actions

    public void newWorktree() {
        GitDialogs.WorktreeRequest req = GitDialogs.promptNewWorktree(host.dialogParent(), branches, "HEAD");
        if (req == null) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().addWorktree(repo, req.name(), req.branch(), req.baseRef(), req.createBranch()),
            r -> after(r, "Created worktree " + req.name()), host::onError);
    }

    public void toggleLock() {
        WorktreeInfo wt = selectedWorktree();
        if (wt == null || wt.main()) {
            return;
        }
        String repo = host.repoId();
        if (wt.locked()) {
            AsyncRunner.run(() -> host.client().unlockWorktree(repo, wt.path()),
                r -> after(r, "Unlocked " + wt.name()), host::onError);
            return;
        }
        String reason = GitDialogs.promptText(host.dialogParent(), "Lock worktree", "Reason", "", "Lock");
        if (reason == null) {
            return;
        }
        AsyncRunner.run(() -> host.client().lockWorktree(repo, wt.path(), reason),
            r -> after(r, "Locked " + wt.name()), host::onError);
    }

    public void removeSelected() {
        WorktreeInfo wt = selectedWorktree();
        if (wt == null || wt.main()) {
            return;
        }
        if (wt.locked()) {
            host.toast(WorkspaceHost.ToastKind.WARNING, wt.name() + " is locked \u2014 unlock it before removing");
            return;
        }
        String detail = wt.dirtyCount() > 0
            ? " It has " + Fmt.plural(wt.dirtyCount(), "uncommitted change") + " that will be lost."
            : "";
        if (!GitDialogs.confirmText(host.dialogParent(), "Remove worktree",
            "Remove worktree \u201c" + wt.name() + "\u201d and its checkout directory?" + detail, "Remove", true)) {
            return;
        }
        String repo = host.repoId();
        boolean force = wt.dirtyCount() > 0;
        AsyncRunner.run(() -> host.client().removeWorktree(repo, wt.path(), force),
            r -> after(r, "Removed worktree " + wt.name()), host::onError);
    }

    public void prune() {
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().pruneWorktrees(repo),
            r -> after(r, "Pruned stale worktrees"), host::onError);
    }

    /** Loads the live diff of the selected resource into the embedded diff viewer. */
    public void diffSelectedResource() {
        WorktreeInfo wt = selectedWorktree();
        WorktreeResourceInfo res = selectedResource();
        if (wt == null || res == null) {
            return;
        }
        final String repo = host.repoId();
        final int gen = ++diffGeneration;
        diffViewer.showLoading(res.displayName());
        AsyncRunner.run(() -> host.client().diff(repo, res.relativePath(), false, null, wt.path()), d -> {
            if (gen == diffGeneration) {
                diffViewer.showDiff(d);
            }
        }, err -> {
            if (gen == diffGeneration) {
                diffViewer.showError(res.displayName(), err.getMessage());
            }
        });
    }

    public void importSelectedResource() {
        WorktreeInfo wt = selectedWorktree();
        WorktreeResourceInfo res = selectedResource();
        if (wt == null || res == null) {
            return;
        }
        if (!GitDialogs.confirmText(host.dialogParent(), "Import to Live",
            "Copy \u201c" + res.displayName() + "\u201d from worktree " + wt.name()
                + " into the live Gateway files? Existing live files for this resource are overwritten and the Gateway "
                + "will rescan.", "Import to Live", true)) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(),
            force -> host.client().importWorktreeResource(repo, wt.path(), res.relativePath(), force),
            r -> after(r, "Imported " + res.displayName() + " to live"), host::onError);
    }

    private void after(io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse r, String ok) {
        host.reportResult(r, ok);
        if (r != null && r.ok()) {
            host.refreshAll();
        }
    }

    // ------------------------------------------------------------------ test / host helpers

    public WorktreeInfo selectedWorktree() {
        int row = worktreeTable.getSelectedRow();
        return row < 0 || row >= worktreeModel.rows.size() ? null : worktreeModel.rows.get(row);
    }

    public WorktreeResourceInfo selectedResource() {
        int row = resourceTable.getSelectedRow();
        return row < 0 || row >= resourceModel.rows.size() ? null : resourceModel.rows.get(row);
    }

    public boolean selectWorktree(String name) {
        for (int i = 0; i < worktreeModel.rows.size(); i++) {
            if (worktreeModel.rows.get(i).name().equals(name)) {
                worktreeTable.getSelectionModel().setSelectionInterval(i, i);
                onWorktreeSelected();
                return true;
            }
        }
        return false;
    }

    public boolean selectResource(String displayName) {
        for (int i = 0; i < resourceModel.rows.size(); i++) {
            if (resourceModel.rows.get(i).displayName().equals(displayName)) {
                resourceTable.getSelectionModel().setSelectionInterval(i, i);
                updateButtons();
                return true;
            }
        }
        return false;
    }

    public JTable getWorktreeTable() {
        return worktreeTable;
    }

    public JTable getResourceTable() {
        return resourceTable;
    }

    public DiffViewerPanel getDiffViewer() {
        return diffViewer;
    }

    public GitButton getImportButton() {
        return importButton;
    }

    public GitButton getDiffButton() {
        return diffButton;
    }

    public void refreshTheme() {
        applyTheme();
    }

    public void dispose() {
        diffViewer.dispose();
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        for (JPanel bar : new JPanel[] {worktreeToolbar, resourceToolbar}) {
            bar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 12)));
        }
        Ui.applyChildren(this);
        worktreeTable.setRowHeight(32);
        resourceTable.setRowHeight(30);
        repaint();
    }

    // ------------------------------------------------------------------ models

    private static final class WorktreeModel extends AbstractTableModel {
        private List<WorktreeInfo> rows = List.of();

        void setRows(List<WorktreeInfo> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        int indexOfPath(String path) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).path().equals(path)) return i;
            }
            return -1;
        }

        int firstLinked() {
            for (int i = 0; i < rows.size(); i++) {
                if (!rows.get(i).main()) return i;
            }
            return -1;
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 5; }

        @Override
        public Object getValueAt(int row, int column) {
            return rows.get(row);
        }
    }

    private static final class ResourceModel extends AbstractTableModel {
        private List<WorktreeResourceInfo> rows = List.of();

        void setRows(List<WorktreeResourceInfo> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        int firstNonSame() {
            for (int i = 0; i < rows.size(); i++) {
                if (!"SAME".equals(rows.get(i).liveComparison())) return i;
            }
            return -1;
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 3; }

        @Override
        public Object getValueAt(int row, int column) {
            return rows.get(row);
        }
    }

    // ------------------------------------------------------------------ renderers

    private static Color rowBg(JTable table, int row, boolean selected, GitThemePalette p) {
        if (selected) return p.selectionBg();
        return row % 2 == 0 ? p.surface() : Ui.blend(p.bg(), p.surface(), 0.4f);
    }

    private static final class WorktreeRenderer extends JComponent implements TableCellRenderer {
        private WorktreeInfo wt;
        private int column;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            this.wt = (WorktreeInfo) value;
            this.column = column;
            this.selected = isSelected;
            this.background = rowBg(table, row, isSelected, GitThemePalette.current());
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(background);
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (wt == null) return;
                Color fg = selected ? p.selectionFg() : p.text();
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.7f) : p.textMuted();
                int h = getHeight();
                int x = 10;
                Font ui = GitThemePalette.uiFont(Font.PLAIN, 12f);
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10.5f);
                switch (column) {
                    case 0 -> {
                        GitIcons.worktree(15, wt.main() ? p.accent() : p.laneColor(5)).paintIcon(this, g2, x, (h - 15) / 2);
                        x += 23;
                        g2.setFont(ui.deriveFont(Font.BOLD));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(fg);
                        g2.drawString(wt.name(), x, (h - fm.getHeight()) / 2 + fm.getAscent());
                        x += fm.stringWidth(wt.name()) + 8;
                        if (wt.main()) {
                            Ui.drawPill(g2, x, (h - 18) / 2, 18, "main", null, p.pillColors("HEAD"), pillFont);
                        }
                    }
                    case 1 -> {
                        if (wt.detached()) {
                            GitIcons.commit(13, p.warning()).paintIcon(this, g2, x, (h - 13) / 2);
                            x += 20;
                            g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 12f));
                            FontMetrics fm = g2.getFontMetrics();
                            g2.setColor(selected ? p.selectionFg() : p.warning());
                            String text = "detached @ " + Fmt.shortSha(wt.shortSha() != null ? wt.shortSha() : wt.headSha());
                            g2.drawString(text, x, (h - fm.getHeight()) / 2 + fm.getAscent());
                        } else {
                            GitThemePalette.PillColors colors = p.pillColors("LOCAL_BRANCH");
                            String name = wt.branch() == null ? "(none)" : wt.branch();
                            int w = Ui.drawPill(g2, x, (h - 18) / 2, 18, name, GitIcons.branch(11, colors.foreground()),
                                colors, pillFont);
                            x += w + 8;
                            g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11f));
                            FontMetrics fm = g2.getFontMetrics();
                            g2.setColor(muted);
                            g2.drawString(Fmt.shortSha(wt.shortSha() != null ? wt.shortSha() : wt.headSha()), x,
                                (h - fm.getHeight()) / 2 + fm.getAscent());
                        }
                    }
                    case 2 -> {
                        g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11.5f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(muted);
                        String path = FileTree.Renderer.ellipsize(fm, wt.path() == null ? "" : wt.path(), getWidth() - 20);
                        g2.drawString(path, x, (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    case 3 -> {
                        if (wt.dirtyCount() > 0) {
                            GitThemePalette.PillColors c = new GitThemePalette.PillColors(p.warningBg(), p.warningBorder(), p.warning());
                            Ui.drawPill(g2, x, (h - 18) / 2, 18, wt.dirtyCount() + " changed", null, c, pillFont);
                        } else {
                            g2.setFont(ui);
                            FontMetrics fm = g2.getFontMetrics();
                            g2.setColor(selected ? p.selectionFg() : p.success());
                            g2.drawString("clean", x, (h - fm.getHeight()) / 2 + fm.getAscent());
                        }
                    }
                    default -> {
                        if (wt.locked()) {
                            GitIcons.lock(14, p.warning()).paintIcon(this, g2, x, (h - 14) / 2);
                            x += 21;
                            g2.setFont(ui);
                            FontMetrics fm = g2.getFontMetrics();
                            g2.setColor(muted);
                            String reason = wt.lockReason() == null || wt.lockReason().isBlank() ? "locked" : wt.lockReason();
                            g2.drawString(Ui.ellipsizeEnd(fm, reason, getWidth() - x - 8), x,
                                (h - fm.getHeight()) / 2 + fm.getAscent());
                        } else {
                            g2.setFont(ui);
                            FontMetrics fm = g2.getFontMetrics();
                            g2.setColor(muted);
                            g2.drawString("\u2014", x, (h - fm.getHeight()) / 2 + fm.getAscent());
                        }
                    }
                }
            } finally {
                g2.dispose();
            }
        }
    }

    private static final class ResourceRenderer extends JComponent implements TableCellRenderer {
        private WorktreeResourceInfo res;
        private int column;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            this.res = (WorktreeResourceInfo) value;
            this.column = column;
            this.selected = isSelected;
            this.background = rowBg(table, row, isSelected, GitThemePalette.current());
            return this;
        }

        static GitThemePalette.PillColors comparisonColors(GitThemePalette p, String comparison) {
            return switch (comparison == null ? "" : comparison) {
                case "SAME" -> new GitThemePalette.PillColors(Ui.blend(p.success(), p.surface(), 0.14f), p.success(), p.success());
                case "MODIFIED" -> new GitThemePalette.PillColors(p.warningBg(), p.warningBorder(), p.warning());
                case "ONLY_IN_WORKTREE" -> new GitThemePalette.PillColors(p.accentBg(), p.accent(), p.accent());
                case "ONLY_IN_LIVE" -> new GitThemePalette.PillColors(p.dangerBg(), p.dangerBorder(), p.danger());
                default -> new GitThemePalette.PillColors(p.surfaceElevated(), p.border(), p.textMuted());
            };
        }

        static String comparisonLabel(String comparison) {
            return switch (comparison == null ? "" : comparison) {
                case "SAME" -> "Identical";
                case "MODIFIED" -> "Modified";
                case "ONLY_IN_WORKTREE" -> "Only in worktree";
                case "ONLY_IN_LIVE" -> "Only in live";
                default -> comparison == null ? "" : comparison;
            };
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(background);
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (res == null) return;
                int h = getHeight();
                int x = 10;
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10.5f);
                switch (column) {
                    case 0 -> {
                        g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(selected ? p.selectionFg() : p.text());
                        String name = Ui.ellipsizeEnd(fm, res.displayName(), getWidth() - 20);
                        g2.drawString(name, x, (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    case 1 -> {
                        Color cat = FileTree.categoryColor(p, res.category());
                        Ui.drawPill(g2, x, (h - 18) / 2, 18, res.category() == null ? "" : res.category(), null,
                            new GitThemePalette.PillColors(Ui.blend(cat, p.surface(), 0.16f), cat, cat), pillFont);
                    }
                    default -> Ui.drawPill(g2, x, (h - 18) / 2, 18, comparisonLabel(res.liveComparison()), null,
                        comparisonColors(p, res.liveComparison()), pillFont);
                }
            } finally {
                g2.dispose();
            }
        }
    }
}
