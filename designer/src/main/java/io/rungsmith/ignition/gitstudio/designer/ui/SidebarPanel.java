package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.util.List;

/**
 * Left sidebar (255–380px) of the 3-pane workbench: working tree status + quick commit, agent worktrees and local
 * branches with one-click switching.
 */
public final class SidebarPanel extends JPanel implements Themed {

    public static final int WIDTH = 255;
    static final int AGENT_ROW = 50;
    static final int BRANCH_ROW = 25;
    static final int SWITCH_ZONE = 58;

    /** Actions the sidebar delegates to the workspace. */
    public interface Callbacks {
        void showChanges();

        void quickCommit(String message);

        void claimAgent();

        void openReview(AgentWorktreeInfo info);

        void switchBranch(BranchInfo branch);

        void newBranch();
    }

    private final Callbacks callbacks;

    private final WorkingTreeRow workingTreeRow = new WorkingTreeRow();
    private final PlaceholderTextField commitField = new PlaceholderTextField("Commit message\u2026", 14);
    private final GitButton commitButton;
    private final DefaultListModel<AgentWorktreeInfo> agentModel = new DefaultListModel<>();
    private final DefaultListModel<BranchInfo> branchModel = new DefaultListModel<>();
    private final JList<AgentWorktreeInfo> agentList;
    private final JList<BranchInfo> branchList;
    private final Pill agentCount = Pill.neutral("0", null);
    private final Pill branchCount = Pill.neutral("0", null);
    private final JPanel workingHeader;
    private final JPanel agentHeader;
    private final JPanel branchHeader;

    private int changed;
    private boolean changesViewActive;
    private String selectedWorktreePath;

