package io.rungsmith.ignition.gitstudio.designer.ui;

import com.inductiveautomation.ignition.designer.model.DesignerContext;

import java.awt.EventQueue;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.IntSupplier;
import javax.swing.SwingUtilities;

/**
 * Reloads the open Designer project after Git changed the live Gateway files (branch checkout, commit checkout,
 * single-file restore, agent worktree promote).
 *
 * <p>Fail-closed: the reload is only performed when the Designer has verified zero unsaved local edits. If the
 * context, project, or change list is unavailable, or checking throws/returns a negative count, reload is aborted so
 * local work is never silently discarded. For live Designer contexts, the unsaved count is re-checked on the Swing EDT
 * immediately before invoking {@code IgnitionDesigner.updateProject()}.
 */
public final class DesignerProjectReloader {

    public enum UnsavedStatus { CLEAN, DIRTY, UNKNOWN }

    public record UnsavedCheck(UnsavedStatus status, int count, String reason) {}

    /** Outcome of a reload attempt. */
    public record ReloadResult(boolean reloaded, int unsavedCount, boolean unknownState, String message) {
        public ReloadResult(boolean reloaded, int unsavedCount, String message) {
            this(reloaded, unsavedCount, false, message);
        }

        public boolean blockedByUnsavedChanges() {
            return !reloaded && unsavedCount > 0;
        }

        public boolean blockedByUnknownState() {
            return !reloaded && unknownState;
        }
    }

    private static final class ReloadAbortException extends RuntimeException {
        final int unsavedCount;
        final boolean unknownState;

        ReloadAbortException(int unsavedCount, boolean unknownState, String message) {
            super(message);
            this.unsavedCount = unsavedCount;
            this.unknownState = unknownState;
        }
    }

    public static final String NO_CONTEXT = "No active DesignerContext";
    public static final String UNSAVED = "Unsaved local changes \u2014 save or discard, then click Reload Project";
    public static final String RELOADED = "Designer project reloaded";

    private final IntSupplier unsavedCounter;
    private final Runnable updater;
    private final boolean available;

    public DesignerProjectReloader(DesignerContext context) {
        this.available = context != null;
        this.unsavedCounter = () -> countUnsavedStrict(context);
        this.updater = () -> invokeUpdateProject(context);
    }

    private DesignerProjectReloader(IntSupplier unsavedCounter, Runnable updater) {
        this.available = true;
        this.unsavedCounter = unsavedCounter;
        this.updater = updater;
    }

    /** Test seam: a reloader with an injected unsaved-edit counter and project updater (with EDT re-check). */
    public static DesignerProjectReloader of(IntSupplier unsavedCounter, Runnable updater) {
        return new DesignerProjectReloader(unsavedCounter, () -> runWithEdtRecheck(unsavedCounter, updater));
    }

    /** A reloader without a Designer (tests, headless mode): every attempt reports {@link #NO_CONTEXT}. */
    public static DesignerProjectReloader none() {
        return new DesignerProjectReloader((DesignerContext) null);
    }

    public boolean isAvailable() {
        return available;
    }

    /** Verifies whether the active Designer project has unsaved local edits (fail-closed on errors/missing state). */
    public UnsavedCheck checkUnsaved() {
        if (!available) {
            return new UnsavedCheck(UnsavedStatus.UNKNOWN, -1, NO_CONTEXT);
        }
        int count;
        try {
            count = unsavedCounter.getAsInt();
        } catch (RuntimeException | LinkageError ex) {
            String cause = ex.getMessage() == null || ex.getMessage().isBlank()
                ? ex.getClass().getSimpleName() : ex.getMessage();
            return new UnsavedCheck(UnsavedStatus.UNKNOWN, -1, "Could not verify unsaved local changes: " + cause);
        }
        if (count < 0) {
            return new UnsavedCheck(UnsavedStatus.UNKNOWN, -1, "Could not verify unsaved local changes: invalid count " + count);
        }
        if (count > 0) {
            return new UnsavedCheck(UnsavedStatus.DIRTY, count, UNSAVED);
        }
        return new UnsavedCheck(UnsavedStatus.CLEAN, 0, null);
    }

