package io.rungsmith.ignition.gitstudio.designer.ui;

import com.jidesoft.docking.DockContext;
import com.jidesoft.docking.DockableFrame;

import java.awt.BorderLayout;
import java.awt.Dimension;

/**
 * JIDE dockable frame hosting the Git Studio workspace. It docks on the WEST side (right next to the Project Browser)
 * like a VS Code "Source Control" sidebar; the workspace adapts to the dock width (compact sidebar below 760px,
 * full 3-pane workbench when widened / popped out).
 */
public final class GitStudioDockableFrame extends DockableFrame {
    public static final String FRAME_KEY = "GitStudio";
    public static final String FRAME_TITLE = "Git Studio";
    public static final int INIT_WIDTH = 380;
    public static final int INIT_HEIGHT = 720;

    private final GitStudioWorkspacePanel workspace;

    public GitStudioDockableFrame(GitStudioWorkspacePanel workspace) {
        super(FRAME_KEY, GitIcons.gitLogo(16));
        this.workspace = workspace;
        setKey(FRAME_KEY);
        setTitle(FRAME_TITLE);
        setFrameIcon(GitIcons.gitLogo(16));
        setInitMode(DockContext.STATE_FRAMEDOCKED);
        setInitSide(DockContext.DOCK_SIDE_WEST);
        setInitIndex(1);
        setPreferredSize(new Dimension(INIT_WIDTH, INIT_HEIGHT));
        setDockedWidth(INIT_WIDTH);
        setDockedHeight(INIT_HEIGHT);
        setAutohideWidth(INIT_WIDTH);
        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(workspace, BorderLayout.CENTER);
    }

    public GitStudioWorkspacePanel getWorkspace() {
        return workspace;
    }

    /** Disposes the workspace (listeners, timers); the frame itself is owned by the DockingManager. */
    public void disposeWorkspace() {
        workspace.dispose();
    }
}
