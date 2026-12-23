package io.rungsmith.ignition.gitstudio.designer.ui;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DesignerSessionInfo;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Turns Gateway safety codes into explicit Designer-side confirmation or non-bypassable notices.
 * <ul>
 *   <li>{@code WARNING_DESIGNERS_CONNECTED}: lists the connected Designers, Force Proceed re-issues the call.</li>
 *   <li>All security, validation, policy, concurrency and rollback codes are informational only &mdash; Force is never offered.</li>
 * </ul>
 */
public final class SafetyDialogHelper {
    public static final String WARNING_DESIGNERS = "WARNING_DESIGNERS_CONNECTED";
    public static final String WARNING_SENSITIVE = "WARNING_SENSITIVE";
    public static final String PROTECTED_MODE = "PROTECTED_MODE";
    public static final String RBAC_DENIED = "RBAC_DENIED";
    public static final String WORKTREE_OWNERSHIP_DENIED = "WORKTREE_OWNERSHIP_DENIED";
    public static final String SELF_APPROVAL_DENIED = "SELF_APPROVAL_DENIED";
    public static final String SECRET_DETECTED = "SECRET_DETECTED";
    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    public static final String INVALID_JSON = "INVALID_JSON";
    public static final String NOT_APPROVED = "NOT_APPROVED";
    public static final String PROMOTE_MODE_DISABLED = "PROMOTE_MODE_DISABLED";
    public static final String STALE_REVISION = "STALE_REVISION";
    public static final String LEASE_EXPIRED = "LEASE_EXPIRED";
    public static final String RESOURCE_RESERVED = "RESOURCE_RESERVED";
    public static final String PAYLOAD_TOO_LARGE = "PAYLOAD_TOO_LARGE";
    public static final String PROMOTE_ROLLED_BACK = "PROMOTE_ROLLED_BACK";
    public static final String ERROR = "ERROR";

    private static final Set<String> NOTICE_CODES = Set.of(
        PROTECTED_MODE,
        WARNING_SENSITIVE,
        RBAC_DENIED,
        WORKTREE_OWNERSHIP_DENIED,
        SELF_APPROVAL_DENIED,
        SECRET_DETECTED,
        VALIDATION_FAILED,
        INVALID_JSON,
        NOT_APPROVED,
        PROMOTE_MODE_DISABLED,
        STALE_REVISION,
        LEASE_EXPIRED,
        RESOURCE_RESERVED,
        PAYLOAD_TOO_LARGE,
        PROMOTE_ROLLED_BACK
    );

    private SafetyDialogHelper() {
    }

    /** True only for {@code WARNING_DESIGNERS_CONNECTED}; security, policy and validation failures are never forceable. */
    public static boolean isForceable(ActionResponse r) {
        return r != null && !r.ok() && WARNING_DESIGNERS.equals(r.code());
    }

