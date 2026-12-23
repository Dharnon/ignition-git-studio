package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeMeta;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.MergePreviewResult;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.PrLinkInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RemoteInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationIssue;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationReport;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewCapture;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewImageData;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeResourceInfo;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import io.rungsmith.ignition.gitstudio.designer.client.GitStudioException;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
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
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Agent Worktree Review: who is working on what, the Ignition resources they changed compared with the live
 * Gateway files, a side-by-side "Diff vs Live" and the promote actions (merge / import / switch).
 */
public final class AgentWorktreeReviewPanel extends JPanel implements Themed {

    /** Navigation the workspace provides to the review screen. */
    public interface Callbacks {
        /** Leaves the review (back to the commit graph). */
        void close();
    }

    private final WorkspaceHost host;
    private final Callbacks callbacks;

    private final JLabel titleLabel = Ui.title("");
    private final JLabel pathLabel = Ui.mono(Ui.muted(""));
    private final JPanel badgeRow = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
    private final JPanel metaRow = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
    private final Banner conflictBanner = new Banner(Banner.Kind.WARNING);
    private final Banner feedbackBanner = new Banner(Banner.Kind.INFO);
    private final JPanel header = Ui.panel(new BorderLayout(0, 8), Ui.Surface.ELEVATED);
    private final JPanel actionBar = Ui.panel(new WrapRowLayout(10, 6), Ui.Surface.BG);
    private final JPanel noteBar = Ui.panel(new BorderLayout(8, 0), Ui.Surface.BG);

    private final GitButton applyButton;
    private final GitButton validateButton;
    private final GitButton mergePreviewButton;
    private final GitButton approveButton;
    private final GitButton importButton;
    private final GitButton switchButton;
    private final GitButton pushPrButton;
    private final GitButton lockButton;
    private final GitButton removeButton;
    private final GitButton backButton;
    private final GitButton saveNoteButton;
    private final GitButton commitButton;
    private final GitButton commitReadyButton;
    private final PlaceholderTextField noteField = new PlaceholderTextField("Worktree note or commit message\u2026", 40);

    private final ResourceModel resourceModel = new ResourceModel();
    private final JTable resourceTable = Ui.table(resourceModel);
    private final Pill resourceCount = Pill.neutral("0", null);
    private final DiffViewerPanel diffViewer = new DiffViewerPanel();
    private final JPanel resourceHeader = Ui.panel(new BorderLayout(), Ui.Surface.ELEVATED);
    private final ProportionalSplitPane split;

    private AgentWorktreeInfo info;
    private int diffGeneration;
    private String lastPreviewWorktreePath;
    private final Map<String, BufferedImage> previewImageCache = new LinkedHashMap<>();

    private static final String LEGACY_MODE_DISABLED_TIP =
        "Disabled by default in v0.4.1 \u2014 approve commit and merge instead";

    public AgentWorktreeReviewPanel(WorkspaceHost host, Callbacks callbacks) {
        this(host, callbacks, false);
    }

