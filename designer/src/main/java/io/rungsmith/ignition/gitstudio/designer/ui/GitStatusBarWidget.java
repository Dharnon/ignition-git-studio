package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Compact pill mounted in the Designer's bottom status bar: {@code ⎇ main · ● 3 · 1 agent ready} (or {@code ✓ clean}).
 * Clicking opens the Quick Switcher popup (branches, agent worktrees, quick commit, open Git Studio). Painted only with
 * {@link GitThemePalette} colours &mdash; no Look and Feel is ever installed.
 */
public final class GitStatusBarWidget extends JComponent implements Themed {

    /** Actions the quick switcher triggers on the workspace. */
    public interface Handler {
        void openStudio();

        void openReview(AgentWorktreeInfo worktree);

        void switchBranch(String branchName);

        void quickCommit();
    }

    /** Immutable snapshot rendered by the widget. */
    public record State(String branch, boolean detached, int changed, int ahead, int behind,
                        List<BranchInfo> branches, List<AgentWorktreeInfo> agents) {
        public State {
            branches = branches == null ? List.of() : List.copyOf(branches);
            agents = agents == null ? List.of() : List.copyOf(agents);
        }

        public static State empty() {
            return new State(null, false, 0, 0, 0, List.of(), List.of());
        }
    }

    private static final int HEIGHT = 20;

    private State state = State.empty();
    private Handler handler;
    private boolean hover;
    private boolean enabledState = true;

