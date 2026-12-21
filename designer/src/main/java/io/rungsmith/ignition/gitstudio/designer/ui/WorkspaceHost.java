package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient;

import java.awt.Component;

/** Services the workspace container offers to its child panels. */
public interface WorkspaceHost {

    enum ToastKind { INFO, SUCCESS, WARNING, ERROR }

    GitStudioClient client();

    /** Currently selected repository id (never null once an overview loaded). */
    String repoId();

    /** Component used as dialog parent. */
    Component dialogParent();

    void toast(ToastKind kind, String message);

    /** Reloads the overview and every visible panel. */
    void refreshAll();

    default void noteRescanned() {
    }

    /** Currently checked-out branch of the selected repository (null when detached/unknown). */
    default String currentBranch() {
        return null;
    }

    /**
     * Called after an action rewrote the live Gateway files (checkout, restore, promote): reports the result, then
     * reloads the open Designer project when it has no unsaved edits.
     */
    default void afterLiveFilesChanged(ActionResponse r, String successMessage) {
        reportResult(r, successMessage);
        if (r != null && r.ok()) {
            refreshAll();
        }
    }

    /** Opens the Agent Worktree Review screen for the worktree at {@code worktreePath}. */
    default void openAgentReview(String worktreePath) {
    }

    /** Opens the Visual Merge Conflict Resolver (called when a merge / promote answers {@code MERGE_CONFLICT}). */
    default void openConflictResolver() {
    }

    default void onError(Throwable error) {
        String message = error == null ? "Unknown error" : (error.getMessage() == null ? error.toString() : error.getMessage());
        toast(ToastKind.ERROR, message);
    }

    /** Standard reporting of an {@link ActionResponse}. */
    default void reportResult(ActionResponse r, String successMessage) {
        if (r == null) {
            toast(ToastKind.ERROR, "No response from Gateway");
            return;
        }
        if (r.ok()) {
            String msg = successMessage == null ? "Done" : successMessage;
            if (r.detail() != null && !r.detail().isBlank() && r.detail().length() < 80 && !r.detail().contains("/")) {
                msg += " \u00b7 " + r.detail();
            }
            if (r.rescanned()) {
                msg += " \u00b7 Gateway 8.3 rescanned";
                noteRescanned();
            }
            toast(ToastKind.SUCCESS, msg);
            return;
        }
        String code = r.code() == null ? "ERROR" : r.code();
        switch (code) {
            case "WARNING_DESIGNERS_CONNECTED" -> toast(ToastKind.WARNING, "Cancelled \u2014 Designers are connected");
            case "WARNING_SENSITIVE" -> toast(ToastKind.WARNING, "Cancelled \u2014 sensitive files were not staged");
            case "PROTECTED_MODE" -> toast(ToastKind.ERROR, "Blocked \u2014 Gateway is in protected deployment mode");
            case "MERGE_CONFLICT" -> {
                toast(ToastKind.ERROR, "Merge conflicts \u2014 resolve them to finish the merge");
                openConflictResolver();
            }
            default -> toast(ToastKind.ERROR, r.message() == null ? "Operation failed" : r.message());
        }
    }
}
