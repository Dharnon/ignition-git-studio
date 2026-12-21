package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ResourceGroup;

import javax.swing.JComponent;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeCellRenderer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Builds and renders the Ignition-resource grouped file trees (Changes panel + commit inspector). */
public final class FileTree {
    private FileTree() {
    }

    /** Tree node payload for a resource group restricted to the files of one list. */
    public record GroupNode(ResourceGroup group, List<FileChange> files) {}

    /**
     * @param staged  null = every file, TRUE = staged only, FALSE = unstaged only
     * @param grouped group files by Ignition resource when group data is available
     */
    public static DefaultTreeModel model(List<ResourceGroup> groups, List<FileChange> files, Boolean staged, boolean grouped) {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
        if (grouped && groups != null && !groups.isEmpty()) {
            for (ResourceGroup g : groups) {
                List<FileChange> kept = filter(g.files(), staged);
                if (kept.isEmpty()) {
                    continue;
                }
                DefaultMutableTreeNode node = new DefaultMutableTreeNode(new GroupNode(g, kept));
                for (FileChange f : kept) {
                    node.add(new DefaultMutableTreeNode(f));
                }
                root.add(node);
            }
        } else {
            List<FileChange> source = files;
            if ((source == null || source.isEmpty()) && groups != null) {
                source = new ArrayList<>();
                for (ResourceGroup g : groups) {
                    if (g.files() != null) {
                        source.addAll(g.files());
                    }
                }
            }
            List<FileChange> kept = new ArrayList<>(filter(source, staged));
            kept.sort(Comparator.comparing(FileChange::path, String.CASE_INSENSITIVE_ORDER));
            for (FileChange f : kept) {
                root.add(new DefaultMutableTreeNode(f));
            }
        }
        return new DefaultTreeModel(root);
    }

    private static List<FileChange> filter(List<FileChange> files, Boolean staged) {
        if (files == null) {
            return List.of();
        }
        if (staged == null) {
            return files;
        }
        List<FileChange> out = new ArrayList<>();
        for (FileChange f : files) {
            if (f.staged() == staged) {
                out.add(f);
            }
        }
        return out;
    }