    /**
     * Shows the dialog matching the response code. Returns {@code true} only when the user approved
     * Force Proceed for {@code WARNING_DESIGNERS_CONNECTED}; always {@code false} for every other code.
     */
    public static boolean confirmForce(Component parent, ActionResponse r) {
        if (r == null || r.ok()) {
            return false;
        }
        String code = r.code() == null ? ERROR : r.code();
        switch (code) {
            case WARNING_DESIGNERS:
                return GitDialogs.confirm(parent, "Designers are connected", designersBody(r), "Force Proceed", true);
            case WARNING_SENSITIVE:
                GitDialogs.notice(parent, "Sensitive files blocked", sensitiveBody(r));
                return false;
            case RBAC_DENIED:
                GitDialogs.notice(parent, "Promotion blocked by policy",
                    header("Your role cannot perform this action", detail(r, "Ask a Gateway administrator for permission."), true));
                return false;
            case WORKTREE_OWNERSHIP_DENIED:
                GitDialogs.notice(parent, "Worktree ownership denied",
                    header("This worktree belongs to another owner", detail(r, "Only the owning principal or an administrator may modify it."), true));
                return false;
            case SELF_APPROVAL_DENIED:
                GitDialogs.notice(parent, "Self-approval denied",
                    header("A different reviewer must approve this commit", detail(r, "The worktree owner cannot approve their own commit."), true));
                return false;
            case SECRET_DETECTED:
                GitDialogs.notice(parent, "Secret detected", secretBody(r));
                return false;
            case VALIDATION_FAILED:
                GitDialogs.notice(parent, "Validation failed",
                    header("Fix validation errors before proceeding", detail(r, "Review the validation report and fix the listed issues."), true));
                return false;
            case INVALID_JSON:
                GitDialogs.notice(parent, "Invalid JSON",
                    header("Fix the JSON before saving", detail(r, "Check the syntax in the Result editor."), true));
                return false;
            case NOT_APPROVED:
                GitDialogs.notice(parent, "Approval required",
                    header("This commit is not approved for promotion", detail(r, "Approve the current commit SHA before merging to live."), true));
                return false;
            case PROMOTE_MODE_DISABLED:
                GitDialogs.notice(parent, "Promote mode disabled",
                    header("This promotion mode is disabled", detail(r, "Approve the commit and use Apply & Merge to Live instead."), true));
                return false;
            case STALE_REVISION:
                GitDialogs.notice(parent, "Stale revision",
                    header("The worktree HEAD changed", detail(r, "Refresh the review and re-approve the latest commit before merging."), true));
                return false;
            case LEASE_EXPIRED:
                GitDialogs.notice(parent, "Lease expired",
                    header("The worktree lease has expired", detail(r, "Renew the lease before continuing."), true));
                return false;
            case RESOURCE_RESERVED:
                GitDialogs.notice(parent, "Resource reserved",
                    header("One or more resources are reserved", detail(r, "Another active worktree currently reserves these resources."), true));
                return false;
            case PAYLOAD_TOO_LARGE:
                GitDialogs.notice(parent, "Payload too large",
                    header("Request exceeded the allowed size limit", detail(r, "Split the change into smaller requests."), true));
                return false;
            case PROMOTE_ROLLED_BACK:
                GitDialogs.notice(parent, "Promotion rolled back",
                    header("Live repository was rolled back", detail(r, "The promotion failed after merging and the live repository was restored to its previous commit."), true));
                return false;
            case PROTECTED_MODE:
                GitDialogs.notice(parent, "Protected deployment mode", protectedBody(r));
                return false;
            default:
                GitDialogs.notice(parent, "Git operation failed", errorBody(r));
                return false;
        }
    }

    /**
     * Runs {@code call} off the EDT. {@code call.apply(false)} is attempted first; when the Gateway answers with
     * {@code WARNING_DESIGNERS_CONNECTED} the user is asked, and on approval {@code call.apply(true)} is issued.
     * The final response (possibly the original warning when the user declined) is delivered on the EDT to {@code onResult}.
     */
    public static void run(Component parent, Function<Boolean, ActionResponse> call,
                           Consumer<ActionResponse> onResult, Consumer<Throwable> onError) {
        Consumer<ActionResponse> finish = result -> {
            showBlock(parent, result);
            onResult.accept(result);
        };
        AsyncRunner.run(() -> call.apply(false), first -> {
            if (isForceable(first)) {
                if (confirmForce(parent, first)) {
                    AsyncRunner.run(() -> call.apply(true), finish, onError);
                } else {
                    onResult.accept(first);
                }
                return;
            }
            finish.accept(first);
        }, onError);
    }

    static void showBlock(Component parent, ActionResponse r) {
        if (r != null && !r.ok() && r.code() != null && NOTICE_CODES.contains(r.code())) {
            confirmForce(parent, r);
        }
    }

    private static String detail(ActionResponse r, String fallback) {
        return r.message() == null || r.message().isBlank() ? fallback : r.message();
    }

    // ------------------------------------------------------------------ dialog bodies

