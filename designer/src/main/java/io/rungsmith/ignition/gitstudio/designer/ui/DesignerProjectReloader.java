package io.rungsmith.ignition.gitstudio.designer.ui;

import com.inductiveautomation.ignition.designer.model.DesignerContext;

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.IntSupplier;

/**
 * Reloads the open Designer project after Git changed the live Gateway files (branch checkout, commit checkout,
 * single-file restore, agent worktree promote).
 *
 * <p>The reload is only performed when the Designer has no unsaved local edits: reloading would silently discard
 * them. {@code IgnitionDesigner.updateProject()} is invoked reflectively on {@code context.getFrame()} so the module
 * compiles against {@code designer-api} only. Every failure mode (no context, headless/mock mode, missing API) is
 * reported through {@link ReloadResult} and never thrown.
 */
public final class DesignerProjectReloader {

    /** Outcome of a reload attempt. */
    public record ReloadResult(boolean reloaded, int unsavedCount, String message) {
        public boolean blockedByUnsavedChanges() {
            return !reloaded && unsavedCount > 0;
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
        this.unsavedCounter = () -> countUnsaved(context);
        this.updater = () -> invokeUpdateProject(context);
    }

    private DesignerProjectReloader(IntSupplier unsavedCounter, Runnable updater) {
        this.available = true;
        this.unsavedCounter = unsavedCounter;
        this.updater = updater;
    }

    /** Test seam: a reloader with an injected unsaved-edit counter and project updater. */
    public static DesignerProjectReloader of(IntSupplier unsavedCounter, Runnable updater) {
        return new DesignerProjectReloader(unsavedCounter, updater);
    }

    /** A reloader without a Designer (tests, headless mode): every attempt reports {@link #NO_CONTEXT}. */
    public static DesignerProjectReloader none() {
        return new DesignerProjectReloader((DesignerContext) null);
    }

    public boolean isAvailable() {
        return available;
    }

    /** Number of unsaved local project edits; 0 when unknown or headless. */
    public int unsavedChangeCount() {
        if (!available) {
            return 0;
        }
        try {
            return Math.max(0, unsavedCounter.getAsInt());
        } catch (RuntimeException | LinkageError ex) {
            return 0;
        }
    }

    /** Reloads the project when no unsaved edits exist; otherwise explains why it did not. */
    public ReloadResult reloadIfClean() {
        if (!available) {
            return new ReloadResult(false, 0, NO_CONTEXT);
        }
        int unsaved = unsavedChangeCount();
        if (unsaved > 0) {
            return new ReloadResult(false, unsaved, UNSAVED);
        }
        try {
            updater.run();
            return new ReloadResult(true, 0, RELOADED);
        } catch (RuntimeException | LinkageError ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            return new ReloadResult(false, 0, "Could not reload the Designer project: " + cause.getMessage());
        }
    }

    // ------------------------------------------------------------------ Designer plumbing

    private static int countUnsaved(DesignerContext context) {
        if (context == null) {
            return 0;
        }
        var project = context.getProject();
        if (project == null) {
            return 0;
        }
        List<?> changes = project.getChanges();
        return changes == null ? 0 : changes.size();
    }

    private static void invokeUpdateProject(DesignerContext context) {
        if (context == null) {
            throw new IllegalStateException(NO_CONTEXT);
        }
        Object frame = context.getFrame();
        if (frame == null) {
            throw new IllegalStateException("Designer frame unavailable");
        }
        try {
            Method update = frame.getClass().getMethod("updateProject");
            Ui.onEdt(() -> {
                try {
                    update.invoke(frame);
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException(ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage(), ex);
                }
            });
        } catch (NoSuchMethodException ex) {
            throw new IllegalStateException("IgnitionDesigner.updateProject() is not available in this Designer version", ex);
        }
    }
}
