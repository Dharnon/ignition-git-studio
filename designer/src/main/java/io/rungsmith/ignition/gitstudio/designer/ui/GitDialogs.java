package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SshKeyInfo;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.swing.JCheckBox;

/** Themed modal dialogs and form prompts. The presenter is replaceable so headless tests can drive flows. */
public final class GitDialogs {

    /** Shows {@code body} in a modal dialog; returns true when the primary button was chosen. */
    @FunctionalInterface
    public interface Presenter {
        boolean show(Component parent, String title, JComponent body, String okText, boolean danger, boolean noticeOnly);
    }

    /** Shows a resizable, non-blocking window (compact-sidebar review / diff / inspector dialogs). */
    @FunctionalInterface
    public interface WindowPresenter {
        /** @return the window that was opened, or null when none (headless / test double). */
        java.awt.Window show(Component parent, String title, JComponent content, Dimension size);
    }

    private static volatile Presenter presenter = GitDialogs::showSwing;
    private static volatile WindowPresenter windowPresenter = GitDialogs::showWindowSwing;

    private GitDialogs() {
    }

    public static void setPresenterForTests(Presenter testPresenter) {
        presenter = testPresenter == null ? GitDialogs::showSwing : testPresenter;
    }

    public static void setWindowPresenterForTests(WindowPresenter testPresenter) {
        windowPresenter = testPresenter == null ? GitDialogs::showWindowSwing : testPresenter;
    }

    /**
     * Opens {@code content} in its own resizable window (used by the compact sidebar to show the Agent Worktree
     * Review, Diff viewer and Commit Inspector, and by the "Expand" pop-out). Returns the window, or null when it
     * could not be shown (headless).
     */
    public static java.awt.Window showWindow(Component parent, String title, JComponent content, Dimension size) {
        return windowPresenter.show(parent, title, content, size);
    }

