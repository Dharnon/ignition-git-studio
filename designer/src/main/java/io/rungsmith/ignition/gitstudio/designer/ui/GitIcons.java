package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Supplier;

/**
 * Crisp HiDPI Graphics2D vector icons dynamically tinted with the current GitThemePalette.
 */
public final class GitIcons {

    @FunctionalInterface
    private interface GlyphPainter {
        void paint(Graphics2D g2, float s);
    }

    private GitIcons() {
    }

    public static Icon branch() { return branch(14, null); }
    public static Icon branch(int size, Color color) { return icon(size, color, GitIcons::paintBranch); }

    public static Icon commit() { return commit(14, null); }
    public static Icon commit(int size, Color color) { return icon(size, color, GitIcons::paintCommit); }

    public static Icon worktree() { return worktree(14, null); }
    public static Icon worktree(int size, Color color) { return icon(size, color, GitIcons::paintWorktree); }

    public static Icon lock() { return lock(14, null); }
    public static Icon lock(int size, Color color) { return icon(size, color, GitIcons::paintLock); }

    public static Icon unlock() { return unlock(14, null); }
    public static Icon unlock(int size, Color color) { return icon(size, color, GitIcons::paintUnlock); }

    public static Icon diff() { return diff(14, null); }
    public static Icon diff(int size, Color color) { return icon(size, color, GitIcons::paintDiff); }

    public static Icon refresh() { return refresh(14, null); }
    public static Icon refresh(int size, Color color) { return icon(size, color, GitIcons::paintRefresh); }

    public static Icon fetch() { return fetch(14, null); }
    public static Icon fetch(int size, Color color) { return icon(size, color, GitIcons::paintFetch); }

    public static Icon pull() { return pull(14, null); }
    public static Icon pull(int size, Color color) { return icon(size, color, GitIcons::paintPull); }

    public static Icon push() { return push(14, null); }
    public static Icon push(int size, Color color) { return icon(size, color, GitIcons::paintPush); }

    public static Icon plus() { return plus(14, null); }
    public static Icon plus(int size, Color color) { return icon(size, color, GitIcons::paintPlus); }

    public static Icon trash() { return trash(14, null); }
    public static Icon trash(int size, Color color) { return icon(size, color, GitIcons::paintTrash); }

    public static Icon warning() { return warning(14, null); }
    public static Icon warning(int size, Color color) { return icon(size, color, GitIcons::paintWarning); }

    public static Icon folder() { return folder(14, null); }
    public static Icon folder(int size, Color color) { return icon(size, color, GitIcons::paintFolder); }

    public static Icon tag() { return tag(14, null); }
    public static Icon tag(int size, Color color) { return icon(size, color, GitIcons::paintTag); }

    public static Icon stash() { return stash(14, null); }
    public static Icon stash(int size, Color color) { return icon(size, color, GitIcons::paintStash); }

    public static Icon expand() { return expand(14, null); }
    public static Icon expand(int size, Color color) { return icon(size, color, GitIcons::paintExpand); }

    public static Icon theme() { return theme(14, null); }
    public static Icon theme(int size, Color color) { return icon(size, color, GitIcons::paintTheme); }

    public static Icon sidebar(int size) {
        return icon(size, () -> GitThemePalette.current().accent(), (g, s) -> {
            g.draw(new RoundRectangle2D.Float(s * .1f, s * .14f, s * .8f, s * .72f, s * .22f, s * .22f));
            g.draw(new Line2D.Float(s * .38f, s * .14f, s * .38f, s * .86f));
        });
    }

    public static Icon gitLogo(int size) {
        return icon(size, () -> GitThemePalette.current().accent(), GitIcons::paintBranch);
    }

    private static Icon icon(int size, Color fixedColor, GlyphPainter painter) {
        Supplier<Color> supplier = fixedColor != null
            ? () -> fixedColor
            : () -> GitThemePalette.current().text();
        return icon(size, supplier, painter);
    }

