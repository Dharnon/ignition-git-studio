package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitDetailResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.JPanel;
import javax.swing.JSplitPane;
import java.awt.BorderLayout;
import java.awt.Dimension;

/**
 * Standalone Commit Inspector + Diff viewer (commit details and Ignition-grouped files on the left, diff on the
 * right). The compact sidebar opens it in a dialog when a commit of its COMMITS section is clicked.
 */
public final class CommitDetailPanel extends JPanel implements Themed {

    private final WorkspaceHost host;
    private final String sha;
    private final CommitGraphPanel.CommitInspector inspector = new CommitGraphPanel.CommitInspector();
    private final DiffViewerPanel diffViewer = new DiffViewerPanel();
    private CommitDetailResponse detail;
    private int generation;

    public CommitDetailPanel(WorkspaceHost host, String sha) {
        super(new BorderLayout());
        this.host = host;
        this.sha = sha;
        setName("commitDetailPanel");
        inspector.setMinimumSize(new Dimension(260, 120));
        diffViewer.setMinimumSize(new Dimension(300, 120));
        inspector.setOnFileSelected(this::openFile);
        inspector.setOnRestore(this::restoreSelectedFile);
        add(new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, inspector, diffViewer, 0.34), BorderLayout.CENTER);
        diffViewer.showEmpty();
        applyTheme();
    }

    /** Loads the commit and selects its first changed file. */
    public void load() {
        final String repo = host.repoId();
        final int gen = ++generation;
        AsyncRunner.run(() -> host.client().commitDetail(repo, sha), d -> {
            if (gen != generation) {
                return;
            }
            detail = d;
            inspector.showCommit(d);
            FileChange first = FileTree.firstFile(inspector.tree());
            if (first != null) {
                inspector.selectFile(first.path());
            } else {
                diffViewer.showMessage("empty", "No file changes", "This commit does not change any tracked files.", Ui.Tone.MUTED);
            }
        }, host::onError);
    }

    private void openFile(FileChange file) {
        if (file == null) {
            return;
        }
        if (file.sensitive()) {
            diffViewer.showMessage("sensitive", "Sensitive file", "Content of " + file.path() + " is hidden.", Ui.Tone.WARNING);
            return;
        }
        final String repo = host.repoId();
        diffViewer.showLoading(file.path());
        AsyncRunner.run(() -> host.client().diff(repo, file.path(), false, sha, null), diffViewer::showDiff,
            err -> diffViewer.showError(file.path(), err.getMessage()));
    }

    private void restoreSelectedFile() {
        FileChange file = inspector.selectedFile();
        if (file == null) {
            host.toast(WorkspaceHost.ToastKind.INFO, "Select a changed file to restore");
            return;
        }
        String shortSha = Fmt.shortSha(sha);
        if (!GitDialogs.confirmText(host.dialogParent(), "Restore File",
            "Restore " + file.path() + " to its content at " + shortSha + "? The live file is overwritten and the "
                + "Gateway rescans.", "Restore File", true)) {
            return;
        }
        final String repo = host.repoId();
        SafetyDialogHelper.run(host.dialogParent(), force -> host.client().restoreCommitFile(repo, sha, file.path(), force),
            r -> host.afterLiveFilesChanged(r, "Restored " + Fmt.fileName(file.path()) + " from " + shortSha), host::onError);
    }

    public String sha() {
        return sha;
    }

    public CommitDetailResponse detail() {
        return detail;
    }

    public DiffViewerPanel getDiffViewer() {
        return diffViewer;
    }

    public GitButton getRestoreButton() {
        return inspector.restoreButton();
    }

    public boolean selectFile(String path) {
        return inspector.selectFile(path);
    }

    public void dispose() {
        diffViewer.dispose();
    }

    @Override
    public void applyTheme() {
        setOpaque(true);
        setBackground(GitThemePalette.current().bg());
        Ui.applyChildren(this);
    }
}