    public static int countFiles(JTree tree) {
        int n = 0;
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        for (int i = 0; i < root.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) root.getChildAt(i);
            if (child.getUserObject() instanceof FileChange) {
                n++;
            } else {
                n += child.getChildCount();
            }
        }
        return n;
    }

    /** All FileChange entries covered by the current selection (group nodes expand to their files). */
    public static List<FileChange> selectedFiles(JTree tree) {
        List<FileChange> out = new ArrayList<>();
        javax.swing.tree.TreePath[] paths = tree.getSelectionPaths();
        if (paths == null) {
            return out;
        }
        for (javax.swing.tree.TreePath path : paths) {
            Object obj = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
            if (obj instanceof FileChange f) {
                if (!out.contains(f)) out.add(f);
            } else if (obj instanceof GroupNode g) {
                for (FileChange f : g.files()) {
                    if (!out.contains(f)) out.add(f);
                }
            }
        }
        return out;
    }

    public static FileChange firstFile(JTree tree) {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        java.util.Enumeration<?> e = root.depthFirstEnumeration();
        List<FileChange> all = new ArrayList<>();
        while (e.hasMoreElements()) {
            Object o = ((DefaultMutableTreeNode) e.nextElement()).getUserObject();
            if (o instanceof FileChange f) {
                all.add(f);
            }
        }
        // depthFirst is post-order: children before parents; re-sort by traversal of root children for stability
        for (int i = 0; i < root.getChildCount(); i++) {
            DefaultMutableTreeNode n = (DefaultMutableTreeNode) root.getChildAt(i);
            if (n.getUserObject() instanceof FileChange f) {
                return f;
            }
            if (n.getChildCount() > 0 && ((DefaultMutableTreeNode) n.getChildAt(0)).getUserObject() instanceof FileChange f) {
                return f;
            }
        }
        return all.isEmpty() ? null : all.get(0);
    }

    public static boolean selectFile(JTree tree, String path) {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        java.util.Enumeration<?> e = root.preorderEnumeration();
        while (e.hasMoreElements()) {
            DefaultMutableTreeNode n = (DefaultMutableTreeNode) e.nextElement();
            if (n.getUserObject() instanceof FileChange f && f.path().equals(path)) {
                javax.swing.tree.TreePath tp = new javax.swing.tree.TreePath(n.getPath());
                tree.setSelectionPath(tp);
                java.awt.Rectangle b = tree.getPathBounds(tp);
                if (b != null) {
                    // vertical-only scroll: never shift the tree horizontally
                    Ui.scrollToVisible(tree, new java.awt.Rectangle(0, b.y, 1, b.height));
                }
                return true;
            }
        }
        return false;
    }

    public static Color categoryColor(GitThemePalette p, String category) {
        int h = category == null ? 0 : Math.abs(category.hashCode());
        return p.laneColor(h % 8);
    }

    // ------------------------------------------------------------------ renderer

    public static final class Renderer extends JComponent implements TreeCellRenderer {
        private Object node;
        private boolean selected;
        private boolean showDirectory = true;

        public Renderer() {
            setOpaque(false);
        }

        public Renderer showDirectory(boolean show) {
            this.showDirectory = show;
            return this;
        }

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean sel, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            this.node = value instanceof DefaultMutableTreeNode n ? n.getUserObject() : value;
            this.selected = sel;
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            // rows are painted across the full tree width; keep the preferred width small so no horizontal scroll appears
            return new Dimension(160, 26);
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                int h = getHeight();
                Font base = GitThemePalette.uiFont(Font.PLAIN, 12f);
                Font bold = base.deriveFont(Font.BOLD);
                Font small = GitThemePalette.uiFont(Font.BOLD, 10.5f);
                Color fg = selected ? p.selectionFg() : p.text();
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.7f) : p.textMuted();
                int x = 4;
                if (node instanceof FileChange fc) {
                    x = paintStatusBadge(g2, p, fc.status(), x, h);
                    g2.setFont(base);
                    FontMetrics fm = g2.getFontMetrics();
                    int ty = (h - fm.getHeight()) / 2 + fm.getAscent();
                    String name = Fmt.fileName(fc.path());
                    g2.setColor(fc.metadataOnly() ? muted : fg);
                    g2.drawString(name, x, ty);
                    x += fm.stringWidth(name) + 8;
                    String dir = Fmt.parentPath(fc.path());
                    if (showDirectory && !dir.isEmpty()) {
                        g2.setColor(muted);
                        g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
                        String shown = ellipsize(g2.getFontMetrics(), dir, Math.max(40, getWidth() - x - 120));
                        g2.drawString(shown, x, ty);
                        x += g2.getFontMetrics().stringWidth(shown) + 8;
                    }
                    if (fc.metadataOnly()) {
                        x += Ui.drawPill(g2, x, (h - 16) / 2, 16, "metadata", null,
                            new GitThemePalette.PillColors(p.surfaceElevated(), p.border(), p.textMuted()), small) + 6;
                    }
                    if (fc.sensitive()) {
                        x += Ui.drawPill(g2, x, (h - 16) / 2, 16, "sensitive", GitIcons.lock(10, p.danger()),
                            new GitThemePalette.PillColors(p.dangerBg(), p.dangerBorder(), p.danger()), small) + 6;
                    }
                } else if (node instanceof GroupNode gn) {
                    ResourceGroup grp = gn.group();
                    Color cat = categoryColor(p, grp.category());
                    String category = grp.category() == null ? "Resource" : grp.category();
                    x += Ui.drawPill(g2, x, (h - 16) / 2, 16, category, null,
                        new GitThemePalette.PillColors(Ui.blend(cat, p.surface(), 0.16f), cat, cat), small) + 8;
                    g2.setFont(bold);
                    FontMetrics fm = g2.getFontMetrics();
                    int ty = (h - fm.getHeight()) / 2 + fm.getAscent();
                    g2.setColor(fg);
                    String name = grp.displayName() == null ? grp.key() : grp.displayName();
                    g2.drawString(name, x, ty);
                    x += fm.stringWidth(name) + 8;
                    g2.setFont(base);
                    g2.setColor(muted);
                    String count = "(" + gn.files().size() + ")";
                    g2.drawString(count, x, ty);
                    x += g2.getFontMetrics().stringWidth(count) + 8;
                    if (grp.hasSensitive()) {
                        GitIcons.warning(13, p.warning()).paintIcon(null, g2, x, (h - 13) / 2);
                    }
                } else {
                    g2.setFont(base);
                    FontMetrics fm = g2.getFontMetrics();
                    g2.setColor(fg);
                    g2.drawString(String.valueOf(node), x, (h - fm.getHeight()) / 2 + fm.getAscent());
                }
            } finally {
                g2.dispose();
            }
        }

        private int paintStatusBadge(Graphics2D g2, GitThemePalette p, String status, int x, int h) {
            Color c = p.statusColor(status);
            int size = 16;
            int y = (h - size) / 2;
            RoundRectangle2D shape = new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, size - 1f, size - 1f, 5, 5);
            g2.setColor(Ui.blend(c, p.surface(), 0.20f));
            g2.fill(shape);
            g2.setColor(c);
            g2.setStroke(new BasicStroke(1f));
            g2.draw(shape);
            g2.setFont(GitThemePalette.monoFont(Font.BOLD, 10.5f));
            FontMetrics fm = g2.getFontMetrics();
            String letter = Fmt.statusLetter(status);
            g2.drawString(letter, x + (size - fm.stringWidth(letter)) / 2, y + (size - fm.getHeight()) / 2 + fm.getAscent());
            return x + size + 7;
        }

        static String ellipsize(FontMetrics fm, String text, int maxWidth) {
            if (fm.stringWidth(text) <= maxWidth) {
                return text;
            }
            String ell = "\u2026";
            int start = 1;
            while (start < text.length() - 1 && fm.stringWidth(ell + text.substring(start)) > maxWidth) {
                start++;
            }
            return ell + text.substring(start);
        }
    }
}
