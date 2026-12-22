package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticDiffResponse;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * "Semantic" tab of the diff viewer: Ignition-aware changes (Perspective components, props, bindings, tags / config
 * keys) grouped by component path (e.g. {@code root / CriticalKpi}, {@code view}) with colour coded rows:
 * ADDED green, MODIFIED amber ({@code old → new}), REMOVED red and BINDING violet.
 */
public final class SemanticDiffView extends JPanel implements Themed {

    private static final int ROW_H = 26;
    private static final int GROUP_H = 32;
    private static final int PAD_X = 14;

    private final JLabel headline = Ui.bold(Ui.label(""));
    private final JPanel summaryPills = Ui.panel(new FlowLayout(FlowLayout.LEFT, 6, 0), Ui.Surface.NONE);
    private final JPanel head = Ui.panel(new BorderLayout(0, 6), Ui.Surface.ELEVATED);
    private final Canvas canvas = new Canvas();
    private final JScrollPane scroll;

    private SemanticDiffResponse diff;
    private List<Item> items = List.of();

    private enum ItemType { GROUP, CHANGE }

    private record Item(ItemType type, String text, int count, SemanticChange change) {}

    public SemanticDiffView() {
        super(new BorderLayout());
        scroll = Ui.scroll(canvas);
        Ui.borderless(scroll);
        scroll.getVerticalScrollBar().setUnitIncrement(ROW_H);

        JPanel top = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
        top.add(headline, BorderLayout.NORTH);
        top.add(summaryPills, BorderLayout.CENTER);
        head.add(top, BorderLayout.CENTER);

        add(head, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        setName("semanticDiffView");
        canvas.setName("semanticDiffCanvas");
        applyTheme();
    }

    // ------------------------------------------------------------------ data

    public void setDiff(SemanticDiffResponse response) {
        this.diff = response;
        List<Item> built = new ArrayList<>();
        summaryPills.removeAll();
        if (response == null) {
            headline.setText("");
            items = List.of();
        } else {
            headline.setText(response.resourceType() == null || response.resourceType().isBlank()
                ? response.headline() : response.resourceType());
            headline.setToolTipText(response.headline());
            Map<String, List<SemanticChange>> groups = new LinkedHashMap<>();
            if (response.changes() != null) {
                for (SemanticChange c : response.changes()) {
                    groups.computeIfAbsent(c.target() == null || c.target().isBlank() ? "view" : c.target(),
                        k -> new ArrayList<>()).add(c);
                }
            }
            for (Map.Entry<String, List<SemanticChange>> e : groups.entrySet()) {
                built.add(new Item(ItemType.GROUP, e.getKey(), e.getValue().size(), null));
                for (SemanticChange c : e.getValue()) {
                    built.add(new Item(ItemType.CHANGE, e.getKey(), 0, c));
                }
            }
            addCount("ADDED", "added");
            addCount("MODIFIED", "modified");
            addCount("REMOVED", "removed");
            addCount("BINDING", "bindings");
            items = built;
        }
        canvas.revalidate();
        canvas.repaint();
        head.revalidate();
        scroll.getVerticalScrollBar().setValue(0);
        repaint();
    }

    private void addCount(String kind, String label) {
        int n = count(kind);
        if (n == 0) {
            return;
        }
        String text = n + " " + (n == 1 && "BINDING".equals(kind) ? "binding" : label);
        summaryPills.add(switch (kind) {
            case "ADDED" -> Pill.success(text, null);
            case "MODIFIED" -> Pill.warning(text, null);
            case "REMOVED" -> Pill.danger(text, null);
            default -> new Pill(text, null, () -> {
                GitThemePalette p = GitThemePalette.current();
                Color v = violet(p);
                return new GitThemePalette.PillColors(Ui.blend(v, p.surface(), 0.16f), v, v);
            });
        });
    }

    public SemanticDiffResponse getDiff() {
        return diff;
    }

    /** Number of change rows of {@code kind} (ADDED / MODIFIED / REMOVED / BINDING). */
    public int count(String kind) {
        int n = 0;
        if (diff != null && diff.changes() != null) {
            for (SemanticChange c : diff.changes()) {
                if (kind.equals(c.kind())) {
                    n++;
                }
            }
        }
        return n;
    }

    /** Component paths of the group headers in display order (test accessor). */
    public List<String> groupTargets() {
        List<String> out = new ArrayList<>();
        for (Item it : items) {
            if (it.type() == ItemType.GROUP) {
                out.add(it.text());
            }
        }
        return out;
    }

    public int changeRowCount() {
        int n = 0;
        for (Item it : items) {
            if (it.type() == ItemType.CHANGE) {
                n++;
            }
        }
        return n;
    }

    public String headlineText() {
        return headline.getText();
    }

    // ------------------------------------------------------------------ palette helpers

    static Color violet(GitThemePalette p) {
        return p.laneColor(2);
    }

    static Color kindColor(GitThemePalette p, String kind) {
        return switch (kind == null ? "" : kind) {
            case "ADDED" -> p.success();
            case "REMOVED" -> p.danger();
            case "BINDING" -> violet(p);
            default -> p.warning();
        };
    }

    static GitThemePalette.PillColors kindPill(GitThemePalette p, String kind) {
        Color c = kindColor(p, kind);
        return switch (kind == null ? "" : kind) {
            case "MODIFIED" -> new GitThemePalette.PillColors(p.warningBg(), p.warningBorder(), p.warning());
            case "REMOVED" -> new GitThemePalette.PillColors(p.dangerBg(), p.dangerBorder(), p.danger());
            default -> new GitThemePalette.PillColors(Ui.blend(c, p.surface(), 0.16f), c, c);
        };
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        head.setBorder(javax.swing.BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(8, PAD_X, 8, PAD_X)));
        Ui.applyChildren(this);
        headline.setFont(GitThemePalette.uiFont(Font.BOLD, 12.5f));
        canvas.repaint();
    }

