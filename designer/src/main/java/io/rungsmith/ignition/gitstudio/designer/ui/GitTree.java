package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.Icon;
import javax.swing.JTree;
import javax.swing.plaf.basic.BasicTreeUI;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BasicStroke;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;

/** Flat, full-row-selection tree with palette-painted chevrons (no global L&amp;F dependency). */
public class GitTree extends JTree {

    public GitTree(TreeModel model) {
        super(model);
        setUI(new GitTreeUI());
        setRootVisible(false);
        setShowsRootHandles(true);
        setRowHeight(26);
        setOpaque(true);
        setToggleClickCount(2);
        getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
    }

    public void expandAllRows() {
        for (int i = 0; i < getRowCount(); i++) {
            expandRow(i);
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        setUI(new GitTreeUI());
    }

    private static final class ChevronIcon implements Icon {
        private final boolean expanded;

        ChevronIcon(boolean expanded) {
            this.expanded = expanded;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(GitThemePalette.current().textMuted());
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.draw(Ui.chevron(x + 5f, y + 5f, 6f, expanded));
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 12;
        }

        @Override
        public int getIconHeight() {
            return 12;
        }
    }

    static final class GitTreeUI extends BasicTreeUI {
        @Override
        protected void installDefaults() {
            super.installDefaults();
            setExpandedIcon(new ChevronIcon(true));
            setCollapsedIcon(new ChevronIcon(false));
            setLeftChildIndent(8);
            setRightChildIndent(10);
        }

        @Override
        protected void paintHorizontalLine(Graphics g, javax.swing.JComponent c, int y, int left, int right) {
            // no connector lines
        }

        @Override
        protected void paintVerticalLine(Graphics g, javax.swing.JComponent c, int x, int top, int bottom) {
            // no connector lines
        }

        @Override
        protected void paintRow(Graphics g, Rectangle clipBounds, Insets insets, Rectangle bounds, TreePath path,
                                int row, boolean isExpanded, boolean hasBeenExpanded, boolean isLeaf) {
            GitThemePalette p = GitThemePalette.current();
            if (tree.isRowSelected(row)) {
                g.setColor(p.selectionBg());
                g.fillRect(0, bounds.y, tree.getWidth(), bounds.height);
            }
            // paint the renderer across the whole row so ellipsizing uses the real width
            Rectangle wide = new Rectangle(bounds.x, bounds.y, Math.max(bounds.width, tree.getWidth() - bounds.x), bounds.height);
            super.paintRow(g, clipBounds, insets, wide, path, row, isExpanded, hasBeenExpanded, isLeaf);
        }
    }
}
