package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StashEntry;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StatusResponse;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Changes tab: staging, commit box, stashes and a live diff of the selected file. */
public final class ChangesPanel extends JPanel implements Themed {

    private final WorkspaceHost host;

    private final JCheckBox groupCheck = Ui.checkBox("Group by Ignition Resource", true);
    private final JCheckBox hideMetaCheck = Ui.checkBox("Hide metadata-only", true);
    private final Pill hiddenPill = Pill.neutral("0 hidden", null);
    private final Banner sensitiveBanner = new Banner(Banner.Kind.WARNING);
    private final Banner mergeBanner = new Banner(Banner.Kind.DANGER);

    private final GitTree stagedTree = new GitTree(FileTree.model(List.of(), List.of(), true, true));
    private final GitTree unstagedTree = new GitTree(FileTree.model(List.of(), List.of(), false, true));
    private final Pill stagedCount = Pill.success("0", null);
    private final Pill unstagedCount = Pill.warning("0", null);
    private final Pill stashCount = Pill.neutral("0", null);
    private final DefaultListModel<StashEntry> stashModel = new DefaultListModel<>();
    private final JList<StashEntry> stashList = new JList<>(stashModel);

    private final PlaceholderTextArea messageArea = new PlaceholderTextArea("Commit message (Ctrl+Enter to commit)", 4, 30);
    private final JCheckBox amendCheck = Ui.checkBox("Amend previous commit", false);
    private final GitButton commitButton;
    private final GitButton stashButton;
    private final GitButton stageButton;
    private final GitButton discardButton;
    private final GitButton stageAllButton;
    private final GitButton unstageButton;
    private final GitButton unstageAllButton;
    private final GitButton popStashButton;
    private final GitButton dropStashButton;
    private final DiffViewerPanel diffViewer = new DiffViewerPanel();
    private final ProportionalSplitPane mainSplit;
    private final ProportionalSplitPane leftSplit;

    private final JPanel leftPanel = Ui.panel(new BorderLayout(), Ui.Surface.BG);
    private final JPanel optionsRow = Ui.panel(new BorderLayout(8, 0), Ui.Surface.ELEVATED);

    private StatusResponse status;
    private int generation;
    private boolean suppressSelection;
    private int diffGeneration;

    public ChangesPanel(WorkspaceHost host) {
        super(new BorderLayout());
        this.host = host;

        stageButton = Ui.button("Stage", c -> GitIcons.plus(12, c), GitButton.Variant.GHOST, e -> stageSelected());
        discardButton = Ui.button("Discard", c -> GitIcons.trash(12, c), GitButton.Variant.GHOST, e -> discardSelected());
        stageAllButton = Ui.button("Stage All", GitButton.Variant.GHOST, e -> stageAll());
        unstageButton = Ui.button("Unstage", GitButton.Variant.GHOST, e -> unstageSelected());
        unstageAllButton = Ui.button("Unstage All", GitButton.Variant.GHOST, e -> unstageAll());
        popStashButton = Ui.button("Pop", GitButton.Variant.GHOST, e -> popSelectedStash());
        dropStashButton = Ui.button("Drop", GitButton.Variant.GHOST, e -> dropSelectedStash());
        commitButton = Ui.button("Commit", c -> GitIcons.commit(13, c), GitButton.Variant.PRIMARY, e -> commit());
        stashButton = Ui.button("Stash", c -> GitIcons.stash(13, c), GitButton.Variant.DEFAULT, e -> stash());

        groupCheck.addActionListener(e -> rebuildTrees());
        hideMetaCheck.addActionListener(e -> refresh());
        amendCheck.addActionListener(e -> updateCommitState());
        messageArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { updateCommitState(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { updateCommitState(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { updateCommitState(); }
        });
        messageArea.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("control ENTER"), "commit");
        messageArea.getActionMap().put("commit", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { commit(); }
        });
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);