    AgentWorktreeReviewPanel(WorkspaceHost host, Callbacks callbacks, boolean popOut) {
        super(new BorderLayout());
        this.host = host;
        this.callbacks = callbacks;

        backButton = Ui.button(popOut ? "Close" : "Commit tree", GitButton.Variant.GHOST, e -> callbacks.close());
        applyButton = Ui.button("Apply & Merge to Live", c -> GitIcons.commit(13, c), GitButton.Variant.PRIMARY, e -> applyAndMerge());
        validateButton = Ui.button("Validate", GitButton.Variant.DEFAULT, e -> validateWorktree());
        mergePreviewButton = Ui.button("Merge Preview", GitButton.Variant.DEFAULT, e -> previewMerge());
        approveButton = Ui.button("Approve Commit", GitButton.Variant.DEFAULT, e -> approveCommit());
        importButton = Ui.button("Import Resources", c -> GitIcons.pull(13, c), GitButton.Variant.DEFAULT, e -> importResources());
        switchButton = Ui.button("Switch Designer to Branch", c -> GitIcons.branch(13, c), GitButton.Variant.DEFAULT, e -> switchDesigner());
        pushPrButton = Ui.button("Push & PR", c -> GitIcons.push(13, c), GitButton.Variant.DEFAULT, e -> pushAndPr());
        lockButton = Ui.button("Lock", c -> GitIcons.lock(13, c), GitButton.Variant.DEFAULT, e -> toggleLock());
        removeButton = Ui.button("Remove", c -> GitIcons.trash(13, c), GitButton.Variant.DANGER, e -> remove());
        saveNoteButton = Ui.button("Save Note", GitButton.Variant.GHOST, e -> saveNote());
        commitButton = Ui.button("Commit", c -> GitIcons.commit(13, c), GitButton.Variant.DEFAULT, e -> commit(false));
        commitReadyButton = Ui.button("Commit & Mark Ready", c -> GitIcons.commit(13, c), GitButton.Variant.DEFAULT, e -> commit(true));
        backButton.setName("closeReviewButton");
        applyButton.setName("applyMergeButton");
        validateButton.setName("validateWorktreeButton");
        mergePreviewButton.setName("mergePreviewButton");
        approveButton.setName("approveCommitButton");
        importButton.setName("importResourcesButton");
        importButton.setToolTipText(LEGACY_MODE_DISABLED_TIP);
        switchButton.setName("switchDesignerButton");
        switchButton.setToolTipText(LEGACY_MODE_DISABLED_TIP);
        pushPrButton.setName("pushPrButton");
        pushPrButton.setToolTipText("Push this worktree's branch to the remote and open a pull-request compare link");
        lockButton.setName("lockButton");
        removeButton.setName("removeButton");

        // header
        JPanel titleRow = Ui.panel(new BorderLayout(10, 0), Ui.Surface.NONE);
        titleRow.add(backButton, BorderLayout.WEST);
        JPanel titleBox = Ui.panel(new FlowLayout(FlowLayout.LEFT, 10, 0), Ui.Surface.NONE);
        titleBox.add(badgeRow);
        titleBox.add(titleLabel);
        titleRow.add(titleBox, BorderLayout.CENTER);
        JPanel metaStack = Ui.panel(new BorderLayout(0, 4), Ui.Surface.NONE);
        metaStack.add(metaRow, BorderLayout.NORTH);
        conflictBanner.setVisible(false);
        feedbackBanner.setVisible(false);
        feedbackBanner.setName("reviewFeedbackBanner");
        JPanel headerStack = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
        headerStack.add(titleRow, BorderLayout.NORTH);
        headerStack.add(metaStack, BorderLayout.CENTER);
        header.add(headerStack, BorderLayout.CENTER);

        // action bar
        JPanel primary = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        primary.add(applyButton);
        primary.add(approveButton);
        primary.add(validateButton);
        primary.add(mergePreviewButton);
        primary.add(importButton);
        primary.add(switchButton);
        primary.add(pushPrButton);
        JPanel secondary = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 8, 0), Ui.Surface.NONE);
        secondary.add(lockButton);
        secondary.add(removeButton);
        actionBar.add(primary, "start");
        actionBar.add(secondary, "end");

        // note / commit bar
        JPanel noteButtons = Ui.panel(new FlowLayout(FlowLayout.RIGHT, 6, 0), Ui.Surface.NONE);
        noteButtons.add(saveNoteButton);
        noteButtons.add(commitButton);
        noteButtons.add(commitReadyButton);
        noteBar.add(noteField, BorderLayout.CENTER);
        noteBar.add(noteButtons, BorderLayout.EAST);

        JPanel top = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        JPanel topStack = Ui.panel(new BoxLayout(new JPanel(), BoxLayout.Y_AXIS), Ui.Surface.NONE);
        topStack.setLayout(new BoxLayout(topStack, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[] {header, conflictBanner, feedbackBanner, actionBar, noteBar}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            topStack.add(c);
        }
        top.add(topStack, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        // resource table
        resourceTable.setAutoCreateColumnsFromModel(false);
        resourceTable.setRowHeight(32);
        resourceTable.setName("agentResourceTable");
        resourceTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        resourceTable.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        String[] titles = {"Ignition resource", "Category", "Vs live"};
        int[] widths = {210, 135, 105};
        ResourceRenderer renderer = new ResourceRenderer();
        for (int i = 0; i < titles.length; i++) {
            TableColumn col = new TableColumn(i, widths[i]);
            col.setHeaderValue(titles[i]);
            col.setCellRenderer(renderer);
            resourceTable.addColumn(col);
        }
        resourceTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                diffSelectedResource();
            }
        });
        JPanel resLeft = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        resLeft.add(Ui.bold(Ui.label("Changed resources")));
        resLeft.add(resourceCount);
        resourceHeader.add(resLeft, BorderLayout.WEST);
        JScrollPane resScroll = Ui.scroll(resourceTable);
        Ui.borderless(resScroll);
        JPanel resPanel = Ui.panel(new BorderLayout(), Ui.Surface.BG);
        resPanel.add(resourceHeader, BorderLayout.NORTH);
        resPanel.add(resScroll, BorderLayout.CENTER);
        resPanel.setMinimumSize(new Dimension(320, 140));
        diffViewer.setMinimumSize(new Dimension(300, 140));
        split = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, resPanel, diffViewer, 0.34);
        add(split, BorderLayout.CENTER);

        diffViewer.visualPanel().setOnRefresh(this::refreshVisualPreviews);
        diffViewer.visualPanel().setOnCaptureSelected(this::loadPreviewImagesForCapture);

        showNothing();
        applyTheme();
    }

    // ------------------------------------------------------------------ data

    /** Refreshes the live diff, keeping the selected resource within the same checkout. */
    public void show(AgentWorktreeInfo newInfo) {
        String previousPath = worktreePath();
        WorktreeResourceInfo previous = selectedResource();
        diffGeneration++; // Also invalidate pending requests when the new table is empty.
        this.info = newInfo;
        String currentPath = worktreePath();
        if (currentPath == null || !currentPath.equals(lastPreviewWorktreePath)) {
            previewImageCache.clear();
            lastPreviewWorktreePath = currentPath;
        }
        if (newInfo == null) {
            showNothing();
            return;
        }
        String agent = AgentUi.agent(newInfo);
        String status = AgentUi.status(newInfo);
        WorktreeInfo wt = newInfo.worktree();

        badgeRow.removeAll();
        badgeRow.add(AgentUi.agentBadge(agent));
        badgeRow.add(AgentUi.statusBadge(status));
        AgentWorktreeMeta meta = newInfo.meta();
        String approvedSha = meta == null ? null : meta.approvedSha();
        String headSha = wt == null ? null : wt.headSha();
        if (approvedSha != null && !approvedSha.isBlank() && headSha != null && approvedSha.equals(headSha)) {
            Pill approvedPill = Pill.success("Approved @ " + shortSha(approvedSha), null);
            approvedPill.setName("approvalStatusPill");
            if (meta.approvedBy() != null && !meta.approvedBy().isBlank()) {
                approvedPill.setToolTipText("Approved by " + meta.approvedBy());
            }
            badgeRow.add(approvedPill);
        } else if (approvedSha != null && !approvedSha.isBlank()) {
            Pill stalePill = Pill.warning("Approval stale", null);
            stalePill.setName("approvalStatusPill");
            stalePill.setToolTipText("Approved @ " + shortSha(approvedSha) + ", HEAD is " + shortSha(headSha)
                + " \u2014 re-approve before merging");
            badgeRow.add(stalePill);
        } else {
            Pill pendingPill = Pill.neutral("Pending approval", null);
            pendingPill.setName("approvalStatusPill");
            badgeRow.add(pendingPill);
        }
        titleLabel.setText(AgentUi.task(newInfo));

        metaRow.removeAll();
        String branch = wt == null || wt.branch() == null ? "(detached)" : wt.branch();
        metaRow.add(Pill.ofType("LOCAL_BRANCH", branch, GitIcons.branch(11, GitThemePalette.current().pillColors("LOCAL_BRANCH").foreground())));
        String base = meta == null || meta.baseBranch() == null ? "main" : meta.baseBranch();
        metaRow.add(Pill.neutral(newInfo.aheadOfBase() + " ahead of " + base, null));
        if (meta != null && meta.ownerPrincipal() != null && !meta.ownerPrincipal().isBlank()) {
            metaRow.add(Ui.muted("owner " + meta.ownerPrincipal()));
        }
        if (meta != null && meta.approvedBy() != null && !meta.approvedBy().isBlank()
                && approvedSha != null && approvedSha.equals(headSha)) {
            metaRow.add(Ui.muted("approved by " + meta.approvedBy()));
        }
        if (meta != null && meta.leaseExpiresEpochSeconds() != null && meta.leaseExpiresEpochSeconds() > 0) {
            long now = System.currentTimeMillis() / 1000L;
            if (meta.leaseExpiresEpochSeconds() <= now) {
                metaRow.add(Pill.warning("Lease expired", null));
            } else {
                metaRow.add(Ui.muted("lease expires " + Fmt.relativeTime(meta.leaseExpiresEpochSeconds())));
            }
        }
        if (wt != null && wt.dirtyCount() > 0) {
            metaRow.add(Pill.warning(Fmt.plural(wt.dirtyCount(), "uncommitted change"), null));
        }
        if (wt != null && wt.locked()) {
            metaRow.add(Pill.warning("locked", GitIcons.lock(11, GitThemePalette.current().warning())));
        }
        if (meta != null && meta.updatedEpochSeconds() > 0) {
            metaRow.add(Ui.muted("updated " + Fmt.relativeTime(meta.updatedEpochSeconds())));
        }
        metaRow.add(pathLabel);
        Ui.applyChildren(metaRow);   // freshly added muted labels take the active palette
        pathLabel.setText(wt == null || wt.path() == null ? "" : wt.path());
        String note = meta == null ? null : meta.note();
        if (newInfo.worktree() == null || newInfo.worktree().path() == null || !newInfo.worktree().path().equals(previousPath)) {
            // a live refresh of the same worktree must not clobber what the user is typing
            noteField.setText(note == null ? "" : note);
            feedbackBanner.setVisible(false);
        }

        conflictBanner.setVisible(newInfo.hasConflictsWithLive());
        conflictBanner.setText("This worktree conflicts with live changes \u2014 review the modified resources before merging.");

        List<WorktreeResourceInfo> resources = newInfo.changedResources() == null ? List.of() : newInfo.changedResources();
        resourceModel.setRows(resources);
        resourceCount.setText(String.valueOf(resources.size()));
        updateButtons();
        header.revalidate();
        revalidate();
        repaint();

        int first = resourceModel.firstNonSame();
        if (previous != null && previousPath != null && previousPath.equals(worktreePath())) {
            for (int i = 0; i < resources.size(); i++) {
                WorktreeResourceInfo candidate = resources.get(i);
                if (previous.key() != null ? previous.key().equals(candidate.key())
                        : previous.relativePath() != null && previous.relativePath().equals(candidate.relativePath())) {
                    first = i;
                    break;
                }
            }
        }
        if (first >= 0) {
            // The selection listener requests exactly one fresh diff.
            resourceTable.setRowSelectionInterval(first, first);
            Ui.scrollToVisible(resourceTable, resourceTable.getCellRect(first, 0, true));
        } else {
            diffViewer.showMessage("empty", "No resource changes", "This worktree does not change any Ignition resource "
                + "compared with the live files.", Ui.Tone.MUTED);
        }
    }

    void showCleanedUp() {
        show(null);
        titleLabel.setText("Merged and cleaned up");
        diffViewer.showMessage("empty", "Worktree removed", "This checkout is no longer available.", Ui.Tone.MUTED);
        revalidate();
        repaint();
    }

    private void showNothing() {
        info = null;
        noteField.setText("");
        badgeRow.removeAll();
        titleLabel.setText("Select an agent worktree");
        metaRow.removeAll();
        conflictBanner.setVisible(false);
        feedbackBanner.setVisible(false);
        resourceModel.setRows(List.of());
        resourceCount.setText("0");
        diffViewer.showEmpty();
        updateButtons();
    }

    public AgentWorktreeInfo current() {
        return info;
    }

    private String worktreePath() {
        return info == null || info.worktree() == null ? null : info.worktree().path();
    }

    private boolean canPromote() {
        String status = AgentUi.status(info);
        return worktreePath() != null && !"MERGED".equals(status) && !"ABANDONED".equals(status);
    }

    private boolean isApprovedAtHead() {
        if (info == null || info.meta() == null || info.worktree() == null) {
            return false;
        }
        String approved = info.meta().approvedSha();
        String head = info.worktree().headSha();
        return approved != null && !approved.isBlank() && head != null && approved.equals(head);
    }

    private static String shortSha(String sha) {
        if (sha == null || sha.isBlank()) {
            return "";
        }
        return sha.length() <= 7 ? sha : sha.substring(0, 7);
    }

    private void updateButtons() {
        boolean has = worktreePath() != null;
        boolean open = canPromote();
        boolean approved = isApprovedAtHead();
        applyButton.setEnabled(open && approved && !info.worktree().detached());
        applyButton.setToolTipText(approved
            ? "Merge approved commit " + shortSha(info.meta().approvedSha()) + " into the live branch"
            : "Approve the current HEAD commit before merging to live");
        validateButton.setEnabled(open);
        mergePreviewButton.setEnabled(open);
        approveButton.setEnabled(open && info.worktree().headSha() != null && !info.worktree().headSha().isBlank() && !approved);
        importButton.setEnabled(false);
        importButton.setToolTipText(LEGACY_MODE_DISABLED_TIP);
        switchButton.setEnabled(false);
        switchButton.setToolTipText(LEGACY_MODE_DISABLED_TIP);
        pushPrButton.setEnabled(has && info.worktree().branch() != null);
        boolean locked = has && info.worktree().locked();
        lockButton.setEnabled(has && !info.worktree().main());
        lockButton.setText(locked ? "Unlock" : "Lock");
        lockButton.tinted(c -> locked ? GitIcons.unlock(13, c) : GitIcons.lock(13, c));
        removeButton.setEnabled(has && !info.worktree().main());
        noteField.setEnabled(has);
        saveNoteButton.setEnabled(has);
        commitButton.setEnabled(has);
        commitReadyButton.setEnabled(open);
    }

    // ------------------------------------------------------------------ diff

    /** Loads the live diff of the selected resource into the embedded viewer. */
    public void diffSelectedResource() {
        WorktreeResourceInfo res = selectedResource();
        String path = worktreePath();
        if (res == null || path == null) {
            return;
        }
        final String repo = host.repoId();
        final int gen = ++diffGeneration;
        final String previewResourcePath = normalizePerspectiveResourcePath(res.relativePath());
        diffViewer.showLoading(res.displayName());
        AsyncRunner.run(() -> host.client().diff(repo, res.relativePath(), false, null, path), d -> {
            if (gen == diffGeneration) {
                diffViewer.showDiff(d);
                if (previewResourcePath != null) {
                    fetchVisualPreviews(repo, path, previewResourcePath, gen, false);
                }
            }
        }, err -> {
            if (gen == diffGeneration) {
                diffViewer.showError(res.displayName(), err.getMessage());
            }
        });
    }

    /** Clears cached PNGs and re-fetches visual previews for the selected Perspective view. */
    public void refreshVisualPreviews() {
        WorktreeResourceInfo res = selectedResource();
        String wtPath = worktreePath();
        if (res == null || wtPath == null) {
            return;
        }
        String previewResourcePath = normalizePerspectiveResourcePath(res.relativePath());
        if (previewResourcePath == null) {
            return;
        }
        previewImageCache.clear();
        diffViewer.visualPanel().clearImages();
        fetchVisualPreviews(host.repoId(), wtPath, previewResourcePath, diffGeneration, true);
    }

    private void fetchVisualPreviews(String repo, String wtPath, String previewResourcePath, int gen, boolean keepMode) {
        AsyncRunner.run(() -> {
            try {
                VisualPreviewResponse resp = host.client().listVisualPreviews(repo, wtPath, previewResourcePath);
                return resp == null || resp.captures() == null ? List.<VisualPreviewCapture>of() : resp.captures();
            } catch (RuntimeException ex) {
                return List.<VisualPreviewCapture>of();
            }
        }, captures -> {
            if (gen != diffGeneration) {
                return;
            }
            if (keepMode) {
                diffViewer.visualPanel().setCaptures(captures);
            } else {
                diffViewer.setVisualPreviews(captures);
            }
            VisualPreviewCapture active = diffViewer.visualPanel().getActiveCapture();
            if (active != null) {
                loadPreviewImagesForCapture(active, gen);
            }
        }, err -> {
            if (gen == diffGeneration) {
                if (keepMode) {
                    diffViewer.visualPanel().setCaptures(List.of());
                } else {
                    diffViewer.setVisualPreviews(List.of());
                }
            }
        });
    }

    private void loadPreviewImagesForCapture(VisualPreviewCapture capture) {
        loadPreviewImagesForCapture(capture, diffGeneration);
    }

    private void loadPreviewImagesForCapture(VisualPreviewCapture capture, int gen) {
        String wtPath = worktreePath();
        if (capture == null || wtPath == null || capture.id() == null || capture.id().isBlank()) {
            return;
        }
        final String repo = host.repoId();
        final String captureId = capture.id();
        final String headSha = capture.headSha() == null ? "" : capture.headSha();
        final String keyBefore = cacheKey(captureId, headSha, "before");
        final String keyAfter = cacheKey(captureId, headSha, "after");
        final String keyDiff = cacheKey(captureId, headSha, "diff");

        boolean allCached = (!capture.hasBeforePng() || previewImageCache.containsKey(keyBefore))
            && (!capture.hasAfterPng() || previewImageCache.containsKey(keyAfter))
            && (!capture.hasDiffPng() || previewImageCache.containsKey(keyDiff));
        if (allCached) {
            diffViewer.setVisualPreviewImages(
                captureId,
                capture.hasBeforePng() ? previewImageCache.get(keyBefore) : null,
                capture.hasAfterPng() ? previewImageCache.get(keyAfter) : null,
                capture.hasDiffPng() ? previewImageCache.get(keyDiff) : null);
            return;
        }

        AsyncRunner.run(() -> new BufferedImage[] {
            capture.hasBeforePng() ? fetchImage(repo, wtPath, captureId, "before", keyBefore) : null,
            capture.hasAfterPng() ? fetchImage(repo, wtPath, captureId, "after", keyAfter) : null,
            capture.hasDiffPng() ? fetchImage(repo, wtPath, captureId, "diff", keyDiff) : null
        }, imgs -> {
            if (gen != diffGeneration || imgs == null) {
                return;
            }
            if (imgs[0] != null) previewImageCache.put(keyBefore, imgs[0]);
            if (imgs[1] != null) previewImageCache.put(keyAfter, imgs[1]);
            if (imgs[2] != null) previewImageCache.put(keyDiff, imgs[2]);
            diffViewer.setVisualPreviewImages(captureId, imgs[0], imgs[1], imgs[2]);
        }, err -> {
            // fail silently to wireframe / placeholder state
        });
    }

    private BufferedImage fetchImage(String repo, String wtPath, String captureId, String kind, String cacheKey) {
        BufferedImage cached = previewImageCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        try {
            VisualPreviewImageData data = host.client().getVisualPreviewImage(repo, wtPath, captureId, kind);
            return decodePreviewImage(data);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static BufferedImage decodePreviewImage(VisualPreviewImageData data) {
        if (data == null || data.base64() == null || data.base64().isBlank()) {
            return null;
        }
        try {
            String raw = data.base64().strip();
            int comma = raw.indexOf(',');
            if (raw.startsWith("data:") && comma >= 0) {
                raw = raw.substring(comma + 1);
            }
            byte[] bytes = Base64.getDecoder().decode(raw);
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception ex) {
            return null;
        }
    }

    private static String cacheKey(String captureId, String headSha, String kind) {
        return captureId + ":" + headSha + ":" + kind;
    }

    /**
     * Converts a worktree resource path (either a directory path or a {@code view.json} file path) into the
     * canonical {@code com.inductiveautomation.perspective/views/.../view.json} path expected by the Gateway.
     */
    static String normalizePerspectiveResourcePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        String norm = rawPath.replace('\\', '/').strip();
        String marker = "com.inductiveautomation.perspective/views/";
        int idx = norm.toLowerCase(Locale.ROOT).indexOf(marker);
        if (idx < 0) {
            return null;
        }
        String tail = norm.substring(idx);
        while (tail.endsWith("/")) {
            tail = tail.substring(0, tail.length() - 1);
        }
        if (tail.length() <= marker.length()) {
            return null;
        }
        if (tail.toLowerCase(Locale.ROOT).endsWith("/view.json")) {
            return tail;
        }
        return tail + "/view.json";
    }

    public WorktreeResourceInfo selectedResource() {
        int row = resourceTable.getSelectedRow();
        return row < 0 || row >= resourceModel.rows.size() ? null : resourceModel.rows.get(row);
    }

    public boolean selectResource(String displayName) {
        for (int i = 0; i < resourceModel.rows.size(); i++) {
            if (resourceModel.rows.get(i).displayName().equals(displayName)) {
                resourceTable.getSelectionModel().setSelectionInterval(i, i);
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ actions

    private JPanel confirmBody(String message, JCheckBox extra) {
        JPanel body = Ui.panel(new BorderLayout(0, 10), Ui.Surface.NONE);
        body.add(Ui.wrapped(message, 400, Ui.Tone.TEXT), BorderLayout.CENTER);
        if (extra != null) {
            body.add(extra, BorderLayout.SOUTH);
        }
        return body;
    }

    private void promote(String mode, String expectedSha, String title, String message, String okText,
                         String doneMessage, boolean offerCleanup) {
        String path = worktreePath();
        if (!canPromote()) {
            return;
        }
        JCheckBox cleanup = offerCleanup ? Ui.checkBox("Remove the worktree after promoting", false) : null;
        if (!GitDialogs.confirm(host.dialogParent(), title, confirmBody(message, cleanup), okText, false)) {
            return;
        }
        // A refresh may have completed while the modal confirmation was open.
        if (!path.equals(worktreePath()) || !canPromote()) {
            return;
        }
        final boolean cleanupWanted = cleanup != null && cleanup.isSelected();
        final String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(),
            force -> host.client().promoteAgentWorktree(repo, path, mode, expectedSha, cleanupWanted, force),
            r -> {
                if (r != null && !r.ok() && SafetyDialogHelper.PROMOTE_ROLLED_BACK.equals(r.code())) {
                    showFeedback(Banner.Kind.DANGER, "Promotion rolled back \u2014 live repository was restored. "
                        + (r.message() == null ? "" : r.message()));
                }
                host.afterLiveFilesChanged(r, doneMessage);
            }, host::onError);
    }

    private void showFeedback(Banner.Kind kind, String text) {
        feedbackBanner.setKind(kind);
        feedbackBanner.setText(text);
        feedbackBanner.setVisible(true);
        revalidate();
        repaint();
    }

    public void validateWorktree() {
        String path = worktreePath();
        if (path == null) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().validateWorktree(repo, path), report -> {
            if (report == null) {
                showFeedback(Banner.Kind.WARNING, "Validation returned no report.");
                return;
            }
            List<ValidationIssue> issues = report.issues() == null ? List.of() : report.issues();
            if (report.valid() && issues.isEmpty()) {
                showFeedback(Banner.Kind.SUCCESS, "Validation passed \u2014 no syntax, JSON, or secret issues found.");
            } else {
                String summary = issues.stream().limit(3)
                    .map(i -> (i.path() == null ? "" : Fmt.fileName(i.path()) + ": ") + i.message())
                    .reduce((a, b) -> a + " | " + b).orElse("Validation reported errors.");
                if (issues.size() > 3) {
                    summary += " (+" + (issues.size() - 3) + " more)";
                }
                showFeedback(Banner.Kind.DANGER, Fmt.plural(issues.size(), "validation issue") + ": " + summary);
            }
        }, host::onError);
    }

    public void previewMerge() {
        String path = worktreePath();
        if (path == null) {
            return;
        }
        String repo = host.repoId();
        AsyncRunner.run(() -> host.client().mergePreview(repo, path), preview -> {
            if (preview == null) {
                showFeedback(Banner.Kind.WARNING, "Merge preview returned no result.");
                return;
            }
            List<String> conflicts = preview.conflictPaths() == null ? List.of() : preview.conflictPaths();
            List<String> overlaps = preview.siblingOverlaps() == null ? List.of() : preview.siblingOverlaps();
            String base = preview.mergeBaseSha() == null ? "" : " (merge base " + shortSha(preview.mergeBaseSha()) + ")";
            if (preview.clean() && conflicts.isEmpty() && overlaps.isEmpty()) {
                showFeedback(Banner.Kind.SUCCESS, "Clean 3-way merge preview" + base + " \u2014 no conflicts or sibling overlaps.");
            } else {
                StringBuilder sb = new StringBuilder();
                if (!conflicts.isEmpty()) {
                    sb.append(Fmt.plural(conflicts.size(), "conflict")).append(": ")
                        .append(String.join(", ", conflicts.subList(0, Math.min(3, conflicts.size()))));
                }
                if (!overlaps.isEmpty()) {
                    if (sb.length() > 0) sb.append(" \u00b7 ");
                    sb.append(Fmt.plural(overlaps.size(), "sibling overlap")).append(": ")
                        .append(String.join(", ", overlaps.subList(0, Math.min(3, overlaps.size()))));
                }
                showFeedback(Banner.Kind.WARNING, "Merge preview" + base + " \u2014 " + sb);
            }
        }, host::onError);
    }

    public void approveCommit() {
        if (info == null || worktreePath() == null || info.worktree().headSha() == null) {
            return;
        }
        String repo = host.repoId();
        String path = worktreePath();
        String sha = info.worktree().headSha();
        AsyncRunner.run(() -> host.client().approveAgentWorktree(repo, path, sha), r -> {
            if (r != null && !r.ok()) {
                SafetyDialogHelper.showBlock(host.dialogParent(), r);
                showFeedback(Banner.Kind.DANGER, r.message() == null ? "Approval failed" : r.message());
            } else {
                showFeedback(Banner.Kind.SUCCESS, "Approved commit " + shortSha(sha) + " for merge to live.");
            }
            after(r, "Approved " + shortSha(sha));
        }, host::onError);
    }

    public void applyAndMerge() {
        if (info == null || !isApprovedAtHead()) {
            return;
        }
        String branch = info.worktree().branch() == null ? info.worktree().name() : info.worktree().branch();
        String expectedSha = info.meta().approvedSha();
        promote("merge", expectedSha, "Apply & Merge to Live",
            "Merge approved commit " + shortSha(expectedSha) + " from " + branch + " into the live branch? "
                + "The Gateway rescans and the open Designer project is reloaded when it has no unsaved edits.",
            "Apply & Merge", "Merged " + branch + " into live", true);
    }

    public void importResources() {
        host.toast(WorkspaceHost.ToastKind.INFO, LEGACY_MODE_DISABLED_TIP);
    }

    public void switchDesigner() {
        host.toast(WorkspaceHost.ToastKind.INFO, LEGACY_MODE_DISABLED_TIP);
    }

    /** Result of the Push &amp; PR flow (push response, PR link, remote). */
    private record PrResult(ActionResponse push, PrLinkInfo link, String remote) {}

    private PrLinkInfo lastPrLink;
    private String lastPrUrl;

    /**
     * Pushes the worktree branch to the remote (origin preferred), asks the Gateway for the provider compare URL
     * ({@code pr.link}) and shows it in a dialog with Open in Browser / Copy URL.
     */
    public void pushAndPr() {
        if (info == null || worktreePath() == null || info.worktree().branch() == null) {
            return;
        }
        final String repo = host.repoId();
        final String branch = info.worktree().branch();
        final String base = info.meta() == null || info.meta().baseBranch() == null ? "main" : info.meta().baseBranch();
        AsyncRunner.run(() -> {
            List<RemoteInfo> remotes = host.client().remotes(repo);
            String remote = null;
            if (remotes != null) {
                for (RemoteInfo r : remotes) {
                    if ("origin".equals(r.name())) {
                        remote = r.name();
                    }
                }
                if (remote == null && !remotes.isEmpty()) {
                    remote = remotes.get(0).name();
                }
            }
            if (remote == null) {
                throw new GitStudioException("No remote configured \u2014 add one in Sync & Remotes first");
            }
            ActionResponse push = host.client().push(repo, remote, branch, true, false);
            if (push == null || !push.ok()) {
                return new PrResult(push, null, remote);
            }
            PrLinkInfo link;
            try {
                link = host.client().prLink(repo, branch, base, remote);
            } catch (RuntimeException ex) {
                link = null;   // older Gateway without pr.link: the push still succeeded
            }
            return new PrResult(push, link, remote);
        }, result -> {
            if (result.push() == null || !result.push().ok()) {
                host.reportResult(result.push(), "Pushed " + branch);
                return;
            }
            host.reportResult(result.push(), "Pushed " + branch + " to " + result.remote());
            lastPrLink = result.link();
            PrLinkInfo link = result.link();
            if (link == null || !link.supported() || link.compareUrl() == null || link.compareUrl().isBlank()) {
                host.toast(WorkspaceHost.ToastKind.WARNING, "Pushed " + branch + " \u2014 no pull-request link for this remote"
                    + (link != null && link.notes() != null && !link.notes().isBlank() ? " (" + link.notes() + ")" : ""));
                return;
            }
            showPrDialog(link);
        }, host::onError);
    }

    private void showPrDialog(PrLinkInfo link) {
        lastPrUrl = link.compareUrl();
        boolean canBrowse = canBrowse();
        JPanel body = Ui.panel(new BorderLayout(0, 10), Ui.Surface.NONE);
        JPanel head = Ui.panel(new FlowLayout(FlowLayout.LEFT, 8, 0), Ui.Surface.NONE);
        head.add(Ui.bold(Ui.label("Branch pushed \u2014 open a pull request")));
        head.add(Pill.accent(link.provider() == null ? "git" : link.provider(), null));
        body.add(head, BorderLayout.NORTH);
        javax.swing.JTextField url = new javax.swing.JTextField(link.compareUrl(), 38);
        url.setEditable(false);
        url.setName("prUrlField");
        url.setCaretPosition(0);
        JPanel urlRow = Ui.panel(new BorderLayout(8, 0), Ui.Surface.NONE);
        urlRow.add(url, BorderLayout.CENTER);
        GitButton copy = Ui.button("Copy URL", GitButton.Variant.DEFAULT, e -> copyToClipboard(link.compareUrl()));
        copy.setName("copyPrUrlButton");
        urlRow.add(copy, BorderLayout.EAST);
        JPanel mid = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
        String detail = link.branch() + " \u2192 " + (link.baseBranch() == null ? "main" : link.baseBranch())
            + (link.remoteName() == null ? "" : "  \u00b7  remote " + link.remoteName());
        mid.add(Ui.mono(Ui.muted(detail)), BorderLayout.NORTH);
        mid.add(urlRow, BorderLayout.CENTER);
        body.add(mid, BorderLayout.CENTER);
        if (!canBrowse) {
            body.add(Ui.wrapped("No browser is available on this machine \u2014 the URL is copied to the clipboard instead.",
                420, Ui.Tone.MUTED), BorderLayout.SOUTH);
        }
        boolean ok = GitDialogs.confirm(host.dialogParent(), "Push & PR", body, canBrowse ? "Open in Browser" : "Copy URL", false);
        if (ok) {
            openOrCopy(link.compareUrl());
        }
    }

    private static boolean canBrowse() {
        try {
            return java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE);
        } catch (RuntimeException | java.awt.AWTError ex) {
            return false;
        }
    }

    /** Opens {@code url} in the system browser (Desktop.browse) or copies it to the clipboard when unsupported. */
    void openOrCopy(String url) {
        if (canBrowse()) {
            try {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
                host.toast(WorkspaceHost.ToastKind.SUCCESS, "Opened the pull-request page");
                return;
            } catch (java.io.IOException | RuntimeException ex) {
                // fall through to clipboard
            }
        }
        copyToClipboard(url);
    }

    private void copyToClipboard(String text) {
        try {
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(text), null);
            host.toast(WorkspaceHost.ToastKind.SUCCESS, "Copied the pull-request URL");
        } catch (RuntimeException | java.awt.AWTError ex) {
            host.toast(WorkspaceHost.ToastKind.WARNING, "Clipboard unavailable \u2014 " + text);
        }
    }

    public PrLinkInfo lastPrLink() {
        return lastPrLink;
    }

    public String lastPrUrl() {
        return lastPrUrl;
    }

    public GitButton getPushPrButton() {
        return pushPrButton;
    }

    public void toggleLock() {
        if (info == null || worktreePath() == null || info.worktree().main()) {
            return;
        }
        WorktreeInfo wt = info.worktree();
        String repo = host.repoId();
        if (wt.locked()) {
            AsyncRunner.run(() -> host.client().unlockWorktree(repo, wt.path()),
                r -> after(r, "Unlocked " + wt.name()), host::onError);
            return;
        }
        String reason = GitDialogs.promptText(host.dialogParent(), "Lock worktree", "Reason", "Under review", "Lock");
        if (reason == null) {
            return;
        }
        AsyncRunner.run(() -> host.client().lockWorktree(repo, wt.path(), reason),
            r -> after(r, "Locked " + wt.name()), host::onError);
    }

    public void remove() {
        if (info == null || worktreePath() == null || info.worktree().main()) {
            return;
        }
        WorktreeInfo wt = info.worktree();
        if (wt.locked()) {
            host.toast(WorkspaceHost.ToastKind.WARNING, wt.name() + " is locked \u2014 unlock it before removing");
            return;
        }
        String detail = wt.dirtyCount() > 0
            ? " It has " + Fmt.plural(wt.dirtyCount(), "uncommitted change") + " that will be lost." : "";
        if (!GitDialogs.confirmText(host.dialogParent(), "Remove worktree",
            "Remove worktree \u201c" + wt.name() + "\u201d and its checkout directory?" + detail, "Remove", true)) {
            return;
        }
        String repo = host.repoId();
        boolean force = wt.dirtyCount() > 0;
        AsyncRunner.run(() -> host.client().removeWorktree(repo, wt.path(), force), r -> {
            after(r, "Removed worktree " + wt.name());
            if (r != null && r.ok()) {
                callbacks.close();
            }
        }, host::onError);
    }

    public void saveNote() {
        if (info == null || worktreePath() == null) {
            return;
        }
        String repo = host.repoId();
        String path = worktreePath();
        String status = AgentUi.status(info);
        String note = noteField.getText().trim();
        AsyncRunner.run(() -> host.client().setAgentWorktreeStatus(repo, path, status, note),
            r -> after(r, "Saved worktree note"), host::onError);
    }

    public void commit(boolean markReady) {
        if (info == null || worktreePath() == null) {
            return;
        }
        String message = noteField.getText().trim();
        if (message.isEmpty()) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Enter a commit message first");
            return;
        }
        String repo = host.repoId();
        String path = worktreePath();
        SafetyDialogHelper.run(host.dialogParent(),
            force -> host.client().commitAgentWorktree(repo, path, message, null, null, markReady, force),
            r -> after(r, markReady ? "Committed and marked ready" : "Committed in worktree"), host::onError);
    }

    private void after(ActionResponse r, String ok) {
        host.reportResult(r, ok);
        if (r != null && r.ok()) {
            host.refreshAll();
        }
    }

    // ------------------------------------------------------------------ test accessors

    public GitButton getApplyButton() {
        return applyButton;
    }

    public GitButton getValidateButton() {
        return validateButton;
    }

    public GitButton getMergePreviewButton() {
        return mergePreviewButton;
    }

    public GitButton getApproveButton() {
        return approveButton;
    }

    public Banner getFeedbackBanner() {
        return feedbackBanner;
    }

    public GitButton getImportButton() {
        return importButton;
    }

    public GitButton getSwitchButton() {
        return switchButton;
    }

    public GitButton getLockButton() {
        return lockButton;
    }

    public GitButton getRemoveButton() {
        return removeButton;
    }

    public GitButton getCommitReadyButton() {
        return commitReadyButton;
    }

    public PlaceholderTextField getNoteField() {
        return noteField;
    }

    public JTable getResourceTable() {
        return resourceTable;
    }

    public DiffViewerPanel getDiffViewer() {
        return diffViewer;
    }

    public String getTitleText() {
        return titleLabel.getText();
    }

    public Banner getConflictBanner() {
        return conflictBanner;
    }

    public void dispose() {
        info = null;
        updateButtons();
        diffGeneration++;
        diffViewer.dispose();
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(p.bg());
        header.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(10, 14, 12, 14)));
        actionBar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(9, 14, 9, 14)));
        noteBar.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(8, 14, 8, 14)));
        resourceHeader.setBorder(BorderFactory.createCompoundBorder(Ui.bottomLine(p.border()), Ui.pad(7, 12, 7, 12)));
        Ui.applyChildren(this);
        resourceTable.setRowHeight(32);
        repaint();
    }

    // ------------------------------------------------------------------ model + renderer

    private static final class ResourceModel extends AbstractTableModel {
        private List<WorktreeResourceInfo> rows = List.of();

        void setRows(List<WorktreeResourceInfo> rows) {
            this.rows = rows == null ? List.of() : rows;
            fireTableDataChanged();
        }

        int firstNonSame() {
            for (int i = 0; i < rows.size(); i++) {
                if (!"SAME".equals(rows.get(i).liveComparison())) {
                    return i;
                }
            }
            return rows.isEmpty() ? -1 : 0;
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 3; }

        @Override
        public Object getValueAt(int row, int column) {
            return rows.get(row);
        }
    }

    static GitThemePalette.PillColors comparisonColors(GitThemePalette p, String comparison) {
        return switch (comparison == null ? "" : comparison) {
            case "SAME" -> new GitThemePalette.PillColors(Ui.blend(p.success(), p.surface(), 0.14f), p.success(), p.success());
            case "MODIFIED" -> new GitThemePalette.PillColors(p.warningBg(), p.warningBorder(), p.warning());
            case "ONLY_IN_WORKTREE" -> p.pillColors("HEAD");
            case "ONLY_IN_LIVE" -> new GitThemePalette.PillColors(p.dangerBg(), p.dangerBorder(), p.danger());
            default -> new GitThemePalette.PillColors(p.surfaceElevated(), p.border(), p.textMuted());
        };
    }

    static String comparisonLabel(String comparison) {
        return switch (comparison == null ? "" : comparison) {
            case "SAME" -> "Same";
            case "MODIFIED" -> "Modified";
            case "ONLY_IN_WORKTREE" -> "New";
            case "ONLY_IN_LIVE" -> "Only in live";
            default -> comparison == null ? "" : comparison;
        };
    }

    private static final class ResourceRenderer extends JComponent implements TableCellRenderer {
        private WorktreeResourceInfo res;
        private int column;
        private boolean selected;
        private Color background = Color.WHITE;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            this.res = (WorktreeResourceInfo) value;
            this.column = column;
            this.selected = isSelected;
            GitThemePalette p = GitThemePalette.current();
            this.background = isSelected ? p.selectionBg()
                : row % 2 == 0 ? p.surface() : Ui.blend(p.bg(), p.surface(), 0.4f);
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
                if (res == null) {
                    return;
                }
                int h = getHeight();
                int x = 10;
                Font pillFont = GitThemePalette.uiFont(Font.BOLD, 10.5f);
                switch (column) {
                    case 0 -> {
                        g2.setFont(GitThemePalette.uiFont(Font.BOLD, 12f));
                        FontMetrics fm = g2.getFontMetrics();
                        g2.setColor(selected ? p.selectionFg() : p.text());
                        g2.drawString(Ui.ellipsizeEnd(fm, res.displayName(), getWidth() - 20), x,
                            (h - fm.getHeight()) / 2 + fm.getAscent());
                    }
                    case 1 -> {
                        Color cat = FileTree.categoryColor(p, res.category());
                        Ui.drawPill(g2, x, (h - 18) / 2, 18, res.category() == null ? "" : res.category(), null,
                            new GitThemePalette.PillColors(Ui.blend(cat, p.surface(), 0.16f), cat, cat), pillFont);
                    }
                    default -> Ui.drawPill(g2, x, (h - 18) / 2, 18, comparisonLabel(res.liveComparison()), null,
                        comparisonColors(p, res.liveComparison()), pillFont);
                }
            } finally {
                g2.dispose();
            }
        }
    }
}
