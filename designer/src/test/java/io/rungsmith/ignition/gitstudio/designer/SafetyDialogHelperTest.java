package io.rungsmith.ignition.gitstudio.designer;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DesignerSessionInfo;
import io.rungsmith.ignition.gitstudio.designer.client.AsyncRunner;
import io.rungsmith.ignition.gitstudio.designer.ui.GitDialogs;
import io.rungsmith.ignition.gitstudio.designer.ui.SafetyDialogHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafetyDialogHelperTest {
    private final List<String> shown = new ArrayList<>();
    private volatile boolean approve = true;

    @BeforeEach
    void setUp() {
        System.setProperty("java.awt.headless", "true");
        AsyncRunner.setSynchronousForTests(true);
        GitDialogs.setPresenterForTests((parent, title, body, okText, danger, noticeOnly) -> {
            shown.add(title + (noticeOnly ? " [notice]" : " [confirm:" + okText + "]"));
            return !noticeOnly && approve;
        });
    }

    @AfterEach
    void tearDown() {
        GitDialogs.setPresenterForTests(null);
        AsyncRunner.setSynchronousForTests(false);
    }

    private static ActionResponse fail(String code) {
        List<DesignerSessionInfo> designers = "WARNING_DESIGNERS_CONNECTED".equals(code)
            ? List.of(new DesignerSessionInfo("s1", "ann", "Demo", "10.0.0.5")) : List.of();
        List<String> blocked = "WARNING_SENSITIVE".equals(code) ? List.of("secrets/key.jks") : List.of();
        return new ActionResponse(false, code, code, null, false, designers, blocked);
    }

    private static final ActionResponse OK = new ActionResponse(true, "ok", "OK", null, true, List.of(), List.of());

    @Test
    void forceableOnlyForDesignerWarnings() {
        assertTrue(SafetyDialogHelper.isForceable(fail("WARNING_DESIGNERS_CONNECTED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("WARNING_SENSITIVE")));
        assertFalse(SafetyDialogHelper.isForceable(fail("PROTECTED_MODE")));
        assertFalse(SafetyDialogHelper.isForceable(fail("RBAC_DENIED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("WORKTREE_OWNERSHIP_DENIED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("SELF_APPROVAL_DENIED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("SECRET_DETECTED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("VALIDATION_FAILED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("INVALID_JSON")));
        assertFalse(SafetyDialogHelper.isForceable(fail("NOT_APPROVED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("PROMOTE_MODE_DISABLED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("STALE_REVISION")));
        assertFalse(SafetyDialogHelper.isForceable(fail("LEASE_EXPIRED")));
        assertFalse(SafetyDialogHelper.isForceable(fail("PROMOTE_ROLLED_BACK")));
        assertFalse(SafetyDialogHelper.isForceable(fail("ERROR")));
        assertFalse(SafetyDialogHelper.isForceable(OK));
        assertFalse(SafetyDialogHelper.isForceable(null));
    }

    @Test
    void securityAndValidationBlocksOnlyShowNotices() {
        List<String> nonForceable = List.of(
            "RBAC_DENIED", "WORKTREE_OWNERSHIP_DENIED", "SELF_APPROVAL_DENIED",
            "SECRET_DETECTED", "VALIDATION_FAILED", "INVALID_JSON", "NOT_APPROVED",
            "PROMOTE_MODE_DISABLED", "STALE_REVISION", "LEASE_EXPIRED", "PROMOTE_ROLLED_BACK",
            "WARNING_SENSITIVE"
        );
        for (String code : nonForceable) {
            assertFalse(SafetyDialogHelper.isForceable(fail(code)), code + " must never be forceable");
            List<Boolean> flags = new ArrayList<>();
            SafetyDialogHelper.run(null, force -> {
                flags.add(force);
                return fail(code);
            }, result -> assertEquals(code, result.code()), error -> { throw new AssertionError(error); });
            assertEquals(List.of(false), flags, code + " must never retry with force=true");
        }
        assertEquals(nonForceable.size(), shown.size());
        assertTrue(shown.stream().allMatch(s -> s.endsWith("[notice]")), shown.toString());
    }

    @Test
    void policyBlockAfterDesignerWarningOffersNoFurtherRetry() {
        List<Boolean> flags = new ArrayList<>();
        SafetyDialogHelper.run(null, force -> {
            flags.add(force);
            return fail(force ? "RBAC_DENIED" : "WARNING_DESIGNERS_CONNECTED");
        }, result -> assertEquals("RBAC_DENIED", result.code()), error -> { throw new AssertionError(error); });
        assertEquals(List.of(false, true), flags);
        assertEquals(List.of("Designers are connected [confirm:Force Proceed]", "Promotion blocked by policy [notice]"), shown);
    }

    @Test
    void protectedModeNeverOffersForce() {
        assertFalse(SafetyDialogHelper.confirmForce(null, fail("PROTECTED_MODE")));
        assertEquals(1, shown.size());
        assertTrue(shown.get(0).endsWith("[notice]"), shown.get(0));

        List<Boolean> forceFlags = new ArrayList<>();
        AtomicReference<ActionResponse> result = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> {
            forceFlags.add(force);
            return fail("PROTECTED_MODE");
        }, result::set, t -> {
            throw new AssertionError(t);
        });
        assertEquals(List.of(false), forceFlags, "must never be re-issued with force=true");
        assertEquals("PROTECTED_MODE", result.get().code());
    }

    @Test
    void designersWarningReissuesWithForceAfterApproval() {
        List<Boolean> forceFlags = new ArrayList<>();
        AtomicReference<ActionResponse> result = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> {
            forceFlags.add(force);
            return force ? OK : fail("WARNING_DESIGNERS_CONNECTED");
        }, result::set, t -> {
            throw new AssertionError(t);
        });
        assertEquals(List.of(false, true), forceFlags);
        assertTrue(result.get().ok());
        assertTrue(shown.get(0).contains("[confirm:Force Proceed]"), shown.get(0));
    }

    @Test
    void declinedForceKeepsOriginalWarning() {
        approve = false;
        List<Boolean> forceFlags = new ArrayList<>();
        AtomicReference<ActionResponse> result = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> {
            forceFlags.add(force);
            return fail("WARNING_DESIGNERS_CONNECTED");
        }, result::set, t -> {
            throw new AssertionError(t);
        });
        assertEquals(List.of(false), forceFlags);
        assertEquals("WARNING_DESIGNERS_CONNECTED", result.get().code());
    }

    @Test
    void okAndErrorResponsesPassThrough() {
        AtomicReference<ActionResponse> result = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> OK, result::set, t -> {
            throw new AssertionError(t);
        });
        assertTrue(result.get().ok());
        assertTrue(shown.isEmpty());

        AtomicReference<Throwable> error = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> {
            throw new IllegalStateException("x");
        }, r -> {
        }, error::set);
        assertEquals("x", error.get().getMessage());
    }

    @Test
    void agentPromoteAndRestoreReissueWithForceAfterApproval() {
        MockGitStudioClient mock = new MockGitStudioClient();
        AtomicReference<ActionResponse> promote = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> mock.promoteAgentWorktree("r", "/wt/claude", "merge", false, force),
            promote::set, t -> {
                throw new AssertionError(t);
            });
        assertTrue(promote.get().ok());
        assertTrue(promote.get().rescanned());
        assertEquals(List.of("agent.promote:/wt/claude:merge:false:false", "agent.promote:/wt/claude:merge:false:true"),
            mock.calls().stream().filter(c -> c.startsWith("agent.promote")).toList());

        AtomicReference<ActionResponse> restore = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> mock.restoreCommitFile("r", "abc", "a/view.json", force),
            restore::set, t -> {
                throw new AssertionError(t);
            });
        assertTrue(restore.get().ok());
        assertEquals(List.of("commit.restoreFile:a/view.json:false", "commit.restoreFile:a/view.json:true"),
            mock.calls().stream().filter(c -> c.startsWith("commit.restoreFile")).toList());
        assertEquals(2, shown.size(), "one Force Proceed confirmation per live-file operation");
    }

    @Test
    void declinedForceNeverPromotesOrRestores() {
        approve = false;
        MockGitStudioClient mock = new MockGitStudioClient();
        AtomicReference<ActionResponse> promote = new AtomicReference<>();
        SafetyDialogHelper.run(null, force -> mock.promoteAgentWorktree("r", "/wt/codex", "import", false, force),
            promote::set, t -> {
                throw new AssertionError(t);
            });
        assertFalse(promote.get().ok());
        assertEquals("WARNING_DESIGNERS_CONNECTED", promote.get().code());
        assertEquals(List.of("agent.promote:/wt/codex:import:false:false"),
            mock.calls().stream().filter(c -> c.startsWith("agent.promote")).toList());
    }
}
