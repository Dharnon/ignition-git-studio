package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;

/**
 * Two-slot header row layout that can never overlap: the {@code "start"} component is left aligned and the
 * {@code "end"} component right aligned on ONE row when both fit; when the container is too narrow the end component
 * wraps onto its own thin second row (right aligned) instead of colliding with the start component.
 *
 * <pre>
 *   parent.add(titleRow, "start");
 *   parent.add(actionButton, "end");
 * </pre>
 */
public final class WrapRowLayout implements LayoutManager {
    private final int hgap;
    private final int vgap;
    private Component start;
    private Component end;
    private boolean lastStacked;

    public WrapRowLayout(int hgap, int vgap) {
        this.hgap = hgap;
        this.vgap = vgap;
    }

    @Override
    public void addLayoutComponent(String name, Component comp) {
        if ("end".equals(name)) {
            end = comp;
        } else {
            start = comp;
        }
    }

    @Override
    public void removeLayoutComponent(Component comp) {
        if (comp == start) {
            start = null;
        }
        if (comp == end) {
            end = null;
        }
    }

    private static Dimension size(Component c) {
        return c == null || !c.isVisible() ? new Dimension(0, 0) : c.getPreferredSize();
    }

    private int singleRowWidth() {
        Dimension s = size(start);
        Dimension e = size(end);
        return s.width + (s.width > 0 && e.width > 0 ? hgap : 0) + e.width;
    }

    private boolean needsStack(Container parent) {
        Insets in = parent.getInsets();
        int avail = parent.getWidth() - in.left - in.right;
        return avail > 0 && start != null && end != null && start.isVisible() && end.isVisible()
            && avail < singleRowWidth();
    }

    @Override
    public Dimension preferredLayoutSize(Container parent) {
        Insets in = parent.getInsets();
        Dimension s = size(start);
        Dimension e = size(end);
        boolean stacked = needsStack(parent);
        int w;
        int h;
        if (stacked) {
            w = Math.max(s.width, e.width);
            h = s.height + vgap + e.height;
        } else {
            w = singleRowWidth();
            h = Math.max(s.height, e.height);
        }
        return new Dimension(w + in.left + in.right, h + in.top + in.bottom);
    }

    @Override
    public Dimension minimumLayoutSize(Container parent) {
        Insets in = parent.getInsets();
        Dimension s = size(start);
        Dimension e = size(end);
        return new Dimension(Math.max(s.width, e.width) + in.left + in.right, Math.max(s.height, e.height) + in.top + in.bottom);
    }

    @Override
    public void layoutContainer(Container parent) {
        Insets in = parent.getInsets();
        int x = in.left;
        int y = in.top;
        int avail = parent.getWidth() - in.left - in.right;
        Dimension s = size(start);
        Dimension e = size(end);
        boolean stacked = needsStack(parent);
        if (stacked != lastStacked) {
            lastStacked = stacked;
            // the container's preferred height changed: let the enclosing layout re-measure
            SwingUtilities.invokeLater(parent::revalidate);
        }
        if (stacked) {
            if (start != null && start.isVisible()) {
                start.setBounds(x, y, Math.min(avail, s.width), s.height);
            }
            if (end != null && end.isVisible()) {
                end.setBounds(x + Math.max(0, avail - e.width), y + s.height + vgap, Math.min(avail, e.width), e.height);
            }
            return;
        }
        int rowH = Math.max(s.height, e.height);
        if (start != null && start.isVisible()) {
            int sw = Math.min(s.width, Math.max(0, avail - (e.width > 0 ? e.width + hgap : 0)));
            start.setBounds(x, y + (rowH - s.height) / 2, Math.max(sw, 0), s.height);
        }
        if (end != null && end.isVisible()) {
            end.setBounds(x + Math.max(0, avail - e.width), y + (rowH - e.height) / 2, e.width, e.height);
        }
    }
}
