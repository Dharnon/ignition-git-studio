package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphRow;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RefBadge;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StatusResponse;

import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.Scrollable;
import javax.swing.ScrollPaneConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compact "VS Code Source Control" sidebar used when Git Studio is docked next to the Project Browser (width
 * &lt; 760px). Four collapsible sections share the vertical space and never overflow horizontally:
 * <b>AGENT WORKTREES</b>, <b>CHANGES</b> (quick commit + Ignition-grouped files), <b>BRANCHES</b> and <b>COMMITS</b>
 * (compact Bezier commit graph). Rich content opens in dialogs via {@link Callbacks}.
 */
public final class CompactSidebarPanel extends JPanel implements Themed {

    public static final String SECTION_AGENTS = "agents";
    public static final String SECTION_CHANGES = "changes";
    public static final String SECTION_BRANCHES = "branches";
    public static final String SECTION_COMMITS = "commits";

    private static final int HEADER_H = 28;
    private static final int FILE_ROW = 22;
    private static final int COMMIT_ROW = 44;

    /** Actions the compact sidebar delegates to the workspace. */
    public interface Callbacks {
        void openReview(AgentWorktreeInfo info);

        void claimAgent();

        void quickCommit(String message);

        void openFile(FileChange file);

        void stage(List<String> paths, boolean all);

        void unstage(List<String> paths, boolean all);

        void switchBranch(BranchInfo branch);

        void newBranch();

        void openCommit(CommitInfo commit);
    }

    private final Callbacks callbacks;

    // agents
    private final DefaultListModel<AgentWorktreeInfo> agentModel = new DefaultListModel<>();
    private final JList<AgentWorktreeInfo> agentList;
    // changes
    private final PlaceholderTextField commitField = new PlaceholderTextField("Message (Ctrl+Enter to commit)", 10);
    private final GitButton commitButton;
    private final DefaultListModel<ChangeRow> changeModel = new DefaultListModel<>();
    private final JList<ChangeRow> changeList;
    // branches
    private final DefaultListModel<BranchInfo> branchModel = new DefaultListModel<>();
    private final JList<BranchInfo> branchList;
    // commits
    private final CommitModel commitModel = new CommitModel();
    private final JTable commitTable;

    private final Accordion accordion = new Accordion();
    private final Map<String, Section> sections = new LinkedHashMap<>();
    private final JScrollPane scroll;

    private int changedCount;
    private int stagedCount;
    private GraphResponse graph;

