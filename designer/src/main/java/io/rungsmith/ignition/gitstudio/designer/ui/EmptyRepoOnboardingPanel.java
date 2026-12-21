package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.RepoSummary;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** Onboarding card shown when the selected repository has not been initialized yet. */
public final class EmptyRepoOnboardingPanel extends JPanel implements Themed {

    private static final String[][] SAFE = {
        {"Project resources", "Perspective views, Script Library, Named Queries, Vision windows & templates"},
        {"config/resources/core, <mode>", "Shared gateway configuration (data sources, tag providers, devices)"},
        {"project.json, resource.json", "Project manifests and resource metadata"},
        {".gitignore", "Ignition 8.3 ignore rules generated for you"},
    };

    private static final String[][] EXCLUDED = {
        {"config/resources/local/", "Gateway-local settings and secrets"},
        {"db/, *.idb, *.sqlite", "Internal configuration and history databases"},
        {"logs/, temp/, cache/, jar-cache/", "Runtime logs, caches and temporary files"},
        {"certificates/, keystore/, *.pem, *.p12, *.jks", "Certificates, keys and keystores"},
        {"gateway.xml, redundancy.xml, ignition.conf", "Instance identity and commissioning data"},
        {"git-worktrees/", "Git Studio linked worktrees (never nested into the repo)"},
    };

    private final WorkspaceHost host;
    private final JLabel title = Ui.title("This repository is not under Git yet");
    private final JLabel subtitle = Ui.muted("");
    private final JLabel pathLabel = Ui.mono(Ui.muted(""));
    private final JTextField branchField = new JTextField("main", 14);
    private final JCheckBox gitignoreCheck = Ui.checkBox("Create .gitignore (recommended)", true);
    private final JCheckBox initialCommitCheck = Ui.checkBox("Create initial commit of safe files", true);
    private final GitButton initButton;
    private final Card card = new Card();
    private RepoSummary repo;