        // options row
        JPanel optLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 14, 0), Ui.Surface.NONE);
        optLeft.add(groupCheck);
        optLeft.add(hideMetaCheck);
        JPanel optRight = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 0, 0), Ui.Surface.NONE);
        optRight.add(hiddenPill);
        optionsRow.add(optLeft, BorderLayout.WEST);
        optionsRow.add(optRight, BorderLayout.EAST);
        hiddenPill.setVisible(false);
        hiddenPill.setToolTipText("Metadata-only changes (resource.json, thumbnails) hidden from the lists");

        sensitiveBanner.setVisible(false);
        mergeBanner.setVisible(false);
        JPanel north = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        JPanel stack = Ui.panel(new javax.swing.BoxLayout(new JPanel(), javax.swing.BoxLayout.Y_AXIS), Ui.Surface.NONE);
        stack.setLayout(new javax.swing.BoxLayout(stack, javax.swing.BoxLayout.Y_AXIS));
        optionsRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        sensitiveBanner.setAlignmentX(Component.LEFT_ALIGNMENT);
        mergeBanner.setAlignmentX(Component.LEFT_ALIGNMENT);
        stack.add(optionsRow);
        stack.add(sensitiveBanner);
        stack.add(mergeBanner);
        north.add(stack, BorderLayout.CENTER);

        // trees
        configureTree(stagedTree, true);
        configureTree(unstagedTree, false);
        JPanel stagedSection = section("Staged Changes", stagedCount, scrollOf(stagedTree), unstageButton, unstageAllButton);
        JPanel unstagedSection = section("Changes", unstagedCount, scrollOf(unstagedTree), stageButton, discardButton, stageAllButton);

        // stashes
        stashList.setCellRenderer(new StashRenderer());
        stashList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        stashList.setFixedCellHeight(26);
        JScrollPane stashScroll = Ui.scroll(stashList);
        stashScroll.setPreferredSize(new Dimension(100, 82));
        JPanel stashSection = section("Stashes", stashCount, stashScroll, popStashButton, dropStashButton);

        JPanel bottom = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        bottom.add(unstagedSection, BorderLayout.CENTER);
        bottom.add(stashSection, BorderLayout.SOUTH);
        stagedSection.setMinimumSize(new Dimension(200, 90));
        bottom.setMinimumSize(new Dimension(200, 140));
        leftSplit = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, stagedSection, bottom, 0.34);

        // commit box
        JPanel commitBox = Ui.panel(new BorderLayout(0, 8), Ui.Surface.ELEVATED);
        JScrollPane messageScroll = new JScrollPane(messageArea);
        messageScroll.setPreferredSize(new Dimension(100, 84));
        messageScroll.getVerticalScrollBar().setUnitIncrement(14);
        JPanel commitActions = Ui.panel(new BorderLayout(8, 0), Ui.Surface.NONE);
        commitActions.add(amendCheck, BorderLayout.WEST);
        JPanel commitButtons = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        commitButtons.add(stashButton);
        commitButtons.add(commitButton);
        commitActions.add(commitButtons, BorderLayout.EAST);
        commitBox.add(messageScroll, BorderLayout.CENTER);
        commitBox.add(commitActions, BorderLayout.SOUTH);
        commitBox.setBorder(BorderFactory.createCompoundBorder(Ui.topLine(GitThemePalette.current().border()), Ui.pad(10, 10, 10, 10)));
        commitBox.putClientProperty("git.commitBox", Boolean.TRUE);

        leftPanel.add(north, BorderLayout.NORTH);
        leftPanel.add(leftSplit, BorderLayout.CENTER);
        leftPanel.add(commitBox, BorderLayout.SOUTH);
        leftPanel.setMinimumSize(new Dimension(300, 200));
        diffViewer.setMinimumSize(new Dimension(240, 160));
        mainSplit = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, diffViewer, 0.40);
        add(mainSplit, BorderLayout.CENTER);

        updateCommitState();
        applyTheme();
    }

    private JScrollPane scrollOf(GitTree tree) {
        JScrollPane sp = Ui.scroll(tree);
        Ui.borderless(sp);
        return sp;
    }

    private void configureTree(GitTree tree, boolean staged) {
        tree.setCellRenderer(new FileTree.Renderer());
        tree.setName(staged ? "stagedTree" : "unstagedTree");
        tree.addTreeSelectionListener(e -> {
            if (suppressSelection) {
                return;
            }
            List<FileChange> sel = FileTree.selectedFiles(tree);
            if (sel.isEmpty()) {
                return;
            }
            suppressSelection = true;
            try {
                (staged ? unstagedTree : stagedTree).clearSelection();
            } finally {
                suppressSelection = false;
            }
            Object last = tree.getLastSelectedPathComponent();
            FileChange target = last instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof FileChange f ? f : sel.get(0);
            openDiff(target);
        });
    }

    private JPanel section(String title, Pill count, JComponent content, GitButton... buttons) {
        JPanel panel = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        JPanel head = Ui.panel(new BorderLayout(6, 0), Ui.Surface.ELEVATED);
        JPanel left = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        left.add(Ui.bold(Ui.label(title)));
        left.add(count);
        JPanel right = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 2, 0), Ui.Surface.NONE);
        for (GitButton b : buttons) {
            right.add(b);
        }
        head.add(left, BorderLayout.WEST);
        head.add(right, BorderLayout.EAST);
        head.putClientProperty("git.sectionHead", Boolean.TRUE);
        panel.add(head, BorderLayout.NORTH);
        panel.add(content, BorderLayout.CENTER);
        return panel;
    }

    // ------------------------------------------------------------------ data

    public void refresh() {
        final String repo = host.repoId();
        if (repo == null) {
            return;
        }
        final int gen = ++generation;
        final boolean hide = hideMetaCheck.isSelected();
        AsyncRunner.run(() -> new Loaded(host.client().status(repo, hide), host.client().stashes(repo)),
            loaded -> {
                if (gen == generation) {
                    applyLoaded(loaded);
                }
            }, host::onError);
    }

    private record Loaded(StatusResponse status, List<StashEntry> stashes) {}

    private void applyLoaded(Loaded loaded) {
        this.status = loaded.status();
        stashModel.clear();
        if (loaded.stashes() != null) {
            for (StashEntry s : loaded.stashes()) {
                stashModel.addElement(s);
            }
        }
        stashCount.setText(String.valueOf(stashModel.size()));
        rebuildTrees();
        updateBanners();
        updateCommitState();
    }

    private void rebuildTrees() {
        String selectedPath = null;
        boolean wasStaged = false;
        List<FileChange> sel = FileTree.selectedFiles(stagedTree);
        if (!sel.isEmpty()) {
            selectedPath = sel.get(0).path();
            wasStaged = true;
        } else {
            sel = FileTree.selectedFiles(unstagedTree);
            if (!sel.isEmpty()) {
                selectedPath = sel.get(0).path();
            }
        }
        boolean grouped = groupCheck.isSelected();
        suppressSelection = true;
        try {
            if (status == null) {
                stagedTree.setModel(FileTree.model(List.of(), List.of(), true, grouped));
                unstagedTree.setModel(FileTree.model(List.of(), List.of(), false, grouped));
            } else {
                stagedTree.setModel(FileTree.model(status.groups(), status.files(), true, grouped));
                unstagedTree.setModel(FileTree.model(status.groups(), status.files(), false, grouped));
            }
            stagedTree.expandAllRows();
            unstagedTree.expandAllRows();
        } finally {
            suppressSelection = false;
        }
        stagedCount.setText(String.valueOf(FileTree.countFiles(stagedTree)));
        unstagedCount.setText(String.valueOf(FileTree.countFiles(unstagedTree)));
        if (selectedPath != null) {
            GitTree primary = wasStaged ? stagedTree : unstagedTree;
            if (!FileTree.selectFile(primary, selectedPath)) {
                diffViewer.showEmpty();
            }
        }
        updateCommitState();
    }

    private void updateBanners() {
        if (status == null) {
            sensitiveBanner.setVisible(false);
            mergeBanner.setVisible(false);
            hiddenPill.setVisible(false);
            return;
        }
        List<String> warnings = status.sensitiveWarnings() == null ? List.of() : status.sensitiveWarnings();
        sensitiveBanner.setVisible(!warnings.isEmpty());
        if (!warnings.isEmpty()) {
            String first = warnings.get(0);
            sensitiveBanner.setText(warnings.size() == 1
                ? "Sensitive file detected: " + first
                : warnings.size() + " sensitive files detected \u2014 e.g. " + first);
        }
        boolean conflicts = status.hasConflicts();
        mergeBanner.setVisible(status.merging() || conflicts);
        if (status.merging() || conflicts) {
            mergeBanner.setText(conflicts ? "Merge in progress \u2014 resolve conflicts before committing"
                : "Merge in progress");
        }
        int hidden = status.hiddenMetadataCount();
        hiddenPill.setText(hidden + " hidden");
        hiddenPill.setVisible(hidden > 0 && hideMetaCheck.isSelected());
        optionsRow.revalidate();
    }

    private void updateCommitState() {
        int staged = status == null ? 0 : (int) countStaged();
        boolean amend = amendCheck.isSelected();
        boolean hasMessage = !messageArea.getText().isBlank();
        commitButton.setText(staged > 0 ? "Commit (" + staged + ")" : "Commit");
        boolean blocked = status != null && status.hasConflicts();
        commitButton.setEnabled(!blocked && (hasMessage || amend) && (staged > 0 || amend));
        stashButton.setEnabled(status != null && (staged > 0 || countUnstaged() > 0));
        unstageAllButton.setEnabled(staged > 0);
        unstageButton.setEnabled(staged > 0);
        stageAllButton.setEnabled(countUnstaged() > 0);
        stageButton.setEnabled(countUnstaged() > 0);
        discardButton.setEnabled(countUnstaged() > 0);
        popStashButton.setEnabled(stashModel.size() > 0);
        dropStashButton.setEnabled(stashModel.size() > 0);
        commitButton.revalidate();
    }

    private long countStaged() {
        return status == null || status.files() == null ? 0 : status.files().stream().filter(FileChange::staged).count();
    }

    private long countUnstaged() {
        return status == null || status.files() == null ? 0 : status.files().stream().filter(f -> !f.staged()).count();
    }

    // ------------------------------------------------------------------ diff

    private void openDiff(FileChange f) {
        if (f == null) {
            return;
        }
        if (f.sensitive()) {
            diffViewer.showMessage("sensitive", "Sensitive file",
                f.path() + " is hidden (" + (f.sensitiveReason() == null ? "may contain secrets" : f.sensitiveReason()) + ").",
                Ui.Tone.WARNING);
            return;
        }
        final String repo = host.repoId();
        final int gen = ++diffGeneration;
        diffViewer.showLoading(f.path());
        AsyncRunner.run(() -> host.client().diff(repo, f.path(), f.staged(), null, null), diff -> {
            if (gen == diffGeneration) {
                diffViewer.showDiff(diff);
            }
        }, err -> {
            if (gen == diffGeneration) {
                diffViewer.showError(f.path(), err.getMessage());
            }
        });
    }

    // ------------------------------------------------------------------ actions

    private static List<String> pathsOf(List<FileChange> files) {
        Set<String> out = new LinkedHashSet<>();
        for (FileChange f : files) {
            out.add(f.path());
        }
        return new ArrayList<>(out);
    }

    private void after(ActionResponse r, String ok) {
        host.reportResult(r, ok);
        if (r != null && r.ok()) {
            host.refreshAll();
        } else {
            refresh();
        }
    }

    public void stageSelected() {
        List<FileChange> sel = FileTree.selectedFiles(unstagedTree);
        if (sel.isEmpty()) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Select files under Changes to stage");
            return;
        }
        List<String> paths = pathsOf(sel);
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().stage(repo, paths, false, force),
            r -> after(r, "Staged " + Fmt.plural(paths.size(), "file")), host::onError);
    }

    public void stageAll() {
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().stage(repo, List.of(), true, force),
            r -> after(r, "Staged all changes"), host::onError);
    }

    public void unstageSelected() {
        List<FileChange> sel = FileTree.selectedFiles(stagedTree);
        if (sel.isEmpty()) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Select files under Staged Changes to unstage");
            return;
        }
        List<String> paths = pathsOf(sel);
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().unstage(repo, paths, false),
            r -> after(r, "Unstaged " + Fmt.plural(paths.size(), "file")), host::onError);
    }

    public void unstageAll() {
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().unstage(repo, List.of(), true),
            r -> after(r, "Unstaged all changes"), host::onError);
    }

    public void discardSelected() {
        List<FileChange> sel = FileTree.selectedFiles(unstagedTree);
        if (sel.isEmpty()) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Select files under Changes to discard");
            return;
        }
        List<String> paths = pathsOf(sel);
        if (!GitDialogs.confirmText(host.dialogParent(), "Discard changes",
            "Discard local changes to " + Fmt.plural(paths.size(), "file") + "? This cannot be undone.", "Discard", true)) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().discard(repo, paths, force),
            r -> after(r, "Discarded " + Fmt.plural(paths.size(), "file")), host::onError);
    }

    public void commit() {
        if (!commitButton.isEnabled()) {
            return;
        }
        String message = messageArea.getText().trim();
        boolean amend = amendCheck.isSelected();
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().commit(repo, message, amend, null, null), r -> {
            if (r != null && r.ok()) {
                messageArea.setText("");
                amendCheck.setSelected(false);
            }
            after(r, amend ? "Amended commit" : "Committed");
        }, host::onError);
    }

    public void stash() {
        String message = messageArea.getText().trim();
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(),
            force -> host.client().pushStash(repo, message.isEmpty() ? null : message, true, force),
            r -> after(r, "Stashed changes"), host::onError);
    }

    private void popSelectedStash() {
        StashEntry s = stashList.getSelectedValue();
        if (s == null && stashModel.size() > 0) {
            s = stashModel.get(0);
        }
        if (s == null) {
            return;
        }
        final StashEntry target = s;
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().popStash(repo, target.index(), force),
            r -> after(r, "Applied " + target.ref()), host::onError);
    }

    private void dropSelectedStash() {
        StashEntry s = stashList.getSelectedValue();
        if (s == null && stashModel.size() > 0) {
            s = stashModel.get(0);
        }
        if (s == null) {
            return;
        }
        final StashEntry target = s;
        if (!GitDialogs.confirmText(host.dialogParent(), "Drop stash", "Drop " + target.ref() + "? This cannot be undone.",
            "Drop", true)) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().dropStash(repo, target.index()),
            r -> after(r, "Dropped " + target.ref()), host::onError);
    }

    // ------------------------------------------------------------------ test / host helpers

    public StatusResponse getStatus() {
        return status;
    }

    public DiffViewerPanel getDiffViewer() {
        return diffViewer;
    }

    public GitTree getStagedTree() {
        return stagedTree;
    }

    public GitTree getUnstagedTree() {
        return unstagedTree;
    }

    public JList<StashEntry> getStashList() {
        return stashList;
    }

    public PlaceholderTextArea getMessageArea() {
        return messageArea;
    }

    public JCheckBox getGroupCheck() {
        return groupCheck;
    }

    public JCheckBox getHideMetaCheck() {
        return hideMetaCheck;
    }

    public Banner getSensitiveBanner() {
        return sensitiveBanner;
    }

    public Pill getHiddenPill() {
        return hiddenPill;
    }

    public GitButton getCommitButton() {
        return commitButton;
    }

    public void setGroupByResource(boolean grouped) {
        groupCheck.setSelected(grouped);
        rebuildTrees();
    }

    public void setHideMetadataOnly(boolean hide) {
        hideMetaCheck.setSelected(hide);
        refresh();
    }

    public boolean selectUnstagedFile(String path) {
        return FileTree.selectFile(unstagedTree, path);
    }

    public boolean selectStagedFile(String path) {
        return FileTree.selectFile(stagedTree, path);
    }

    /** Selects the first changed file (staged first, then unstaged) so the diff pane is populated. */
    public boolean selectFirstFile() {
        FileChange f = FileTree.firstFile(unstagedTree);
        if (f != null) {
            return FileTree.selectFile(unstagedTree, f.path());
        }
        f = FileTree.firstFile(stagedTree);
        return f != null && FileTree.selectFile(stagedTree, f.path());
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
        optionsRow.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 10)));
        for (JComponent head : findSectionHeads(this)) {
            head.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, p.borderSubtle()), Ui.pad(4, 12, 4, 6)));
        }
        Ui.applyChildren(this);
        for (JComponent box : findCommitBoxes(this)) {
            box.setBorder(BorderFactory.createCompoundBorder(Ui.topLine(p.border()), Ui.pad(10, 10, 10, 10)));
        }
        stagedTree.setRowHeight(26);
        unstagedTree.setRowHeight(26);
        repaint();
    }

    private static List<JComponent> findSectionHeads(Component root) {
        List<JComponent> out = new ArrayList<>();
        collect(root, "git.sectionHead", out);
        return out;
    }

    private static List<JComponent> findCommitBoxes(Component root) {
        List<JComponent> out = new ArrayList<>();
        collect(root, "git.commitBox", out);
        return out;
    }

    private static void collect(Component c, String key, List<JComponent> out) {
        if (c instanceof JComponent jc && Boolean.TRUE.equals(jc.getClientProperty(key))) {
            out.add(jc);
        }
        if (c instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                collect(child, key, out);
            }
        }
    }

    // ------------------------------------------------------------------ stash renderer

    private static final class StashRenderer extends JComponent implements ListCellRenderer<StashEntry> {
        private StashEntry entry;
        private boolean selected;

        @Override
        public Component getListCellRendererComponent(JList<? extends StashEntry> list, StashEntry value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            this.entry = value;
            this.selected = isSelected;
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(200, 26);
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(selected ? p.selectionBg() : p.surface());
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (entry == null) {
                    return;
                }
                GitIcons.stash(13, selected ? p.selectionFg() : p.textMuted()).paintIcon(this, g2, 10, (getHeight() - 13) / 2);
                g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(selected ? p.selectionFg() : p.accent());
                int x = 30;
                int ty = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
                g2.drawString(entry.ref(), x, ty);
                x += fm.stringWidth(entry.ref()) + 12;
                g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
                fm = g2.getFontMetrics();
                g2.setColor(selected ? p.selectionFg() : p.text());
                String time = Fmt.relativeTime(entry.epochSeconds());
                int timeW = fm.stringWidth(time) + 12;
                g2.drawString(Ui.ellipsizeEnd(fm, entry.message(), Math.max(20, getWidth() - x - timeW)), x, ty);
                g2.setColor(selected ? p.selectionFg() : p.textMuted());
                g2.drawString(time, getWidth() - timeW + 4, ty);
            } finally {
                g2.dispose();
            }
        }
    }
}