    public CompactSidebarPanel(Callbacks callbacks) {
        super(new BorderLayout());
        this.callbacks = callbacks;
        setName("compactSidebar");

        // ---- agents
        agentList = new JList<AgentWorktreeInfo>(agentModel) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (agentModel.isEmpty()) {
                    SidebarPanel.paintEmpty(g, this, "No agent worktrees yet", "Click + Claim to start one");
                }
            }
        };
        agentList.setName("compactAgentList");
        agentList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        agentList.setFixedCellHeight(SidebarPanel.AGENT_ROW);
        agentList.setCellRenderer(new SidebarPanel.AgentRenderer());
        agentList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int idx = agentList.locationToIndex(e.getPoint());
                if (idx >= 0 && agentList.getCellBounds(idx, idx).contains(e.getPoint())) {
                    agentList.setSelectedIndex(idx);
                    callbacks.openReview(agentModel.get(idx));
                }
            }
        });
        GitButton claim = Ui.button("+ Claim", GitButton.Variant.GHOST, e -> callbacks.claimAgent());
        claim.setName("compactClaimButton");
        addSection(SECTION_AGENTS, "Agent worktrees", 76, 0.9, bodyScroll(agentList), claim);

        // ---- changes
        commitButton = Ui.button("Commit", c -> GitIcons.commit(12, c), GitButton.Variant.PRIMARY, e -> submitCommit());
        commitButton.setName("compactCommitButton");
        commitField.setName("compactCommitField");
        commitField.getInputMap().put(KeyStroke.getKeyStroke("control ENTER"), "quickCommit");
        commitField.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "quickCommit");
        commitField.getActionMap().put("quickCommit", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                submitCommit();
            }
        });
        commitField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { updateCommitButton(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { updateCommitButton(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { updateCommitButton(); }
        });
        commitField.setToolTipText("Stages all changes and commits (Ctrl+Enter)");
        commitButton.setToolTipText("Stage all & commit (Ctrl+Enter)");
        JPanel commitRow = Ui.panel(new BorderLayout(6, 0), Ui.Surface.NONE);
        commitRow.setBorder(Ui.pad(6, 10, 6, 10));
        commitRow.add(commitField, BorderLayout.CENTER);
        commitRow.add(commitButton, BorderLayout.EAST);
        commitRow.putClientProperty("git.compactCommitRow", Boolean.TRUE);

        changeList = new JList<ChangeRow>(changeModel) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (changeModel.isEmpty()) {
                    SidebarPanel.paintEmpty(g, this, "Working tree clean", "Nothing to commit");
                }
            }
        };
        changeList.setName("compactChangesList");
        changeList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        changeList.setFixedCellHeight(FILE_ROW);
        changeList.setCellRenderer(new ChangeRenderer());
        changeList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                onChangeClicked(e);
            }
        });
        JPanel changesBody = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        changesBody.add(commitRow, BorderLayout.NORTH);
        changesBody.add(bodyScroll(changeList), BorderLayout.CENTER);
        addSection(SECTION_CHANGES, "Changes", 140, 1.6, changesBody);

        // ---- branches
        branchList = new JList<BranchInfo>(branchModel) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (branchModel.isEmpty()) {
                    SidebarPanel.paintEmpty(g, this, "No local branches", null);
                }
            }
        };
        branchList.setName("compactBranchList");
        branchList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        branchList.setFixedCellHeight(SidebarPanel.BRANCH_ROW);
        branchList.setCellRenderer(new SidebarPanel.BranchRenderer());
        branchList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int idx = branchList.locationToIndex(e.getPoint());
                if (idx < 0 || !branchList.getCellBounds(idx, idx).contains(e.getPoint())) {
                    return;
                }
                BranchInfo b = branchModel.get(idx);
                branchList.setSelectedIndex(idx);
                boolean zone = e.getX() >= branchList.getWidth() - SidebarPanel.SWITCH_ZONE;
                if (!b.current() && (e.getClickCount() >= 2 || zone)) {
                    callbacks.switchBranch(b);
                }
            }
        });
        GitButton newBranch = Ui.button("+ New", GitButton.Variant.GHOST, e -> callbacks.newBranch());
        newBranch.setName("compactNewBranchButton");
        addSection(SECTION_BRANCHES, "Branches", 90, 1.0, bodyScroll(branchList), newBranch);

        // ---- commits
        commitTable = new JTable();
        commitTable.setAutoCreateColumnsFromModel(false);
        commitTable.setModel(commitModel);
        commitTable.setRowHeight(COMMIT_ROW);
        commitTable.setTableHeader(null);
        commitTable.setShowGrid(false);
        commitTable.setIntercellSpacing(new Dimension(0, 0));
        commitTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        commitTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        commitTable.setName("compactCommitTable");
        TableColumn graphCol = new TableColumn(0, 64);
        graphCol.setCellRenderer(new CommitGraphPanel.GraphCellRenderer());
        graphCol.setMinWidth(40);
        graphCol.setMaxWidth(200);
        TableColumn subjectCol = new TableColumn(1, 200);
        subjectCol.setCellRenderer(new CommitRenderer());
        commitTable.addColumn(graphCol);
        commitTable.addColumn(subjectCol);
        commitTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int row = commitTable.rowAtPoint(e.getPoint());
                if (row >= 0 && row < commitModel.rows.size()) {
                    commitTable.getSelectionModel().setSelectionInterval(row, row);
                    callbacks.openCommit(commitModel.rows.get(row).commit());
                }
            }
        });
        JScrollPane commitScroll = Ui.scroll(commitTable);
        Ui.borderless(commitScroll);
        addSection(SECTION_COMMITS, "Commits", 160, 1.8, commitScroll);

        scroll = new JScrollPane(accordion, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        Ui.borderless(scroll);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        add(scroll, BorderLayout.CENTER);

        updateCommitButton();
        applyTheme();
    }

    private static JScrollPane bodyScroll(JComponent view) {
        JScrollPane sp = Ui.scroll(view);
        Ui.borderless(sp);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return sp;
    }

    private void addSection(String key, String title, int minBody, double weight, JComponent body, GitButton... actions) {
        Section s = new Section(key, title, minBody, weight, body, actions);
        sections.put(key, s);
        accordion.add(s);
    }

    // ------------------------------------------------------------------ data

    public void setAgents(List<AgentWorktreeInfo> agents) {
        agentModel.clear();
        if (agents != null) {
            agents.forEach(agentModel::addElement);
        }
        sections.get(SECTION_AGENTS).setCount(String.valueOf(agentModel.size()));
        agentList.repaint();
    }

    public void setBranches(List<BranchInfo> branches) {
        branchModel.clear();
        if (branches != null) {
            for (BranchInfo b : branches) {
                if (!b.remote()) {
                    branchModel.addElement(b);
                }
            }
        }
        sections.get(SECTION_BRANCHES).setCount(String.valueOf(branchModel.size()));
        branchList.repaint();
    }

    /** Builds the Ignition-grouped Staged changes / Changes rows from {@code status}. */
    public void setStatus(StatusResponse status) {
        changeModel.clear();
        stagedCount = 0;
        changedCount = 0;
        if (status != null && status.files() != null) {
            List<FileChange> staged = new ArrayList<>();
            List<FileChange> unstaged = new ArrayList<>();
            for (FileChange f : status.files()) {
                if (f.metadataOnly()) {
                    continue;
                }
                (f.staged() ? staged : unstaged).add(f);
            }
            stagedCount = staged.size();
            changedCount = staged.size() + unstaged.size();
            addChangeBlock("Staged changes", staged, true);
            addChangeBlock("Changes", unstaged, false);
        }
        sections.get(SECTION_CHANGES).setCount(String.valueOf(changedCount));
        updateCommitButton();
        changeList.repaint();
    }

    private void addChangeBlock(String title, List<FileChange> files, boolean staged) {
        if (files.isEmpty()) {
            return;
        }
        changeModel.addElement(new ChangeRow(RowKind.SECTION, title, null, null, files.size(), staged, null));
        Map<String, List<FileChange>> groups = new LinkedHashMap<>();
        for (FileChange f : files) {
            String key = f.resourceKey() != null ? f.resourceKey()
                : f.resourceDisplayName() != null ? f.resourceDisplayName() : Fmt.parentPath(f.path());
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        for (List<FileChange> g : groups.values()) {
            FileChange first = g.get(0);
            String name = first.resourceDisplayName() != null ? first.resourceDisplayName() : Fmt.fileName(first.path());
            changeModel.addElement(new ChangeRow(RowKind.GROUP, name, first.resourceCategory(), null, g.size(), staged, null));
            for (FileChange f : g) {
                changeModel.addElement(new ChangeRow(RowKind.FILE, Fmt.fileName(f.path()), f.resourceCategory(), f, 1, staged, f.status()));
            }
        }
    }

    public void setGraph(GraphResponse graph) {
        this.graph = graph;
        commitModel.setRows(graph == null || graph.rows() == null ? List.of() : graph.rows());
        int lanes = graph == null ? 1 : Math.max(1, graph.maxLanes());
        int w = Math.max(44, Math.min(120, 14 + lanes * CommitGraphPanel.LANE_WIDTH));
        TableColumn col = commitTable.getColumnModel().getColumn(0);
        col.setPreferredWidth(w);
        col.setWidth(w);
        ((CommitGraphPanel.GraphCellRenderer) col.getCellRenderer()).maxLanes = lanes;
        sections.get(SECTION_COMMITS).setCount(String.valueOf(commitModel.getRowCount()));
        commitTable.revalidate();
        commitTable.repaint();
    }

    /** Clears the quick commit field after a successful commit. */
    public void clearCommitMessage() {
        commitField.setText("");
    }

    private void updateCommitButton() {
        commitButton.setEnabled(!commitField.getText().isBlank() && changedCount > 0);
    }

    private void submitCommit() {
        String message = commitField.getText().trim();
        if (message.isEmpty() || changedCount == 0) {
            return;
        }
        callbacks.quickCommit(message);
    }

    private void onChangeClicked(MouseEvent e) {
        int idx = changeList.locationToIndex(e.getPoint());
        if (idx < 0 || !changeList.getCellBounds(idx, idx).contains(e.getPoint())) {
            return;
        }
        ChangeRow row = changeModel.get(idx);
        changeList.setSelectedIndex(idx);
        boolean actionZone = e.getX() >= changeList.getWidth() - 34;
        switch (row.kind()) {
            case SECTION -> {
                if (actionZone) {
                    if (row.staged()) {
                        callbacks.unstage(List.of(), true);
                    } else {
                        callbacks.stage(List.of(), true);
                    }
                }
            }
            case FILE -> {
                if (actionZone) {
                    List<String> paths = List.of(row.file().path());
                    if (row.staged()) {
                        callbacks.unstage(paths, false);
                    } else {
                        callbacks.stage(paths, false);
                    }
                } else {
                    callbacks.openFile(row.file());
                }
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ sections

    public void setSectionExpanded(String key, boolean expanded) {
        Section s = sections.get(key);
        if (s != null) {
            s.setExpanded(expanded);
        }
    }

    public boolean isSectionExpanded(String key) {
        Section s = sections.get(key);
        return s != null && s.expanded;
    }

    public List<String> sectionKeys() {
        return new ArrayList<>(sections.keySet());
    }

    public String sectionTitle(String key) {
        Section s = sections.get(key);
        return s == null ? null : s.title;
    }

    public String sectionCount(String key) {
        Section s = sections.get(key);
        return s == null ? null : s.count.getText();
    }

    // ------------------------------------------------------------------ test / host accessors

    public JList<AgentWorktreeInfo> getAgentList() {
        return agentList;
    }

    public JList<BranchInfo> getBranchList() {
        return branchList;
    }

    public JList<?> getChangesList() {
        return changeList;
    }

    public int changeRowCount() {
        return changeModel.size();
    }

    /** Number of FILE rows in the changes list. */
    public int changedFileRows() {
        int n = 0;
        for (int i = 0; i < changeModel.size(); i++) {
            if (changeModel.get(i).kind() == RowKind.FILE) {
                n++;
            }
        }
        return n;
    }

    public JTable getCommitTable() {
        return commitTable;
    }

    public PlaceholderTextField getCommitField() {
        return commitField;
    }

    public GitButton getCommitButton() {
        return commitButton;
    }

    public GraphResponse getGraph() {
        return graph;
    }

    public void activateAgent(int index) {
        if (index >= 0 && index < agentModel.size()) {
            agentList.setSelectedIndex(index);
            callbacks.openReview(agentModel.get(index));
        }
    }

    public void activateBranch(int index) {
        if (index >= 0 && index < branchModel.size() && !branchModel.get(index).current()) {
            callbacks.switchBranch(branchModel.get(index));
        }
    }

    public void activateCommit(int row) {
        if (row >= 0 && row < commitModel.rows.size()) {
            commitTable.getSelectionModel().setSelectionInterval(row, row);
            callbacks.openCommit(commitModel.rows.get(row).commit());
        }
    }

    /** Opens the diff of the first changed file (test / keyboard helper); returns false when clean. */
    public boolean activateFirstFile() {
        for (int i = 0; i < changeModel.size(); i++) {
            if (changeModel.get(i).kind() == RowKind.FILE) {
                callbacks.openFile(changeModel.get(i).file());
                return true;
            }
        }
        return false;
    }

    /** Stages (or unstages) the first file row matching {@code staged} (test helper); false when none. */
    public boolean toggleFirstFile(boolean staged) {
        for (int i = 0; i < changeModel.size(); i++) {
            ChangeRow r = changeModel.get(i);
            if (r.kind() == RowKind.FILE && r.staged() == staged) {
                if (staged) {
                    callbacks.unstage(List.of(r.file().path()), false);
                } else {
                    callbacks.stage(List.of(r.file().path()), false);
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        Ui.applyChildren(this);
        for (JList<?> list : List.of(agentList, branchList, changeList)) {
            list.setBackground(p.surface());
            list.setOpaque(true);
        }
        commitTable.setBackground(p.surface());
        for (Section s : sections.values()) {
            s.applyTheme();
        }
        repaint();
    }

    // ------------------------------------------------------------------ accordion

    /** Vertical container that gives collapsed sections just a header and shares the rest by weight. */
    private final class Accordion extends JPanel implements Scrollable {
        Accordion() {
            super(null);
            setLayout(new AccordionLayout());
            setOpaque(true);
        }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 18; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(18, r.height - 18); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            // fill the viewport when everything fits (sections share the height); scroll when minimums don't fit
            return getParent() instanceof javax.swing.JViewport vp && vp.getHeight() >= getLayout().minimumLayoutSize(this).height;
        }
    }

    private final class AccordionLayout implements LayoutManager {
        @Override public void addLayoutComponent(String name, Component comp) { }

        @Override public void removeLayoutComponent(Component comp) { }

        private List<Section> visible(Container parent) {
            List<Section> out = new ArrayList<>();
            for (Component c : parent.getComponents()) {
                if (c instanceof Section s && s.isVisible()) {
                    out.add(s);
                }
            }
            return out;
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            return minimumLayoutSize(parent);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            int h = 0;
            for (Section s : visible(parent)) {
                h += HEADER_H + (s.expanded ? s.minBody : 0);
            }
            return new Dimension(200, h);
        }

        @Override
        public void layoutContainer(Container parent) {
            List<Section> list = visible(parent);
            int w = parent.getWidth();
            int fixed = 0;
            double totalWeight = 0;
            for (Section s : list) {
                fixed += HEADER_H;
                if (s.expanded) {
                    totalWeight += s.weight;
                }
            }
            int free = Math.max(0, parent.getHeight() - fixed);
            int minTotal = 0;
            for (Section s : list) {
                if (s.expanded) {
                    minTotal += s.minBody;
                }
            }
            int y = 0;
            // distribute: every expanded section gets its minimum, the surplus is shared by weight
            int surplus = Math.max(0, free - minTotal);
            int given = 0;
            int expandedSeen = 0;
            int expandedCount = (int) list.stream().filter(s -> s.expanded).count();
            for (Section s : list) {
                int h = HEADER_H;
                if (s.expanded) {
                    expandedSeen++;
                    int extra = expandedSeen == expandedCount ? surplus - given : (int) Math.round(surplus * s.weight / totalWeight);
                    given += extra;
                    h += s.minBody + extra;
                }
                s.setBounds(0, y, w, h);
                y += h;
            }
        }
    }

    /** One collapsible section: chevron + title + count pill + actions, then the body. */
    private final class Section extends JPanel implements Themed {
        final String key;
        final String title;
        final int minBody;
        final double weight;
        final JComponent body;
        final Pill count = Pill.neutral("0", null);
        final JPanel head = Ui.panel(new BorderLayout(6, 0), Ui.Surface.ELEVATED);
        final JLabel titleLabel;
        final JLabel chevron = new JLabel();
        boolean expanded = true;

        Section(String key, String title, int minBody, double weight, JComponent body, GitButton... actions) {
            super(new BorderLayout());
            this.key = key;
            this.title = title;
            this.minBody = minBody;
            this.weight = weight;
            this.body = body;
            setOpaque(false);
            setName("section-" + key);

            titleLabel = Ui.bold(Ui.label(title, Ui.Tone.MUTED));
            Ui.size(titleLabel, Ui.Size.SMALL);
            JPanel left = Ui.panel(new FlowLayout(FlowLayout.LEFT, 6, 0), Ui.Surface.NONE);
            left.add(chevron);
            left.add(titleLabel);
            left.add(count);
            head.add(left, BorderLayout.WEST);
            if (actions.length > 0) {
                JPanel right = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 0, 0), Ui.Surface.NONE);
                for (GitButton a : actions) {
                    right.add(a);
                }
                head.add(right, BorderLayout.EAST);
            }
            head.setPreferredSize(new Dimension(100, HEADER_H));
            head.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            head.putClientProperty("git.compactSectionHeader", key);
            MouseAdapter toggle = new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1) {
                        setExpanded(!expanded);
                    }
                }
            };
            head.addMouseListener(toggle);
            left.addMouseListener(toggle);
            titleLabel.addMouseListener(toggle);
            chevron.addMouseListener(toggle);
            add(head, BorderLayout.NORTH);
            add(body, BorderLayout.CENTER);
            updateChevron();
        }

        void setCount(String text) {
            count.setText(text);
        }

        void setExpanded(boolean value) {
            if (expanded == value) {
                return;
            }
            expanded = value;
            body.setVisible(value);
            updateChevron();
            accordion.revalidate();
            accordion.repaint();
        }

        private void updateChevron() {
            Color c = GitThemePalette.current().textMuted();
            chevron.setIcon(new ChevronIcon(expanded, c));
        }

        @Override
        public void applyTheme() {
            GitThemePalette p = GitThemePalette.current();
            head.setBorder(Ui.pad(0, 6, 0, 6));
            Ui.applyChildren(this);
            updateChevron();
            setBackground(p.bg());
        }
    }

    private static final class ChevronIcon implements javax.swing.Icon {
        private final boolean down;
        private final Color color;

        ChevronIcon(boolean down, Color color) {
            this.down = down;
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(color);
                g2.setStroke(new java.awt.BasicStroke(1.6f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                java.awt.geom.Path2D path = Ui.chevron(x + 6f, y + 6f, 7f, true);
                if (!down) {
                    AffineTransform rot = AffineTransform.getRotateInstance(-Math.PI / 2, x + 6f, y + 6f);
                    g2.draw(rot.createTransformedShape(path));
                } else {
                    g2.draw(path);
                }
            } finally {
                g2.dispose();
            }
        }

        @Override public int getIconWidth() { return 12; }

        @Override public int getIconHeight() { return 12; }
    }

    // ------------------------------------------------------------------ changes rows

    private enum RowKind { SECTION, GROUP, FILE }

    private record ChangeRow(RowKind kind, String title, String category, FileChange file, int count, boolean staged,
                             String status) {}

    private static final class ChangeRenderer extends JComponent implements ListCellRenderer<ChangeRow> {
        private ChangeRow row;
        private boolean selected;

        @Override
        public Component getListCellRendererComponent(JList<? extends ChangeRow> list, ChangeRow value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            this.row = value;
            this.selected = isSelected && value != null && value.kind() == RowKind.FILE;
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(10, FILE_ROW);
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
                if (row == null) {
                    return;
                }
                switch (row.kind()) {
                    case SECTION -> paintSection(g2, p, w, h);
                    case GROUP -> paintGroup(g2, p, w, h);
                    default -> paintFile(g2, p, w, h);
                }
            } finally {
                g2.dispose();
            }
        }

        private void paintSection(Graphics2D g2, GitThemePalette p, int w, int h) {
            g2.setColor(Ui.blend(p.surfaceElevated(), p.surface(), 0.6f));
            g2.fillRect(0, 0, w, h);
            g2.setFont(GitThemePalette.uiFont(Font.BOLD, 11.5f));
            FontMetrics fm = g2.getFontMetrics();
            int base = (h - fm.getHeight()) / 2 + fm.getAscent();
            g2.setColor(p.text());
            String label = row.title() + "  " + row.count();
            g2.drawString(label, 12, base);
            // "stage all" / "unstage all" action
            g2.setFont(GitThemePalette.uiFont(Font.BOLD, 11f));
            FontMetrics afm = g2.getFontMetrics();
            String action = row.staged() ? "Unstage All" : "Stage All";
            g2.setColor(p.accent());
            g2.drawString(action, w - 10 - afm.stringWidth(action), (h - afm.getHeight()) / 2 + afm.getAscent());
        }

        private void paintGroup(Graphics2D g2, GitThemePalette p, int w, int h) {
            int x = 14;
            Color cat = FileTree.categoryColor(p, row.category());
            g2.setColor(cat);
            g2.fillRoundRect(x, h / 2 - 4, 8, 8, 3, 3);
            x += 16;
            g2.setFont(GitThemePalette.uiFont(Font.BOLD, 11.5f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(p.text());
            int base = (h - fm.getHeight()) / 2 + fm.getAscent();
            String cat2 = row.category() == null ? "" : row.category();
            Font pillFont = GitThemePalette.uiFont(Font.BOLD, 9.5f);
            int pillW = cat2.isEmpty() ? 0 : Ui.pillWidth(g2.getFontMetrics(pillFont), cat2, null) + 6;
            g2.drawString(Ui.ellipsizeEnd(fm, row.title(), Math.max(30, w - x - 12 - pillW)), x, base);
            if (!cat2.isEmpty()) {
                int tx = x + Math.min(fm.stringWidth(row.title()), Math.max(30, w - x - 12 - pillW)) + 6;
                Ui.drawPill(g2, tx, (h - 15) / 2, 15, cat2, null,
                    new GitThemePalette.PillColors(Ui.blend(cat, p.surface(), 0.16f), cat, cat), pillFont);
            }
        }

        private void paintFile(Graphics2D g2, GitThemePalette p, int w, int h) {
            FileChange f = row.file();
            Color fg = selected ? p.selectionFg() : p.text();
            Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.75f) : p.textMuted();
            int x = 28;
            // status letter (M / A / D / U / R / C)
            Color tone = p.statusColor(row.status());
            g2.setFont(GitThemePalette.monoFont(Font.BOLD, 11f));
            FontMetrics sfm = g2.getFontMetrics();
            String letter = Fmt.statusLetter(row.status());
            int right = w - 36;
            g2.setColor(tone);
            g2.drawString(letter, right - sfm.stringWidth(letter), (h - sfm.getHeight()) / 2 + sfm.getAscent());
            if (f.sensitive()) {
                GitIcons.lock(11, p.warning()).paintIcon(this, g2, right - 6 - 14, (h - 11) / 2);
                right -= 18;
            }
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(fg);
            String name = Ui.ellipsizeEnd(fm, row.title(), Math.max(30, right - x - 6));
            g2.drawString(name, x, (h - fm.getHeight()) / 2 + fm.getAscent());
            // stage (+) / unstage (\u2212) action circle
            int cx = w - 18;
            int cy = h / 2;
            g2.setColor(muted);
            g2.setStroke(new java.awt.BasicStroke(1.3f));
            g2.draw(new Ellipse2D.Float(cx - 7, cy - 7, 14, 14));
            g2.drawLine(cx - 3, cy, cx + 3, cy);
            if (!row.staged()) {
                g2.drawLine(cx, cy - 3, cx, cy + 3);
            }
        }
    }

    // ------------------------------------------------------------------ commits

    private static final class CommitModel extends AbstractTableModel {
        private List<GraphRow> rows = List.of();

        void setRows(List<GraphRow> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 2; }

        @Override public Object getValueAt(int row, int column) { return rows.get(row); }
    }

    /** Two line commit cell: subject, then ref pills + author \u00b7 age. */
    private static final class CommitRenderer extends JComponent implements TableCellRenderer {
        private GraphRow row;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus,
                                                       int rowIndex, int column) {
            this.row = value instanceof GraphRow gr ? gr : null;
            setToolTipText(this.row == null ? null : this.row.commit().subject() + "  "
                + String.join(", ", CommitGraphPanel.SubjectCellRenderer.orderedBadges(this.row.commit())
                    .stream().map(RefBadge::name).toList()));
            this.selected = isSelected;
            this.background = CommitGraphPanel.rowBackground(table, rowIndex, isSelected, row, GitThemePalette.current());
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
                if (row == null) {
                    return;
                }
                int w = getWidth();
                CommitInfo c = row.commit();
                g2.setFont(GitThemePalette.uiFont(row.head() ? Font.BOLD : Font.PLAIN, 11f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(selected ? p.selectionFg() : p.text());
                g2.drawString(Ui.ellipsizeEnd(fm, c.subject(), Math.max(20, w - 14)), 4, 6 + fm.getAscent());

                int y2 = 25;
                int x = 4;
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10f);
                FontMetrics pfm = g2.getFontMetrics(pillFont);
                List<RefBadge> badges = CommitGraphPanel.SubjectCellRenderer.orderedBadges(c);
                int shown = 0;
                Font metaFont = GitThemePalette.uiFont(Font.PLAIN, 11f);
                String meta = (c.authorName() == null ? "" : c.authorName()) + " \u00b7 " + Fmt.relativeTime(c.authorEpochSeconds());
                int limit = w - g2.getFontMetrics(metaFont).stringWidth(meta) - 16;
                for (RefBadge b : badges) {
                    GitThemePalette.PillColors colors = p.pillColors(b.type());
                    String label = "HEAD".equals(b.type()) ? "HEAD" : b.name();
                    int pw = Ui.pillWidth(pfm, label, null);
                    int reserve = shown + 1 < badges.size() ? pfm.stringWidth("+" + (badges.size() - shown - 1)) + 6 : 0;
                    if (x + pw + reserve > limit) {
                        g2.setFont(pillFont);
                        g2.setColor(selected ? p.selectionFg() : p.textMuted());
                        g2.drawString("+" + (badges.size() - shown), x, y2 + (16 - pfm.getHeight()) / 2 + pfm.getAscent());
                        x += pfm.stringWidth("+" + (badges.size() - shown)) + 6;
                        break;
                    }
                    Ui.drawPill(g2, x, y2, 16, label, null, colors, pillFont);
                    x += pw + 4;
                    shown++;
                }
                g2.setFont(metaFont);
                FontMetrics mfm = g2.getFontMetrics();
                g2.setColor(selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.75f) : p.textMuted());
                g2.drawString(Ui.ellipsizeEnd(mfm, (shown > 0 ? "  " : "") + meta, Math.max(10, w - x - 6)), x,
                    y2 + (16 - mfm.getHeight()) / 2 + mfm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }
}