    private static java.awt.Window showWindowSwing(Component parent, String title, JComponent content, Dimension size) {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            return null;
        }
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, title, Dialog.ModalityType.MODELESS);
        JPanel root = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        root.add(content, BorderLayout.CENTER);
        dialog.setContentPane(root);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        Ui.applyDeep(root);
        dialog.setSize(size == null ? new Dimension(1000, 680) : size);
        dialog.setLocationRelativeTo(owner == null ? parent : owner);
        dialog.setVisible(true);
        return dialog;
    }

    public static boolean confirm(Component parent, String title, JComponent body, String okText, boolean danger) {
        return presenter.show(parent, title, body, okText, danger, false);
    }

    public static void notice(Component parent, String title, JComponent body) {
        presenter.show(parent, title, body, "OK", false, true);
    }

    public static boolean confirmText(Component parent, String title, String message, String okText, boolean danger) {
        JPanel body = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        body.add(Ui.wrapped(message, 380, Ui.Tone.TEXT), BorderLayout.CENTER);
        return confirm(parent, title, body, okText, danger);
    }

    private static boolean showSwing(Component parent, String title, JComponent body, String okText,
                                     boolean danger, boolean noticeOnly) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        boolean[] result = {false};

        JPanel root = Ui.panel(new BorderLayout(0, 14), Ui.Surface.BG);
        root.setBorder(Ui.pad(16, 18, 14, 18));
        root.add(body, BorderLayout.CENTER);

        JPanel buttons = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        GitButton ok = Ui.button(okText, danger ? GitButton.Variant.DANGER : GitButton.Variant.PRIMARY, e -> {
            result[0] = true;
            dialog.dispose();
        });
        if (!noticeOnly) {
            buttons.add(Ui.button("Cancel", GitButton.Variant.DEFAULT, e -> dialog.dispose()));
        }
        buttons.add(ok);
        root.add(buttons, BorderLayout.SOUTH);

        dialog.setContentPane(root);
        dialog.getRootPane().setDefaultButton(null);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        Ui.applyDeep(root);
        dialog.pack();
        dialog.setMinimumSize(new java.awt.Dimension(420, dialog.getHeight()));
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        return result[0];
    }

    // ------------------------------------------------------------------ form helper

    private static final class Form {
        private final JPanel panel = Ui.panel(new GridBagLayout(), Ui.Surface.NONE);
        private int row;

        Form() {
            panel.setOpaque(false);
        }

        void row(String label, JComponent field) {
            GridBagConstraints l = new GridBagConstraints();
            l.gridx = 0;
            l.gridy = row;
            l.anchor = GridBagConstraints.WEST;
            l.insets = new Insets(4, 0, 4, 12);
            panel.add(Ui.muted(label), l);
            GridBagConstraints f = new GridBagConstraints();
            f.gridx = 1;
            f.gridy = row;
            f.weightx = 1;
            f.fill = GridBagConstraints.HORIZONTAL;
            f.insets = new Insets(4, 0, 4, 0);
            panel.add(field, f);
            row++;
        }

        void full(JComponent component) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0;
            c.gridy = row++;
            c.gridwidth = 2;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(4, 0, 4, 0);
            panel.add(component, c);
        }

        JPanel panel() {
            panel.setPreferredSize(new java.awt.Dimension(420, panel.getPreferredSize().height));
            return panel;
        }
    }

    private static JTextField field(String text, int columns) {
        JTextField f = new JTextField(text == null ? "" : text, columns);
        return f;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    // ------------------------------------------------------------------ prompts

    public record BranchRequest(String name, String startPoint, boolean checkout) {}

    public static BranchRequest promptNewBranch(Component parent, String startPoint) {
        Form form = new Form();
        JTextField name = field("", 24);
        JTextField start = field(startPoint == null ? "HEAD" : startPoint, 24);
        JCheckBox checkout = Ui.checkBox("Check out the new branch", true);
        form.row("Branch name", name);
        form.row("Start point", start);
        form.full(checkout);
        if (!confirm(parent, "New Branch", form.panel(), "Create Branch", false) || blank(name.getText())) {
            return null;
        }
        return new BranchRequest(name.getText().trim(), start.getText().trim(), checkout.isSelected());
    }

    public record WorktreeRequest(String name, String branch, String baseRef, boolean createBranch) {}

    public static WorktreeRequest promptNewWorktree(Component parent, List<BranchInfo> branches, String baseRef) {
        Form form = new Form();
        JTextField name = field("", 24);
        List<String> locals = new ArrayList<>();
        if (branches != null) {
            for (BranchInfo b : branches) {
                if (!b.remote()) {
                    locals.add(b.name());
                }
            }
        }
        JComboBox<String> branch = Ui.customRenderer(new JComboBox<>(locals.toArray(new String[0])));
        branch.setEditable(true);
        branch.setSelectedItem("");
        JTextField base = field(baseRef == null ? "HEAD" : baseRef, 24);
        JCheckBox create = Ui.checkBox("Create a new branch from the base ref", true);
        form.row("Worktree name", name);
        form.row("Branch", branch);
        form.full(create);
        form.row("Base ref", base);
        form.full(Ui.wrapped("The worktree is created under the Gateway's git-worktrees directory and can be inspected "
            + "or imported into live without touching running resources.", 400, Ui.Tone.MUTED));
        if (!confirm(parent, "New Worktree", form.panel(), "Create Worktree", false)) {
            return null;
        }
        String branchName = branch.getEditor().getItem() == null ? "" : branch.getEditor().getItem().toString().trim();
        String wtName = name.getText().trim();
        if (wtName.isEmpty()) {
            return null;
        }
        if (branchName.isEmpty()) {
            branchName = wtName;
        }
        return new WorktreeRequest(wtName, branchName, base.getText().trim(), create.isSelected());
    }

    public record TagRequest(String name, String message) {}

    public static TagRequest promptTag(Component parent, String shortSha) {
        Form form = new Form();
        JTextField name = field("", 24);
        JTextField message = field("", 24);
        form.row("Tag name", name);
        form.row("Message (optional)", message);
        form.full(Ui.muted("Tag target: " + shortSha));
        if (!confirm(parent, "Create Tag", form.panel(), "Create Tag", false) || blank(name.getText())) {
            return null;
        }
        return new TagRequest(name.getText().trim(), message.getText().trim());
    }

    public record RemoteRequest(String name, String url, String username, String token, String sshKeyId) {
        public RemoteRequest(String name, String url, String username, String token) {
            this(name, url, username, token, null);
        }
    }

    /** SSH key entry of the Add Remote selector. */
    private record KeyChoice(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    public static RemoteRequest promptAddRemote(Component parent) {
        return promptAddRemote(parent, List.of());
    }

    /** Add Remote dialog with an optional SSH key selector (keys come from the Gateway SSH key store). */
    public static RemoteRequest promptAddRemote(Component parent, List<SshKeyInfo> sshKeys) {
        Form form = new Form();
        JTextField name = field("origin", 24);
        JTextField url = field("", 24);
        JTextField user = field("", 24);
        JPasswordField token = new JPasswordField(24);
        List<KeyChoice> choices = new ArrayList<>();
        choices.add(new KeyChoice(null, "None \u2014 HTTPS / access token"));
        if (sshKeys != null) {
            for (SshKeyInfo k : sshKeys) {
                choices.add(new KeyChoice(k.id(), k.label() + "  \u00b7  " + (k.algorithm() == null ? "" : k.algorithm())));
            }
        }
        JComboBox<KeyChoice> keyCombo = Ui.customRenderer(new JComboBox<>(choices.toArray(new KeyChoice[0])));
        keyCombo.setName("sshKeySelector");
        form.row("Remote name", name);
        form.row("URL", url);
        form.row("SSH key", keyCombo);
        form.row("Username", user);
        form.row("Access token", token);
        form.full(Ui.wrapped("Credentials are sent once to the Gateway credential store and are never shown again. "
            + "Use an SSH key with git@host:org/repo.git style URLs.", 400, Ui.Tone.MUTED));
        boolean ok = confirm(parent, "Add Remote", form.panel(), "Add Remote", false);
        char[] secret = token.getPassword();
        try {
            if (!ok || blank(name.getText()) || blank(url.getText())) {
                return null;
            }
            KeyChoice key = (KeyChoice) keyCombo.getSelectedItem();
            return new RemoteRequest(name.getText().trim(), url.getText().trim(), user.getText().trim(),
                new String(secret), key == null ? null : key.id());
        } finally {
            Arrays.fill(secret, '\0');
        }
    }

    public record SshGenerateRequest(String label, String passphrase) {}

    public static SshGenerateRequest promptGenerateSshKey(Component parent) {
        Form form = new Form();
        JTextField label = field("", 24);
        JPasswordField pass = new JPasswordField(24);
        form.row("Label", label);
        form.row("Passphrase", pass);
        form.full(Ui.wrapped("Generates an Ed25519 key pair on the Gateway. The private key never leaves the Gateway "
            + "credential store; copy the public key into your Git host.", 400, Ui.Tone.MUTED));
        boolean ok = confirm(parent, "Generate Ed25519 Key", form.panel(), "Generate", false);
        char[] secret = pass.getPassword();
        try {
            if (!ok || blank(label.getText())) {
                return null;
            }
            return new SshGenerateRequest(label.getText().trim(), new String(secret));
        } finally {
            Arrays.fill(secret, '\0');
        }
    }

    public record SshImportRequest(String label, String privateKey, String passphrase) {}

    public static SshImportRequest promptImportSshKey(Component parent) {
        Form form = new Form();
        JTextField label = field("", 24);
        JTextArea key = new JTextArea(8, 36);
        key.setLineWrap(true);
        key.setFont(GitThemePalette.monoFont(java.awt.Font.PLAIN, 11f));
        JScrollPane keyScroll = new JScrollPane(key);
        JPasswordField pass = new JPasswordField(24);
        form.row("Label", label);
        form.full(Ui.muted("Private key (OpenSSH / PEM)"));
        form.full(keyScroll);
        form.row("Passphrase", pass);
        boolean ok = confirm(parent, "Import Private Key", form.panel(), "Import", false);
        char[] secret = pass.getPassword();
        try {
            if (!ok || blank(label.getText()) || blank(key.getText())) {
                return null;
            }
            return new SshImportRequest(label.getText().trim(), key.getText(), new String(secret));
        } finally {
            Arrays.fill(secret, '\0');
        }
    }

    public static String promptText(Component parent, String title, String label, String initial, String okText) {
        Form form = new Form();
        JTextField field = field(initial, 24);
        form.row(label, field);
        if (!confirm(parent, title, form.panel(), okText, false)) {
            return null;
        }
        return field.getText().trim();
    }
}
