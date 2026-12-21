package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.Icon;
import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Supplier;

/** Crisp rounded status/ref pill painted with the current {@link GitThemePalette}. */
public final class Pill extends JComponent {
    public static final int HEIGHT = 20;

    private String text;
    private Icon icon;
    private final Supplier<GitThemePalette.PillColors> colors;

    public Pill(String text, Icon icon, Supplier<GitThemePalette.PillColors> colors) {
        this.text = text == null ? "" : text;
        this.icon = icon;
        this.colors = colors;
        setOpaque(false);
        setFont(GitThemePalette.uiFont(Font.BOLD, 11f));
    }

    public static Pill ofType(String badgeType, String text, Icon icon) {
        return new Pill(text, icon, () -> GitThemePalette.current().pillColors(badgeType));
    }

    public static Pill neutral(String text, Icon icon) {
        return new Pill(text, icon, () -> {
            GitThemePalette p = GitThemePalette.current();
            return new GitThemePalette.PillColors(p.surfaceElevated(), p.border(), p.textMuted());
        });
    }

    public static Pill accent(String text, Icon icon) {
        return new Pill(text, icon, () -> {
            GitThemePalette p = GitThemePalette.current();
            return new GitThemePalette.PillColors(p.accentBg(), p.accent(), p.accent());
        });
    }

    public static Pill success(String text, Icon icon) {
        return new Pill(text, icon, () -> {
            GitThemePalette p = GitThemePalette.current();
            return new GitThemePalette.PillColors(Ui.blend(p.success(), p.surface(), 0.16f), p.success(), p.success());
        });
    }

    public static Pill warning(String text, Icon icon) {
        return new Pill(text, icon, () -> {
            GitThemePalette p = GitThemePalette.current();
            return new GitThemePalette.PillColors(p.warningBg(), p.warningBorder(), p.warning());
        });
    }

    public static Pill danger(String text, Icon icon) {
        return new Pill(text, icon, () -> {
            GitThemePalette p = GitThemePalette.current();
            return new GitThemePalette.PillColors(p.dangerBg(), p.dangerBorder(), p.danger());
        });
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text == null ? "" : text;
        revalidate();
        repaint();
    }

    public void setIcon(Icon icon) {
        this.icon = icon;
        revalidate();
        repaint();
    }

    public Icon getIcon() {
        return icon;
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(Ui.pillWidth(fm, text, icon), HEIGHT);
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
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Ui.aa(g2);
            Ui.drawPill(g2, 0, (getHeight() - HEIGHT) / 2, HEIGHT, text, icon, colors.get(), getFont());
        } finally {
            g2.dispose();
        }
    }

    /** Convenience for tests. */
    public Color backgroundColor() {
        return colors.get().background();
    }

    static RoundRectangle2D shape(int x, int y, int w, int h) {
        return new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, h - 1f, h, h);
    }

    static void setRenderingHints(Graphics2D g2) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    }
}
