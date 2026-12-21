package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StashEntry;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.List;

/** Compact stash manager shown in the Sync &amp; Remotes dialog. */
public final class StashesPanel extends JPanel implements Themed {

    private final WorkspaceHost host;
    private final DefaultListModel<StashEntry> model = new DefaultListModel<>();
    private final JList<StashEntry> list = new JList<>(model);
    private final Pill count = Pill.neutral("0", null);
    private final JPanel toolbar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private int generation;

    public StashesPanel(WorkspaceHost host) {
        super(new BorderLayout());
        this.host = host;
        list.setCellRenderer(new Renderer());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(26);
        list.setName("stashList");

        GitButton stash = Ui.button("Stash Changes", c -> GitIcons.stash(12, c), GitButton.Variant.DEFAULT, e -> stash());
        GitButton pop = Ui.button("Pop", GitButton.Variant.GHOST, e -> pop());
        GitButton drop = Ui.button("Drop", GitButton.Variant.GHOST, e -> drop());
        JPanel left = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        left.add(Ui.bold(Ui.label("Stashes")));
        left.add(count);
        JPanel right = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 4, 0), Ui.Surface.NONE);
        right.add(pop);
        right.add(drop);
        right.add(stash);
        toolbar.add(left, BorderLayout.WEST);
        toolbar.add(right, BorderLayout.EAST);

        JScrollPane scroll = Ui.scroll(list);
        Ui.borderless(scroll);
        add(toolbar, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        setPreferredSize(new Dimension(300, 150));
        applyTheme();
    }

    public void refresh() {
        final String repo = host.repoId();
        if (repo == null) {
            return;
        }
        final int gen = ++generation;
        AsyncRunner.run(() -> host.client().stashes(repo), stashes -> {
            if (gen != generation) {
                return;
            }
            model.clear();
            if (stashes != null) {
                stashes.forEach(model::addElement);
            }
            count.setText(String.valueOf(model.size()));
        }, host::onError);
    }

    public int stashCount() {
        return model.size();
    }

    private void after(ActionResponse r, String ok) {
        host.reportResult(r, ok);
        if (r != null && r.ok()) {
            host.refreshAll();
        }
        refresh();
    }

    private void stash() {
        String message = GitDialogs.promptText(host.dialogParent(), "Stash changes", "Message", "", "Stash");
        if (message == null) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(),
            force -> host.client().pushStash(repo, message.isEmpty() ? null : message, true, force),
            r -> after(r, "Stashed changes"), host::onError);
    }

    private StashEntry selectedOrFirst() {
        StashEntry s = list.getSelectedValue();
        return s != null ? s : (model.isEmpty() ? null : model.get(0));
    }

    private void pop() {
        StashEntry s = selectedOrFirst();
        if (s == null) {
            return;
        }
        String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().popStash(repo, s.index(), force),
            r -> after(r, "Applied " + s.ref()), host::onError);
    }

    private void drop() {
        StashEntry s = selectedOrFirst();
        if (s == null) {
            return;
        }
        if (!GitDialogs.confirmText(host.dialogParent(), "Drop stash", "Drop " + s.ref() + "? This cannot be undone.", "Drop", true)) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().dropStash(repo, s.index()), r -> after(r, "Dropped " + s.ref()), host::onError);
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        toolbar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 12)));
        Ui.applyChildren(this);
        repaint();
    }

    private static final class Renderer extends JComponent implements ListCellRenderer<StashEntry> {
        private StashEntry entry;
        private boolean selected;

        @Override
        public Component getListCellRendererComponent(JList<? extends StashEntry> l, StashEntry value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            this.entry = value;
            this.selected = isSelected;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(selected ? p.selectionBg() : p.surface());
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (entry == null) {
                    return;
                }
                GitIcons.stash(13, selected ? p.selectionFg() : p.textMuted()).paintIcon(this, g2, 10, (getHeight() - 13) / 2);
                g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(selected ? p.selectionFg() : p.accent());
                int ty = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
                g2.drawString(entry.ref(), 30, ty);
                int x = 30 + fm.stringWidth(entry.ref()) + 12;
                g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
                fm = g2.getFontMetrics();
                g2.setColor(selected ? p.selectionFg() : p.text());
                String time = Fmt.relativeTime(entry.epochSeconds());
                int timeW = fm.stringWidth(time) + 12;
                g2.drawString(Ui.ellipsizeEnd(fm, entry.message(), Math.max(20, getWidth() - x - timeW)), x, ty);
                g2.setColor(selected ? p.selectionFg() : p.textMuted());
                g2.drawString(time, getWidth() - timeW + 4, ty);
            } finally {
                g2.dispose();
            }
        }
    }
}
