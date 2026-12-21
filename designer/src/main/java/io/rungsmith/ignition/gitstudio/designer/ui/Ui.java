package io.rungsmith.ignition.gitstudio.designer.ui;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import javax.swing.plaf.basic.BasicComboPopup;
import javax.swing.table.JTableHeader;
import javax.swing.text.JTextComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Function;

/**
 * Palette-driven styling helpers. Everything here is local to the components it touches: the global
 * Swing LookAndFeel is never installed or switched.
 */
public final class Ui {

    public enum Surface { BG, SURFACE, ELEVATED, NONE }

    public enum Tone { TEXT, MUTED, ACCENT, SUCCESS, WARNING, DANGER }

    public enum Size { SMALL, NORMAL, LARGE, TITLE }

    private static final String SURFACE_KEY = "git.surface";
    private static final String TONE_KEY = "git.tone";
    private static final String SIZE_KEY = "git.size";
    private static final String BOLD_KEY = "git.bold";
    private static final String MONO_KEY = "git.mono";
    private static final String BORDERLESS_KEY = "git.borderless";
    private static final String FLAT_TEXT_KEY = "git.flatText";
    private static final String TRANSPARENT_KEY = "git.transparent";

    private Ui() {
    }

    // ------------------------------------------------------------------ colour & painting utils

    public static Color blend(Color top, Color bottom, float topWeight) {
        float w = Math.max(0f, Math.min(1f, topWeight));
        int r = Math.round(top.getRed() * w + bottom.getRed() * (1 - w));
        int g = Math.round(top.getGreen() * w + bottom.getGreen() * (1 - w));
        int b = Math.round(top.getBlue() * w + bottom.getBlue() * (1 - w));
        return new Color(r, g, b);
    }