    private static JPanel header(String headline, String detail, boolean danger) {
        GitThemePalette p = GitThemePalette.current();
        JPanel panel = Ui.panel(new BorderLayout(12, 0), Ui.Surface.NONE);
        JLabel icon = new JLabel(GitIcons.warning(26, danger ? p.danger() : p.warning()));
        icon.setVerticalAlignment(javax.swing.SwingConstants.TOP);
        panel.add(icon, BorderLayout.WEST);
        JPanel text = Ui.panel(new BorderLayout(0, 6), Ui.Surface.NONE);
        text.add(Ui.bold(Ui.label(headline)), BorderLayout.NORTH);
        text.add(Ui.wrapped(detail, 360, Ui.Tone.MUTED), BorderLayout.CENTER);
        panel.add(text, BorderLayout.CENTER);
        return panel;
    }

    private static JPanel listBox(List<String> lines) {
        JPanel list = Ui.panel(new BorderLayout(), Ui.Surface.SURFACE);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        list.setBorder(Ui.pad(8, 10, 8, 10));
        for (String line : lines) {
            JLabel l = Ui.mono(Ui.label(line));
            l.setAlignmentX(Component.LEFT_ALIGNMENT);
            list.add(l);
            list.add(Box.createVerticalStrut(3));
        }
        JPanel wrap = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        wrap.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        wrap.add(list, BorderLayout.CENTER);
        return wrap;
    }

    static JPanel designersBody(ActionResponse r) {
        List<DesignerSessionInfo> sessions = r.activeDesigners() == null ? List.of() : r.activeDesigners();
        JPanel body = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        body.add(header(
            sessions.size() + (sessions.size() == 1 ? " Designer session is" : " Designer sessions are") + " connected",
            "This operation changes files the Gateway 8.3 is serving live. Connected Designers may lose or overwrite "
                + "unsaved work. Proceed only if you have coordinated with them.", true), BorderLayout.NORTH);
        List<String> lines = new java.util.ArrayList<>();
        for (DesignerSessionInfo s : sessions) {
            String project = s.projectName() == null || s.projectName().isBlank() ? "no project" : s.projectName();
            String addr = s.remoteAddress() == null ? "" : "  @ " + s.remoteAddress();
            lines.add(s.username() + "  \u00b7  " + project + addr);
        }
        if (lines.isEmpty()) {
            lines.add("(session details unavailable)");
        }
        body.add(listBox(lines), BorderLayout.CENTER);
        return body;
    }

    static JPanel sensitiveBody(ActionResponse r) {
        List<String> blocked = r.blockedPaths() == null ? List.of() : r.blockedPaths();
        JPanel body = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        body.add(header(
            blocked.size() + (blocked.size() == 1 ? " sensitive file is" : " sensitive files are") + " blocked",
            "These paths look like secrets, keystores or Gateway-local state and cannot be force-staged or promoted.",
            true), BorderLayout.NORTH);
        List<String> lines = new java.util.ArrayList<>(blocked.subList(0, Math.min(blocked.size(), 12)));
        if (blocked.size() > 12) {
            lines.add("\u2026 and " + (blocked.size() - 12) + " more");
        }
        if (lines.isEmpty()) {
            lines.add("(paths unavailable)");
        }
        body.add(listBox(lines), BorderLayout.CENTER);
        return body;
    }

    static JPanel secretBody(ActionResponse r) {
        List<String> blocked = r.blockedPaths() == null ? List.of() : r.blockedPaths();
        JPanel body = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        body.add(header(
            "Potential secret detected",
            detail(r, "Remove the secret material before committing, approving, or promoting this worktree."),
            true), BorderLayout.NORTH);
        if (!blocked.isEmpty()) {
            body.add(listBox(blocked.subList(0, Math.min(blocked.size(), 12))), BorderLayout.CENTER);
        }
        return body;
    }

    static JPanel protectedBody(ActionResponse r) {
        JPanel body = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        body.add(header("Gateway is in protected deployment mode",
            "Live operations that modify the running Gateway are blocked in this mode and cannot be forced from "
                + "the Designer. Switch the Gateway out of protected mode, or work in a worktree instead.", true),
            BorderLayout.NORTH);
        return body;
    }

    static JPanel errorBody(ActionResponse r) {
        JPanel body = Ui.panel(new BorderLayout(), Ui.Surface.NONE);
        String message = detail(r, "The Gateway reported an error.");
        body.add(header("Git operation failed", message, true), BorderLayout.NORTH);
        return body;
    }
}