    public GitStatusBarWidget() {
        setOpaque(false);
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        setToolTipText("Git Studio \u2014 click for the branch / agent quick switcher");
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (enabledState && e.getButton() == MouseEvent.BUTTON1 && contains(e.getPoint())) {
                    showPopup();
                }
            }
        });
    }

    public void setHandler(Handler handler) {
        this.handler = handler;
    }

    /** Replaces the rendered state; safe to call from any thread. */
    public void update(State newState) {
        Ui.onEdt(() -> {
            state = newState == null ? State.empty() : newState;
            setToolTipText(tooltip());
            revalidate();
            repaint();
        });
    }

    public State getState() {
        return state;
    }

    // ------------------------------------------------------------------ text model

    private String branchText() {
        if (state.branch() == null) {
            return "\u2014";
        }
        StringBuilder sb = new StringBuilder(state.detached() ? "detached @ " + state.branch() : state.branch());
        if (state.ahead() > 0) sb.append(" \u2191").append(state.ahead());
        if (state.behind() > 0) sb.append(" \u2193").append(state.behind());
        return sb.toString();
    }

    private String changesText() {
        return state.changed() > 0 ? String.valueOf(state.changed()) : "clean";
    }

    private String agentText() {
        int ready = AgentUi.count(state.agents(), "READY");
        if (ready > 0) {
            return ready + (ready == 1 ? " agent ready" : " agents ready");
        }
        int working = AgentUi.count(state.agents(), "WORKING");
        if (working > 0) {
            return working + " working";
        }
        return null;
    }

    /** Plain-text form of the pill, e.g. {@code ⎇ main · ● 3 · 1 agent ready} or {@code ⎇ main · ✓ clean}. */
    public String getDisplayText() {
        StringBuilder sb = new StringBuilder("\u2387 ").append(branchText()).append(" \u00b7 ");
        sb.append(state.changed() > 0 ? "\u25cf " + state.changed() : "\u2713 clean");
        String agents = agentText();
        if (agents != null) {
            sb.append(" \u00b7 ").append(agents);
        }
        return sb.toString();
    }

    private String tooltip() {
        return "Git Studio \u2014 " + getDisplayText() + "  (click for quick switcher)";
    }

    // ------------------------------------------------------------------ painting

    private Font font() {
        return GitThemePalette.uiFont(Font.BOLD, 11f);
    }

    private record Seg(String kind, String text, Color color) {}

    private List<Seg> segments(GitThemePalette p) {
        List<Seg> segs = new ArrayList<>();
        segs.add(new Seg("branch", branchText(), p.text()));
        segs.add(new Seg("sep", "\u00b7", p.textMuted()));
        if (state.changed() > 0) {
            segs.add(new Seg("dot", changesText(), p.warning()));
        } else {
            segs.add(new Seg("check", changesText(), p.success()));
        }
        String agents = agentText();
        if (agents != null) {
            segs.add(new Seg("sep", "\u00b7", p.textMuted()));
            boolean ready = AgentUi.count(state.agents(), "READY") > 0;
            segs.add(new Seg("dot", agents, ready ? p.success() : p.warning()));
        }
        return segs;
    }

    private int segWidth(FontMetrics fm, Seg s) {
        return switch (s.kind()) {
            case "sep" -> fm.stringWidth(s.text()) + 8;
            case "branch" -> 12 + 4 + fm.stringWidth(s.text());
            default -> 9 + 4 + fm.stringWidth(s.text());
        };
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(font());
        int w = 20;
        for (Seg s : segments(GitThemePalette.current())) {
            w += segWidth(fm, s);
        }
        return new Dimension(w, HEIGHT + 4);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        GitThemePalette p = GitThemePalette.current();
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Ui.aa(g2);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            int y = (getHeight() - HEIGHT) / 2;
            int w = getWidth();
            java.awt.geom.RoundRectangle2D shape =
                new java.awt.geom.RoundRectangle2D.Float(0.5f, y + 0.5f, w - 1f, HEIGHT - 1f, HEIGHT, HEIGHT);
            g2.setColor(hover ? p.surfaceHover() : p.surfaceElevated());
            g2.fill(shape);
            g2.setColor(hover ? p.accent() : p.border());
            g2.setStroke(new BasicStroke(1f));
            g2.draw(shape);

            Font font = font();
            g2.setFont(font);
            FontMetrics fm = g2.getFontMetrics();
            int ty = y + (HEIGHT - fm.getHeight()) / 2 + fm.getAscent();
            int x = 10;
            for (Seg s : segments(p)) {
                switch (s.kind()) {
                    case "sep" -> {
                        g2.setColor(s.color());
                        g2.drawString(s.text(), x + 4, ty);
                    }
                    case "branch" -> {
                        GitIcons.branch(12, p.accent()).paintIcon(this, g2, x, y + (HEIGHT - 12) / 2);
                        g2.setColor(s.color());
                        g2.drawString(s.text(), x + 16, ty);
                    }
                    case "check" -> {
                        paintCheck(g2, x, y + HEIGHT / 2f, s.color());
                        g2.setColor(s.color());
                        g2.drawString(s.text(), x + 13, ty);
                    }
                    default -> {
                        g2.setColor(s.color());
                        g2.fill(new Ellipse2D.Float(x + 0.5f, y + HEIGHT / 2f - 3.5f, 7f, 7f));
                        g2.setColor(p.text());
                        g2.drawString(s.text(), x + 13, ty);
                    }
                }
                x += segWidth(fm, s);
            }
        } finally {
            g2.dispose();
        }
    }

    private static void paintCheck(Graphics2D g2, int x, float cy, Color color) {
        Path2D check = new Path2D.Float();
        check.moveTo(x + 0.5f, cy + 0.5f);
        check.lineTo(x + 3.2f, cy + 3.6f);
        check.lineTo(x + 8.5f, cy - 3.4f);
        g2.setColor(color);
        g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(check);
    }

    // ------------------------------------------------------------------ quick switcher

    /** Builds the quick switcher menu (also used by tests; showing it needs a displayable widget). */
    public JPopupMenu buildPopup() {
        JPopupMenu menu = new JPopupMenu();
        GitThemePalette p = GitThemePalette.current();

        menu.add(header("Switch Branch"));
        int shown = 0;
        for (BranchInfo b : state.branches()) {
            if (b.remote()) {
                continue;
            }
            if (shown++ >= 14) {
                break;
            }
            JMenuItem item = new JMenuItem(b.name() + (b.current() ? "   (current)" : ""),
                GitIcons.branch(13, b.current() ? p.success() : p.textMuted()));
            item.setEnabled(!b.current());
            item.setName("branch:" + b.name());
            item.addActionListener(e -> {
                if (handler != null) {
                    handler.switchBranch(b.name());
                }
            });
            menu.add(item);
        }
        if (shown == 0) {
            JMenuItem none = new JMenuItem("No local branches");
            none.setEnabled(false);
            menu.add(none);
        }

        menu.addSeparator();
        menu.add(header("Agent Worktrees"));
        if (state.agents().isEmpty()) {
            JMenuItem none = new JMenuItem("No agent worktrees");
            none.setEnabled(false);
            menu.add(none);
        }
        for (AgentWorktreeInfo info : state.agents()) {
            String status = AgentUi.status(info);
            JMenuItem item = new JMenuItem(AgentUi.agent(info) + " \u00b7 " + AgentUi.task(info) + "   \u2014 " + status,
                AgentUi.dot(AgentUi.statusColor(p, status), 10));
            item.setName("agent:" + AgentUi.agent(info));
            item.addActionListener(e -> {
                if (handler != null) {
                    handler.openReview(info);
                }
            });
            menu.add(item);
        }

        menu.addSeparator();
        JMenuItem commit = new JMenuItem("Quick Commit\u2026", GitIcons.commit(13, p.accent()));
        commit.setName("quickCommit");
        commit.addActionListener(e -> {
            if (handler != null) {
                handler.quickCommit();
            }
        });
        menu.add(commit);
        JMenuItem open = new JMenuItem("Open Git Studio", GitIcons.gitLogo(13));
        open.setName("openStudio");
        open.addActionListener(e -> {
            if (handler != null) {
                handler.openStudio();
            }
        });
        menu.add(open);
        Ui.stylePopup(menu);
        for (java.awt.Component c : menu.getComponents()) {
            if (c instanceof JMenuItem item && item.getText() != null && item.getText().startsWith("\u200b")) {
                item.setFont(GitThemePalette.uiFont(Font.BOLD, 10.5f));
            }
        }
        return menu;
    }

    private static JMenuItem header(String title) {
        JMenuItem h = new JMenuItem("\u200b" + title.toUpperCase());
        h.setEnabled(false);
        return h;
    }

    private void showPopup() {
        JPopupMenu menu = buildPopup();
        // the status bar sits at the bottom of the Designer: open upwards
        menu.show(this, 0, -menu.getPreferredSize().height - 2);
    }

    /** Test hook: the enabled state of the pill (disabled when no repository is selected). */
    public void setPillEnabled(boolean enabled) {
        this.enabledState = enabled;
    }

    @Override
    public void applyTheme() {
        repaint();
    }
}
