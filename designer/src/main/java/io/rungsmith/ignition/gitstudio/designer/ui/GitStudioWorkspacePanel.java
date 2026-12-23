package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentClaimResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictListResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.OverviewResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RepoSummary;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StatusResponse;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The Git Studio workbench with a responsive layout. Docked on the Designer's LEFT side (next to the Project Browser)
 * it behaves like a VS Code "Source Control" sidebar: width &lt; {@value #COMPACT_MAX_WIDTH}px shows the
 * <b>compact sidebar</b> (slim header + collapsible Agent worktrees / Changes / Branches / Commits sections that open
 * dialogs for reviews, diffs and commit details); width &ge; {@value #COMPACT_MAX_WIDTH}px shows the full
 * <b>expanded 3-pane workbench</b> &mdash; a sidebar plus a center area with the commit graph, the changes + diff, the
 * agent worktree review or the Visual Merge Conflict Resolver. Only {@link GitThemePalette} colours are applied
 * &mdash; the global LookAndFeel is never changed.
 */
public final class GitStudioWorkspacePanel extends JPanel implements Themed, WorkspaceHost {

    public static final String VIEW_GRAPH = "graph";
    public static final String VIEW_CHANGES = "changes";
    public static final String VIEW_REVIEW = "worktree-review";
    public static final String VIEW_CONFLICTS = "conflicts";

    /** Below this width the workbench renders the compact VS Code style sidebar. */
    public static final int COMPACT_MAX_WIDTH = 760;

    /** Responsive layout mode of the workbench. */
    public enum LayoutMode { COMPACT, EXPANDED }

    /** Legacy tab indexes kept for callers of {@link #selectTab(int)}. */
    public static final int TAB_GRAPH = 0;
    public static final int TAB_CHANGES = 1;
    public static final int TAB_REVIEW = 2;

    private static final String MODE_COMPACT = "compact";
    private static final String MODE_EXPANDED = "expanded";
    private static final String CARD_MAIN = "main";
    private static final String CARD_ONBOARDING = "onboarding";
    private static final int COMPACT_COMMIT_LIMIT = 60;

    private final GitStudioClient client;
    private final Supplier<String> projectNameSupplier;
    private final DesignerProjectReloader reloader;

    private final JComboBox<RepoSummary> repoCombo = Ui.customRenderer(new JComboBox<>());
    private final Pill branchPill;
    private final Pill enginePill;
    private final Pill protectedPill;
    private final Pill rescanPill;
    private final GitButton syncButton;
    private final GitButton rescanButton;
    private final GitButton refreshButton;
    private final GitButton reloadProjectButton;
    private final JComboBox<String> themeCombo = new JComboBox<>(new String[] {"Auto", "Light", "Dark"});
    private final GitButton syncIconButton;
    private final GitButton rescanIconButton;
    private final GitButton expandIconButton;
    private final GitButton themeIconButton;
    private final GitButton resolveConflictsButton;
    private final Banner conflictBanner = new Banner(Banner.Kind.DANGER);
    private final JPanel modePanel;
    private final CardLayout modeCards = new CardLayout();
    private final CompactSidebarPanel compactSidebar;
    private final ConflictResolverPanel conflictPanel;
    private final SshKeysPanel sshKeysPanel;
    private final JPanel north = Ui.panel(new javax.swing.BoxLayout(new JPanel(), javax.swing.BoxLayout.Y_AXIS), Ui.Surface.NONE);
    private final JLabel themeLabel = Ui.muted("Theme");
    private final Banner toastBanner = new Banner(Banner.Kind.NEUTRAL);
    private final Banner reloadBanner = new Banner(Banner.Kind.WARNING);
    private final JPanel topBar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final CardLayout rootCards = new CardLayout();
    private final JPanel rootPanel = Ui.panel(rootCards, Ui.Surface.BG);
    private final CardLayout viewCards = new CardLayout();
    private final JPanel viewPanel = Ui.panel(viewCards, Ui.Surface.BG);
    private final SidebarPanel sidebar;
    private final CommitGraphPanel graphPanel;
    private final ChangesPanel changesPanel;
    private final JPanel changesHost = Ui.panel(new BorderLayout(), Ui.Surface.BG);
    private final JPanel changesBackBar = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final AgentWorktreeReviewPanel reviewPanel;
    private final WorktreesPanel worktreesPanel;
    private final RemotesPanel remotesPanel;
    private final StashesPanel stashesPanel;
    private final EmptyRepoOnboardingPanel onboardingPanel;
    private final GitStatusBarWidget statusBarWidget = new GitStatusBarWidget();
    private final Timer toastTimer;
    private final Timer refreshTimer;
    private AutoCloseable themeHandle;

    private OverviewResponse overview;
    private RepoSummary summary;
    private String repoId;
    private String currentView = VIEW_GRAPH;
    private String reviewPath;
    private int overviewGeneration;
    private int sidebarGeneration;
    private boolean updatingRepoCombo;
    private boolean updatingThemeCombo;
    private boolean disposed;
    private int dirtyCount;
    private String rescannedAt;
    private List<BranchInfo> branches = List.of();
    private List<AgentWorktreeInfo> agents = List.of();
    private Runnable openStudioAction;
    private DesignerProjectReloader.ReloadResult lastReload;
    private JDialog syncDialog;
    private LayoutMode layoutMode = LayoutMode.EXPANDED;
    private LayoutMode forcedLayoutMode;
    private boolean popout;
    private int conflictCount;
    private boolean merging;
    private ConflictListResponse conflicts;
    private StatusResponse compactStatus;
    private GraphResponse compactGraph;
    private final List<ReviewWindow> reviews = new ArrayList<>();
    private final List<java.lang.ref.WeakReference<Window>> openWindows = new ArrayList<>();

    public GitStudioWorkspacePanel(GitStudioClient client) {
        this(client, () -> null, null);
    }

    public GitStudioWorkspacePanel(GitStudioClient client, Supplier<String> projectNameSupplier) {
        this(client, projectNameSupplier, null);
    }

    public GitStudioWorkspacePanel(GitStudioClient client, Supplier<String> projectNameSupplier,
                                   DesignerProjectReloader reloader) {
        super(new BorderLayout());
        this.client = client;
        this.projectNameSupplier = projectNameSupplier == null ? () -> null : projectNameSupplier;
        this.reloader = reloader == null ? DesignerProjectReloader.none() : reloader;

        branchPill = Pill.ofType("LOCAL_BRANCH", "\u2014", null);
        branchPill.setIcon(GitIcons.branch(12, GitThemePalette.current().pillColors("LOCAL_BRANCH").foreground()));
        enginePill = Pill.neutral("Git", null);
        protectedPill = Pill.danger("Protected mode", GitIcons.lock(11, GitThemePalette.current().danger()));
        protectedPill.setVisible(false);
        rescanPill = Pill.success("Gateway 8.3 Rescanned", GitIcons.refresh(11, GitThemePalette.current().success()));
        rescanPill.setVisible(false);

        syncButton = Ui.button("Sync & Remotes", c -> GitIcons.fetch(13, c), GitButton.Variant.DEFAULT, e -> showSyncDialog());
        rescanButton = Ui.button("Rescan", c -> GitIcons.refresh(13, c), GitButton.Variant.DEFAULT, e -> triggerRescan());
        refreshButton = Ui.button("Refresh", c -> GitIcons.refresh(13, c), GitButton.Variant.DEFAULT, e -> refreshAll());
        reloadProjectButton = Ui.button("Reload Designer Project", c -> GitIcons.refresh(12, c), GitButton.Variant.PRIMARY,
            e -> reloadDesignerProject());
        syncIconButton = Ui.button("", c -> GitIcons.fetch(14, c), GitButton.Variant.GHOST, e -> showSyncDialog());
        rescanIconButton = Ui.button("", c -> GitIcons.refresh(14, c), GitButton.Variant.GHOST, e -> triggerRescan());
        expandIconButton = Ui.button("", c -> GitIcons.expand(14, c), GitButton.Variant.GHOST, e -> popOut());
        themeIconButton = Ui.button("", c -> GitIcons.theme(14, c), GitButton.Variant.GHOST, e -> cycleTheme());
        resolveConflictsButton = Ui.button("Resolve Merge Conflicts", GitButton.Variant.DANGER,
            e -> openConflictResolver());
        syncIconButton.setToolTipText("Sync & Remotes");
        rescanIconButton.setToolTipText("Rescan the Gateway");
        expandIconButton.setToolTipText("Expand \u2014 open the full Git Studio workbench in its own window");
        themeIconButton.setToolTipText("Theme: Auto / Light / Dark");
        syncIconButton.setName("syncIconButton");
        rescanIconButton.setName("rescanIconButton");
        expandIconButton.setName("expandButton");
        themeIconButton.setName("themeButton");
        resolveConflictsButton.setName("resolveConflictsButton");
        syncButton.setName("syncButton");
        rescanButton.setName("rescanButton");
        refreshButton.setName("refreshButton");
        reloadProjectButton.setName("reloadProjectButton");

        graphPanel = new CommitGraphPanel(this);
        changesPanel = new ChangesPanel(this);
        worktreesPanel = new WorktreesPanel(this);
        remotesPanel = new RemotesPanel(this);
        stashesPanel = new StashesPanel(this);
        onboardingPanel = new EmptyRepoOnboardingPanel(this);
        reviewPanel = new AgentWorktreeReviewPanel(this, () -> showView(VIEW_GRAPH));
        conflictPanel = new ConflictResolverPanel(this, () -> showView(VIEW_GRAPH));
        sshKeysPanel = new SshKeysPanel(this);
        compactSidebar = new CompactSidebarPanel(new CompactSidebarPanel.Callbacks() {
            @Override public void openReview(AgentWorktreeInfo info) { openAgentReview(info); }
            @Override public void claimAgent() { claimAgentDialog(); }
            @Override public void quickCommit(String message) { GitStudioWorkspacePanel.this.quickCommit(message); }
            @Override public void openFile(FileChange file) { openDiffDialog(file); }
            @Override public void stage(List<String> paths, boolean all) { stagePaths(paths, all); }
            @Override public void unstage(List<String> paths, boolean all) { unstagePaths(paths, all); }
            @Override public void switchBranch(BranchInfo branch) { GitStudioWorkspacePanel.this.switchBranch(branch.name()); }
            @Override public void newBranch() { graphPanel.newBranchHere(null); }
            @Override public void openCommit(CommitInfo commit) { openCommitDialog(commit); }
        });
        sidebar = new SidebarPanel(new SidebarPanel.Callbacks() {
            @Override public void showChanges() { showView(VIEW_CHANGES); }
            @Override public void quickCommit(String message) { GitStudioWorkspacePanel.this.quickCommit(message); }
            @Override public void claimAgent() { claimAgentDialog(); }
            @Override public void openReview(AgentWorktreeInfo info) { openAgentReview(info); }
            @Override public void switchBranch(BranchInfo branch) { GitStudioWorkspacePanel.this.switchBranch(branch.name()); }
            @Override public void newBranch() { graphPanel.newBranchHere(null); }
        });

        // repo combo
        repoCombo.setRenderer(new RepoRenderer());
        repoCombo.setPrototypeDisplayValue(new RepoSummary("project:prototype-project-name", "prototype-project-name", "PROJECT",
            "", true, "", "", false, 0, 0, 0, 0, 0, 0, true, false));
        repoCombo.addActionListener(e -> {
            if (!updatingRepoCombo && repoCombo.getSelectedItem() instanceof RepoSummary r) {
                selectRepoInternal(r.id());
            }
        });
        themeCombo.addActionListener(e -> {
            if (!updatingThemeCombo) {
                GitThemePalette.setOverrideMode(switch (themeCombo.getSelectedIndex()) {
                    case 1 -> GitThemePalette.ThemeMode.LIGHT;
                    case 2 -> GitThemePalette.ThemeMode.DARK;
                    default -> GitThemePalette.ThemeMode.AUTO;
                });
            }
        });
        syncThemeCombo();

        // theme combo: never truncated to "..." (prototype value + explicit width)
        themeCombo.setPrototypeDisplayValue("Light  ");
        Dimension themeSize = new Dimension(94, 28);
        themeCombo.setPreferredSize(themeSize);
        themeCombo.setMinimumSize(themeSize);
        themeCombo.setName("themeCombo");
        repoCombo.setMinimumSize(new Dimension(96, 26));

        buildTopBar(false);

        // inline banner offering the Designer project reload when unsaved edits blocked it
        reloadBanner.setVisible(false);
        reloadBanner.trailing().add(reloadProjectButton);
        // prominent red "Resolve N Merge Conflicts" banner (both layout modes)
        conflictBanner.setText("Merge conflicts");
        conflictBanner.trailing().add(resolveConflictsButton);
        conflictBanner.setVisible(false);
        north.setLayout(new javax.swing.BoxLayout(north, javax.swing.BoxLayout.Y_AXIS));
        for (javax.swing.JComponent c : new javax.swing.JComponent[] {topBar, conflictBanner, reloadBanner}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            north.add(c);
        }

        // center views
        GitButton back = Ui.button("Commit tree", GitButton.Variant.GHOST, e -> showView(VIEW_GRAPH));
        back.setName("backToGraph");
        JPanel backLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        backLeft.add(back);
        backLeft.add(Ui.bold(Ui.label("Working tree changes")));
        changesBackBar.add(backLeft, BorderLayout.WEST);
        changesHost.add(changesBackBar, BorderLayout.NORTH);
        changesHost.add(changesPanel, BorderLayout.CENTER);
        viewPanel.add(graphPanel, VIEW_GRAPH);
        viewPanel.add(changesHost, VIEW_CHANGES);
        viewPanel.add(reviewPanel, VIEW_REVIEW);
        viewPanel.add(conflictPanel, VIEW_CONFLICTS);
        viewCards.show(viewPanel, VIEW_GRAPH);

        JPanel expanded = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        expanded.add(sidebar, BorderLayout.WEST);
        expanded.add(viewPanel, BorderLayout.CENTER);
        modePanel = Ui.panel(modeCards, Ui.Surface.BG);
        modePanel.add(expanded, MODE_EXPANDED);
        modePanel.add(compactSidebar, MODE_COMPACT);
        modeCards.show(modePanel, MODE_EXPANDED);
        JPanel main = modePanel;

        rootPanel.add(main, CARD_MAIN);
        rootPanel.add(onboardingPanel, CARD_ONBOARDING);
        rootCards.show(rootPanel, CARD_MAIN);

        toastBanner.setText("Ready");
        toastBanner.trailing().add(rescanPill);

        add(north, BorderLayout.NORTH);
        add(rootPanel, BorderLayout.CENTER);
        add(toastBanner, BorderLayout.SOUTH);

        statusBarWidget.setHandler(new GitStatusBarWidget.Handler() {
            @Override
            public void openStudio() {
                openStudioFrame();
            }

            @Override
            public void openReview(AgentWorktreeInfo worktree) {
                openStudioFrame();
                openAgentReview(worktree);
            }

            @Override
            public void switchBranch(String branchName) {
                GitStudioWorkspacePanel.this.switchBranch(branchName);
            }

            @Override
            public void quickCommit() {
                quickCommitDialog();
            }
        });

        toastTimer = new Timer(9000, e -> clearToast());
        toastTimer.setRepeats(false);
        refreshTimer = new Timer(450, e -> refreshAll());
        refreshTimer.setRepeats(false);
        themeHandle = GitThemePalette.installLafListener(() -> Ui.onEdt(this::onThemeChanged));

        // docked LEFT (380x720) next to the Project Browser; widening it past 760px switches to the 3-pane workbench
        setPreferredSize(new Dimension(380, 720));
        setMinimumSize(new Dimension(300, 240));
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                updateLayoutModeForWidth(getWidth());
            }
        });
        applyTheme();
    }

    // ------------------------------------------------------------------ responsive layout

    /** Re-evaluates the layout mode right before children are laid out (also works for offscreen rendering). */
    @Override
    public void doLayout() {
        updateLayoutModeForWidth(getWidth());
        super.doLayout();
    }

    /** {@code width < 760} = compact VS Code sidebar, otherwise the expanded 3-pane workbench. */
    void updateLayoutModeForWidth(int width) {
        if (forcedLayoutMode != null) {
            if (layoutMode != forcedLayoutMode) {
                setLayoutMode(forcedLayoutMode);
            }
            return;
        }
        if (width <= 0) {
            return;   // not laid out yet: keep the current mode
        }
        LayoutMode wanted = width < COMPACT_MAX_WIDTH ? LayoutMode.COMPACT : LayoutMode.EXPANDED;
        if (wanted != layoutMode) {
            setLayoutMode(wanted);
        }
    }

    /** Switches the layout mode immediately (cards, top bar, data for the compact sections). */
    public void setLayoutMode(LayoutMode mode) {
        if (mode == null || mode == layoutMode) {
            return;
        }
        layoutMode = mode;
        updateConflictBannerVisibility();
        modeCards.show(modePanel, mode == LayoutMode.COMPACT ? MODE_COMPACT : MODE_EXPANDED);
        buildTopBar(mode == LayoutMode.COMPACT);
        applyTheme();
        if (mode == LayoutMode.COMPACT && repoId != null) {
            loadSidebarData();
        }
        revalidate();
        repaint();
    }

    public LayoutMode getLayoutMode() {
        return layoutMode;
    }

    public boolean isCompact() {
        return layoutMode == LayoutMode.COMPACT;
    }

    /** Pins the layout mode regardless of the width (null restores the width based behaviour). */
    public void setForcedLayoutMode(LayoutMode mode) {
        this.forcedLayoutMode = mode;
        if (mode != null) {
            setLayoutMode(mode);
        } else {
            updateLayoutModeForWidth(getWidth());
        }
    }

    /** Re-populates the header bar: compact = repo + icon buttons / branch pills; expanded = classic single row. */
    private void buildTopBar(boolean compact) {
        topBar.removeAll();
        if (compact) {
            topBar.setLayout(new BorderLayout(0, 6));
            JPanel row1 = Ui.panel(new BorderLayout(6, 0), Ui.Surface.NONE);
            row1.add(new JLabel(GitIcons.sidebar(16)), BorderLayout.WEST);
            row1.add(repoCombo, BorderLayout.CENTER);
            JPanel icons = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 1, 0), Ui.Surface.NONE);
            icons.add(syncIconButton);
            icons.add(rescanIconButton);
            if (!popout) {
                icons.add(expandIconButton);
            }
            icons.add(themeIconButton);
            row1.add(icons, BorderLayout.EAST);
            JPanel row2 = Ui.panel(new FlowLayout(FlowLayout.LEFT, 6, 0), Ui.Surface.NONE);
            row2.add(branchPill);
            row2.add(enginePill);
            row2.add(protectedPill);
            topBar.add(row1, BorderLayout.NORTH);
            topBar.add(row2, BorderLayout.CENTER);
        } else {
            topBar.setLayout(new BorderLayout());
            JPanel left = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
            left.add(new JLabel(GitIcons.gitLogo(18)));
            left.add(repoCombo);
            left.add(branchPill);
            left.add(enginePill);
            left.add(protectedPill);
            JPanel right = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 6, 0), Ui.Surface.NONE);
            right.add(syncButton);
            right.add(rescanButton);
            right.add(refreshButton);
            right.add(themeLabel);
            right.add(themeCombo);
            topBar.add(left, BorderLayout.WEST);
            topBar.add(right, BorderLayout.EAST);
        }
        Ui.applyChildren(topBar);
        topBar.revalidate();
        topBar.repaint();
    }

    private void cycleTheme() {
        GitThemePalette.ThemeMode next = switch (GitThemePalette.getOverrideMode()) {
            case AUTO -> GitThemePalette.ThemeMode.LIGHT;
            case LIGHT -> GitThemePalette.ThemeMode.DARK;
            default -> GitThemePalette.ThemeMode.AUTO;
        };
        setThemeMode(next);
        toast(ToastKind.INFO, "Theme: " + (next == GitThemePalette.ThemeMode.AUTO ? "Auto" : next == GitThemePalette.ThemeMode.LIGHT ? "Light" : "Dark"));
    }

    // ------------------------------------------------------------------ WorkspaceHost

    @Override
    public GitStudioClient client() {
        return client;
    }

    @Override
    public String repoId() {
        return repoId;
    }

    @Override
    public Component dialogParent() {
        return this;
    }

    @Override
    public String currentBranch() {
        return summary == null || summary.detachedHead() ? null : summary.branch();
    }

    @Override
    public void toast(ToastKind kind, String message) {
        if (disposed) {
            return;
        }
        Banner.Kind bk = switch (kind == null ? ToastKind.INFO : kind) {
            case SUCCESS -> Banner.Kind.SUCCESS;
            case WARNING -> Banner.Kind.WARNING;
            case ERROR -> Banner.Kind.DANGER;
            default -> Banner.Kind.INFO;
        };
        toastBanner.setKind(bk);
        toastBanner.setText(message);
        toastTimer.setInitialDelay(kind == ToastKind.ERROR || kind == ToastKind.WARNING ? 14000 : 8000);
        toastTimer.restart();
    }

    private void clearToast() {
        toastBanner.setKind(Banner.Kind.NEUTRAL);
        toastBanner.setText("Ready");
    }

    @Override
    public void noteRescanned() {
        rescannedAt = Fmt.clock(System.currentTimeMillis());
        rescanPill.setText("Gateway 8.3 Rescanned \u00b7 " + rescannedAt);
        rescanPill.setVisible(true);
        toastBanner.revalidate();
        toastBanner.repaint();
    }

    @Override
    public void refreshAll() {
        loadOverview();
    }

    @Override
    public void afterLiveFilesChanged(ActionResponse r, String successMessage) {
        reportResult(r, successMessage);
        if (r == null || !r.ok()) {
            return;
        }
        DesignerProjectReloader.ReloadResult result = reloader.reloadIfClean();
        applyReloadResult(result, successMessage);
        refreshAll();
    }

    @Override
    public void openAgentReview(String worktreePath) {
        for (AgentWorktreeInfo info : agents) {
            if (info.worktree() != null && info.worktree().path() != null && info.worktree().path().equals(worktreePath)) {
                openAgentReview(info);
                return;
            }
        }
        toast(ToastKind.WARNING, "Agent worktree not found: " + worktreePath);
    }

    // ------------------------------------------------------------------ Designer project reload

    private void applyReloadResult(DesignerProjectReloader.ReloadResult result, String what) {
        lastReload = result;
        if (result.reloaded()) {
            reloadBanner.setVisible(false);
            toast(ToastKind.SUCCESS, (what == null ? "Done" : what) + " \u00b7 " + result.message());
        } else if (result.blockedByUnknownState()) {
            reloadBanner.setKind(Banner.Kind.WARNING);
            reloadBanner.setText(result.message());
            reloadBanner.setVisible(true);
            toast(ToastKind.WARNING, (what == null ? "Done" : what) + " \u2014 " + result.message());
        } else if (result.unsavedCount() > 0) {
            reloadBanner.setKind(Banner.Kind.WARNING);
            reloadBanner.setText(result.message() + " (" + Fmt.plural(result.unsavedCount(), "unsaved change") + ")");
            reloadBanner.setVisible(true);
            toast(ToastKind.WARNING, (what == null ? "Done" : what) + " \u2014 Designer project not reloaded yet");
        } else if (reloader.isAvailable()) {
            toast(ToastKind.WARNING, result.message());
        }
        revalidate();
        repaint();
    }

    /** Re-attempts the Designer project reload (the banner's "Reload Designer Project" button). */
    public void reloadDesignerProject() {
        applyReloadResult(reloader.reloadIfClean(), "Reload requested");
    }

    public DesignerProjectReloader.ReloadResult getLastReload() {
        return lastReload;
    }

    public Banner getReloadBanner() {
        return reloadBanner;
    }

    public GitButton getReloadProjectButton() {
        return reloadProjectButton;
    }

    // ------------------------------------------------------------------ overview loading

    private void loadOverview() {
        final int gen = ++overviewGeneration;
        AsyncRunner.run(client::overview, ov -> {
            if (disposed || gen != overviewGeneration) {
                return;
            }
            applyOverview(ov);
        }, err -> {
            if (!disposed && gen == overviewGeneration) {
                onError(err);
            }
        });
    }

    private void applyOverview(OverviewResponse ov) {
        this.overview = ov;
        List<RepoSummary> repos = ov == null || ov.repos() == null ? List.of() : ov.repos();
        updatingRepoCombo = true;
        try {
            repoCombo.setModel(new DefaultComboBoxModel<>(repos.toArray(new RepoSummary[0])));
            String target = repoId;
            if (target == null || findRepo(repos, target) == null) {
                target = preferredRepoId(repos);
            }
            if (!java.util.Objects.equals(repoId, target)) {
                closeReviews();
            }
            repoId = target;
            RepoSummary selected = findRepo(repos, target);
            if (selected != null) {
                repoCombo.setSelectedItem(selected);
            }
            this.summary = selected;
        } finally {
            updatingRepoCombo = false;
        }
        if (ov != null) {
            enginePill.setText(Fmt.engineLabel(ov.engine() == null ? null : ov.engine().engineType(),
                ov.engine() == null ? null : ov.engine().gitVersion()));
            enginePill.setToolTipText(ov.engine() == null ? null : ov.engine().notes());
            protectedPill.setVisible(ov.protectedMode());
            remotesPanel.setDesigners(ov.activeDesigners());
        }
        applySummary();
    }

    private static RepoSummary findRepo(List<RepoSummary> repos, String id) {
        for (RepoSummary r : repos) {
            if (r.id().equals(id)) {
                return r;
            }
        }
        return null;
    }

    private String preferredRepoId(List<RepoSummary> repos) {
        String project = projectNameSupplier.get();
        if (project != null && !project.isBlank()) {
            String candidate = Constants.PROJECT_REPO_PREFIX + project;
            if (findRepo(repos, candidate) != null) {
                return candidate;
            }
        }
        if (findRepo(repos, Constants.GATEWAY_DATA_REPO_ID) != null) {
            return Constants.GATEWAY_DATA_REPO_ID;
        }
        return repos.isEmpty() ? null : repos.get(0).id();
    }

    private void selectRepoInternal(String id) {
        if (id == null || id.equals(repoId)) {
            return;
        }
        closeReviews();
        repoId = id;
        reviewPath = null;
        graphPanel.clearSelection();
        applyConflicts(null);
        showView(VIEW_GRAPH);
        loadOverview();
    }

    /** Programmatic repository selection (tests / hook). */
    public void selectRepo(String id) {
        selectRepoInternal(id);
    }

    private void applySummary() {
        RepoSummary s = summary;
        if (s == null) {
            branchPill.setText("\u2014");
            dirtyCount = 0;
            sidebar.setWorkingTree(0);
            statusBarWidget.update(GitStatusBarWidget.State.empty());
            rootCards.show(rootPanel, CARD_MAIN);
            return;
        }
        if (!s.initialized()) {
            onboardingPanel.setRepo(s);
            branchPill.setText("not initialized");
            dirtyCount = 0;
            sidebar.setWorkingTree(0);
            setActionsEnabled(false);
            statusBarWidget.update(GitStatusBarWidget.State.empty());
            rootCards.show(rootPanel, CARD_ONBOARDING);
            repaint();
            return;
        }
        setActionsEnabled(true);
        rootCards.show(rootPanel, CARD_MAIN);
        String branch = s.detachedHead() ? "detached @ " + Fmt.shortSha(s.headSha()) : s.branch();
        StringBuilder text = new StringBuilder(branch == null ? "\u2014" : branch);
        if (s.ahead() > 0) text.append("  \u2191").append(s.ahead());
        if (s.behind() > 0) text.append("  \u2193").append(s.behind());
        branchPill.setText(text.toString());
        dirtyCount = s.stagedCount() + s.unstagedCount() + s.untrackedCount();
        sidebar.setWorkingTree(dirtyCount);
        pushWidgetState();
        refreshPanels();
        topBar.revalidate();
        repaint();
    }

    private void setActionsEnabled(boolean enabled) {
        syncButton.setEnabled(enabled);
        rescanButton.setEnabled(true);
        statusBarWidget.setPillEnabled(enabled);
    }

    private void refreshPanels() {
        graphPanel.refresh();
        changesPanel.refresh();
        worktreesPanel.refresh();
        remotesPanel.refresh();
        stashesPanel.refresh();
        loadSidebarData();
    }

    private record SidebarData(List<BranchInfo> branches, List<AgentWorktreeInfo> agents, ConflictListResponse conflicts,
                               StatusResponse status, GraphResponse graph) {}

    private void loadSidebarData() {
        final String repo = repoId;
        if (repo == null) {
            return;
        }
        final boolean compact = layoutMode == LayoutMode.COMPACT;
        final int gen = ++sidebarGeneration;
        AsyncRunner.run(() -> {
            List<BranchInfo> b = client.branches(repo);
            List<AgentWorktreeInfo> a;
            try {
                a = client.agentWorktrees(repo);
            } catch (RuntimeException ex) {
                a = null;   // A failed lookup is not evidence that a worktree was removed.
            }
            ConflictListResponse c;
            try {
                c = client.conflicts(repo);
            } catch (RuntimeException ex) {
                c = null;        // older Gateway module without the conflicts API
            }
            StatusResponse st = null;
            GraphResponse gr = null;
            if (compact) {
                try {
                    st = client.status(repo, true);
                    gr = client.graph(repo, COMPACT_COMMIT_LIMIT, null, null);
                } catch (RuntimeException ex) {
                    // best effort: the compact sections stay empty
                }
            }
            return new SidebarData(b == null ? List.of() : b, a, c, st, gr);
        }, data -> {
            if (disposed || gen != sidebarGeneration || !repo.equals(repoId)) {
                return;
            }
            branches = data.branches();
            if (data.agents() != null) {
                agents = data.agents();
                for (ReviewWindow review : reviews) {
                    AgentWorktreeInfo fresh = findAgent(review.path);
                    if (fresh == null) {
                        review.panel.showCleanedUp();
                    } else {
                        review.panel.show(fresh);
                    }
                }
            }
            sidebar.setBranches(branches);
            sidebar.setAgents(agents);
            compactSidebar.setBranches(branches);
            compactSidebar.setAgents(agents);
            if (data.status() != null || data.graph() != null) {
                compactStatus = data.status();
                compactGraph = data.graph();
                compactSidebar.setStatus(compactStatus);
                compactSidebar.setGraph(compactGraph);
            }
            applyConflicts(data.conflicts());
            pushWidgetState();
            if (data.agents() != null && VIEW_REVIEW.equals(currentView) && reviewPath != null) {
                AgentWorktreeInfo fresh = findAgent(reviewPath);
                if (fresh == null) {
                    showView(VIEW_GRAPH);
                } else {
                    reviewPanel.show(fresh);
                }
            }
        }, err -> {
            // sidebar data is best-effort; the graph/changes panels report their own errors
        });
    }

    private void updateConflictBannerVisibility() {
        boolean resolverVisible = !isCompact() && VIEW_CONFLICTS.equals(currentView);
        conflictBanner.setVisible(!resolverVisible && (conflictCount > 0 || merging));
    }

    private void applyConflicts(ConflictListResponse response) {
        this.conflicts = response;
        int n = response == null || response.conflicts() == null ? 0 : response.conflicts().size();
        boolean mergingNow = response != null && response.merging();
        this.conflictCount = n;
        this.merging = mergingNow;
        if (n > 0) {
            conflictBanner.setKind(Banner.Kind.DANGER);
            conflictBanner.setText("Merge conflicts");
            resolveConflictsButton.setText("Resolve " + n + (n == 1 ? " Merge Conflict" : " Merge Conflicts"));
            resolveConflictsButton.setVariant(GitButton.Variant.DANGER);
        } else if (mergingNow) {
            conflictBanner.setKind(Banner.Kind.WARNING);
            conflictBanner.setText("Merge in progress");
            resolveConflictsButton.setText("Complete Merge");
            resolveConflictsButton.setVariant(GitButton.Variant.PRIMARY);
        }
        updateConflictBannerVisibility();
        if (VIEW_CONFLICTS.equals(currentView)) {
            conflictPanel.setConflicts(response);
        }
        north.revalidate();
        repaint();
    }

    private AgentWorktreeInfo findAgent(String path) {
        for (AgentWorktreeInfo a : agents) {
            if (a.worktree() != null && path.equals(a.worktree().path())) {
                return a;
            }
        }
        return null;
    }

    private void pushWidgetState() {
        RepoSummary s = summary;
        if (s == null || !s.initialized()) {
            statusBarWidget.update(GitStatusBarWidget.State.empty());
            return;
        }
        String branch = s.detachedHead() ? Fmt.shortSha(s.headSha()) : s.branch();
        statusBarWidget.update(new GitStatusBarWidget.State(branch, s.detachedHead(), dirtyCount, s.ahead(), s.behind(),
            branches, agents));
    }

    /** Debounced refresh used by Gateway push notifications and project saves. */
    public void requestDebouncedRefresh() {
        if (disposed) {
            return;
        }
        Ui.onEdt(refreshTimer::restart);
    }

    /** Runs a Gateway rescan for the selected repository. */
    public void triggerRescan() {
        if (repoId == null) {
            return;
        }
        final String id = repoId;
        AsyncRunner.run(() -> client.rescan(id), (ActionResponse r) -> {
            reportResult(r, "Rescan complete");
            if (r != null && r.ok()) {
                refreshAll();
            }
        }, this::onError);
    }

    // ------------------------------------------------------------------ views

    /** Shows {@code "graph"}, {@code "changes"}, {@code "worktree-review"} or {@code "conflicts"} in the center area. */
    public void showView(String view) {
        String target = VIEW_CHANGES.equals(view) || VIEW_REVIEW.equals(view) || VIEW_CONFLICTS.equals(view) ? view : VIEW_GRAPH;
        currentView = target;
        updateConflictBannerVisibility();
        viewCards.show(viewPanel, target);
        sidebar.setChangesViewActive(VIEW_CHANGES.equals(target));
        if (!VIEW_REVIEW.equals(target)) {
            reviewPath = null;
            sidebar.selectWorktree(null);
        }
        Component visible = switch (target) {
            case VIEW_CHANGES -> changesPanel;
            case VIEW_REVIEW -> reviewPanel;
            case VIEW_CONFLICTS -> conflictPanel;
            default -> graphPanel;
        };
        if (visible instanceof Themed themed) {
            themed.applyTheme();
        }
        revalidate();
        repaint();
    }

    public String getCurrentView() {
        return currentView;
    }

    /** Legacy tab selection: 0 = graph, 1 = changes, 2 = agent worktree review. */
    public void selectTab(int index) {
        switch (index) {
            case TAB_CHANGES -> showView(VIEW_CHANGES);
            case TAB_REVIEW -> {
                if (reviewPath != null || !agents.isEmpty()) {
                    openAgentReview(reviewPath != null && findAgent(reviewPath) != null ? findAgent(reviewPath) : agents.get(0));
                }
            }
            default -> showView(VIEW_GRAPH);
        }
    }

    public int getSelectedTab() {
        return switch (currentView) {
            case VIEW_CHANGES -> TAB_CHANGES;
            case VIEW_REVIEW -> TAB_REVIEW;
            default -> TAB_GRAPH;
        };
    }

    /** Opens the Agent Worktree Review for {@code info}. */
    public void openAgentReview(AgentWorktreeInfo info) {
        if (info == null || info.worktree() == null) {
            return;
        }
        if (layoutMode == LayoutMode.COMPACT) {
            openReviewDialog(info);   // the compact sidebar has no center area: review opens in its own window
            return;
        }
        reviewPath = info.worktree().path();
        reviewPanel.show(info);
        showView(VIEW_REVIEW);
        reviewPath = info.worktree().path();
        sidebar.selectWorktree(reviewPath);
    }

    // ------------------------------------------------------------------ actions

    /** Checks out {@code name}, rescans the Gateway and reloads the Designer project. */
    public void switchBranch(String name) {
        if (repoId == null || name == null) {
            return;
        }
        final String repo = repoId;
        SafetyDialogHelper.run(this, force -> client.checkoutBranch(repo, name, force),
            r -> afterLiveFilesChanged(r, "Switched to " + name), this::onError);
    }

    /** Stages everything and commits with {@code message} (sidebar quick commit / status bar quick commit). */
    public void quickCommit(String message) {
        if (repoId == null || message == null || message.isBlank()) {
            return;
        }
        final String repo = repoId;
        final String msg = message.trim();
        SafetyDialogHelper.run(this, force -> client.stage(repo, List.of(), true, force), stageResult -> {
            if (stageResult == null || !stageResult.ok()) {
                reportResult(stageResult, "Staged");
                return;
            }
            AsyncRunner.run(() -> client.commit(repo, msg, false, null, null), r -> {
                reportResult(r, "Committed");
                if (r != null && r.ok()) {
                    sidebar.clearCommitMessage();
                    compactSidebar.clearCommitMessage();
                    refreshAll();
                }
            }, this::onError);
        }, this::onError);
    }

    private void quickCommitDialog() {
        if (dirtyCount == 0) {
            toast(ToastKind.INFO, "Nothing to commit \u2014 the working tree is clean");
            return;
        }
        String message = GitDialogs.promptText(this, "Quick Commit",
            "Message (" + Fmt.plural(dirtyCount, "change") + ")", "", "Commit");
        if (message != null && !message.isBlank()) {
            quickCommit(message);
        }
    }

    private void stagePaths(List<String> paths, boolean all) {
        if (repoId == null) {
            return;
        }
        final String repo = repoId;
        SafetyDialogHelper.run(this, force -> client.stage(repo, paths, all, force), r -> {
            reportResult(r, all ? "Staged all changes" : "Staged " + Fmt.plural(paths.size(), "file"));
            refreshAll();
        }, this::onError);
    }

    private void unstagePaths(List<String> paths, boolean all) {
        if (repoId == null) {
            return;
        }
        final String repo = repoId;
        AsyncRunner.run(() -> client.unstage(repo, paths, all), r -> {
            reportResult(r, all ? "Unstaged all changes" : "Unstaged " + Fmt.plural(paths.size(), "file"));
            refreshAll();
        }, this::onError);
    }

    // ------------------------------------------------------------------ dialogs (compact sidebar + pop-out)

    /** Opens {@code content} in a window (replaceable for tests) and disposes it with the window. */
    private Window showPanelWindow(String title, JComponent content, Dimension size, Runnable onClosed) {
        Window window = GitDialogs.showWindow(this, title, content, size);
        if (window != null) {
            openWindows.add(new java.lang.ref.WeakReference<>(window));
            window.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosed(java.awt.event.WindowEvent e) {
                    if (onClosed != null) {
                        onClosed.run();
                    }
                }
            });
        }
        return window;
    }

    private static final Dimension DIALOG_REVIEW = new Dimension(1100, 720);
    private static final Dimension DIALOG_DIFF = new Dimension(1000, 640);

    /** Agent Worktree Review in its own window (compact sidebar: click an agent). */
    public AgentWorktreeReviewPanel openReviewDialog(AgentWorktreeInfo info) {
        if (disposed || info == null || info.worktree() == null || info.worktree().path() == null) {
            return null;
        }
        ReviewWindow review = new ReviewWindow(info);
        reviews.add(review);
        return review.panel;
    }

    private final class ReviewWindow {
        private final String path;
        private final AgentWorktreeReviewPanel panel;
        private final Window window;

        ReviewWindow(AgentWorktreeInfo info) {
            path = info.worktree().path();
            panel = new AgentWorktreeReviewPanel(GitStudioWorkspacePanel.this, this::close, true);
            panel.show(info);
            window = showPanelWindow("Agent Worktree \u2014 " + AgentUi.task(info), panel, DIALOG_REVIEW, this::detach);
        }

        void close() {
            detach();
            if (window != null) {
                window.dispose();
            }
        }

        void detach() {
            if (reviews.remove(this)) {
                panel.dispose();
            }
        }
    }

    private void closeReviews() {
        // Review actions use the host's current repository. Never carry them across a switch.
        List.copyOf(reviews).forEach(ReviewWindow::close);
        agents = List.of();
    }

    /** Diff of a changed file in its own window (compact sidebar: click a file). */
    public DiffViewerPanel openDiffDialog(FileChange file) {
        if (file == null || repoId == null) {
            return null;
        }
        DiffViewerPanel viewer = new DiffViewerPanel();
        if (file.sensitive()) {
            viewer.showMessage("sensitive", "Sensitive file", file.path() + " is hidden ("
                + (file.sensitiveReason() == null ? "may contain secrets" : file.sensitiveReason()) + ").", Ui.Tone.WARNING);
        } else {
            final String repo = repoId;
            viewer.showLoading(file.path());
            AsyncRunner.run(() -> client.diff(repo, file.path(), file.staged(), null, null), viewer::showDiff,
                err -> viewer.showError(file.path(), err.getMessage()));
        }
        showPanelWindow("Diff \u2014 " + file.path(), viewer, DIALOG_DIFF, viewer::dispose);
        return viewer;
    }

    /** Commit Inspector + diff in its own window (compact sidebar: click a commit). */
    public CommitDetailPanel openCommitDialog(CommitInfo commit) {
        if (commit == null || repoId == null) {
            return null;
        }
        CommitDetailPanel panel = new CommitDetailPanel(this, commit.sha());
        panel.load();
        showPanelWindow("Commit " + commit.shortSha() + " \u2014 " + commit.subject(), panel, DIALOG_REVIEW, panel::dispose);
        return panel;
    }

    /** Opens the Visual Merge Conflict Resolver (center view when expanded, a window when compact). */
    @Override
    public void openConflictResolver() {
        if (disposed || repoId == null) {
            return;
        }
        if (layoutMode == LayoutMode.COMPACT) {
            Window[] holder = new Window[1];
            ConflictResolverPanel resolver = new ConflictResolverPanel(this, () -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
            });
            resolver.refresh();
            holder[0] = showPanelWindow("Resolve Merge Conflicts", resolver, new Dimension(1200, 760), resolver::dispose);
            return;
        }
        showView(VIEW_CONFLICTS);
        conflictPanel.refresh();
    }

    private PopOutFactory popOutFactory;

    /** Creates the workspace shown by {@link #popOut()}; the Designer hook / tests can replace it. */
    @FunctionalInterface
    public interface PopOutFactory {
        GitStudioWorkspacePanel create();
    }

    public void setPopOutFactory(PopOutFactory factory) {
        this.popOutFactory = factory;
    }

    /**
     * "Expand": opens the full 3-pane workbench in its own spacious window (a second, always-expanded workspace bound
     * to the same Gateway client and Designer project reloader).
     */
    public GitStudioWorkspacePanel popOut() {
        GitStudioWorkspacePanel big = popOutFactory != null ? popOutFactory.create()
            : new GitStudioWorkspacePanel(client, projectNameSupplier, reloader);
        big.popout = true;
        big.setForcedLayoutMode(LayoutMode.EXPANDED);
        big.repoId = repoId;
        big.refreshAll();
        java.awt.Dimension screen = java.awt.GraphicsEnvironment.isHeadless() ? new Dimension(1600, 1000)
            : java.awt.Toolkit.getDefaultToolkit().getScreenSize();
        Dimension size = new Dimension(Math.min(1440, (int) (screen.width * 0.9)), Math.min(900, (int) (screen.height * 0.9)));
        showPanelWindow("Git Studio", big, size, big::dispose);
        return big;
    }

    private void claimAgentDialog() {
        JComboBox<String> agentCombo = new JComboBox<>(new String[] {"claude", "codex", "gemini", "human"});
        JTextField taskField = new JTextField(26);
        JPanel body = Ui.panel(new java.awt.GridBagLayout(), Ui.Surface.NONE);
        java.awt.GridBagConstraints c = new java.awt.GridBagConstraints();
        c.insets = new java.awt.Insets(4, 0, 4, 10);
        c.anchor = java.awt.GridBagConstraints.WEST;
        body.add(Ui.muted("Agent"), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = java.awt.GridBagConstraints.HORIZONTAL;
        c.insets = new java.awt.Insets(4, 0, 4, 0);
        body.add(agentCombo, c);
        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        c.fill = java.awt.GridBagConstraints.NONE;
        c.insets = new java.awt.Insets(4, 0, 4, 10);
        body.add(Ui.muted("Task"), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = java.awt.GridBagConstraints.HORIZONTAL;
        c.insets = new java.awt.Insets(4, 0, 4, 0);
        body.add(taskField, c);
        if (!GitDialogs.confirm(this, "Claim agent worktree", body, "Claim", false)) {
            return;
        }
        String task = taskField.getText().trim();
        if (task.isEmpty()) {
            toast(ToastKind.INFO, "Describe the task so the review can show it");
            return;
        }
        claimAgent(String.valueOf(agentCombo.getSelectedItem()), task);
    }

    /** Claims a fresh agent worktree and opens its review. */
    public void claimAgent(String agentName, String task) {
        if (repoId == null) {
            return;
        }
        final String repo = repoId;
        AsyncRunner.run(() -> client.claimAgentWorktree(repo, agentName, task, null, null, null), (AgentClaimResponse r) -> {
            if (r == null || !r.ok()) {
                toast(ToastKind.ERROR, r == null || r.message() == null ? "Could not claim a worktree" : r.message());
                return;
            }
            toast(ToastKind.SUCCESS, "Claimed worktree for " + agentName);
            refreshAll();
            if (r.worktree() != null) {
                openAgentReview(r.worktree());
            }
        }, this::onError);
    }

    /** Opens the modal Sync &amp; Remotes dialog (remotes, fetch/pull/push, stashes, connected Designers, worktrees). */
    public void showSyncDialog() {
        if (syncDialog != null && syncDialog.isShowing()) {
            syncDialog.toFront();
            return;
        }
        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog dialog = new JDialog(owner, "Sync & Remotes", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setContentPane(buildSyncContent());
        remotesPanel.refresh();
        stashesPanel.refresh();
        worktreesPanel.refresh();
        sshKeysPanel.refresh();
        Ui.applyDeep(dialog.getContentPane());
        dialog.setSize(1040, 660);
        dialog.setLocationRelativeTo(this);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
            javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
            javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        syncDialog = dialog;
        dialog.setVisible(true);
        syncDialog = null;
        // return the shared panels to this workspace's lifecycle
        dialog.setContentPane(new JPanel());
    }

    /** The content of the Sync &amp; Remotes dialog: remotes + connected Designers, stashes, all worktrees and SSH keys. */
    public JPanel buildSyncContent() {
        JPanel remotesTab = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        remotesTab.add(remotesPanel, BorderLayout.CENTER);
        remotesTab.add(stashesPanel, BorderLayout.SOUTH);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Remotes, Stashes & Designers", GitIcons.fetch(14, null), remotesTab);
        tabs.addTab("All Worktrees", GitIcons.worktree(14, null), worktreesPanel);
        tabs.addTab("SSH Keys", GitIcons.lock(14, null), sshKeysPanel);
        sshKeysPanel.refresh();
        JPanel root = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        root.add(tabs, BorderLayout.CENTER);
        return root;
    }

    public void setOpenStudioAction(Runnable action) {
        this.openStudioAction = action;
    }

    private void openStudioFrame() {
        if (openStudioAction != null) {
            openStudioAction.run();
        }
    }

    // ------------------------------------------------------------------ accessors for tests / hook

    public CompactSidebarPanel getCompactSidebar() {
        return compactSidebar;
    }

    public ConflictResolverPanel getConflictPanel() {
        return conflictPanel;
    }

    public SshKeysPanel getSshKeysPanel() {
        return sshKeysPanel;
    }

    public Banner getConflictBanner() {
        return conflictBanner;
    }

    public GitButton getResolveConflictsButton() {
        return resolveConflictsButton;
    }

    public GitButton getExpandButton() {
        return expandIconButton;
    }

    public GitButton getThemeIconButton() {
        return themeIconButton;
    }

    public GitButton getSyncIconButton() {
        return syncIconButton;
    }

    public GitButton getRescanIconButton() {
        return rescanIconButton;
    }

    public JPanel getTopBar() {
        return topBar;
    }

    public int getConflictCount() {
        return conflictCount;
    }

    public boolean isMerging() {
        return merging;
    }

    public boolean isPopout() {
        return popout;
    }

    public GitStatusBarWidget getStatusBarWidget() {
        return statusBarWidget;
    }

    public SidebarPanel getSidebar() {
        return sidebar;
    }

    public AgentWorktreeReviewPanel getReviewPanel() {
        return reviewPanel;
    }

    public CommitGraphPanel getGraphPanel() {
        return graphPanel;
    }

    public ChangesPanel getChangesPanel() {
        return changesPanel;
    }

    public WorktreesPanel getWorktreesPanel() {
        return worktreesPanel;
    }

    public RemotesPanel getRemotesPanel() {
        return remotesPanel;
    }

    public StashesPanel getStashesPanel() {
        return stashesPanel;
    }

    public EmptyRepoOnboardingPanel getOnboardingPanel() {
        return onboardingPanel;
    }

    public String getSelectedRepoId() {
        return repoId;
    }

    public RepoSummary getSelectedRepo() {
        return summary;
    }

    public OverviewResponse getOverview() {
        return overview;
    }

    public List<AgentWorktreeInfo> getAgentWorktrees() {
        return new ArrayList<>(agents);
    }

    public boolean isOnboardingVisible() {
        return onboardingPanel.isShowing() || (summary != null && !summary.initialized());
    }

    public JComboBox<RepoSummary> getRepoCombo() {
        return repoCombo;
    }

    public JComboBox<String> getThemeCombo() {
        return themeCombo;
    }

    public Banner getToastBanner() {
        return toastBanner;
    }

    public Pill getBranchPill() {
        return branchPill;
    }

    public Pill getRescanPill() {
        return rescanPill;
    }

    public GitButton getSyncButton() {
        return syncButton;
    }

    public void setThemeMode(GitThemePalette.ThemeMode mode) {
        GitThemePalette.setOverrideMode(mode);
        syncThemeCombo();
        applyTheme();
    }

    /** Re-applies the palette to every component (tests call this after switching the theme override). */
    public void refreshTheme() {
        applyTheme();
    }

    // ------------------------------------------------------------------ theming

    private void onThemeChanged() {
        if (disposed) {
            return;
        }
        syncThemeCombo();
        applyTheme();
    }

    private void syncThemeCombo() {
        updatingThemeCombo = true;
        try {
            themeCombo.setSelectedIndex(switch (GitThemePalette.getOverrideMode()) {
                case LIGHT -> 1;
                case DARK -> 2;
                default -> 0;
            });
        } finally {
            updatingThemeCombo = false;
        }
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        topBar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()),
            layoutMode == LayoutMode.COMPACT ? Ui.pad(6, 8, 6, 8) : Ui.pad(8, 12, 8, 12)));
        changesBackBar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(5, 8, 5, 12)));
        Ui.applyChildren(this);
        branchPill.setIcon(GitIcons.branch(12, p.pillColors("LOCAL_BRANCH").foreground()));
        protectedPill.setIcon(GitIcons.lock(11, p.danger()));
        rescanPill.setIcon(GitIcons.refresh(11, p.success()));
        statusBarWidget.applyTheme();
        reviews.forEach(review -> review.panel.applyTheme());
        repaint();
    }

    // ------------------------------------------------------------------ lifecycle

    public void dispose() {
        disposed = true;
        overviewGeneration++;
        sidebarGeneration++;
        toastTimer.stop();
        refreshTimer.stop();
        try {
            if (themeHandle != null) {
                themeHandle.close();
            }
        } catch (Exception ignored) {
            // listener already detached
        }
        themeHandle = null;
        graphPanel.dispose();
        changesPanel.dispose();
        worktreesPanel.dispose();
        closeReviews();
        reviewPanel.dispose();
        conflictPanel.dispose();
        for (java.lang.ref.WeakReference<Window> ref : new ArrayList<>(openWindows)) {
            Window w = ref.get();
            if (w != null && w.isDisplayable()) {
                w.dispose();
            }
        }
        openWindows.clear();
    }

    public boolean isDisposed() {
        return disposed;
    }

    // ------------------------------------------------------------------ renderer

    private static final class RepoRenderer extends GitUis.ComboRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected,
                                                      boolean cellHasFocus) {
            JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof RepoSummary r) {
                GitThemePalette p = GitThemePalette.current();
                l.setText(r.label() + (r.initialized() ? "" : "  (no Git)"));
                l.setIcon(GitIcons.folder(13, "GATEWAY_DATA".equals(r.kind()) ? p.accent() : p.laneColor(5)));
                l.setIconTextGap(7);
            }
            return l;
        }
    }
}