    // ------------------------------------------------------------------ canvas

    private final class Canvas extends JComponent implements Scrollable {

        Canvas() {
            setOpaque(true);
            setToolTipText("");
        }

        private int contentHeight() {
            int h = 8;
            for (Item it : items) {
                h += it.type() == ItemType.GROUP ? GROUP_H : ROW_H;
            }
            return h + 8;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(320, contentHeight());
        }

        @Override
        public String getToolTipText(MouseEvent event) {
            int y = 8;
            for (Item it : items) {
                int h = it.type() == ItemType.GROUP ? GROUP_H : ROW_H;
                if (event.getY() >= y && event.getY() < y + h) {
                    if (it.change() != null) {
                        SemanticChange c = it.change();
                        return c.summary() != null ? c.summary() : c.property();
                    }
                    return it.text();
                }
                y += h;
            }
            return null;
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(p.surface());
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (diff == null) {
                    return;
                }
                if (!diff.supported() || items.isEmpty()) {
                    paintCentered(g2, p, diff.supported() ? "No semantic changes detected"
                        : (diff.headline() == null ? "Semantic diff is not available for this file" : diff.headline()));
                    return;
                }
                Rectangle clip = g2.getClipBounds() == null ? new Rectangle(0, 0, getWidth(), getHeight()) : g2.getClipBounds();
                int w = getWidth();
                int y = 8;
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10f);
                FontMetrics pfm = g2.getFontMetrics(pillFont);
                int kindCol = Ui.pillWidth(pfm, "MODIFIED", null);
                for (Item it : items) {
                    int h = it.type() == ItemType.GROUP ? GROUP_H : ROW_H;
                    if (y + h >= clip.y && y <= clip.y + clip.height) {
                        if (it.type() == ItemType.GROUP) {
                            paintGroup(g2, p, it, y, w);
                        } else {
                            paintChange(g2, p, it.change(), y, w, kindCol, pillFont);
                        }
                    }
                    y += h;
                }
            } finally {
                g2.dispose();
            }
        }

        private void paintCentered(Graphics2D g2, GitThemePalette p, String text) {
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 13f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(p.textMuted());
            String t = Ui.ellipsizeEnd(fm, text, Math.max(40, getWidth() - 2 * PAD_X));
            g2.drawString(t, (getWidth() - fm.stringWidth(t)) / 2, Math.max(40, getParent() == null ? 60 : getParent().getHeight() / 2));
        }

        private void paintGroup(Graphics2D g2, GitThemePalette p, Item it, int y, int w) {
            g2.setColor(Ui.blend(p.surfaceElevated(), p.surface(), 0.85f));
            g2.fillRect(0, y + 4, w, GROUP_H - 4);
            g2.setColor(p.borderSubtle());
            g2.drawLine(0, y + GROUP_H - 1, w, y + GROUP_H - 1);
            g2.setFont(GitThemePalette.monoFont(Font.BOLD, 12f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(p.text());
            String count = it.count() + (it.count() == 1 ? " change" : " changes");
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
            FontMetrics cfm = g2.getFontMetrics();
            int cw = cfm.stringWidth(count);
            g2.setFont(GitThemePalette.monoFont(Font.BOLD, 12f));
            String label = Ui.ellipsizeEnd(fm, it.text(), Math.max(40, w - 2 * PAD_X - cw - 12));
            int ty = y + 4 + (GROUP_H - 4 - fm.getHeight()) / 2 + fm.getAscent();
            g2.drawString(label, PAD_X, ty);
            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 11f));
            g2.setColor(p.textMuted());
            g2.drawString(count, w - PAD_X - cw, ty);
        }

        private void paintChange(Graphics2D g2, GitThemePalette p, SemanticChange c, int y, int w, int kindCol, Font pillFont) {
            String kind = c.kind() == null ? "MODIFIED" : c.kind();
            Color tone = kindColor(p, kind);
            // left accent bar
            g2.setColor(tone);
            g2.fillRect(0, y + 2, 3, ROW_H - 4);
            int x = PAD_X + 6;
            Ui.drawPill(g2, x, y + (ROW_H - 17) / 2, 17, Fmt.sentenceCase(kind), null, kindPill(p, kind), pillFont);
            x += kindCol + 10;

            boolean component = "component".equals(c.property());
            String prop = component ? null : c.property();
            int right = w - PAD_X;
            if (prop != null) {
                g2.setFont(GitThemePalette.monoFont(Font.BOLD, 11.5f));
                FontMetrics fm = g2.getFontMetrics();
                int maxProp = Math.max(60, (right - x) / 2);
                String shown = Ui.ellipsizeEnd(fm, prop, maxProp);
                g2.setColor(p.text());
                int base = y + (ROW_H - fm.getHeight()) / 2 + fm.getAscent();
                g2.drawString(shown, x, base);
                x += fm.stringWidth(shown) + 12;
            }
            int base;
            g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11.5f));
            FontMetrics vfm = g2.getFontMetrics();
            base = y + (ROW_H - vfm.getHeight()) / 2 + vfm.getAscent();
            int avail = Math.max(30, right - x);
            if (component || prop == null) {
                g2.setColor(tone);
                g2.drawString(Ui.ellipsizeEnd(vfm, c.summary() == null ? "" : c.summary(), avail), x, base);
                return;
            }
            switch (kind) {
                case "ADDED" -> {
                    g2.setColor(tone);
                    g2.drawString(Ui.ellipsizeEnd(vfm, "= " + nz(c.newValue()), avail), x, base);
                }
                case "REMOVED" -> {
                    g2.setColor(tone);
                    g2.drawString(Ui.ellipsizeEnd(vfm, "was " + nz(c.oldValue()), avail), x, base);
                }
                default -> {
                    String oldV = nz(c.oldValue());
                    String newV = nz(c.newValue());
                    String arrow = "  \u2192  ";
                    int arrowW = vfm.stringWidth(arrow);
                    int half = Math.max(20, (avail - arrowW) / 2);
                    String o = Ui.ellipsizeEnd(vfm, oldV, Math.min(vfm.stringWidth(oldV), half + Math.max(0, half - vfm.stringWidth(newV))));
                    int ow = vfm.stringWidth(o);
                    g2.setColor(p.textMuted());
                    g2.drawString(o, x, base);
                    g2.setColor(tone);
                    g2.drawString(arrow, x + ow, base);
                    int nx = x + ow + arrowW;
                    g2.setColor(p.text());
                    g2.drawString(Ui.ellipsizeEnd(vfm, newV, Math.max(20, right - nx)), nx, base);
                }
            }
        }

        private static String nz(String s) {
            return s == null ? "\u2205" : s;
        }

        // Scrollable: follow the viewport width so rows never overflow horizontally
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return ROW_H; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(ROW_H, r.height - ROW_H); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof javax.swing.JViewport vp && vp.getHeight() > contentHeight();
        }
    }
}
