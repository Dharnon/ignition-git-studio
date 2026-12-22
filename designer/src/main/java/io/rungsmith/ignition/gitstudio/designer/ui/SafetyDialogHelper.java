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
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Turns Gateway safety codes into explicit Designer-side confirmation.
 * <ul>
 *   <li>{@code WARNING_DESIGNERS_CONNECTED}: lists the connected Designers, Force Proceed re-issues the call.</li>
 *   <li>{@code WARNING_SENSITIVE}: lists the blocked sensitive paths, Force Proceed re-issues the call.</li>
 *   <li>{@code PROTECTED_MODE}: informational only &mdash; force is never offered.</li>
 *   <li>{@code RBAC_DENIED}, {@code INVALID_JSON} and {@code ERROR}: informational only.</li>
 * </ul>
 */
public final class SafetyDialogHelper {
    public static final String WARNING_DESIGNERS = "WARNING_DESIGNERS_CONNECTED";
    public static final String WARNING_SENSITIVE = "WARNING_SENSITIVE";
    public static final String PROTECTED_MODE = "PROTECTED_MODE";
    public static final String RBAC_DENIED = "RBAC_DENIED";
    public static final String INVALID_JSON = "INVALID_JSON";
    public static final String ERROR = "ERROR";

    private SafetyDialogHelper() {
    }

    /** True when the response is a warning the user may override with Force Proceed. */
    public static boolean isForceable(ActionResponse r) {
        return r != null && !r.ok() && (WARNING_DESIGNERS.equals(r.code()) || WARNING_SENSITIVE.equals(r.code()));
    }

    /**
     * Shows the dialog matching the response code. Returns {@code true} only when the user approved
     * Force Proceed; always {@code false} for {@code PROTECTED_MODE}, {@code ERROR} and OK responses.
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
                return GitDialogs.confirm(parent, "Sensitive files detected", sensitiveBody(r), "Force Proceed", true);
            case RBAC_DENIED:
                GitDialogs.notice(parent, "Promotion blocked by policy",
                    header("Your role cannot promote this worktree", detail(r, "Ask a Gateway administrator for promotion access."), true));
                return false;
            case INVALID_JSON:
                GitDialogs.notice(parent, "Invalid JSON",
                    header("Fix the JSON before saving", detail(r, "Check the syntax in the Result editor."), true));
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
     * Runs {@code call} off the EDT. {@code call.apply(false)} is attempted first; when the Gateway answers with a
     * forceable warning the user is asked, and on approval {@code call.apply(true)} is issued. The final response
     * (possibly the original warning when the user declined) is delivered on the EDT to {@code onResult}.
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
        if (r != null && !r.ok() && (PROTECTED_MODE.equals(r.code())
                || RBAC_DENIED.equals(r.code()) || INVALID_JSON.equals(r.code()))) {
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
            "These paths look like secrets, keystores or Gateway-local state and are excluded by default. "
                + "Committing them can leak credentials into Git history.", true), BorderLayout.NORTH);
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
