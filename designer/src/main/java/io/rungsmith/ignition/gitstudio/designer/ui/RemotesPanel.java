package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DesignerSessionInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RemoteInfo;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.List;

/** Remotes &amp; Sync tab: remotes, fetch/pull/push/rescan and connected Designer sessions. */
public final class RemotesPanel extends JPanel implements Themed {

    private final WorkspaceHost host;

    private final RemoteModel remoteModel = new RemoteModel();
    private final SessionModel sessionModel = new SessionModel();
    private final JTable remoteTable = Ui.table(remoteModel);
    private final JTable sessionTable = Ui.table(sessionModel);
    private final GitButton addButton;
    private final GitButton removeButton;
    private final GitButton fetchButton;
    private final GitButton pullButton;
    private final GitButton pushButton;
    private final GitButton rescanButton;
    private final Pill remoteCount = Pill.neutral("0", null);
    private final Pill sessionCount = Pill.neutral("0", null);
    private final Banner designerBanner = new Banner(Banner.Kind.INFO);
    private final JPanel remoteToolbar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final JPanel sessionToolbar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final ProportionalSplitPane split;

    private List<DesignerSessionInfo> designers = List.of();
    private int generation;

    public RemotesPanel(WorkspaceHost host) {
        super(new BorderLayout());
        this.host = host;

        addButton = Ui.button("Add Remote", c -> GitIcons.plus(13, c), GitButton.Variant.DEFAULT, e -> addRemote());
        removeButton = Ui.button("Remove", c -> GitIcons.trash(13, c), GitButton.Variant.DEFAULT, e -> removeRemote());
        fetchButton = Ui.button("Fetch", c -> GitIcons.fetch(13, c), GitButton.Variant.DEFAULT, e -> fetch());
        pullButton = Ui.button("Pull", c -> GitIcons.pull(13, c), GitButton.Variant.DEFAULT, e -> pull());
        pushButton = Ui.button("Push", c -> GitIcons.push(13, c), GitButton.Variant.PRIMARY, e -> push());
        rescanButton = Ui.button("Rescan Gateway", c -> GitIcons.refresh(13, c), GitButton.Variant.DEFAULT, e -> rescan());

        remoteTable.setAutoCreateColumnsFromModel(false);
        remoteTable.setRowHeight(32);
        remoteTable.setName("remotesTable");
        remoteTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        remoteTable.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        String[] titles = {"Remote", "Fetch URL", "Push URL", "Credentials"};
        int[] widths = {150, 430, 430, 220};
        RemoteRenderer rr = new RemoteRenderer();
        for (int i = 0; i < titles.length; i++) {
            TableColumn col = new TableColumn(i, widths[i]);
            col.setHeaderValue(titles[i]);
            col.setCellRenderer(rr);
            remoteTable.addColumn(col);
        }
        remoteTable.getSelectionModel().addListSelectionListener(e -> updateButtons());

        sessionTable.setAutoCreateColumnsFromModel(false);
        sessionTable.setRowHeight(30);
        sessionTable.setName("designerSessionsTable");
        sessionTable.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        String[] sTitles = {"User", "Project", "Address", "Session"};
        int[] sWidths = {200, 240, 220, 320};
        SessionRenderer sr = new SessionRenderer();
        for (int i = 0; i < sTitles.length; i++) {
            TableColumn col = new TableColumn(i, sWidths[i]);
            col.setHeaderValue(sTitles[i]);
            col.setCellRenderer(sr);
            sessionTable.addColumn(col);
        }

        JPanel rLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        rLeft.add(Ui.bold(Ui.label("Remotes")));
        rLeft.add(remoteCount);
        rLeft.add(addButton);
        rLeft.add(removeButton);
        JPanel rRight = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        rRight.add(fetchButton);
        rRight.add(pullButton);
        rRight.add(pushButton);
        rRight.add(rescanButton);
        remoteToolbar.add(rLeft, BorderLayout.WEST);
        remoteToolbar.add(rRight, BorderLayout.EAST);

        JScrollPane remoteScroll = Ui.scroll(remoteTable);
        Ui.borderless(remoteScroll);
        JPanel top = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        top.add(remoteToolbar, BorderLayout.NORTH);
        top.add(remoteScroll, BorderLayout.CENTER);
        top.setMinimumSize(new Dimension(300, 120));

        JPanel sLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        sLeft.add(Ui.bold(Ui.label("Connected Designer Sessions")));
        sLeft.add(sessionCount);
        sessionToolbar.add(sLeft, BorderLayout.WEST);
        JScrollPane sessionScroll = Ui.scroll(sessionTable);
        Ui.borderless(sessionScroll);
        JPanel bottom = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        JPanel bottomNorth = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        bottomNorth.add(sessionToolbar, BorderLayout.NORTH);
        bottomNorth.add(designerBanner, BorderLayout.CENTER);
        bottom.add(bottomNorth, BorderLayout.NORTH);
        bottom.add(sessionScroll, BorderLayout.CENTER);
        bottom.setMinimumSize(new Dimension(300, 120));

        split = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottom, 0.5);
        add(split, BorderLayout.CENTER);
        updateButtons();
        applyTheme();
    }

    // ------------------------------------------------------------------ data

    public void setDesigners(List<DesignerSessionInfo> sessions) {
        this.designers = sessions == null ? List.of() : sessions;
        sessionModel.setRows(designers);
        sessionCount.setText(String.valueOf(designers.size()));
        if (designers.isEmpty()) {
            designerBanner.setKind(Banner.Kind.SUCCESS);
            designerBanner.setText("No Designers connected \u2014 live operations will run without confirmation.");
        } else {
            designerBanner.setKind(Banner.Kind.WARNING);
            designerBanner.setText(Fmt.plural(designers.size(), "Designer session") + " connected \u2014 checkout, merge, pull and import "
                + "ask for Force Proceed because they rewrite live files.");
        }
    }

    public void refresh() {
        final String repo = host.repoId();
        if (repo == null) {
            return;
        }
        final int gen = ++generation;
        AsyncRunner.run(() -> host.client().remotes(repo), remotes -> {
            if (gen != generation) {
                return;
            }
            remoteModel.setRows(remotes == null ? List.of() : remotes);
            remoteCount.setText(String.valueOf(remoteModel.getRowCount()));
            if (remoteModel.getRowCount() > 0 && remoteTable.getSelectedRow() < 0) {
                remoteTable.getSelectionModel().setSelectionInterval(0, 0);
            }
            updateButtons();
        }, host::onError);
    }

    private void updateButtons() {
        boolean any = remoteModel.getRowCount() > 0;
        boolean sel = remoteTable.getSelectedRow() >= 0;
        removeButton.setEnabled(sel);
        fetchButton.setEnabled(any);
        pullButton.setEnabled(any);
        pushButton.setEnabled(any);
    }

    // ------------------------------------------------------------------ actions

    /** Selected remote name, falling back to the first remote; null when none is configured. */
    public String selectedRemote() {
        int row = remoteTable.getSelectedRow();
        if (row >= 0 && row < remoteModel.rows.size()) {
            return remoteModel.rows.get(row).name();
        }
        return remoteModel.rows.isEmpty() ? null : remoteModel.rows.get(0).name();
    }

    private String requireRemote() {
        String remote = selectedRemote();
        if (remote == null) {
            host.toast(WorkspaceHost.ToastKind.WARNING, "No remote configured \u2014 add one first");
        }
        return remote;
    }

    private void after(ActionResponse r, String ok) {
        host.reportResult(r, ok);
        if (r != null && r.ok()) {
            host.refreshAll();
        }
    }

    public void addRemote() {
        // load the SSH keys first so the Add Remote dialog can offer them in its key selector
        AsyncRunner.run(() -> {
            try {
                return host.client().sshKeys();
            } catch (RuntimeException ex) {
                return List.<io.rungsmith.ignition.gitstudio.common.model.GitModels.SshKeyInfo>of();   // older Gateway
            }
        }, keys -> {
            GitDialogs.RemoteRequest req = GitDialogs.promptAddRemote(host.dialogParent(), keys);
            if (req == null) {
                return;
            }
            String repo = host.repoId();
            AsyncRunner.run(() -> host.client().addRemote(repo, req.name(), req.url(), req.username(), req.token(),
                    req.sshKeyId()),
                r -> after(r, "Added remote " + req.name()), host::onError);
        }, host::onError);
    }

    public void removeRemote() {
        int row = remoteTable.getSelectedRow();
        if (row < 0) {
            return;
        }
        String name = remoteModel.rows.get(row).name();
        if (!GitDialogs.confirmText(host.dialogParent(), "Remove remote",
            "Remove remote \u201c" + name + "\u201d and its stored credentials?", "Remove", true)) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().removeRemote(repo, name),
            r -> after(r, "Removed remote " + name), host::onError);
    }

    public void fetch() {
        String remote = requireRemote();
        if (remote == null) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().fetch(repo, remote), r -> after(r, "Fetched " + remote), host::onError);
    }

    public void pull() {
        String remote = requireRemote();
        if (remote == null) {
            return;
        }
        String repo = host.repoId();
        String branch = host.currentBranch();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().pull(repo, remote, branch, force),
            r -> after(r, "Pulled " + remote), host::onError);
    }

    public void push() {
        String remote = requireRemote();
        if (remote == null) {
            return;
        }
        String repo = host.repoId();
        String branch = host.currentBranch();
        AsyncRunner.run(() -> host.client().push(repo, remote, branch, true, false),
            r -> after(r, "Pushed to " + remote), host::onError);
    }

    public void rescan() {
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().rescan(repo), r -> after(r, "Rescan complete"), host::onError);
    }

    // ------------------------------------------------------------------ test / host helpers

    public JTable getRemoteTable() {
        return remoteTable;
    }

    public JTable getSessionTable() {
        return sessionTable;
    }

    public int remoteCount() {
        return remoteModel.getRowCount();
    }

    public int sessionCount() {
        return sessionModel.getRowCount();
    }

    public void refreshTheme() {
        applyTheme();
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        for (JPanel bar : new JPanel[] {remoteToolbar, sessionToolbar}) {
            bar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 12)));
        }
        Ui.applyChildren(this);
        remoteTable.setRowHeight(32);
        sessionTable.setRowHeight(30);
        repaint();
    }

    // ------------------------------------------------------------------ models + renderers

    private static final class RemoteModel extends AbstractTableModel {
        private List<RemoteInfo> rows = List.of();

        void setRows(List<RemoteInfo> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 4; }

        @Override public Object getValueAt(int row, int column) { return rows.get(row); }
    }

    private static final class SessionModel extends AbstractTableModel {
        private List<DesignerSessionInfo> rows = List.of();

        void setRows(List<DesignerSessionInfo> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 4; }

        @Override public Object getValueAt(int row, int column) { return rows.get(row); }
    }

    private static Color rowBg(int row, boolean selected, GitThemePalette p) {
        if (selected) return p.selectionBg();
        return row % 2 == 0 ? p.surface() : Ui.blend(p.bg(), p.surface(), 0.4f);
    }

    private static final class RemoteRenderer extends JComponent implements TableCellRenderer {
        private RemoteInfo remote;
        private int column;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            this.remote = (RemoteInfo) value;
            this.column = column;
            this.selected = isSelected;
            this.background = rowBg(row, isSelected, GitThemePalette.current());
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(background);
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (remote == null) return;
                int h = getHeight();
                int x = 10;
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.7f) : p.textMuted();
                switch (column) {
                    case 0 -> {
                        GitIcons.branch(14, p.accent()).paintIcon(this, g2, x, (h - 14) / 2);
                        x += 22;
                        g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(selected ? p.selectionFg() : p.text());
                        g2.drawString(remote.name(), x, (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    case 1, 2 -> {
                        g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11.5f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(muted);
                        String url = column == 1 ? remote.fetchUrl() : remote.pushUrl();
                        g2.drawString(Ui.ellipsizeEnd(fm, url == null ? "" : url, getWidth() - 20), x,
                            (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    default -> {
                        if (remote.hasStoredCredential()) {
                            String text = remote.username() == null || remote.username().isBlank()
                                ? "stored" : "stored \u00b7 " + remote.username();
                            Ui.drawPill(g2, x, (h - 18) / 2, 18, text, GitIcons.lock(11, p.success()),
                                new GitThemePalette.PillColors(Ui.blend(p.success(), p.surface(), 0.14f), p.success(), p.success()),
                                GitThemePalette.uiFont(Font.BOLD, 10.5f));
                        } else {
                            g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
                            FontMetrics fm = g2.getFontMetrics();
                            g2.setColor(muted);
                            g2.drawString("none (anonymous)", x, (h - fm.getHeight()) / 2 + fm.getAscent());
                        }
                    }
                }
            } finally {
                g2.dispose();
            }
        }
    }

    private static final class SessionRenderer extends JComponent implements TableCellRenderer {
        private DesignerSessionInfo session;
        private int column;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            this.session = (DesignerSessionInfo) value;
            this.column = column;
            this.selected = isSelected;
            this.background = rowBg(row, isSelected, GitThemePalette.current());
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                g2.setColor(background);
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (session == null) return;
                int h = getHeight();
                int x = 10;
                Color fg = selected ? p.selectionFg() : p.text();
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.7f) : p.textMuted();
                String text;
                Font font = GitThemePalette.uiFont(Font.PLAIN, 12f);
                switch (column) {
                    case 0 -> {
                        g2.setColor(p.success());
                        g2.fillOval(x, (h - 8) / 2, 8, 8);
                        x += 16;
                        text = session.username();
                        g2.setColor(fg);
                        font = font.deriveFont(Font.BOLD);
                    }
                    case 1 -> {
                        text = session.projectName() == null || session.projectName().isBlank() ? "(no project)" : session.projectName();
                        g2.setColor(fg);
                    }
                    case 2 -> {
                        text = session.remoteAddress();
                        font = GitThemePalette.monoFont(Font.PLAIN, 11.5f);
                        g2.setColor(muted);
                    }
                    default -> {
                        text = session.sessionId();
                        font = GitThemePalette.monoFont(Font.PLAIN, 11f);
                        g2.setColor(muted);
                    }
                }
                g2.setFont(font);
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(Ui.ellipsizeEnd(fm, text == null ? "" : text, getWidth() - x - 8), x,
                    (h - fm.getHeight()) / 2 + fm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }
}
