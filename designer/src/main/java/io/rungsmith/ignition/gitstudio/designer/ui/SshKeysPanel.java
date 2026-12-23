package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.KnownHostEntry;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SshKeyInfo;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

/**
 * "SSH Keys" tab of the Sync &amp; Remotes dialog: lists the Gateway-stored SSH keys (label, algorithm, fingerprint),
 * generates Ed25519 keys, imports private keys, copies public keys and deletes keys. The private key never leaves the
 * Gateway; only the public key is shown / copied.
 */
public final class SshKeysPanel extends JPanel implements Themed {

    private static final int COL_ACTIONS = 4;
    private static final String COPY_LABEL = "Copy Public Key";
    private static final String DELETE_LABEL = "Delete";

    private final WorkspaceHost host;
    private final KeyModel model = new KeyModel();
    private final JTable table = Ui.table(model);
    private final KnownHostModel knownHostModel = new KnownHostModel();
    private final JTable knownHostTable = Ui.table(knownHostModel);
    private final GitButton generateButton;
    private final GitButton importButton;
    private final GitButton copyButton;
    private final GitButton deleteButton;
    private final GitButton addKnownHostButton;
    private final GitButton removeKnownHostButton;
    private final Pill countPill = Pill.neutral("0", null);
    private final Pill knownHostCountPill = Pill.neutral("0", null);
    private final Banner hint = new Banner(Banner.Kind.INFO);
    private final JPanel toolbar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final JPanel knownHostToolbar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);

    private int generation;
    private int knownHostGeneration;
    private String lastCopiedPublicKey;

    public SshKeysPanel(WorkspaceHost host) {
        super(new BorderLayout());
        this.host = host;

        generateButton = Ui.button("Generate Ed25519 Key", c -> GitIcons.plus(13, c), GitButton.Variant.PRIMARY, e -> generate());
        importButton = Ui.button("Import Private Key", c -> GitIcons.pull(13, c), GitButton.Variant.DEFAULT, e -> importKey());
        copyButton = Ui.button(COPY_LABEL, c -> GitIcons.stash(13, c), GitButton.Variant.DEFAULT, e -> copyPublicKey());
        deleteButton = Ui.button(DELETE_LABEL, c -> GitIcons.trash(13, c), GitButton.Variant.DANGER, e -> deleteSelected());
        generateButton.setName("generateSshKeyButton");
        importButton.setName("importSshKeyButton");
        copyButton.setName("copyPublicKeyButton");
        deleteButton.setName("deleteSshKeyButton");

        table.setAutoCreateColumnsFromModel(false);
        table.setRowHeight(34);
        table.setName("sshKeysTable");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        String[] titles = {"Label", "Algorithm", "Fingerprint", "Created", "Actions"};
        int[] widths = {230, 130, 330, 120, 250};
        KeyRenderer renderer = new KeyRenderer();
        for (int i = 0; i < titles.length; i++) {
            TableColumn col = new TableColumn(i, widths[i]);
            col.setHeaderValue(titles[i]);
            col.setCellRenderer(renderer);
            table.addColumn(col);
        }
        table.getSelectionModel().addListSelectionListener(e -> updateButtons());
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                if (row < 0 || col != COL_ACTIONS) {
                    return;
                }
                table.getSelectionModel().setSelectionInterval(row, row);
                java.awt.Rectangle cell = table.getCellRect(row, col, false);
                FontMetrics fm = table.getFontMetrics(GitThemePalette.uiFont(Font.BOLD, 11.5f));
                int copyEnd = cell.x + 10 + fm.stringWidth(COPY_LABEL);
                if (e.getX() <= copyEnd + 6) {
                    copyPublicKey();
                } else if (e.getX() >= copyEnd + 18) {
                    deleteSelected();
                }
            }
        });

        JPanel left = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        left.add(Ui.bold(Ui.label("SSH Keys")));
        left.add(countPill);
        JPanel right = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        right.add(copyButton);
        right.add(deleteButton);
        right.add(importButton);
        right.add(generateButton);
        toolbar.add(left, BorderLayout.WEST);
        toolbar.add(right, BorderLayout.EAST);

        addKnownHostButton = Ui.button("Add Trusted Host", c -> GitIcons.plus(13, c), GitButton.Variant.DEFAULT, e -> addKnownHost());
        removeKnownHostButton = Ui.button("Remove Host", c -> GitIcons.trash(13, c), GitButton.Variant.DANGER, e -> removeSelectedKnownHost());
        addKnownHostButton.setName("addKnownHostButton");
        removeKnownHostButton.setName("removeKnownHostButton");

        knownHostTable.setAutoCreateColumnsFromModel(false);
        knownHostTable.setRowHeight(30);
        knownHostTable.setName("knownHostsTable");
        knownHostTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        knownHostTable.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        String[] khTitles = {"Host", "Key type", "Fingerprint"};
        int[] khWidths = {240, 160, 360};
        KnownHostRenderer khRenderer = new KnownHostRenderer();
        for (int i = 0; i < khTitles.length; i++) {
            TableColumn col = new TableColumn(i, khWidths[i]);
            col.setHeaderValue(khTitles[i]);
            col.setCellRenderer(khRenderer);
            knownHostTable.addColumn(col);
        }
        knownHostTable.getSelectionModel().addListSelectionListener(e -> updateButtons());

        hint.setText("Strict host key checking is enabled. Copy the PUBLIC key into GitHub / GitLab "
            + "\u2192 Deploy keys, and pin remote host keys under Trusted hosts below.");
        JScrollPane scroll = Ui.scroll(table);
        Ui.borderless(scroll);
        JPanel keysPanel = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        JPanel north = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        north.add(toolbar, BorderLayout.NORTH);
        north.add(hint, BorderLayout.CENTER);
        keysPanel.add(north, BorderLayout.NORTH);
        keysPanel.add(scroll, BorderLayout.CENTER);

        JPanel khLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        khLeft.add(Ui.bold(Ui.label("Trusted hosts")));
        khLeft.add(knownHostCountPill);
        JPanel khRight = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        khRight.add(removeKnownHostButton);
        khRight.add(addKnownHostButton);
        knownHostToolbar.add(khLeft, BorderLayout.WEST);
        knownHostToolbar.add(khRight, BorderLayout.EAST);
        JScrollPane khScroll = Ui.scroll(knownHostTable);
        Ui.borderless(khScroll);
        JPanel knownHostsPanel = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        knownHostsPanel.add(knownHostToolbar, BorderLayout.NORTH);
        knownHostsPanel.add(khScroll, BorderLayout.CENTER);

        ProportionalSplitPane split = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, keysPanel, knownHostsPanel, 0.62);
        add(split, BorderLayout.CENTER);
        updateButtons();
        applyTheme();
    }

    // ------------------------------------------------------------------ data

    public void refresh() {
        final int gen = ++generation;
        AsyncRunner.run(() -> host.client().sshKeys(), keys -> {
            if (gen == generation) {
                setKeys(keys);
            }
        }, err -> {
            if (gen == generation) {
                setKeys(List.of());
                host.onError(err);
            }
        });
        final int khGen = ++knownHostGeneration;
        AsyncRunner.run(() -> host.client().listKnownHosts(), entries -> {
            if (khGen == knownHostGeneration) {
                setKnownHosts(entries);
            }
        }, err -> {
            if (khGen == knownHostGeneration) {
                setKnownHosts(List.of());
            }
        });
    }

    /** Replaces the listed trusted host entries (also used by tests). */
    public void setKnownHosts(List<KnownHostEntry> entries) {
        knownHostModel.setRows(entries == null ? List.of() : entries);
        knownHostCountPill.setText(String.valueOf(knownHostModel.getRowCount()));
        if (knownHostModel.getRowCount() > 0 && knownHostTable.getSelectedRow() < 0) {
            knownHostTable.getSelectionModel().setSelectionInterval(0, 0);
        }
        updateButtons();
    }

    /** Replaces the listed keys (also used by tests). */
    public void setKeys(List<SshKeyInfo> keys) {
        String keep = selectedKey() == null ? null : selectedKey().id();
        model.setRows(keys == null ? List.of() : keys);
        countPill.setText(String.valueOf(model.getRowCount()));
        int target = -1;
        for (int i = 0; i < model.rows.size(); i++) {
            if (model.rows.get(i).id() != null && model.rows.get(i).id().equals(keep)) {
                target = i;
            }
        }
        if (target < 0 && model.getRowCount() > 0) {
            target = 0;
        }
        if (target >= 0) {
            table.getSelectionModel().setSelectionInterval(target, target);
        }
        updateButtons();
    }

    private void updateButtons() {
        boolean sel = table.getSelectedRow() >= 0;
        copyButton.setEnabled(sel);
        deleteButton.setEnabled(sel);
        removeKnownHostButton.setEnabled(knownHostTable.getSelectedRow() >= 0);
    }

    public KnownHostEntry selectedKnownHost() {
        int row = knownHostTable.getSelectedRow();
        return row < 0 || row >= knownHostModel.rows.size() ? null : knownHostModel.rows.get(row);
    }

    public void addKnownHost() {
        JTextField hostField = new JTextField(28);
        JComboBox<String> typeCombo = new JComboBox<>(new String[] {
            "ssh-ed25519", "ecdsa-sha2-nistp256", "ssh-rsa"
        });
        JTextField keyField = new JTextField(36);
        JPanel form = Ui.panel(new java.awt.GridBagLayout(), Ui.Surface.NONE);
        java.awt.GridBagConstraints gbc = new java.awt.GridBagConstraints();
        gbc.insets = new java.awt.Insets(4, 4, 4, 4);
        gbc.anchor = java.awt.GridBagConstraints.WEST;
        gbc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gbc.gridx = 0; gbc.gridy = 0; gbc.weightx = 0; form.add(Ui.label("Host"), gbc);
        gbc.gridx = 1; gbc.weightx = 1; form.add(hostField, gbc);
        gbc.gridx = 0; gbc.gridy = 1; gbc.weightx = 0; form.add(Ui.label("Key type"), gbc);
        gbc.gridx = 1; gbc.weightx = 1; form.add(typeCombo, gbc);
        gbc.gridx = 0; gbc.gridy = 2; gbc.weightx = 0; form.add(Ui.label("Base64 key"), gbc);
        gbc.gridx = 1; gbc.weightx = 1; form.add(keyField, gbc);
        if (!GitDialogs.confirm(host.dialogParent(), "Add trusted SSH host", form, "Add Host", false)) {
            return;
        }
        String h = hostField.getText().trim();
        String t = String.valueOf(typeCombo.getSelectedItem());
        String k = keyField.getText().trim();
        if (h.isEmpty() || k.isEmpty()) {
            host.toast(WorkspaceHost.ToastKind.WARNING, "Host and base64 public key are required");
            return;
        }
        AsyncRunner.run(() -> host.client().addKnownHost(h, t, k), (ActionResponse r) -> {
            host.reportResult(r, "Added trusted host " + h);
            if (r != null && r.ok()) {
                refresh();
            }
        }, host::onError);
    }

    public void removeSelectedKnownHost() {
        KnownHostEntry entry = selectedKnownHost();
        if (entry == null) {
            return;
        }
        if (!GitDialogs.confirmText(host.dialogParent(), "Remove trusted host",
            "Remove trusted SSH host \u201c" + entry.host() + "\u201d? Connections to it will fail until pinned again.",
            "Remove", true)) {
            return;
        }
        AsyncRunner.run(() -> host.client().removeKnownHost(entry.host()), (ActionResponse r) -> {
            host.reportResult(r, "Removed trusted host " + entry.host());
            if (r != null && r.ok()) {
                refresh();
            }
        }, host::onError);
    }

    public SshKeyInfo selectedKey() {
        int row = table.getSelectedRow();
        return row < 0 || row >= model.rows.size() ? null : model.rows.get(row);
    }

    public boolean selectKey(String label) {
        for (int i = 0; i < model.rows.size(); i++) {
            if (label.equals(model.rows.get(i).label())) {
                table.getSelectionModel().setSelectionInterval(i, i);
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ actions

    /** Generate Ed25519 Key dialog. */
    public void generate() {
        GitDialogs.SshGenerateRequest req = GitDialogs.promptGenerateSshKey(host.dialogParent());
        if (req == null) {
            return;
        }
        AsyncRunner.run(() -> host.client().generateSshKey(req.label(), req.passphrase()), key -> {
            host.toast(WorkspaceHost.ToastKind.SUCCESS, "Generated SSH key " + key.label()
                + " \u00b7 copy its public key to your Git host");
            refresh();
        }, host::onError);
    }

    /** Import Private Key dialog. */
    public void importKey() {
        GitDialogs.SshImportRequest req = GitDialogs.promptImportSshKey(host.dialogParent());
        if (req == null) {
            return;
        }
        AsyncRunner.run(() -> host.client().importSshKey(req.label(), req.privateKey(), req.passphrase()), key -> {
            host.toast(WorkspaceHost.ToastKind.SUCCESS, "Imported SSH key " + key.label());
            refresh();
        }, host::onError);
    }

    /** Copies the public key of the selected key to the clipboard. */
    public void copyPublicKey() {
        SshKeyInfo key = selectedKey();
        if (key == null) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Select an SSH key first");
            return;
        }
        lastCopiedPublicKey = key.publicKey();
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(key.publicKey()), null);
            host.toast(WorkspaceHost.ToastKind.SUCCESS, "Copied public key of " + key.label());
        } catch (RuntimeException | java.awt.AWTError ex) {
            host.toast(WorkspaceHost.ToastKind.WARNING, "Clipboard unavailable \u2014 public key of " + key.label()
                + " was not copied");
        }
    }

    public String lastCopiedPublicKey() {
        return lastCopiedPublicKey;
    }

    public void deleteSelected() {
        SshKeyInfo key = selectedKey();
        if (key == null) {
            return;
        }
        if (!GitDialogs.confirmText(host.dialogParent(), "Delete SSH key",
            "Delete SSH key \u201c" + key.label() + "\u201d? Remotes using it can no longer authenticate.", "Delete", true)) {
            return;
        }
        AsyncRunner.run(() -> host.client().deleteSshKey(key.id()), (ActionResponse r) -> {
            host.reportResult(r, "Deleted SSH key " + key.label());
            if (r != null && r.ok()) {
                refresh();
            }
        }, host::onError);
    }

    // ------------------------------------------------------------------ accessors

    public JTable getTable() {
        return table;
    }

    public int keyCount() {
        return model.getRowCount();
    }

    public GitButton getGenerateButton() {
        return generateButton;
    }

    public GitButton getImportButton() {
        return importButton;
    }

    public GitButton getCopyButton() {
        return copyButton;
    }

    public GitButton getDeleteButton() {
        return deleteButton;
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        toolbar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 12)));
        knownHostToolbar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 12)));
        Ui.applyChildren(this);
        table.setRowHeight(34);
        knownHostTable.setRowHeight(30);
        repaint();
    }

    // ------------------------------------------------------------------ model + renderer

    private static final class KeyModel extends AbstractTableModel {
        private List<SshKeyInfo> rows = List.of();

        void setRows(List<SshKeyInfo> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 5; }

        @Override public Object getValueAt(int row, int column) { return rows.get(row); }
    }

    private static final class KeyRenderer extends JComponent implements TableCellRenderer {
        private SshKeyInfo key;
        private int column;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            this.key = (SshKeyInfo) value;
            this.column = column;
            this.selected = isSelected;
            GitThemePalette p = GitThemePalette.current();
            this.background = isSelected ? p.selectionBg() : row % 2 == 0 ? p.surface() : Ui.blend(p.bg(), p.surface(), 0.4f);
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
                if (key == null) {
                    return;
                }
                int h = getHeight();
                int x = 10;
                Color fg = selected ? p.selectionFg() : p.text();
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.7f) : p.textMuted();
                switch (column) {
                    case 0 -> {
                        GitIcons.lock(14, p.accent()).paintIcon(this, g2, x, (h - 14) / 2);
                        x += 22;
                        g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(fg);
                        g2.drawString(Ui.ellipsizeEnd(fm, nz(key.label()), getWidth() - x - 8), x,
                            (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    case 1 -> Ui.drawPill(g2, x, (h - 18) / 2, 18, nz(key.algorithm()), null,
                        new GitThemePalette.PillColors(Ui.blend(p.accent(), p.surface(), 0.14f), p.accent(), p.accent()),
                        GitThemePalette.uiFont(Font.BOLD, 10.5f));
                    case 2 -> {
                        g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11.5f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(muted);
                        g2.drawString(Ui.ellipsizeEnd(fm, nz(key.fingerprint()), getWidth() - x - 8), x,
                            (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    case 3 -> {
                        g2.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(muted);
                        String created = key.createdEpochSeconds() > 0 ? Fmt.relativeTime(key.createdEpochSeconds()) : "";
                        g2.drawString(created + (key.hasPassphrase() ? "  \u00b7  passphrase" : ""), x,
                            (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    default -> {
                        g2.setFont(GitThemePalette.uiFont(Font.BOLD, 11.5f));
                        FontMetrics fm = g2.getFontMetrics();
                        int base = (h - fm.getHeight()) / 2 + fm.getAscent();
                        g2.setColor(selected ? p.selectionFg() : p.accent());
                        g2.drawString(COPY_LABEL, x, base);
                        int dx = x + fm.stringWidth(COPY_LABEL) + 18;
                        g2.setColor(p.danger());
                        g2.drawString(DELETE_LABEL, dx, base);
                    }
                }
            } finally {
                g2.dispose();
            }
        }

        private static String nz(String s) {
            return s == null ? "" : s;
        }
    }

    private static final class KnownHostModel extends AbstractTableModel {
        private List<KnownHostEntry> rows = List.of();

        void setRows(List<KnownHostEntry> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 3; }

        @Override public Object getValueAt(int row, int column) { return rows.get(row); }
    }

    private static final class KnownHostRenderer extends JComponent implements TableCellRenderer {
        private KnownHostEntry entry;
        private int column;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            this.entry = (KnownHostEntry) value;
            this.column = column;
            this.selected = isSelected;
            GitThemePalette p = GitThemePalette.current();
            this.background = isSelected ? p.selectionBg() : row % 2 == 0 ? p.surface() : Ui.blend(p.bg(), p.surface(), 0.4f);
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
                if (entry == null) {
                    return;
                }
                int h = getHeight();
                int x = 10;
                Color fg = selected ? p.selectionFg() : p.text();
                Color muted = selected ? Ui.blend(p.selectionFg(), p.selectionBg(), 0.7f) : p.textMuted();
                switch (column) {
                    case 0 -> {
                        g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(fg);
                        g2.drawString(Ui.ellipsizeEnd(fm, entry.host() == null ? "" : entry.host(), getWidth() - x - 8),
                            x, (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    case 1 -> Ui.drawPill(g2, x, (h - 18) / 2, 18, entry.keyType() == null ? "" : entry.keyType(), null,
                        new GitThemePalette.PillColors(p.surfaceElevated(), p.border(), p.textMuted()),
                        GitThemePalette.uiFont(Font.BOLD, 10.5f));
                    default -> {
                        g2.setFont(GitThemePalette.monoFont(Font.PLAIN, 11.5f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(muted);
                        g2.drawString(Ui.ellipsizeEnd(fm, entry.fingerprint() == null ? "" : entry.fingerprint(),
                            getWidth() - x - 8), x, (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                }
            } finally {
                g2.dispose();
            }
        }
    }
}
