package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollBar;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicComboBoxUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import javax.swing.plaf.basic.BasicTabbedPaneUI;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.geom.RoundRectangle2D;

/**
 * Minimal L&amp;F-neutral Swing UI delegates (scroll bars, combos, tabs, split panes, table headers)
 * painted straight from {@link GitThemePalette}. They are installed per component, never globally.
 */
final class GitUis {
    private GitUis() {
    }

    // ------------------------------------------------------------------ scroll bars

    static final class GitScrollBarUI extends BasicScrollBarUI {
        @Override
        protected JButton createDecreaseButton(int orientation) {
            return zeroButton();
        }

        @Override
        protected JButton createIncreaseButton(int orientation) {
            return zeroButton();
        }

        private static JButton zeroButton() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            b.setMinimumSize(new Dimension(0, 0));
            b.setMaximumSize(new Dimension(0, 0));
            b.setFocusable(false);
            return b;
        }

        @Override
        public Dimension getPreferredSize(JComponent c) {
            return new Dimension(7, 7);
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle bounds) {
            Color trackBg = c.getBackground() != null ? c.getBackground() : GitThemePalette.current().surface();
            g.setColor(trackBg);
            g.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.isEmpty() || !scrollbar.isEnabled()) {
                return;
            }
            GitThemePalette p = GitThemePalette.current();
            Color trackBg = c.getBackground() != null ? c.getBackground() : p.surface();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                Color base = Ui.blend(p.textMuted(), trackBg, isThumbRollover() || isDragging ? 0.50f : 0.24f);
                g2.setColor(base);
                boolean vertical = scrollbar.getOrientation() == JScrollBar.VERTICAL;
                int inset = 1;
                RoundRectangle2D shape = vertical
                    ? new RoundRectangle2D.Float(r.x + inset, r.y + 1, r.width - inset * 2, r.height - 2, 6, 6)
                    : new RoundRectangle2D.Float(r.x + 1, r.y + inset, r.width - 2, r.height - inset * 2, 6, 6);
                g2.fill(shape);
            } finally {
                g2.dispose();
            }
        }
    }

    // ------------------------------------------------------------------ combo box

    static final class GitComboBoxUI extends BasicComboBoxUI {
        @Override
        protected JButton createArrowButton() {
            JButton b = new JButton() {
                @Override
                protected void paintComponent(Graphics g) {
                    GitThemePalette p = GitThemePalette.current();
                    Graphics2D g2 = (Graphics2D) g.create();
                    try {
                        Ui.aa(g2);
                        g2.setColor(p.textMuted());
                        g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        g2.draw(Ui.chevron(getWidth() / 2f, getHeight() / 2f, 7f, true));
                    } finally {
                        g2.dispose();
                    }
                }
            };
            b.setContentAreaFilled(false);
            b.setBorderPainted(false);
            b.setFocusPainted(false);
            b.setOpaque(false);
            b.setPreferredSize(new Dimension(22, 22));
            return b;
        }

        @Override
        public void paintCurrentValueBackground(Graphics g, Rectangle bounds, boolean hasFocus) {
            g.setColor(comboBox.isEnabled() ? comboBox.getBackground() : GitThemePalette.current().surfaceElevated());
            g.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
        }

        @Override
        protected Insets getInsets() {
            return new Insets(1, 1, 1, 1);
        }

        @Override
        public Dimension getMinimumSize(JComponent c) {
            Dimension d = super.getMinimumSize(c);
            return new Dimension(d.width, Math.max(d.height, 26));
        }

        @Override
        public Dimension getPreferredSize(JComponent c) {
            Dimension d = super.getPreferredSize(c);
            return new Dimension(d.width + 6, Math.max(d.height, 26));
        }
    }

    static class ComboRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            GitThemePalette p = GitThemePalette.current();
            JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            l.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
            l.setBorder(new EmptyBorder(3, 8, 3, 8));
            if (index >= 0) {
                l.setBackground(isSelected ? p.selectionBg() : p.surface());
                l.setForeground(isSelected ? p.selectionFg() : p.text());
            } else {
                l.setOpaque(false);
                l.setForeground(p.text());
            }
            return l;
        }
    }

    // ------------------------------------------------------------------ tabs

    static final class GitTabbedPaneUI extends BasicTabbedPaneUI {
        @Override
        protected void installDefaults() {
            super.installDefaults();
            tabInsets = new Insets(8, 16, 8, 16);
            selectedTabPadInsets = new Insets(0, 0, 0, 0);
            tabAreaInsets = new Insets(0, 4, 0, 4);
            contentBorderInsets = new Insets(1, 0, 0, 0);
        }

        @Override
        protected void paintTabBackground(Graphics g, int tabPlacement, int tabIndex, int x, int y, int w, int h,
                                          boolean isSelected) {
            GitThemePalette p = GitThemePalette.current();
            g.setColor(isSelected ? p.surface() : p.bg());
            g.fillRect(x, y, w, h);
        }

        @Override
        protected void paintTabBorder(Graphics g, int tabPlacement, int tabIndex, int x, int y, int w, int h,
                                      boolean isSelected) {
            if (isSelected) {
                GitThemePalette p = GitThemePalette.current();
                g.setColor(p.accent());
                g.fillRect(x, y + h - 2, w, 2);
            }
        }

        @Override
        protected void paintContentBorder(Graphics g, int tabPlacement, int selectedIndex) {
            GitThemePalette p = GitThemePalette.current();
            int y = calculateTabAreaHeight(tabPlacement, runCount, maxTabHeight);
            g.setColor(p.border());
            g.fillRect(0, Math.max(0, y - 1), tabPane.getWidth(), 1);
        }

        @Override
        protected void paintFocusIndicator(Graphics g, int tabPlacement, Rectangle[] rects, int tabIndex,
                                           Rectangle iconRect, Rectangle textRect, boolean isSelected) {
            // no focus rectangle
        }

        @Override
        protected void paintText(Graphics g, int tabPlacement, Font font, FontMetrics metrics, int tabIndex,
                                 String title, Rectangle textRect, boolean isSelected) {
            GitThemePalette p = GitThemePalette.current();
            g.setFont(isSelected ? font.deriveFont(Font.BOLD) : font);
            g.setColor(isSelected ? p.text() : p.textMuted());
            g.drawString(title, textRect.x, textRect.y + metrics.getAscent());
        }

        @Override
        protected void paintTabArea(Graphics g, int tabPlacement, int selectedIndex) {
            GitThemePalette p = GitThemePalette.current();
            g.setColor(p.bg());
            g.fillRect(0, 0, tabPane.getWidth(), calculateTabAreaHeight(tabPlacement, runCount, maxTabHeight));
            super.paintTabArea(g, tabPlacement, selectedIndex);
        }

        @Override
        protected int calculateTabHeight(int tabPlacement, int tabIndex, int fontHeight) {
            return fontHeight + 18;
        }

        @Override
        protected int calculateTabWidth(int tabPlacement, int tabIndex, FontMetrics metrics) {
            return super.calculateTabWidth(tabPlacement, tabIndex, metrics) + 6;
        }
    }

    // ------------------------------------------------------------------ split pane

    static final class GitSplitPaneUI extends BasicSplitPaneUI {
        @Override
        public BasicSplitPaneDivider createDefaultDivider() {
            return new BasicSplitPaneDivider(this) {
                @Override
                public void paint(Graphics g) {
                    GitThemePalette p = GitThemePalette.current();
                    g.setColor(p.bg());
                    g.fillRect(0, 0, getWidth(), getHeight());
                    g.setColor(p.border());
                    if (splitPane.getOrientation() == JSplitPane.HORIZONTAL_SPLIT) {
                        g.fillRect(getWidth() / 2, 0, 1, getHeight());
                    } else {
                        g.fillRect(0, getHeight() / 2, getWidth(), 1);
                    }
                }
            };
        }
    }

    // ------------------------------------------------------------------ table header

    static final class HeaderRenderer extends DefaultTableCellRenderer {
        HeaderRenderer() {
            setHorizontalAlignment(SwingConstants.LEFT);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            GitThemePalette p = GitThemePalette.current();
            setBackground(p.surfaceElevated());
            setForeground(p.textMuted());
            setFont(GitThemePalette.uiFont(Font.BOLD, 11f));
            setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createMatteBorder(0, 0, 1, 0, p.border()),
                new EmptyBorder(0, 8, 0, 8)));
            setOpaque(true);
            return this;
        }
    }
}
