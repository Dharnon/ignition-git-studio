package io.rungsmith.ignition.gitstudio.designer;

import com.inductiveautomation.ignition.client.gateway_interface.GatewayConnection;
import com.inductiveautomation.ignition.client.gateway_interface.GatewayConnectionManager;
import com.inductiveautomation.ignition.client.gateway_interface.PushNotificationListener;
import com.inductiveautomation.ignition.common.licensing.LicenseState;
import com.inductiveautomation.ignition.designer.model.AbstractDesignerModuleHook;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.model.menu.JMenuMerge;
import com.inductiveautomation.ignition.designer.model.menu.MenuBarMerge;
import com.inductiveautomation.ignition.designer.model.menu.WellKnownMenuConstants;
import com.jidesoft.docking.DockableFrame;
import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.designer.client.RpcGitStudioClient;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader;
import io.rungsmith.ignition.gitstudio.designer.ui.GitIcons;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStatusBarWidget;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStudioDockableFrame;
import io.rungsmith.ignition.gitstudio.designer.ui.GitStudioWorkspacePanel;
import io.rungsmith.ignition.gitstudio.designer.ui.Ui;

import javax.swing.AbstractAction;
import javax.swing.Action;
import java.awt.event.ActionEvent;
import java.util.List;

/**
 * Designer entry point: registers the dockable "Git Studio" workbench (docked on the LEFT like a VS Code Source Control
 * sidebar), a View/Tools menu action, the bottom
 * status-bar branch/agent quick switcher and live refresh on Gateway repository-change push notifications and
 * project saves. After a branch/commit checkout, file restore or agent promote the open Designer project is reloaded
 * automatically (when it has no unsaved edits).
 */
public class GitStudioDesignerHook extends AbstractDesignerModuleHook {

    private DesignerContext context;
    private RpcGitStudioClient client;
    private GitStudioWorkspacePanel workspace;
    private GitStudioDockableFrame dockableFrame;
    private GitStatusBarWidget statusWidget;
    private PushNotificationListener<Void> pushListener;
    private GatewayConnection pushConnection;

    @Override
    public void startup(DesignerContext ctx, LicenseState activationState) throws Exception {
        this.context = ctx;
        this.client = new RpcGitStudioClient();
        Ui.onEdt(() -> {
            workspace = new GitStudioWorkspacePanel(client, ctx::getProjectName, new DesignerProjectReloader(ctx));
            workspace.setOpenStudioAction(this::openGitStudio);
            dockableFrame = new GitStudioDockableFrame(workspace);
            statusWidget = workspace.getStatusBarWidget();
            try {
                ctx.getStatusBar().addDisplay(statusWidget);
            } catch (RuntimeException ex) {
                // status bar not available (headless / very early startup): the dockable frame still works
                statusWidget = null;
            }
            // populate the status bar pill straight away so the branch/agent state is visible before Git Studio opens
            workspace.refreshAll();
        });

        pushListener = PushNotificationListener.of(Constants.MODULE_ID, Constants.PUSH_EVENT_REPO_CHANGED,
            (Void ignored) -> {
                GitStudioWorkspacePanel active = workspace;
                if (active != null) {
                    active.requestDebouncedRefresh();
                }
            });
        try {
            pushConnection = GatewayConnectionManager.getInstance();
            pushConnection.addPushNotificationListener(pushListener);
        } catch (RuntimeException ex) {
            // Gateway connection not ready: the workspace still refreshes on demand and on project saves.
            pushConnection = null;
        }
    }

    @Override
    public void shutdown() {
        if (pushListener != null && pushConnection != null) {
            try {
                pushConnection.removePushNotificationListener(pushListener);
            } catch (RuntimeException ignored) {
                // connection already closed
            }
        }
        pushListener = null;
        pushConnection = null;
        GitStudioWorkspacePanel old = workspace;
        GitStatusBarWidget widget = statusWidget;
        DesignerContext ctx = context;
        workspace = null;
        dockableFrame = null;
        statusWidget = null;
        Ui.onEdt(() -> {
            if (widget != null && ctx != null) {
                try {
                    ctx.getStatusBar().removeDisplay(widget);
                } catch (RuntimeException ignored) {
                    // Designer is closing
                }
            }
            if (old != null) {
                old.dispose();
            }
        });
    }

    @Override
    public List<DockableFrame> getFrames() {
        return dockableFrame == null ? List.of() : List.of(dockableFrame);
    }

    @Override
    public MenuBarMerge getModuleMenu() {
        MenuBarMerge merge = new MenuBarMerge(Constants.MODULE_ID);
        // The menu LOCATION is mandatory: MenuBarMerge.add(JMenuMerge) (no location) appends a brand new top-level
        // menu, which showed up as duplicate "view" / "tools" menus in a live Ignition 8.3.6 Designer. The
        // inherited AbstractMenuMerge.add(int, IMenuMergeModel) merges into the existing View and Tools menus.
        JMenuMerge view = new JMenuMerge(WellKnownMenuConstants.VIEW_MENU_NAME);
        view.add(WellKnownMenuConstants.VIEW_DOCKING_GROUP, createOpenAction());
        JMenuMerge tools = new JMenuMerge(WellKnownMenuConstants.TOOLS_MENU_NAME);
        tools.add(createOpenAction());
        merge.add(WellKnownMenuConstants.VIEW_MENU_LOCATION, view);
        merge.add(WellKnownMenuConstants.TOOLS_MENU_LOCATION, tools);
        return merge;
    }

    @Override
    public void notifyProjectSaveDone() {
        GitStudioWorkspacePanel active = workspace;
        if (active != null) {
            active.requestDebouncedRefresh();
        }
    }

    private Action createOpenAction() {
        return new AbstractAction("Git Studio", GitIcons.gitLogo(14)) {
            @Override
            public void actionPerformed(ActionEvent e) {
                openGitStudio();
            }
        };
    }

    /** Shows and focuses the Git Studio frame, then refreshes it. */
    public void openGitStudio() {
        if (context == null || dockableFrame == null) {
            return;
        }
        Ui.onEdt(() -> {
            context.getDockingManager().showFrame(GitStudioDockableFrame.FRAME_KEY);
            context.getDockingManager().activateFrame(GitStudioDockableFrame.FRAME_KEY);
            if (workspace != null) {
                workspace.refreshAll();
            }
        });
    }
}