    public EmptyRepoOnboardingPanel(WorkspaceHost host) {
        super(new GridBagLayout());
        this.host = host;
        initButton = Ui.button("Initialize Git Repository", c -> GitIcons.branch(14, c), GitButton.Variant.PRIMARY, e -> initialize());

        card.setLayout(new BorderLayout(0, 16));
        card.setBorder(BorderFactory.createEmptyBorder(26, 30, 24, 30));

        JPanel header = Ui.panel(new BorderLayout(14, 0), Ui.Surface.NONE);
        JLabel logo = new JLabel(GitIcons.gitLogo(34));
        header.add(logo, BorderLayout.WEST);
        JPanel headText = Ui.panel(new BorderLayout(0, 3), Ui.Surface.NONE);
        headText.add(title, BorderLayout.NORTH);
        headText.add(subtitle, BorderLayout.CENTER);
        headText.add(pathLabel, BorderLayout.SOUTH);
        header.add(headText, BorderLayout.CENTER);

        JPanel columns = Ui.panel(new GridLayout(1, 2, 18, 0), Ui.Surface.NONE);
        columns.add(listCard("Tracked by default", "Safe to version-control", SAFE, true));
        columns.add(listCard("Excluded by .gitignore", "Secrets, runtime state and noise", EXCLUDED, false));

        JPanel options = Ui.panel(new FlowLayout(FlowLayout.LEFT, 18, 0), Ui.Surface.NONE);
        options.add(Ui.muted("Default branch"));
        options.add(branchField);
        options.add(gitignoreCheck);
        options.add(initialCommitCheck);

        JPanel footer = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        footer.add(options, BorderLayout.WEST);
        JPanel buttonRow = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 0, 0), Ui.Surface.NONE);
        buttonRow.add(initButton);
        footer.add(buttonRow, BorderLayout.EAST);

        card.add(header, BorderLayout.NORTH);
        card.add(columns, BorderLayout.CENTER);
        card.add(footer, BorderLayout.SOUTH);
        card.setPreferredSize(new Dimension(980, 470));

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.anchor = GridBagConstraints.CENTER;
        gbc.weightx = 1;
        gbc.weighty = 1;
        add(card, gbc);
        applyTheme();
    }

    private JPanel listCard(String heading, String sub, String[][] items, boolean safe) {
        JPanel panel = Ui.panel(new BorderLayout(0, 8), Ui.Surface.NONE);
        JPanel head = Ui.panel(new BorderLayout(0, 2), Ui.Surface.NONE);
        head.add(Ui.bold(Ui.label(heading)), BorderLayout.NORTH);
        head.add(Ui.muted(sub), BorderLayout.CENTER);
        panel.add(head, BorderLayout.NORTH);
        JPanel list = Ui.panel(new GridLayout(items.length, 1, 0, 6), Ui.Surface.NONE);
        for (String[] item : items) {
            JPanel row = Ui.panel(new BorderLayout(10, 0), Ui.Surface.ELEVATED);
            row.putClientProperty("git.onboardRow", safe ? "safe" : "excluded");
            JLabel mark = new JLabel(markIcon(safe));
            row.add(mark, BorderLayout.WEST);
            JPanel text = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
            text.add(Ui.mono(Ui.label(item[0])), BorderLayout.NORTH);
            text.add(Ui.muted(item[1]), BorderLayout.CENTER);
            row.add(text, BorderLayout.CENTER);
            row.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            list.add(row);
        }
        panel.add(list, BorderLayout.CENTER);
        return panel;
    }

    static Icon markIcon(boolean safe) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                GitThemePalette p = GitThemePalette.current();
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    Ui.aa(g2);
                    java.awt.Color color = safe ? p.success() : p.danger();
                    g2.setColor(Ui.blend(color, p.surface(), 0.18f));
                    g2.fill(new RoundRectangle2D.Float(x, y, 18, 18, 6, 6));
                    g2.setColor(color);
                    g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    Path2D path = new Path2D.Float();
                    if (safe) {
                        path.moveTo(x + 4.5f, y + 9.5f);
                        path.lineTo(x + 7.8f, y + 12.8f);
                        path.lineTo(x + 13.5f, y + 5.5f);
                    } else {
                        path.moveTo(x + 5.5f, y + 5.5f);
                        path.lineTo(x + 12.5f, y + 12.5f);
                        path.moveTo(x + 12.5f, y + 5.5f);
                        path.lineTo(x + 5.5f, y + 12.5f);
                    }
                    g2.draw(path);
                } finally {
                    g2.dispose();
                }
            }

            @Override
            public int getIconWidth() {
                return 18;
            }

            @Override
            public int getIconHeight() {
                return 18;
            }
        };
    }

    public void setRepo(RepoSummary repo) {
        this.repo = repo;
        if (repo == null) {
            return;
        }
        subtitle.setText("Initialize \u201c" + repo.label() + "\u201d to get the commit graph, worktrees, staging and safe live-Gateway rescans.");
        pathLabel.setText(repo.path() == null ? "" : repo.path());
    }

    public void initialize() {
        if (repo == null) {
            return;
        }
        final String id = repo.id();
        final String branch = branchField.getText().trim().isEmpty() ? "main" : branchField.getText().trim();
        final boolean ignore = gitignoreCheck.isSelected();
        final boolean initial = initialCommitCheck.isSelected();
        initButton.setEnabled(false);
        AsyncRunner.run(() -> host.client().initRepo(id, branch, ignore, initial), r -> {
            initButton.setEnabled(true);
            host.reportResult(r, "Initialized Git repository");
            if (r != null && r.ok()) {
                host.refreshAll();
            }
        }, err -> {
            initButton.setEnabled(true);
            host.onError(err);
        });
    }

    public JTextField getBranchField() {
        return branchField;
    }

    public JCheckBox getGitignoreCheck() {
        return gitignoreCheck;
    }

    public JCheckBox getInitialCommitCheck() {
        return initialCommitCheck;
    }

    public GitButton getInitButton() {
        return initButton;
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        Ui.applyChildren(this);
        applyRowThemes(this, p);
        repaint();
    }

    private void applyRowThemes(Component c, GitThemePalette p) {
        if (c instanceof JPanel panel && panel.getClientProperty("git.onboardRow") != null) {
            panel.setOpaque(true);
            panel.setBackground(p.surfaceElevated());
            JLabel mark = (JLabel) ((BorderLayout) panel.getLayout()).getLayoutComponent(BorderLayout.WEST);
            if (mark != null) {
                mark.setIcon(markIcon("safe".equals(panel.getClientProperty("git.onboardRow"))));
            }
        }
        if (c instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                applyRowThemes(child, p);
            }
        }
    }

    /** Rounded surface card. */
    private static final class Card extends JPanel {
        Card() {
            Ui.surface(this, Ui.Surface.NONE);
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            GitThemePalette p = GitThemePalette.current();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Ui.aa(g2);
                RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, 16, 16);
                g2.setColor(p.surface());
                g2.fill(shape);
                g2.setColor(p.border());
                g2.draw(shape);
            } finally {
                g2.dispose();
            }
        }
    }
}
