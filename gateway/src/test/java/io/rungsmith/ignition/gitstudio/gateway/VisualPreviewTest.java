package io.rungsmith.ignition.gitstudio.gateway;

import static org.junit.jupiter.api.Assertions.*;

import com.inductiveautomation.ignition.common.audit.AuditRecord;
import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.model.ApplicationScope;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;
import io.rungsmith.ignition.gitstudio.gateway.engine.JGitEmbeddedEngine;
import io.rungsmith.ignition.gitstudio.gateway.engine.PureJavaWorktreeManager;
import io.rungsmith.ignition.gitstudio.gateway.security.CredentialStore;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService.CallerContext;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService.PreviewAccessDeniedException;
import io.rungsmith.ignition.gitstudio.gateway.service.IgnitionSafetyGuard;
import io.rungsmith.ignition.gitstudio.gateway.service.WorktreePreviewStore;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class VisualPreviewTest {
    private static final byte[] MINIMAL_PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
    private static final String MINIMAL_PNG_B64 = Base64.getEncoder().encodeToString(MINIMAL_PNG);
    private static final String HOME_VIEW_PATH =
            "com.inductiveautomation.perspective/views/Home/view.json";

    @TempDir Path data;
    private Path project;
    private JGitEmbeddedEngine engine;
    private GitStudioService service;
    private final List<AuditRecord> audits = new ArrayList<>();

    private final CallerContext agentA =
            new CallerContext("agent-a", "10.0.0.10", ApplicationScope.GATEWAY, true, Set.of(), null, true);
    private final CallerContext agentB =
            new CallerContext("agent-b", "10.0.0.11", ApplicationScope.GATEWAY, true, Set.of(), null, true);

    @BeforeEach
    void setup() throws Exception {
        audits.clear();
        project = Files.createDirectories(data.resolve("projects/demo"));
        Files.writeString(project.resolve("project.json"), "{\"title\":\"Demo\",\"enabled\":true}");
        String viewDir = "com.inductiveautomation.perspective/views/Home";
        Files.createDirectories(project.resolve(viewDir));
        Files.writeString(project.resolve(viewDir + "/resource.json"),
                "{\"version\":1,\"scope\":\"G\",\"files\":[\"view.json\"]}");
        Files.writeString(project.resolve(viewDir + "/view.json"),
                "{\"root\":{\"type\":\"ia.container.flex\",\"children\":[]}}");
        engine = new JGitEmbeddedEngine();
        engine.initRepo(project, "main");
        engine.stage(project, List.of("project.json", viewDir + "/resource.json", viewDir + "/view.json"));
        engine.commit(project, "Initial commit", false, "Admin", "admin@local");
        var store = new CredentialStore(null, data.resolve("local"));
        var guard = new IgnitionSafetyGuard(null, List::of, () -> false, id -> {}, audits::add);
        service = new GitStudioService(data, engine, store, guard);
    }

    private JsonObject obj(String worktreePath) {
        JsonObject o = new JsonObject();
        o.addProperty("repoId", "project:demo");
        if (worktreePath != null) o.addProperty("worktreePath", worktreePath);
        return o;
    }

    private AgentClaimResponse claimAgentA() throws Exception {
        JsonObject args = obj(null);
        args.addProperty("agentName", "agentA");
        args.addProperty("task", "Preview test");
        var claim = (AgentClaimResponse) service.execute("agent.claim", args, agentA);
        assertTrue(claim.ok(), claim.message());
        return claim;
    }

    private JsonObject uploadArgs(String wtPath, String resourcePath, String viewport) {
        JsonObject args = obj(wtPath);
        args.addProperty("resourcePath", resourcePath);
        args.addProperty("viewport", viewport);
        args.addProperty("renderer", "playwright-chromium");
        args.addProperty("note", "Initial check");
        args.addProperty("beforePngBase64", "data:image/png;base64," + MINIMAL_PNG_B64);
        args.addProperty("afterPngBase64", MINIMAL_PNG_B64);
        args.addProperty("diffPngBase64", MINIMAL_PNG_B64);

        JsonObject metrics = new JsonObject();
        metrics.addProperty("width", 1280);
        metrics.addProperty("height", 720);
        metrics.addProperty("consoleErrors", 0);
        metrics.addProperty("qualityWarnings", 1);
        metrics.addProperty("horizontalOverflowPx", 0);
        metrics.addProperty("pixelDiffPercent", 2.5);
        metrics.addProperty("renderTimeMs", 340);
        args.add("beforeMetrics", metrics);
        args.add("afterMetrics", metrics);

        JsonArray samples = new JsonArray();
        for (int i = 0; i < 12; i++) {
            samples.add("error-" + i + "-" + "x".repeat(300));
        }
        args.add("consoleErrorSamples", samples);
        return args;
    }

    @Test
    void uploadListReadDeleteRoundtrip() throws Exception {
        var claim = claimAgentA();
        String wt = claim.worktree().worktree().path();
        String headSha = claim.worktree().worktree().headSha();

        var uploadRes = (ActionResponse) service.execute(
                "agent.uploadPreview", uploadArgs(wt, HOME_VIEW_PATH, "desktop"), agentA);
        assertTrue(uploadRes.ok(), uploadRes.message());
        assertEquals("OK", uploadRes.code());
        String id = uploadRes.detail();
        assertTrue(id.matches("^[0-9a-f]{16}$"));

        // Verify working tree is completely clean (stored inside git admin dir)
        assertTrue(engine.listWorktreeDirtyPaths(project, Path.of(wt)).isEmpty());

        var listed = (VisualPreviewResponse) service.execute("agent.listPreviews", obj(wt), agentA);
        assertEquals("project:demo", listed.repoId());
        assertEquals(wt, listed.worktreePath());
        assertEquals(headSha, listed.currentHeadSha());
        assertEquals(1, listed.captures().size());

        var cap = listed.captures().get(0);
        assertEquals(id, cap.id());
        assertEquals("Home", cap.viewPath());
        assertEquals(HOME_VIEW_PATH, cap.resourcePath());
        assertEquals("desktop", cap.viewport());
        assertEquals(headSha, cap.headSha());
        assertFalse(cap.stale());
        assertEquals("playwright-chromium", cap.renderer());
        assertEquals("agent-a", cap.capturedBy());
        assertTrue(cap.hasBeforePng());
        assertTrue(cap.hasAfterPng());
        assertTrue(cap.hasDiffPng());
        assertNotNull(cap.beforeMetrics());
        assertEquals(1280, cap.afterMetrics().width());
        assertEquals(10, cap.consoleErrorSamples().size());
        assertEquals(240, cap.consoleErrorSamples().get(0).length());
        assertEquals("Initial check", cap.note());

        // Read via JSON endpoint (base64)
        JsonObject imgArgs = obj(wt);
        imgArgs.addProperty("id", id);
        imgArgs.addProperty("kind", "after");
        var imgData = (VisualPreviewImageData) service.execute("agent.previewImage", imgArgs, agentA);
        assertEquals(id, imgData.id());
        assertEquals("after", imgData.kind());
        assertEquals("image/png", imgData.contentType());
        assertArrayEquals(MINIMAL_PNG, Base64.getDecoder().decode(imgData.base64()));

        // Read raw bytes for binary route
        byte[] raw = service.readPreviewImageBytes("project:demo", wt, id, "before", agentA);
        assertArrayEquals(MINIMAL_PNG, raw);
        byte[] diffRaw = service.readPreviewImageBytes("project:demo", wt, id, "diff", agentA);
        assertArrayEquals(MINIMAL_PNG, diffRaw);

        // Delete single capture
        JsonObject delArgs = obj(wt);
        delArgs.addProperty("id", id);
        var delRes = (ActionResponse) service.execute("agent.deletePreview", delArgs, agentA);
        assertTrue(delRes.ok());

        var afterDel = (VisualPreviewResponse) service.execute("agent.listPreviews", obj(wt), agentA);
        assertTrue(afterDel.captures().isEmpty());
        assertNull(service.readPreviewImageBytes("project:demo", wt, id, "after", agentA));
    }

    @Test
    void rejectsInvalidPngSignatureOversizedAndMissingImages() throws Exception {
        String wt = claimAgentA().worktree().worktree().path();

        // Bad PNG signature (JPEG/text bytes)
        JsonObject badSig = uploadArgs(wt, HOME_VIEW_PATH, "desktop");
        badSig.addProperty("beforePngBase64", Base64.getEncoder().encodeToString("not a png file!!".getBytes()));
        var badSigRes = (ActionResponse) service.execute("agent.uploadPreview", badSig, agentA);
        assertFalse(badSigRes.ok());
        assertEquals("INVALID_PREVIEW_IMAGE", badSigRes.code());

        // Missing both before and after
        JsonObject missingBoth = obj(wt);
        missingBoth.addProperty("resourcePath", HOME_VIEW_PATH);
        missingBoth.addProperty("viewport", "desktop");
        var missingRes = (ActionResponse) service.execute("agent.uploadPreview", missingBoth, agentA);
        assertFalse(missingRes.ok());
        assertEquals("INVALID_PREVIEW_IMAGE", missingRes.code());

        // Oversized (> 1.5 MiB) PNG
        byte[] oversized = new byte[WorktreePreviewStore.MAX_IMAGE_BYTES + 1];
        byte[] sig = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(sig, 0, oversized, 0, sig.length);
        JsonObject big = obj(wt);
        big.addProperty("resourcePath", HOME_VIEW_PATH);
        big.addProperty("viewport", "desktop");
        big.addProperty("afterPngBase64", Base64.getEncoder().encodeToString(oversized));
        var bigRes = (ActionResponse) service.execute("agent.uploadPreview", big, agentA);
        assertFalse(bigRes.ok());
        assertEquals("INVALID_PREVIEW_IMAGE", bigRes.code());
    }

    @Test
    void rejectsInvalidResourcePathAndViewport() throws Exception {
        String wt = claimAgentA().worktree().worktree().path();

        for (String badPath : List.of(
                "../secret/view.json",
                "ignition/script-python/demo/code.py",
                "com.inductiveautomation.perspective/views/Home/resource.json",
                "com.inductiveautomation.perspective/views/../Other/view.json")) {
            JsonObject args = uploadArgs(wt, badPath, "desktop");
            assertThrows(IllegalArgumentException.class,
                    () -> service.execute("agent.uploadPreview", args, agentA), badPath);
        }

        for (String badViewport : List.of("tablet", "12x34", "12800x720", "../bad", "1280x")) {
            JsonObject args = uploadArgs(wt, HOME_VIEW_PATH, badViewport);
            assertThrows(IllegalArgumentException.class,
                    () -> service.execute("agent.uploadPreview", args, agentA), badViewport);
        }

        // Valid WxH viewport succeeds
        JsonObject okArgs = uploadArgs(wt, HOME_VIEW_PATH, "1440x900");
        assertTrue(((ActionResponse) service.execute("agent.uploadPreview", okArgs, agentA)).ok());
    }

    @Test
    void enforcesOwnershipLeaseAndOptimisticConcurrency() throws Exception {
        var claim = claimAgentA();
        String wt = claim.worktree().worktree().path();
        String headSha = claim.worktree().worktree().headSha();

        var upload = (ActionResponse) service.execute(
                "agent.uploadPreview", uploadArgs(wt, HOME_VIEW_PATH, "desktop"), agentA);
        assertTrue(upload.ok());
        String id = upload.detail();

        // Agent B denied on list, previewImage, upload, delete
        assertEquals("WORKTREE_OWNERSHIP_DENIED",
                ((ActionResponse) service.execute("agent.listPreviews", obj(wt), agentB)).code());
        JsonObject imgArgs = obj(wt);
        imgArgs.addProperty("id", id);
        imgArgs.addProperty("kind", "after");
        assertEquals("WORKTREE_OWNERSHIP_DENIED",
                ((ActionResponse) service.execute("agent.previewImage", imgArgs, agentB)).code());
        assertEquals("WORKTREE_OWNERSHIP_DENIED",
                ((ActionResponse) service.execute("agent.uploadPreview",
                        uploadArgs(wt, HOME_VIEW_PATH, "mobile"), agentB)).code());
        JsonObject delArgs = obj(wt);
        delArgs.addProperty("id", id);
        assertEquals("WORKTREE_OWNERSHIP_DENIED",
                ((ActionResponse) service.execute("agent.deletePreview", delArgs, agentB)).code());

        // Agent B denied on binary readPreviewImageBytes
        PreviewAccessDeniedException ex = assertThrows(PreviewAccessDeniedException.class,
                () -> service.readPreviewImageBytes("project:demo", wt, id, "after", agentB));
        assertEquals("WORKTREE_OWNERSHIP_DENIED", ex.code());

        // Stale expectedHeadSha rejected
        JsonObject staleUpload = uploadArgs(wt, HOME_VIEW_PATH, "desktop");
        staleUpload.addProperty("expectedHeadSha", "0000000000000000000000000000000000000000");
        assertEquals("STALE_REVISION",
                ((ActionResponse) service.execute("agent.uploadPreview", staleUpload, agentA)).code());

        // Matching expectedHeadSha succeeds
        staleUpload.addProperty("expectedHeadSha", headSha);
        assertTrue(((ActionResponse) service.execute("agent.uploadPreview", staleUpload, agentA)).ok());

        // Expired lease rejected on upload and delete
        var trees = new PureJavaWorktreeManager();
        var meta = trees.readAgentMeta(project, Path.of(wt));
        trees.writeAgentMeta(project, Path.of(wt), new AgentWorktreeMeta(
                meta.agentName(), meta.task(), meta.status(), meta.createdEpochSeconds(), meta.updatedEpochSeconds(),
                meta.baseBranch(), meta.note(), meta.ownerPrincipal(), meta.worktreeId(), meta.baseSha(),
                1L, null, null, null, null, meta.reservedResources()));
        assertEquals("LEASE_EXPIRED",
                ((ActionResponse) service.execute("agent.uploadPreview",
                        uploadArgs(wt, HOME_VIEW_PATH, "mobile"), agentA)).code());
        assertEquals("LEASE_EXPIRED",
                ((ActionResponse) service.execute("agent.deletePreview", delArgs, agentA)).code());
    }

    @Test
    void newCommitMarksPreviewStale() throws Exception {
        String wt = claimAgentA().worktree().worktree().path();
        var upload = (ActionResponse) service.execute(
                "agent.uploadPreview", uploadArgs(wt, HOME_VIEW_PATH, "desktop"), agentA);
        assertTrue(upload.ok());

        var before = (VisualPreviewResponse) service.execute("agent.listPreviews", obj(wt), agentA);
        assertEquals(1, before.captures().size());
        assertFalse(before.captures().get(0).stale());

        // Modify view and commit
        JsonObject write = obj(wt);
        write.addProperty("path", HOME_VIEW_PATH);
        write.addProperty("content", "{\"root\":{\"type\":\"ia.container.coord\",\"children\":[]}}");
        assertTrue(((ActionResponse) service.execute("agent.writeFile", write, agentA)).ok());

        JsonObject commit = obj(wt);
        commit.addProperty("message", "Update Home view");
        var committed = (ActionResponse) service.execute("agent.commit", commit, agentA);
        assertTrue(committed.ok(), committed.message());

        var after = (VisualPreviewResponse) service.execute("agent.listPreviews", obj(wt), agentA);
        assertEquals(1, after.captures().size());
        assertTrue(after.captures().get(0).stale());
        assertEquals(committed.detail(), after.currentHeadSha());
        assertNotEquals(after.currentHeadSha(), after.captures().get(0).headSha());
    }

    @Test
    void capAt24CapturesEvictsOldest() throws Exception {
        String wt = claimAgentA().worktree().worktree().path();
        String adminDirStr = new PureJavaWorktreeManager()
                .resolveWorktreeAdminDir(project, Path.of(wt)).toString();
        Path adminDir = Path.of(adminDirStr);

        for (int i = 1; i <= 26; i++) {
            String resPath = "com.inductiveautomation.perspective/views/View" + i + "/view.json";
            var cap = WorktreePreviewStore.save(
                    adminDir, resPath, "desktop", "abc123", "abc123", "test", "agent-a",
                    null, MINIMAL_PNG_B64, null, null, null, List.of(), "cap " + i);
            assertNotNull(cap.id());
            // Ensure strictly increasing mtime/epoch for deterministic oldest eviction if same second.
            if (i == 1 || i == 2) {
                Path metaFile = adminDir.resolve(WorktreePreviewStore.STORE_DIR_NAME)
                        .resolve(cap.id()).resolve("meta.json");
                String content = Files.readString(metaFile)
                        .replaceFirst("\"capturedEpochSeconds\":\\d+",
                                "\"capturedEpochSeconds\":" + (1000 + i));
                Files.writeString(metaFile, content);
            }
        }

        var list = WorktreePreviewStore.list(adminDir, "abc123", null);
        assertEquals(24, list.size());
        assertTrue(list.stream().noneMatch(c -> c.viewPath().equals("View1")));
        assertTrue(list.stream().noneMatch(c -> c.viewPath().equals("View2")));
        assertTrue(list.stream().anyMatch(c -> c.viewPath().equals("View26")));
    }

    @Test
    void manifestReports050AndPreviewRoutes() throws Exception {
        var manifest = (AgentManifestResponse) service.execute("agent.manifest", new JsonObject(), agentA);
        assertEquals("0.5.1", manifest.moduleVersion());
        assertTrue(manifest.endpoints().contains("/api/agent/worktree/previews"));
        assertTrue(manifest.endpoints().contains("/api/agent/worktree/preview-image-data"));
        assertTrue(manifest.endpoints().contains("/api/agent/worktree/preview"));
        assertTrue(manifest.endpoints().contains("/api/agent/worktree/preview/delete"));
    }
}