    /** Number of unsaved local project edits; {@code -1} when unknown or headless. */
    public int unsavedChangeCount() {
        UnsavedCheck check = checkUnsaved();
        return check.status() == UnsavedStatus.UNKNOWN ? -1 : check.count();
    }

    /** Reloads the project only when unsaved edits are verified to be zero; otherwise explains why it did not. */
    public ReloadResult reloadIfClean() {
        UnsavedCheck check = checkUnsaved();
        if (check.status() == UnsavedStatus.UNKNOWN) {
            return new ReloadResult(false, 0, true, "Cannot safely reload: " + check.reason());
        }
        if (check.status() == UnsavedStatus.DIRTY) {
            return new ReloadResult(false, check.count(), false, UNSAVED);
        }
        try {
            updater.run();
            return new ReloadResult(true, 0, false, RELOADED);
        } catch (ReloadAbortException ex) {
            return new ReloadResult(false, ex.unsavedCount, ex.unknownState, ex.getMessage());
        } catch (RuntimeException | LinkageError ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            return new ReloadResult(false, 0, false, "Could not reload the Designer project: " + cause.getMessage());
        }
    }

    // ------------------------------------------------------------------ Designer plumbing

    private static int countUnsavedStrict(DesignerContext context) {
        if (context == null) {
            throw new IllegalStateException(NO_CONTEXT);
        }
        var project = context.getProject();
        if (project == null) {
            throw new IllegalStateException("Active project unavailable");
        }
        List<?> changes = project.getChanges();
        if (changes == null) {
            throw new IllegalStateException("Project changes unavailable");
        }
        return changes.size();
    }

    private static void invokeUpdateProject(DesignerContext context) {
        if (context == null) {
            throw new ReloadAbortException(0, true, "Cannot safely reload: " + NO_CONTEXT);
        }
        Object frame = context.getFrame();
        if (frame == null) {
            throw new IllegalStateException("Designer frame unavailable");
        }
        Method update;
        try {
            update = frame.getClass().getMethod("updateProject");
        } catch (NoSuchMethodException ex) {
            throw new IllegalStateException("IgnitionDesigner.updateProject() is not available in this Designer version", ex);
        }
        runWithEdtRecheck(() -> countUnsavedStrict(context), () -> {
            try {
                update.invoke(frame);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage(), ex);
            }
        });
    }

    /** Re-checks {@code counter} on the Swing EDT immediately before running {@code action}. */
    static void runWithEdtRecheck(IntSupplier counter, Runnable action) {
        Runnable task = () -> {
            int edtCount;
            try {
                edtCount = counter.getAsInt();
            } catch (RuntimeException | LinkageError ex) {
                String cause = ex.getMessage() == null || ex.getMessage().isBlank()
                    ? ex.getClass().getSimpleName() : ex.getMessage();
                throw new ReloadAbortException(0, true, "Cannot safely reload: Could not verify unsaved local changes: " + cause);
            }
            if (edtCount < 0) {
                throw new ReloadAbortException(0, true, "Cannot safely reload: invalid unsaved count " + edtCount);
            }
            if (edtCount > 0) {
                throw new ReloadAbortException(edtCount, false, UNSAVED);
            }
            action.run();
        };
        if (EventQueue.isDispatchThread()) {
            task.run();
            return;
        }
        try {
            SwingUtilities.invokeAndWait(task);
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof ReloadAbortException abort) {
                throw abort;
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException(cause != null ? cause.getMessage() : ex.getMessage(), cause);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ReloadAbortException(0, true, "Cannot safely reload: interrupted while waiting for EDT");
        }
    }
}
