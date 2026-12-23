package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;

import javax.swing.Icon;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.util.List;
import java.util.Locale;

/** Shared look of agent worktree badges, status dots and pills (sidebar, review screen, status bar). */
public final class AgentUi {
    private AgentUi() {
    }

    public static String status(AgentWorktreeInfo info) {
        return info == null || info.meta() == null || info.meta().status() == null
            ? "WORKING" : info.meta().status().toUpperCase(Locale.ROOT);
    }

    public static String agent(AgentWorktreeInfo info) {
        return info == null || info.meta() == null || info.meta().agentName() == null || info.meta().agentName().isBlank()
            ? "human" : info.meta().agentName().toLowerCase(Locale.ROOT);
    }

    public static String task(AgentWorktreeInfo info) {
        if (info == null) {
            return "";
        }
        if (info.meta() != null && info.meta().task() != null && !info.meta().task().isBlank()) {
            return info.meta().task();
        }
        return info.worktree() == null ? "" : info.worktree().name();
    }

    public static int count(List<AgentWorktreeInfo> list, String status) {
        int n = 0;
        if (list != null) {
            for (AgentWorktreeInfo i : list) {
                if (status.equals(status(i))) {
                    n++;
                }
            }
        }
        return n;
    }

    public static Color statusColor(GitThemePalette p, String status) {
        return switch (status == null ? "" : status) {
            case "READY" -> p.success();
            case "WORKING" -> p.warning();
            default -> p.textMuted();
        };
    }

    public static GitThemePalette.PillColors statusPill(GitThemePalette p, String status) {
        return switch (status == null ? "" : status) {
            case "READY" -> new GitThemePalette.PillColors(Ui.blend(p.success(), p.surface(), 0.16f), p.success(), p.success());
            case "WORKING" -> new GitThemePalette.PillColors(p.warningBg(), p.warningBorder(), p.warning());
            default -> new GitThemePalette.PillColors(p.surfaceElevated(), p.border(), p.textMuted());
        };
    }

    public static Color agentColor(GitThemePalette p, String agent) {
        return switch (agent == null ? "" : agent.toLowerCase(Locale.ROOT)) {
            case "claude" -> p.laneColor(3);
            case "codex" -> p.laneColor(1);
            case "gemini" -> p.laneColor(0);
            default -> p.laneColor(2);
        };
    }

    public static GitThemePalette.PillColors agentPill(GitThemePalette p, String agent) {
        Color c = agentColor(p, agent);
        return new GitThemePalette.PillColors(Ui.blend(c, p.surface(), 0.16f), c, c);
    }

    public static Pill agentBadge(String agent) {
        return new Pill(agent, null, () -> agentPill(GitThemePalette.current(), agent));
    }

    public static Pill statusBadge(String status) {
        return new Pill(Fmt.sentenceCase(status), null, () -> statusPill(GitThemePalette.current(), status));
    }

    /** Small filled status dot. */
    public static Icon dot(Color color, int size) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    Ui.aa(g2);
                    g2.setColor(color);
                    float d = size - 2f;
                    g2.fill(new Ellipse2D.Float(x + 1f, y + 1f, d, d));
                } finally {
                    g2.dispose();
                }
            }

            @Override
            public int getIconWidth() {
                return size;
            }

            @Override
            public int getIconHeight() {
                return size;
            }
        };
    }
}