    public static Color withAlpha(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, alpha)));
    }

    public static double luminance(Color c) {
        return 0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue();
    }

    public static void aa(Graphics2D g2) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    }

    public static int pillWidth(FontMetrics fm, String text, Icon icon) {
        int w = 10 + fm.stringWidth(text == null ? "" : text) + 10;
        if (icon != null) {
            w += icon.getIconWidth() + 4 - 2;
        }
        return w;
    }

    /** Paints a pill with its top-left at (x,y); returns the painted width. */
    public static int drawPill(Graphics2D g2, int x, int y, int height, String text, Icon icon,
                               GitThemePalette.PillColors colors, Font font) {
        g2.setFont(font);
        FontMetrics fm = g2.getFontMetrics();
        int w = pillWidth(fm, text, icon);
        RoundRectangle2D shape = new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, height - 1f, height, height);
        g2.setColor(colors.background());
        g2.fill(shape);
        g2.setColor(colors.border());
        g2.setStroke(new BasicStroke(1f));
        g2.draw(shape);
        int cx = x + 10;
        if (icon != null) {
            cx -= 2;
            icon.paintIcon(null, g2, cx, y + (height - icon.getIconHeight()) / 2);
            cx += icon.getIconWidth() + 4;
        }
        g2.setColor(colors.foreground());
        int ty = y + (height - fm.getHeight()) / 2 + fm.getAscent();
        g2.drawString(text == null ? "" : text, cx, ty);
        return w;
    }

    public static Path2D chevron(float cx, float cy, float size, boolean down) {
        Path2D path = new Path2D.Float();
        float h = size / 2f;
        if (down) {
            path.moveTo(cx - h, cy - h / 2);
            path.lineTo(cx, cy + h / 2);
            path.lineTo(cx + h, cy - h / 2);
        } else {
            path.moveTo(cx - h / 2, cy - h);
            path.lineTo(cx + h / 2, cy);
            path.lineTo(cx - h / 2, cy + h);
        }
        return path;
    }

    // ------------------------------------------------------------------ factories

    public static GitButton button(String text, Function<Color, Icon> icon, GitButton.Variant variant, ActionListener l) {
        GitButton b = new GitButton(text, null, variant);
        if (icon != null) {
            b.tinted(icon);
        }
        if (l != null) {
            b.addActionListener(l);
        }
        return b;
    }

    public static GitButton button(String text, GitButton.Variant variant, ActionListener l) {
        return button(text, null, variant, l);
    }

    public static JLabel label(String text) {
        return label(text, Tone.TEXT);
    }

    public static JLabel label(String text, Tone tone) {
        JLabel l = new JLabel(text);
        l.putClientProperty(TONE_KEY, tone);
        l.setOpaque(false);
        return l;
    }

    public static JLabel muted(String text) {
        return label(text, Tone.MUTED);
    }

    public static JLabel title(String text) {
        JLabel l = label(text, Tone.TEXT);
        l.putClientProperty(SIZE_KEY, Size.TITLE);
        l.putClientProperty(BOLD_KEY, Boolean.TRUE);
        return l;
    }

    public static JLabel heading(String text) {
        JLabel l = label(text, Tone.TEXT);
        l.putClientProperty(BOLD_KEY, Boolean.TRUE);
        return l;
    }

    public static <T extends JComponent> T surface(T c, Surface s) {
        c.putClientProperty(SURFACE_KEY, s);
        return c;
    }

    public static <T extends JLabel> T tone(T c, Tone t) {
        c.putClientProperty(TONE_KEY, t);
        return c;
    }

    public static <T extends JComponent> T size(T c, Size s) {
        c.putClientProperty(SIZE_KEY, s);
        return c;
    }

    public static <T extends JComponent> T bold(T c) {
        c.putClientProperty(BOLD_KEY, Boolean.TRUE);
        return c;
    }

    public static <T extends JComponent> T mono(T c) {
        c.putClientProperty(MONO_KEY, Boolean.TRUE);
        return c;
    }

    /** Scroll pane / text area without an outer line border. */
    public static <T extends JComponent> T borderless(T c) {
        c.putClientProperty(BORDERLESS_KEY, Boolean.TRUE);
        return c;
    }

    public static JPanel panel(java.awt.LayoutManager layout, Surface s) {
        JPanel p = new JPanel(layout);
        p.putClientProperty(SURFACE_KEY, s);
        return p;
    }

    public static Border pad(int top, int left, int bottom, int right) {
        return BorderFactory.createEmptyBorder(top, left, bottom, right);
    }

    public static Border fieldBorder(GitThemePalette p) {
        return BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(p.border(), 1),
            BorderFactory.createEmptyBorder(4, 8, 4, 8));
    }

    public static Border bottomLine(Color c) {
        return BorderFactory.createMatteBorder(0, 0, 1, 0, c);
    }

    public static Border topLine(Color c) {
        return BorderFactory.createMatteBorder(1, 0, 0, 0, c);
    }

    /** Table whose columns are added explicitly (no auto-generated duplicates). */
    public static JTable table(javax.swing.table.TableModel model) {
        JTable t = new JTable();
        t.setAutoCreateColumnsFromModel(false);
        t.setModel(model);
        return t;
    }

    public static JScrollPane scroll(Component view) {
        JScrollPane sp = new JScrollPane(view);
        if (view instanceof JTable table && table.getTableHeader() != null) {
            sp.setColumnHeaderView(table.getTableHeader());
        }
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.getHorizontalScrollBar().setUnitIncrement(16);
        return sp;
    }

    /**
     * Scrolls {@code rect} (in {@code c} coordinates) into view, but only when the enclosing viewport has real
     * dimensions &mdash; scrolling inside a not-yet-laid-out viewport would park the view at a bogus offset.
     */
    public static void scrollToVisible(JComponent c, java.awt.Rectangle rect) {
        java.awt.Container parent = c.getParent();
        if (parent instanceof JViewport vp && (vp.getHeight() <= 0 || vp.getWidth() <= 0)) {
            return;
        }
        c.scrollRectToVisible(rect);
    }

    public static Icon checkIcon() {
        return new Icon() {
            @Override
            public void paintIcon(Component c, java.awt.Graphics g, int x, int y) {
                GitThemePalette p = GitThemePalette.current();
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    aa(g2);
                    boolean selected = c instanceof AbstractButton b && b.isSelected();
                    boolean enabled = c == null || c.isEnabled();
                    RoundRectangle2D box = new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, 14f, 14f, 4f, 4f);
                    if (selected) {
                        g2.setColor(enabled ? p.accent() : p.textMuted());
                        g2.fill(box);
                        g2.setColor(p.dark() ? p.bg() : Color.WHITE);
                        g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        Path2D tick = new Path2D.Float();
                        tick.moveTo(x + 3.6f, y + 7.8f);
                        tick.lineTo(x + 6.2f, y + 10.4f);
                        tick.lineTo(x + 11.2f, y + 4.8f);
                        g2.draw(tick);
                    } else {
                        g2.setColor(p.surface());
                        g2.fill(box);
                        g2.setColor(enabled ? p.border().darker() : p.border());
                        g2.setStroke(new BasicStroke(1.2f));
                        g2.draw(box);
                    }
                } finally {
                    g2.dispose();
                }
            }

            @Override
            public int getIconWidth() {
                return 16;
            }

            @Override
            public int getIconHeight() {
                return 16;
            }
        };
    }

    public static JCheckBox checkBox(String text, boolean selected) {
        JCheckBox box = new JCheckBox(text, selected);
        box.setOpaque(false);
        box.setFocusPainted(false);
        box.setIcon(checkIcon());
        box.setSelectedIcon(checkIcon());
        box.setIconTextGap(7);
        return box;
    }

    // ------------------------------------------------------------------ threading

    public static void onEdt(Runnable r) {
        if (EventQueue.isDispatchThread()) {
            r.run();
            return;
        }
        try {
            SwingUtilities.invokeAndWait(r);
        } catch (Exception ex) {
            SwingUtilities.invokeLater(r);
        }
    }

    // ------------------------------------------------------------------ deep theming

    /** Applies the current palette to {@code root} and all descendants (honouring {@link Themed} boundaries). */
    public static void applyDeep(Component root) {
        GitThemePalette p = GitThemePalette.current();
        walk(root, p, true);
        root.repaint();
    }

    /** Applies the current palette to the descendants of {@code root} only (used by Themed implementers). */
    public static void applyChildren(Container root) {
        GitThemePalette p = GitThemePalette.current();
        for (Component child : root.getComponents()) {
            walk(child, p, false);
        }
        root.repaint();
    }

    private static void walk(Component c, GitThemePalette p, boolean isRoot) {
        if (c instanceof Themed themed && !isRoot) {
            themed.applyTheme();
            return;
        }
        if (c instanceof RSyntaxTextArea) {
            return;
        }
        applyOne(c, p);
        if (c instanceof JTable || c instanceof JScrollBar || c instanceof JComboBox || c instanceof JTree
            || c instanceof JList || c instanceof JTextComponent || c instanceof Pill || c instanceof AbstractButton) {
            return;
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                walk(child, p, false);
            }
        }
    }

    private static Object prop(JComponent c, String key) {
        return c.getClientProperty(key);
    }

    private static Font font(GitThemePalette p, JComponent c, int defaultStyle, float defaultSize) {
        Object size = prop(c, SIZE_KEY);
        float s = defaultSize;
        if (size == Size.SMALL) s = 11f;
        else if (size == Size.LARGE) s = 13f;
        else if (size == Size.TITLE) s = 15f;
        int style = Boolean.TRUE.equals(prop(c, BOLD_KEY)) ? Font.BOLD : defaultStyle;
        if (Boolean.TRUE.equals(prop(c, MONO_KEY))) {
            return GitThemePalette.monoFont(style, s);
        }
        return GitThemePalette.uiFont(style, s);
    }

    private static Color toneColor(GitThemePalette p, Object tone) {
        if (tone == Tone.MUTED) return p.textMuted();
        if (tone == Tone.ACCENT) return p.accent();
        if (tone == Tone.SUCCESS) return p.success();
        if (tone == Tone.WARNING) return p.warning();
        if (tone == Tone.DANGER) return p.danger();
        return p.text();
    }

    private static Color surfaceColor(GitThemePalette p, Object surface, Color fallback) {
        if (surface == Surface.SURFACE) return p.surface();
        if (surface == Surface.ELEVATED) return p.surfaceElevated();
        if (surface == Surface.BG) return p.bg();
        return fallback;
    }

    static void applyOne(Component c, GitThemePalette p) {
        if (c instanceof GitButton b) {
            b.refreshTheme();
            return;
        }
        if (c instanceof Pill) {
            return;
        }
        if (!(c instanceof JComponent jc)) {
            return;
        }
        if (c instanceof JViewport vp) {
            Component view = vp.getView();
            boolean surfaced = view instanceof JTable || view instanceof JTree || view instanceof JList
                || view instanceof JTextComponent;
            vp.setBackground(surfaced ? p.surface() : p.bg());
            vp.setOpaque(true);
        } else if (c instanceof JScrollPane sp) {
            styleScrollPane(sp, p);
        } else if (c instanceof JSplitPane sp) {
            if (!(sp.getUI() instanceof GitUis.GitSplitPaneUI)) {
                sp.setUI(new GitUis.GitSplitPaneUI());
            }
            sp.setBorder(null);
            sp.setBackground(p.bg());
            sp.setDividerSize(5);
            sp.setContinuousLayout(true);
        } else if (c instanceof JTabbedPane tp) {
            if (!(tp.getUI() instanceof GitUis.GitTabbedPaneUI)) {
                tp.setUI(new GitUis.GitTabbedPaneUI());
            }
            tp.setBackground(p.bg());
            tp.setForeground(p.text());
            tp.setFont(GitThemePalette.uiFont(Font.PLAIN, 12.5f));
            tp.setOpaque(true);
        } else if (c instanceof JTable table) {
            styleTable(table, p);
        } else if (c instanceof JTree tree) {
            tree.setBackground(p.surface());
            tree.setForeground(p.text());
            tree.setOpaque(true);
        } else if (c instanceof JList<?> list) {
            list.setBackground(p.surface());
            list.setForeground(p.text());
            list.setSelectionBackground(p.selectionBg());
            list.setSelectionForeground(p.selectionFg());
            list.setOpaque(true);
        } else if (c instanceof JComboBox<?> combo) {
            styleCombo(combo, p);
        } else if (c instanceof JTextField field) {
            styleField(field, p);
        } else if (c instanceof JTextComponent text) {
            styleTextArea(text, p);
        } else if (c instanceof JCheckBox box) {
            box.setForeground(p.text());
            box.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
            box.setOpaque(false);
        } else if (c instanceof JLabel label) {
            Object tone = prop(label, TONE_KEY);
            label.setForeground(toneColor(p, tone));
            label.setFont(font(p, label, Font.PLAIN, 12f));
        } else if (c instanceof JPanel panel) {
            Object surface = prop(panel, SURFACE_KEY);
            if (surface == Surface.NONE) {
                panel.setOpaque(false);
            } else {
                panel.setOpaque(true);
                panel.setBackground(surfaceColor(p, surface, p.bg()));
            }
        }
        jc.repaint();
    }

    public static void styleScrollPane(JScrollPane sp, GitThemePalette p) {
        sp.setBackground(p.bg());
        sp.setOpaque(true);
        sp.setBorder(Boolean.TRUE.equals(sp.getClientProperty(BORDERLESS_KEY))
            ? BorderFactory.createEmptyBorder()
            : BorderFactory.createLineBorder(p.border(), 1));
        Color trackBg = sp.getViewport() != null
            && sp.getViewport().getView() != null
            && sp.getViewport().getView().isBackgroundSet()
            ? sp.getViewport().getView().getBackground()
            : p.bg();
        for (JScrollBar bar : new JScrollBar[] {sp.getVerticalScrollBar(), sp.getHorizontalScrollBar()}) {
            if (bar != null && !(bar.getUI() instanceof GitUis.GitScrollBarUI)) {
                bar.setUI(new GitUis.GitScrollBarUI());
            }
            if (bar != null) {
                bar.setOpaque(true);
                bar.setBackground(trackBg);
            }
        }
        if (sp.getColumnHeader() != null) {
            sp.getColumnHeader().setBackground(p.surfaceElevated());
        }
        if (sp.getRowHeader() != null) {
            sp.getRowHeader().setBackground(p.editorGutterBg());
        }
        sp.setCorner(JScrollPane.UPPER_RIGHT_CORNER, cornerFiller(p.surfaceElevated()));
        sp.setCorner(JScrollPane.LOWER_RIGHT_CORNER, cornerFiller(trackBg));
    }

    private static JComponent cornerFiller(Color c) {
        JPanel filler = new JPanel();
        filler.setBackground(c);
        return filler;
    }

    public static void styleTable(JTable table, GitThemePalette p) {
        table.setBackground(p.surface());
        table.setForeground(p.text());
        table.setGridColor(p.borderSubtle());
        table.setSelectionBackground(p.selectionBg());
        table.setSelectionForeground(p.selectionFg());
        table.setShowGrid(false);
        table.setShowHorizontalLines(false);
        table.setShowVerticalLines(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setFillsViewportHeight(true);
        table.setOpaque(true);
        table.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
        JTableHeader header = table.getTableHeader();
        if (header != null) {
            header.setBackground(p.surfaceElevated());
            header.setForeground(p.textMuted());
            header.setOpaque(true);
            header.setReorderingAllowed(false);
            header.setDefaultRenderer(new GitUis.HeaderRenderer());
            header.setPreferredSize(new Dimension(header.getPreferredSize().width, 26));
        }
    }

    public static void styleField(JTextField field, GitThemePalette p) {
        field.setBackground(p.surface());
        field.setForeground(p.text());
        field.setCaretColor(p.text());
        field.setSelectionColor(p.selectionBg());
        field.setSelectedTextColor(p.selectionFg());
        field.setDisabledTextColor(p.textMuted());
        field.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
        field.setBorder(Boolean.TRUE.equals(field.getClientProperty(BORDERLESS_KEY))
            ? BorderFactory.createEmptyBorder(4, 8, 4, 8)
            : fieldBorder(p));
        field.setOpaque(true);
    }

    public static void styleTextArea(JTextComponent text, GitThemePalette p) {
        text.setBackground(Boolean.TRUE.equals(text.getClientProperty(FLAT_TEXT_KEY)) ? p.bg() : p.surface());
        text.setForeground(p.text());
        text.setCaretColor(p.text());
        text.setSelectionColor(p.selectionBg());
        text.setSelectedTextColor(p.selectionFg());
        text.setDisabledTextColor(p.textMuted());
        if (!(text instanceof JPasswordField)) {
            text.setFont(font(p, text, Font.PLAIN, 12f));
        }
        text.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        text.setOpaque(!Boolean.TRUE.equals(text.getClientProperty(TRANSPARENT_KEY)));
    }

    /** Non-editable text blocks drawn straight on the parent surface. */
    public static <T extends JTextComponent> T transparent(T c) {
        c.putClientProperty(TRANSPARENT_KEY, Boolean.TRUE);
        c.setBorder(BorderFactory.createEmptyBorder());
        return c;
    }

    public static String ellipsizeEnd(FontMetrics fm, String text, int maxWidth) {
        if (text == null || fm.stringWidth(text) <= maxWidth) {
            return text == null ? "" : text;
        }
        String ell = "\u2026";
        int end = text.length();
        while (end > 1 && fm.stringWidth(text.substring(0, end) + ell) > maxWidth) {
            end--;
        }
        return text.substring(0, Math.max(0, end)) + ell;
    }

    public static void stylePopup(javax.swing.JPopupMenu popup) {
        GitThemePalette p = GitThemePalette.current();
        popup.setBackground(p.surface());
        popup.setBorder(BorderFactory.createLineBorder(p.border(), 1));
        popup.setOpaque(true);
        for (Component c : popup.getComponents()) {
            if (c instanceof javax.swing.JMenuItem item) {
                item.setBackground(p.surface());
                item.setForeground(item.isEnabled() ? p.text() : p.textMuted());
                item.setOpaque(true);
                item.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
                item.setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 16));
            } else if (c instanceof javax.swing.JSeparator sep) {
                sep.setForeground(p.border());
                sep.setBackground(p.surface());
            }
        }
    }

    public static <T extends JTextComponent> T flatText(T c) {
        c.putClientProperty(FLAT_TEXT_KEY, Boolean.TRUE);
        return c;
    }

    @SuppressWarnings("unchecked")
    public static void styleCombo(JComboBox<?> combo, GitThemePalette p) {
        if (!(combo.getUI() instanceof GitUis.GitComboBoxUI)) {
            combo.setUI(new GitUis.GitComboBoxUI());
        }
        combo.setBackground(p.surface());
        combo.setForeground(p.text());
        combo.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
        combo.setBorder(BorderFactory.createLineBorder(p.border(), 1));
        combo.setOpaque(true);
        if (!(combo.getRenderer() instanceof GitUis.ComboRenderer)
            && !Boolean.TRUE.equals(combo.getClientProperty("git.customRenderer"))) {
            ((JComboBox<Object>) combo).setRenderer(new GitUis.ComboRenderer());
        }
        try {
            Object child = combo.getAccessibleContext().getAccessibleChild(0);
            if (child instanceof BasicComboPopup popup) {
                popup.setBorder(BorderFactory.createLineBorder(p.border(), 1));
                JList<?> list = popup.getList();
                list.setBackground(p.surface());
                list.setForeground(p.text());
                list.setSelectionBackground(p.selectionBg());
                list.setSelectionForeground(p.selectionFg());
            }
        } catch (RuntimeException ignored) {
            // popup not created yet
        }
    }

    /** Marks a combo as owning a custom renderer so {@link #styleCombo} will not replace it. */
    public static <T extends JComboBox<?>> T customRenderer(T combo) {
        combo.putClientProperty("git.customRenderer", Boolean.TRUE);
        return combo;
    }

    public static String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Word-wrapping label (HTML-backed, content escaped). */
    public static JLabel wrapped(String text, int widthPx, Tone tone) {
        JLabel l = label("<html><div style='width:" + widthPx + "px'>" + escapeHtml(text).replace("\n", "<br>")
            + "</div></html>", tone);
        l.setVerticalAlignment(javax.swing.SwingConstants.TOP);
        return l;
    }

    public static Insets insets(int v, int h) {
        return new Insets(v, h, v, h);
    }
}