    public SidebarPanel(Callbacks callbacks) {
        super(new BorderLayout());
        this.callbacks = callbacks;

        commitButton = Ui.button("Commit", c -> GitIcons.commit(12, c), GitButton.Variant.PRIMARY, e -> submitCommit());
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

        workingTreeRow.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                callbacks.showChanges();
            }
        });

        // working tree section
        JPanel commitRow = Ui.panel(new BorderLayout(6, 0), Ui.Surface.NONE);
        commitRow.add(commitField, BorderLayout.CENTER);
        commitRow.add(commitButton, BorderLayout.EAST);
        commitRow.setBorder(Ui.pad(0, 10, 10, 10));
        JPanel working = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
        workingHeader = header("Working tree", null, null);
        working.add(workingHeader, BorderLayout.NORTH);
        JPanel workingBody = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
        workingBody.add(workingTreeRow, BorderLayout.NORTH);
        workingBody.add(commitRow, BorderLayout.SOUTH);
        working.add(workingBody, BorderLayout.CENTER);

        // agents
        agentList = new JList<AgentWorktreeInfo>(agentModel) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (agentModel.isEmpty()) {
                    paintEmpty(g, this, "No agent worktrees yet", "Click + Claim to start one");
                }
            }
        };
        agentList.setName("agentWorktreeList");
        agentList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        agentList.setFixedCellHeight(AGENT_ROW);
        agentList.setCellRenderer(new AgentRenderer());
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
        GitButton claimButton = Ui.button("+ Claim", GitButton.Variant.GHOST, e -> callbacks.claimAgent());
        claimButton.setName("claimButton");
        agentHeader = header("Agent worktrees", agentCount, claimButton);
        JScrollPane agentScroll = Ui.scroll(agentList);
        Ui.borderless(agentScroll);
        JPanel agents = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        agents.add(agentHeader, BorderLayout.NORTH);
        agents.add(agentScroll, BorderLayout.CENTER);
        agents.setMinimumSize(new Dimension(100, 90));

        // branches
        branchList = new JList<BranchInfo>(branchModel) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (branchModel.isEmpty()) {
                    paintEmpty(g, this, "No local branches", null);
                }
            }
        };
        branchList.setName("branchList");
        branchList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        branchList.setFixedCellHeight(BRANCH_ROW);
        branchList.setCellRenderer(new BranchRenderer());
        branchList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int idx = branchList.locationToIndex(e.getPoint());
                if (idx < 0 || !branchList.getCellBounds(idx, idx).contains(e.getPoint())) {
                    return;
                }
                BranchInfo b = branchModel.get(idx);
                branchList.setSelectedIndex(idx);
                boolean zone = e.getX() >= branchList.getWidth() - SWITCH_ZONE;
                if (!b.current() && (e.getClickCount() >= 2 || zone)) {
                    callbacks.switchBranch(b);
                }
            }
        });
        GitButton newBranch = Ui.button("+ New", GitButton.Variant.GHOST, e -> callbacks.newBranch());
        newBranch.setName("newBranchButton");
        branchHeader = header("Branches", branchCount, newBranch);
        JScrollPane branchScroll = Ui.scroll(branchList);
        Ui.borderless(branchScroll);
        JPanel branches = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        branches.add(branchHeader, BorderLayout.NORTH);
        branches.add(branchScroll, BorderLayout.CENTER);
        branches.setMinimumSize(new Dimension(100, 90));

        ProportionalSplitPane lower = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, agents, branches, 0.52);
        add(working, BorderLayout.NORTH);
        add(lower, BorderLayout.CENTER);

        setMinimumSize(new Dimension(WIDTH, 200));
        updateCommitButton();
        applyTheme();
    }

    static void paintEmpty(Graphics g, JComponent c, String title, String hint) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Ui.aa(g2);
            GitThemePalette p = GitThemePalette.current();
            g2.setColor(p.textMuted());
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
            FontMetrics fm = g2.getFontMetrics();
            int y = c.getHeight() / 2 - (hint == null ? 0 : fm.getHeight() / 2);
            g2.drawString(title, (c.getWidth() - fm.stringWidth(title)) / 2, y);
            if (hint != null) {
                g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
                fm = g2.getFontMetrics();
                g2.drawString(hint, (c.getWidth() - fm.stringWidth(hint)) / 2, y + fm.getHeight() + 2);
            }
        } finally {
            g2.dispose();
        }
    }

    private JPanel header(String title, Pill count, GitButton action) {
        JPanel head = Ui.panel(new BorderLayout(6, 0), Ui.Surface.NONE);
        JPanel left = Ui.panel(new FlowLayout(FlowLayout.LEFT, 6, 0), Ui.Surface.NONE);
        JLabel label = Ui.label(title, Ui.Tone.MUTED);
        Ui.bold(label);
        Ui.size(label, Ui.Size.SMALL);
        left.add(label);
        if (count != null) {
            left.add(count);
        }
        head.add(left, BorderLayout.WEST);
        if (action != null) {
            JPanel right = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 0, 0), Ui.Surface.NONE);
            right.add(action);
            head.add(right, BorderLayout.EAST);
        }
        head.putClientProperty("git.sidebarHeader", Boolean.TRUE);
        return head;
    }

    // ------------------------------------------------------------------ state

    public void setWorkingTree(int changedCount) {
        this.changed = Math.max(0, changedCount);
        workingTreeRow.repaint();
        updateCommitButton();
    }

    /** Marks the Changes view as the visible center view (highlights the working tree row). */
    public void setChangesViewActive(boolean active) {
        this.changesViewActive = active;
        workingTreeRow.repaint();
    }

    public void setAgents(List<AgentWorktreeInfo> agents) {
        String keep = selectedWorktreePath;
        agentModel.clear();
        if (agents != null) {
            agents.forEach(agentModel::addElement);
        }
        agentCount.setText(String.valueOf(agentModel.size()));
        selectWorktree(keep);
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
        branchCount.setText(String.valueOf(branchModel.size()));
        branchList.repaint();
    }

    /** Highlights the agent worktree whose review is open (null clears). */
    public void selectWorktree(String worktreePath) {
        selectedWorktreePath = worktreePath;
        agentList.clearSelection();
        if (worktreePath == null) {
            return;
        }
        for (int i = 0; i < agentModel.size(); i++) {
            AgentWorktreeInfo a = agentModel.get(i);
            if (a.worktree() != null && worktreePath.equals(a.worktree().path())) {
                agentList.setSelectedIndex(i);
                return;
            }
        }
    }

    private void updateCommitButton() {
        commitButton.setEnabled(!commitField.getText().isBlank() && changed > 0);
    }

    private void submitCommit() {
        String message = commitField.getText().trim();
        if (message.isEmpty() || changed == 0) {
            return;
        }
        callbacks.quickCommit(message);
    }

    /** Clears the quick commit field after a successful commit. */
    public void clearCommitMessage() {
        commitField.setText("");
    }

    // ------------------------------------------------------------------ test accessors

    public JList<AgentWorktreeInfo> getAgentList() {
        return agentList;
    }

    public JList<BranchInfo> getBranchList() {
        return branchList;
    }

    public PlaceholderTextField getCommitField() {
        return commitField;
    }

    public GitButton getCommitButton() {
        return commitButton;
    }

    public int agentCount() {
        return agentModel.size();
    }

    public int branchCount() {
        return branchModel.size();
    }

    @Override
    public Dimension getPreferredSize() {
        int room = getParent() == null ? 0 : getParent().getWidth() - 1150;
        return new Dimension(Math.max(WIDTH, Math.min(380, room)), 400);
    }

    public String workingTreeText() {
        return changed > 0 ? changed + " changed" : "Clean";
    }

    /** Opens the review for the agent at {@code index} (test / keyboard helper). */
    public void activateAgent(int index) {
        if (index >= 0 && index < agentModel.size()) {
            agentList.setSelectedIndex(index);
            callbacks.openReview(agentModel.get(index));
        }
    }

    /** Switches to the local branch at {@code index} (test / keyboard helper). */
    public void activateBranch(int index) {
        if (index >= 0 && index < branchModel.size() && !branchModel.get(index).current()) {
            callbacks.switchBranch(branchModel.get(index));
        }
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.surface());
        setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, p.border()));
        for (JPanel h : new JPanel[] {workingHeader, agentHeader, branchHeader}) {
            h.setBorder(Ui.pad(10, 10, 6, 10));
        }
        Ui.applyChildren(this);
        for (JList<?> list : List.of(agentList, branchList)) {
            list.setBackground(p.surface());
            list.setOpaque(true);
        }
        repaint();
    }

    // ------------------------------------------------------------------ renderers

    private final class WorkingTreeRow extends JComponent {
        WorkingTreeRow() {
            setPreferredSize(new Dimension(WIDTH, 34));
            setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            setToolTipText("Show changes and split diff");
            setName("workingTreeRow");
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                int w = getWidth();
                int h = getHeight();
                g2.setColor(changesViewActive ? p.selectionBg() : p.surface());
                g2.fillRect(0, 0, w, h);
                boolean dirty = changed > 0;
                Color tone = dirty ? p.warning() : p.success();
                g2.setColor(tone);
                g2.fill(new Ellipse2D.Float(14, h / 2f - 4, 8, 8));
                g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12.5f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(changesViewActive ? p.selectionFg() : p.text());
                String text = dirty ? changed + " changed" : "Clean";
                int ty = (h - fm.getHeight()) / 2 + fm.getAscent();
                g2.drawString(text, 30, ty);
                g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
                fm = g2.getFontMetrics();
                g2.setColor(p.textMuted());
                String hint = dirty ? "View changes & diff" : "Nothing to commit";
                g2.drawString(hint, w - 12 - fm.stringWidth(hint), (h - fm.getHeight()) / 2 + fm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }

    static final class AgentRenderer extends JComponent implements ListCellRenderer<AgentWorktreeInfo> {
        private AgentWorktreeInfo info;
        private boolean selected;

        @Override
        public Component getListCellRendererComponent(JList<? extends AgentWorktreeInfo> list, AgentWorktreeInfo value,
                                                      int index, boolean isSelected, boolean cellHasFocus) {
            this.info = value;
            this.selected = isSelected;
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(WIDTH, AGENT_ROW);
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
                if (info == null) {
                    return;
                }
                g2.setColor(p.borderSubtle());
                g2.drawLine(10, h - 1, w - 10, h - 1);
                String agent = AgentUi.agent(info);
                String status = AgentUi.status(info);
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10f);
                int x = 10;
                int pw = Ui.drawPill(g2, x, 8, 17, agent, null, AgentUi.agentPill(p, agent), pillFont);
                x += pw + 7;
                g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(selected ? p.selectionFg() : p.text());
                g2.drawString(Ui.ellipsizeEnd(fm, AgentUi.task(info), w - x - 10), x, 8 + (17 - fm.getHeight()) / 2 + fm.getAscent());

                // line 2: branch (left) · resource count + status (right)
                int y2 = 28;
                Font pf = GitThemePalette.uiFont(Font.BOLD, 10f);
                FontMetrics pfm = g2.getFontMetrics(pf);
                String label = Fmt.sentenceCase(status);
                int statusW = Ui.pillWidth(pfm, label, null);
                Ui.drawPill(g2, w - 10 - statusW, y2, 17, label, null, AgentUi.statusPill(p, status), pf);

                int resources = info.changedResources() == null ? 0 : info.changedResources().size();
                String res = resources + (resources == 1 ? " resource" : " resources");
                g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
                FontMetrics rfm = g2.getFontMetrics();
                int resW = rfm.stringWidth(res);
                int resX = w - 10 - statusW - 8 - resW;
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.75f) : p.textMuted();
                g2.setColor(muted);
                g2.drawString(res, resX, y2 + (17 - rfm.getHeight()) / 2 + rfm.getAscent());

                String branch = info.worktree() == null || info.worktree().branch() == null ? "(detached)" : info.worktree().branch();
                GitIcons.branch(11, muted).paintIcon(this, g2, 10, y2 + 3);
                g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11f));
                FontMetrics bfm = g2.getFontMetrics();
                g2.setColor(muted);
                g2.drawString(Ui.ellipsizeEnd(bfm, branch, Math.max(30, resX - 8 - 26)), 26,
                    y2 + (17 - bfm.getHeight()) / 2 + bfm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }

    static final class BranchRenderer extends JComponent implements ListCellRenderer<BranchInfo> {
        private BranchInfo branch;
        private boolean selected;

        @Override
        public Component getListCellRendererComponent(JList<? extends BranchInfo> list, BranchInfo value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            this.branch = value;
            this.selected = isSelected;
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(WIDTH, BRANCH_ROW);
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
                if (branch == null) {
                    return;
                }
                float cy = h / 2f;
                if (branch.current()) {
                    g2.setColor(p.success());
                    g2.fill(new Ellipse2D.Float(13, cy - 4, 8, 8));
                } else {
                    g2.setColor(p.textMuted());
                    g2.setStroke(new java.awt.BasicStroke(1.4f));
                    g2.draw(new Ellipse2D.Float(13.5f, cy - 3.5f, 7, 7));
                }
                Color fg = selected ? p.selectionFg() : p.text();
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.75f) : p.textMuted();
                boolean canSwitch = !branch.current();
                int right = w - 10;
                if (canSwitch) {
                    g2.setFont(GitThemePalette.uiFont(Font.BOLD, 11f));
                    FontMetrics sfm = g2.getFontMetrics();
                    String sw = "Switch";
                    g2.setColor(p.accent());
                    int sx = right - sfm.stringWidth(sw);
                    g2.drawString(sw, sx, (h - sfm.getHeight()) / 2 + sfm.getAscent());
                    right = sx - 8;
                }
                StringBuilder ab = new StringBuilder();
                if (branch.ahead() > 0) ab.append('\u2191').append(branch.ahead());
                if (branch.behind() > 0) ab.append(ab.length() > 0 ? " " : "").append('\u2193').append(branch.behind());
                g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
                FontMetrics afm = g2.getFontMetrics();
                if (ab.length() > 0) {
                    g2.setColor(muted);
                    int ax = right - afm.stringWidth(ab.toString());
                    g2.drawString(ab.toString(), ax, (h - afm.getHeight()) / 2 + afm.getAscent());
                    right = ax - 8;
                }
                g2.setFont(GitThemePalette.uiFont(branch.current() ? Font.BOLD : Font.PLAIN, 12.5f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(fg);
                g2.drawString(Ui.ellipsizeEnd(fm, branch.name(), Math.max(30, right - 30)), 30,
                    (h - fm.getHeight()) / 2 + fm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }
}
