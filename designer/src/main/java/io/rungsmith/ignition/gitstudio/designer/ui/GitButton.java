package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Function;

/**
 * Flat rounded button that paints itself from {@link GitThemePalette}, so it looks identical under
 * any Look and Feel (Ignition's, Metal, Nimbus...) without touching the global L&amp;F.
 */
public class GitButton extends JButton {

    public enum Variant { DEFAULT, PRIMARY, DANGER, GHOST, SEGMENT }

    private Variant variant;
    private boolean active;
    private Function<Color, Icon> tinted;

    public GitButton(String text, Icon icon, Variant variant) {
        super(text, icon);
        this.variant = variant == null ? Variant.DEFAULT : variant;
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setRolloverEnabled(true);
        setHorizontalAlignment(SwingConstants.CENTER);
        setIconTextGap(6);
        setMargin(new Insets(0, 0, 0, 0));
        setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
    }

    /** Icon factory re-tinted with the live foreground colour (hover, disabled, primary...). */
    public GitButton tinted(Function<Color, Icon> factory) {
        this.tinted = factory;
        setIcon(factory.apply(GitThemePalette.current().text()));
        return this;
    }

    public Variant getVariant() {
        return variant;
    }

    public void setVariant(Variant variant) {
        this.variant = variant;
        repaint();
    }

    /** Segment-control "selected" state. */
    public void setActive(boolean active) {
        this.active = active;
        repaint();
    }

    public boolean isActive() {
        return active;
    }

    public void refreshTheme() {
        setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        String text = getText();
        Icon icon = tinted != null ? tinted.apply(Color.BLACK) : getIcon();
        int w = 0;
        if (icon != null) w += icon.getIconWidth();
        if (text != null && !text.isEmpty()) {
            if (icon != null) w += getIconTextGap();
            w += fm.stringWidth(text);
        }
        int padX = variant == Variant.GHOST && (text == null || text.isEmpty()) ? 6 : 12;
        int h = Math.max(fm.getHeight(), icon == null ? 0 : icon.getIconHeight()) + 10;
        return new Dimension(w + padX * 2, Math.max(h, 26));
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        GitThemePalette p = GitThemePalette.current();
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Ui.aa(g2);
            boolean enabled = isEnabled();
            boolean hover = enabled && getModel().isRollover();
            boolean pressed = enabled && getModel().isArmed() && getModel().isPressed();

            Color bg;
            Color border;
            Color fg;
            switch (variant) {
                case PRIMARY -> {
                    bg = p.accent();
                    border = p.accent();
                    fg = p.dark() ? p.bg() : Color.WHITE;
                    if (hover) bg = Ui.blend(Color.WHITE, bg, 0.12f);
                    if (pressed) bg = Ui.blend(Color.BLACK, bg, 0.12f);
                }
                case DANGER -> {
                    bg = p.dangerBg();
                    border = p.dangerBorder();
                    fg = p.danger();
                    if (hover) bg = Ui.blend(p.danger(), bg, 0.18f);
                }
                case GHOST -> {
                    bg = hover || pressed ? p.surfaceHover() : null;
                    border = null;
                    fg = p.text();
                }
                case SEGMENT -> {
                    bg = active ? p.accentBg() : (hover ? p.surfaceHover() : p.surfaceElevated());
                    border = active ? p.accent() : p.border();
                    fg = active ? p.accent() : p.textMuted();
                }
                default -> {
                    bg = hover ? p.surfaceHover() : p.surfaceElevated();
                    border = p.border();
                    fg = p.text();
                    if (pressed) bg = Ui.blend(p.border(), bg, 0.5f);
                }
            }
            if (!enabled) {
                fg = p.textMuted();
                if (bg != null && variant != Variant.GHOST) bg = Ui.blend(bg, p.bg(), 0.55f);
                if (variant == Variant.PRIMARY) {
                    bg = p.surfaceElevated();
                    border = p.border();
                }
            }

            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, 8, 8);
            if (bg != null) {
                g2.setColor(bg);
                g2.fill(shape);
            }
            if (border != null) {
                g2.setColor(border);
                g2.setStroke(new java.awt.BasicStroke(1f));
                g2.draw(shape);
            }
            if (isFocusOwner() && isFocusPainted()) {
                g2.setColor(Ui.withAlpha(p.accent(), 160));
                g2.draw(new RoundRectangle2D.Float(1.5f, 1.5f, w - 3f, h - 3f, 7, 7));
            }

            Rectangle view = new Rectangle(0, 0, w, h);
            Rectangle iconR = new Rectangle();
            Rectangle textR = new Rectangle();
            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            Icon icon = tinted != null ? tinted.apply(fg) : getIcon();
            String text = SwingUtilities.layoutCompoundLabel(this, fm, getText(), icon,
                SwingConstants.CENTER, SwingConstants.CENTER, SwingConstants.CENTER, SwingConstants.TRAILING,
                view, iconR, textR, getIconTextGap());
            if (icon != null) {
                icon.paintIcon(this, g2, iconR.x, iconR.y);
            }
            if (text != null && !text.isEmpty()) {
                g2.setColor(fg);
                g2.drawString(text, textR.x, textR.y + fm.getAscent());
            }
        } finally {
            g2.dispose();
        }
    }
}
