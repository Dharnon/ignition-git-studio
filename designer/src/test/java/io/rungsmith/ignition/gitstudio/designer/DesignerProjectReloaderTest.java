package io.rungsmith.ignition.gitstudio.designer;

import com.inductiveautomation.ignition.designer.model.DesignerContext;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader.ReloadResult;
import io.rungsmith.ignition.gitstudio.designer.ui.DesignerProjectReloader.UnsavedStatus;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DesignerProjectReloaderTest {

    @Test
    void nullContextReportsUnknownStateAndBlocksReload() {
        for (DesignerProjectReloader reloader : new DesignerProjectReloader[] {
            DesignerProjectReloader.none(), new DesignerProjectReloader((DesignerContext) null)}) {
            assertEquals(UnsavedStatus.UNKNOWN, reloader.checkUnsaved().status());
            assertEquals(-1, reloader.unsavedChangeCount());
            ReloadResult r = reloader.reloadIfClean();
            assertFalse(r.reloaded());
            assertEquals(0, r.unsavedCount());
            assertTrue(r.blockedByUnknownState());
            assertTrue(r.message().contains("No active DesignerContext"), r.message());
            assertFalse(reloader.isAvailable());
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
        assertFalse(r.blockedByUnknownState());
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
        assertFalse(r.blockedByUnknownState());
        assertEquals(1, reloads.get());
    }

    @Test
    void throwingCounterAndNegativeCountFailClosedWithoutCallingUpdater() {
        AtomicInteger reloads = new AtomicInteger();
        DesignerProjectReloader brokenCounter = DesignerProjectReloader.of(() -> {
            throw new IllegalStateException("no project");
        }, reloads::incrementAndGet);
        assertEquals(-1, brokenCounter.unsavedChangeCount());
        assertEquals(UnsavedStatus.UNKNOWN, brokenCounter.checkUnsaved().status());
        ReloadResult brokenResult = brokenCounter.reloadIfClean();
        assertFalse(brokenResult.reloaded());
        assertTrue(brokenResult.blockedByUnknownState());
        assertTrue(brokenResult.message().startsWith("Cannot safely reload:"), brokenResult.message());
        assertEquals(0, reloads.get(), "updater must never be called when state is unknown");

        DesignerProjectReloader negativeCounter = DesignerProjectReloader.of(() -> -2, reloads::incrementAndGet);
        assertEquals(-1, negativeCounter.unsavedChangeCount());
        ReloadResult negResult = negativeCounter.reloadIfClean();
        assertFalse(negResult.reloaded());
        assertTrue(negResult.blockedByUnknownState());
        assertEquals(0, reloads.get(), "updater must never be called on negative unsaved count");
    }

    @Test
    void updaterFailuresAreReportedNotThrown() {
        DesignerProjectReloader failing = DesignerProjectReloader.of(() -> 0, () -> {
            throw new IllegalStateException("updateProject unavailable");
        });
        ReloadResult r = failing.reloadIfClean();
        assertFalse(r.reloaded());
        assertFalse(r.blockedByUnknownState());
        assertTrue(r.message().contains("updateProject unavailable"), r.message());
    }

    @Test
    void headlessDesignerContextWithoutProjectOrFrameFailsClosed() {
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
        assertEquals(-1, reloader.unsavedChangeCount(), "null project => unknown unsaved state");
        ReloadResult r = reloader.reloadIfClean();
        assertFalse(r.reloaded(), "null project must fail closed");
        assertTrue(r.blockedByUnknownState());
        assertTrue(r.message().contains("Active project unavailable"), r.message());
    }

    @Test
    void edtRecheckBlocksReloadIfEditOccursRightBeforeEdtExecution() {
        AtomicInteger checks = new AtomicInteger();
        AtomicInteger reloads = new AtomicInteger();
        DesignerProjectReloader reloader = DesignerProjectReloader.of(
            () -> checks.incrementAndGet() >= 2 ? 1 : 0,
            reloads::incrementAndGet);
        ReloadResult r = reloader.reloadIfClean();
        assertFalse(r.reloaded(), "concurrent edit before EDT execution must abort reload");
        assertTrue(r.blockedByUnsavedChanges());
        assertEquals(1, r.unsavedCount());
        assertEquals(0, reloads.get(), "updater must not run when EDT re-check finds edits");
    }

    @Test
    void cleanEdtRecheckInvokesUpdateProject() {
        AtomicInteger checks = new AtomicInteger();
        AtomicInteger reloads = new AtomicInteger();
        DesignerProjectReloader reloader = DesignerProjectReloader.of(() -> {
            checks.incrementAndGet();
            return 0;
        }, reloads::incrementAndGet);
        ReloadResult r = reloader.reloadIfClean();
        assertTrue(r.reloaded());
        assertFalse(r.blockedByUnknownState());
        assertEquals(1, reloads.get());
        assertEquals(2, checks.get(), "must check before and re-check on EDT before updating");
    }

    @Test
    void edtRecheckBlocksReloadIfCounterThrowsOnEdt() {
        AtomicInteger checks = new AtomicInteger();
        AtomicInteger reloads = new AtomicInteger();
        DesignerProjectReloader reloader = DesignerProjectReloader.of(() -> {
            if (checks.incrementAndGet() >= 2) {
                throw new IllegalStateException("project closed");
            }
            return 0;
        }, reloads::incrementAndGet);
        ReloadResult r = reloader.reloadIfClean();
        assertFalse(r.reloaded());
        assertTrue(r.blockedByUnknownState());
        assertEquals(0, reloads.get(), "updater must not run if EDT re-check throws");
    }
}