    private static Icon icon(int size, Supplier<Color> colorSupplier, GlyphPainter painter) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                    g2.translate(x, y);
                    Color color = colorSupplier.get();
                    if (c != null && !c.isEnabled()) {
                        color = GitThemePalette.current().textMuted();
                    }
                    g2.setColor(color);
                    float strokeWidth = Math.max(1.3f, size / 10.5f);
                    g2.setStroke(new BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    painter.paint(g2, size);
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

    private static void paintBranch(Graphics2D g2, float s) {
        float r = s * 0.13f;
        g2.draw(new Ellipse2D.Float(s * 0.25f - r, s * 0.22f - r, r * 2, r * 2));
        g2.draw(new Ellipse2D.Float(s * 0.25f - r, s * 0.78f - r, r * 2, r * 2));
        g2.draw(new Ellipse2D.Float(s * 0.75f - r, s * 0.30f - r, r * 2, r * 2));
        g2.draw(new Line2D.Float(s * 0.25f, s * 0.22f + r, s * 0.25f, s * 0.78f - r));
        Path2D.Float curve = new Path2D.Float();
        curve.moveTo(s * 0.75f, s * 0.30f + r);
        curve.curveTo(s * 0.75f, s * 0.62f, s * 0.25f, s * 0.50f, s * 0.25f, s * 0.78f - r);
        g2.draw(curve);
    }

    private static void paintCommit(Graphics2D g2, float s) {
        float r = s * 0.20f;
        float cy = s * 0.5f;
        g2.draw(new Line2D.Float(s * 0.08f, cy, s * 0.5f - r, cy));
        g2.draw(new Ellipse2D.Float(s * 0.5f - r, cy - r, r * 2, r * 2));
        g2.draw(new Line2D.Float(s * 0.5f + r, cy, s * 0.92f, cy));
    }

    private static void paintWorktree(Graphics2D g2, float s) {
        // Folder base with branching tree nodes
        Path2D.Float p = new Path2D.Float();
        p.moveTo(s * 0.12f, s * 0.30f);
        p.lineTo(s * 0.12f, s * 0.80f);
        p.lineTo(s * 0.88f, s * 0.80f);
        p.lineTo(s * 0.88f, s * 0.34f);
        p.lineTo(s * 0.50f, s * 0.34f);
        p.lineTo(s * 0.40f, s * 0.22f);
        p.lineTo(s * 0.12f, s * 0.22f);
        p.closePath();
        g2.draw(p);
        // Little branch fork inside
        g2.draw(new Line2D.Float(s * 0.38f, s * 0.48f, s * 0.38f, s * 0.68f));
        g2.draw(new Line2D.Float(s * 0.38f, s * 0.62f, s * 0.62f, s * 0.50f));
        g2.fill(new Ellipse2D.Float(s * 0.33f, s * 0.43f, s * 0.10f, s * 0.10f));
        g2.fill(new Ellipse2D.Float(s * 0.58f, s * 0.45f, s * 0.10f, s * 0.10f));
    }

    private static void paintLock(Graphics2D g2, float s) {
        g2.draw(new RoundRectangle2D.Float(s * 0.20f, s * 0.48f, s * 0.60f, s * 0.40f, s * 0.12f, s * 0.12f));
        g2.draw(new Arc2D.Float(s * 0.30f, s * 0.16f, s * 0.40f, s * 0.44f, 0, 180, Arc2D.OPEN));
        g2.draw(new Line2D.Float(s * 0.30f, s * 0.38f, s * 0.30f, s * 0.48f));
        g2.draw(new Line2D.Float(s * 0.70f, s * 0.38f, s * 0.70f, s * 0.48f));
    }

    private static void paintUnlock(Graphics2D g2, float s) {
        g2.draw(new RoundRectangle2D.Float(s * 0.20f, s * 0.48f, s * 0.60f, s * 0.40f, s * 0.12f, s * 0.12f));
        g2.draw(new Arc2D.Float(s * 0.30f, s * 0.16f, s * 0.40f, s * 0.44f, 35, 145, Arc2D.OPEN));
        g2.draw(new Line2D.Float(s * 0.30f, s * 0.38f, s * 0.30f, s * 0.48f));
    }

    private static void paintDiff(Graphics2D g2, float s) {
        g2.draw(new RoundRectangle2D.Float(s * 0.14f, s * 0.14f, s * 0.72f, s * 0.72f, s * 0.12f, s * 0.12f));
        // Plus top
        g2.draw(new Line2D.Float(s * 0.34f, s * 0.38f, s * 0.66f, s * 0.38f));
        g2.draw(new Line2D.Float(s * 0.50f, s * 0.24f, s * 0.50f, s * 0.52f));
        // Minus bottom
        g2.draw(new Line2D.Float(s * 0.34f, s * 0.68f, s * 0.66f, s * 0.68f));
    }

    private static void paintRefresh(Graphics2D g2, float s) {
        g2.draw(new Arc2D.Float(s * 0.18f, s * 0.18f, s * 0.64f, s * 0.64f, 30, 290, Arc2D.OPEN));
        Path2D.Float head = new Path2D.Float();
        head.moveTo(s * 0.66f, s * 0.14f);
        head.lineTo(s * 0.84f, s * 0.32f);
        head.lineTo(s * 0.60f, s * 0.34f);
        g2.draw(head);
    }

    private static void paintFetch(Graphics2D g2, float s) {
        // Cloud / sync arrow down
        g2.draw(new Line2D.Float(s * 0.50f, s * 0.16f, s * 0.50f, s * 0.66f));
        Path2D.Float arrow = new Path2D.Float();
        arrow.moveTo(s * 0.30f, s * 0.48f);
        arrow.lineTo(s * 0.50f, s * 0.68f);
        arrow.lineTo(s * 0.70f, s * 0.48f);
        g2.draw(arrow);
        g2.draw(new Line2D.Float(s * 0.22f, s * 0.84f, s * 0.78f, s * 0.84f));
    }

    private static void paintPull(Graphics2D g2, float s) {
        g2.draw(new Line2D.Float(s * 0.50f, s * 0.16f, s * 0.50f, s * 0.80f));
        Path2D.Float arrow = new Path2D.Float();
        arrow.moveTo(s * 0.26f, s * 0.56f);
        arrow.lineTo(s * 0.50f, s * 0.82f);
        arrow.lineTo(s * 0.74f, s * 0.56f);
        g2.draw(arrow);
    }

    private static void paintPush(Graphics2D g2, float s) {
        g2.draw(new Line2D.Float(s * 0.50f, s * 0.84f, s * 0.50f, s * 0.20f));
        Path2D.Float arrow = new Path2D.Float();
        arrow.moveTo(s * 0.26f, s * 0.44f);
        arrow.lineTo(s * 0.50f, s * 0.18f);
        arrow.lineTo(s * 0.74f, s * 0.44f);
        g2.draw(arrow);
    }

    private static void paintPlus(Graphics2D g2, float s) {
        g2.draw(new Line2D.Float(s * 0.50f, s * 0.20f, s * 0.50f, s * 0.80f));
        g2.draw(new Line2D.Float(s * 0.20f, s * 0.50f, s * 0.80f, s * 0.50f));
    }

    private static void paintTrash(Graphics2D g2, float s) {
        g2.draw(new Line2D.Float(s * 0.18f, s * 0.28f, s * 0.82f, s * 0.28f));
        g2.draw(new Line2D.Float(s * 0.36f, s * 0.16f, s * 0.64f, s * 0.16f));
        Path2D.Float bin = new Path2D.Float();
        bin.moveTo(s * 0.26f, s * 0.28f);
        bin.lineTo(s * 0.32f, s * 0.84f);
        bin.lineTo(s * 0.68f, s * 0.84f);
        bin.lineTo(s * 0.74f, s * 0.28f);
        g2.draw(bin);
        g2.draw(new Line2D.Float(s * 0.44f, s * 0.42f, s * 0.44f, s * 0.70f));
        g2.draw(new Line2D.Float(s * 0.56f, s * 0.42f, s * 0.56f, s * 0.70f));
    }

    private static void paintWarning(Graphics2D g2, float s) {
        Path2D.Float tri = new Path2D.Float();
        tri.moveTo(s * 0.50f, s * 0.14f);
        tri.lineTo(s * 0.88f, s * 0.84f);
        tri.lineTo(s * 0.12f, s * 0.84f);
        tri.closePath();
        g2.draw(tri);
        g2.draw(new Line2D.Float(s * 0.50f, s * 0.40f, s * 0.50f, s * 0.60f));
        g2.fill(new Ellipse2D.Float(s * 0.45f, s * 0.68f, s * 0.10f, s * 0.10f));
    }

    private static void paintFolder(Graphics2D g2, float s) {
        Path2D.Float p = new Path2D.Float();
        p.moveTo(s * 0.12f, s * 0.24f);
        p.lineTo(s * 0.40f, s * 0.24f);
        p.lineTo(s * 0.50f, s * 0.34f);
        p.lineTo(s * 0.88f, s * 0.34f);
        p.lineTo(s * 0.88f, s * 0.80f);
        p.lineTo(s * 0.12f, s * 0.80f);
        p.closePath();
        g2.draw(p);
    }

    private static void paintTag(Graphics2D g2, float s) {
        Path2D.Float p = new Path2D.Float();
        p.moveTo(s * 0.16f, s * 0.16f);
        p.lineTo(s * 0.50f, s * 0.16f);
        p.lineTo(s * 0.86f, s * 0.52f);
        p.lineTo(s * 0.52f, s * 0.86f);
        p.lineTo(s * 0.16f, s * 0.50f);
        p.closePath();
        g2.draw(p);
        g2.fill(new Ellipse2D.Float(s * 0.30f, s * 0.30f, s * 0.12f, s * 0.12f));
    }

    private static void paintStash(Graphics2D g2, float s) {
        g2.draw(new RoundRectangle2D.Float(s * 0.16f, s * 0.24f, s * 0.68f, s * 0.22f, s * 0.08f, s * 0.08f));
        g2.draw(new RoundRectangle2D.Float(s * 0.20f, s * 0.46f, s * 0.60f, s * 0.38f, s * 0.08f, s * 0.08f));
        g2.draw(new Line2D.Float(s * 0.38f, s * 0.62f, s * 0.62f, s * 0.62f));
    }

    private static void paintExpand(Graphics2D g2, float s) {
        g2.draw(new Line2D.Float(s * 0.24f, s * 0.76f, s * 0.76f, s * 0.24f));
        Path2D.Float tr = new Path2D.Float();
        tr.moveTo(s * 0.50f, s * 0.20f);
        tr.lineTo(s * 0.80f, s * 0.20f);
        tr.lineTo(s * 0.80f, s * 0.50f);
        g2.draw(tr);
        Path2D.Float bl = new Path2D.Float();
        bl.moveTo(s * 0.50f, s * 0.80f);
        bl.lineTo(s * 0.20f, s * 0.80f);
        bl.lineTo(s * 0.20f, s * 0.50f);
        g2.draw(bl);
    }

    private static void paintTheme(Graphics2D g2, float s) {
        g2.draw(new Ellipse2D.Float(s * 0.18f, s * 0.18f, s * 0.64f, s * 0.64f));
        g2.fill(new java.awt.geom.Arc2D.Float(s * 0.18f, s * 0.18f, s * 0.64f, s * 0.64f, 270f, 180f, java.awt.geom.Arc2D.PIE));
    }
}
