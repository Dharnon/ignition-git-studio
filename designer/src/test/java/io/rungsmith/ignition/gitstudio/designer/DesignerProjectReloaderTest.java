package io.rungsmith.ignition.gitstudio.designer;

import com.inductiveautomation.ignition.designer.model.DesignerContext;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader.ReloadResult;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DesignerProjectReloaderTest {

    @Test
    void nullContextReportsNoActiveDesignerContext() {
        for (DesignerProjectReloader reloader : new DesignerProjectReloader[] {
            DesignerProjectReloader.none(), new DesignerProjectReloader((DesignerContext) null)}) {
            ReloadResult r = reloader.reloadIfClean();
            assertFalse(r.reloaded());
            assertEquals(0, r.unsavedCount());
            assertEquals("No active DesignerContext", r.message());
            assertFalse(reloader.isAvailable());
            assertEquals(0, reloader.unsavedChangeCount());
        }
    }

    @Test
    void unsavedEditsBlockTheReloadWithTheExpectedMessage() {
        AtomicInteger reloads = new AtomicInteger();
        DesignerProjectReloader reloader = DesignerProjectReloader.of(() -> 3, reloads::incrementAndGet);
        ReloadResult r = reloader.reloadIfClean();
        assertFalse(r.reloaded());
        assertEquals(3, r.unsavedCount());
        assertTrue(r.blockedByUnsavedChanges());
        assertEquals("Unsaved local changes \u2014 save or discard, then click Reload Project", r.message());
        assertEquals(0, reloads.get(), "must not reload over unsaved edits");
    }

    @Test
    void cleanProjectIsReloadedImmediately() {
        AtomicInteger reloads = new AtomicInteger();
        AtomicInteger unsaved = new AtomicInteger(2);
        DesignerProjectReloader reloader = DesignerProjectReloader.of(unsaved::get, reloads::incrementAndGet);
        assertFalse(reloader.reloadIfClean().reloaded());
        unsaved.set(0);   // the user saved, then clicked "Reload Project"
        ReloadResult r = reloader.reloadIfClean();
        assertTrue(r.reloaded());
        assertEquals(1, reloads.get());
    }

    @Test
    void failuresAreReportedNotThrown() {
        DesignerProjectReloader failing = DesignerProjectReloader.of(() -> 0, () -> {
            throw new IllegalStateException("updateProject unavailable");
        });
        ReloadResult r = failing.reloadIfClean();
        assertFalse(r.reloaded());
        assertTrue(r.message().contains("updateProject unavailable"), r.message());

        DesignerProjectReloader brokenCounter = DesignerProjectReloader.of(() -> {
            throw new IllegalStateException("no project");
        }, () -> { });
        assertEquals(0, brokenCounter.unsavedChangeCount());
        assertTrue(brokenCounter.reloadIfClean().reloaded());
    }

    @Test
    void headlessDesignerContextWithoutProjectOrFrameIsNullSafe() {
        DesignerContext context = (DesignerContext) Proxy.newProxyInstance(DesignerContext.class.getClassLoader(),
            new Class<?>[] {DesignerContext.class}, (proxy, method, args) -> {
                Class<?> type = method.getReturnType();
                if (type == boolean.class) return false;
                if (type == int.class) return 0;
                if (type == long.class) return 0L;
                return null;
            });
        DesignerProjectReloader reloader = new DesignerProjectReloader(context);
        assertTrue(reloader.isAvailable());
        assertEquals(0, reloader.unsavedChangeCount(), "null project => no unsaved edits");
        ReloadResult r = reloader.reloadIfClean();
        assertFalse(r.reloaded(), "no Designer frame to update");
        assertEquals(0, r.unsavedCount());
        assertTrue(r.message().startsWith("Could not reload the Designer project"), r.message());
    }
}
