package io.rungsmith.ignition.gitstudio.gateway.service;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewCapture;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewMetrics;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Stores Perspective visual preview captures under the linked worktree admin directory:
 * {@code <worktreeAdminDir>/git-studio-previews/<captureId>/{meta.json,before.png,after.png,diff.png}}.
 *
 * <p>Keeping captures inside Git's linked worktree admin directory ensures previews never pollute
 * the working tree and are removed automatically when the worktree is deleted or pruned.
 */
public final class WorktreePreviewStore {
    public static final String STORE_DIR_NAME = "git-studio-previews";
    public static final String VIEWS_PREFIX = "com.inductiveautomation.perspective/views/";
    public static final String VIEW_SUFFIX = "/view.json";
    public static final int MAX_CAPTURES = 24;
    public static final int MAX_IMAGE_BYTES = 1_572_864; // 1.5 MiB
    public static final int MAX_CONSOLE_SAMPLES = 10;
    public static final int MAX_SAMPLE_LENGTH = 240;
    public static final int MAX_NOTE_LENGTH = 500;
    public static final int MAX_RENDERER_LENGTH = 120;

    private static final Pattern VIEWPORT_PATTERN =
            Pattern.compile("^(desktop|mobile|\\d{3,4}x\\d{3,4})$");
    private static final Pattern CAPTURE_ID_PATTERN =
            Pattern.compile("^[0-9a-f]{16}$");
    private static final Set<String> VALID_KINDS = Set.of("before", "after", "diff");
    private static final byte[] PNG_SIGNATURE = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };
    private static final String DATA_URL_PREFIX = "data:image/png;base64,";
    // Upper bound on base64 length for MAX_IMAGE_BYTES (accounting for optional whitespace/data URL).
    private static final int MAX_BASE64_INPUT_LENGTH = ((MAX_IMAGE_BYTES + 2) / 3) * 4 + 256;

    public static final class InvalidPreviewImageException extends IllegalArgumentException {
        public InvalidPreviewImageException(String message) {
            super(message);
        }
    }

    private WorktreePreviewStore() {}

    public static String validateAndNormalizeResourcePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new IllegalArgumentException("Missing resourcePath");
        }
        if (rawPath.indexOf('\0') >= 0 || rawPath.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("Invalid resourcePath");
        }
        String normalized = IgnitionResourceClassifier.normalize(rawPath.strip());
        if (normalized.startsWith("/") || normalized.contains("..")) {
            throw new IllegalArgumentException("Invalid resourcePath");
        }
        for (String segment : normalized.split("/")) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Invalid resourcePath");
            }
        }
        if (!normalized.startsWith(VIEWS_PREFIX) || !normalized.endsWith(VIEW_SUFFIX)) {
            throw new IllegalArgumentException(
                    "resourcePath must start with " + VIEWS_PREFIX + " and end with " + VIEW_SUFFIX);
        }
        String viewPath = extractViewPath(normalized);
        if (viewPath.isBlank()) {
            throw new IllegalArgumentException("Invalid view path");
        }
        return normalized;
    }

    public static String extractViewPath(String normalizedResourcePath) {
        return normalizedResourcePath.substring(
                VIEWS_PREFIX.length(),
                normalizedResourcePath.length() - VIEW_SUFFIX.length());
    }

    public static String validateViewport(String rawViewport) {
        if (rawViewport == null || rawViewport.isBlank()) {
            throw new IllegalArgumentException("Missing viewport");
        }
        String viewport = rawViewport.strip();
        if (!VIEWPORT_PATTERN.matcher(viewport).matches()) {
            throw new IllegalArgumentException(
                    "viewport must be 'desktop', 'mobile', or '<width>x<height>'");
        }
        return viewport;
    }

    public static String validateCaptureId(String rawId) {
        if (rawId == null || rawId.isBlank()) {
            throw new IllegalArgumentException("Missing capture id");
        }
        String id = rawId.strip();
        if (!CAPTURE_ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid capture id");
        }
        return id;
    }

    public static String validateKind(String rawKind) {
        if (rawKind == null || rawKind.isBlank()) {
            throw new IllegalArgumentException("Missing preview image kind");
        }
        String kind = rawKind.strip().toLowerCase(Locale.ROOT);
        if (!VALID_KINDS.contains(kind)) {
            throw new IllegalArgumentException("kind must be 'before', 'after', or 'diff'");
        }
        return kind;
    }

    public static String computeCaptureId(String normalizedResourcePath, String viewport) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((normalizedResourcePath + ":" + viewport).getBytes(UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static byte[] decodeOptionalPng(String label, String rawBase64) {
        if (rawBase64 == null || rawBase64.isBlank()) {
            return null;
        }
        String payload = rawBase64.strip();
        if (payload.length() >= DATA_URL_PREFIX.length()
                && payload.substring(0, DATA_URL_PREFIX.length()).equalsIgnoreCase(DATA_URL_PREFIX)) {
            payload = payload.substring(DATA_URL_PREFIX.length());
        }
        // Strip ASCII whitespace before strict base64 decoding.
        String compact = payload.replaceAll("[\\r\\n\\t ]+", "");
        if (compact.isEmpty()) {
            return null;
        }
        if (compact.length() > MAX_BASE64_INPUT_LENGTH) {
            throw new InvalidPreviewImageException(
                    label + " exceeds maximum allowed PNG size of " + MAX_IMAGE_BYTES + " bytes");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(compact);
        } catch (IllegalArgumentException ex) {
            throw new InvalidPreviewImageException(label + " is not valid Base64 data");
        }
        if (decoded.length > MAX_IMAGE_BYTES) {
            throw new InvalidPreviewImageException(
                    label + " exceeds maximum allowed PNG size of " + MAX_IMAGE_BYTES + " bytes");
        }
        if (decoded.length < PNG_SIGNATURE.length) {
            throw new InvalidPreviewImageException(label + " is not a valid PNG image");
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (decoded[i] != PNG_SIGNATURE[i]) {
                throw new InvalidPreviewImageException(label + " has an invalid PNG signature");
            }
        }
        return decoded;
    }

    private static List<String> sanitizeSamples(List<String> samples) {
        if (samples == null || samples.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String sample : samples) {
            if (sample == null || sample.isBlank()) continue;
            String trimmed = sample.strip();
            if (trimmed.length() > MAX_SAMPLE_LENGTH) {
                trimmed = trimmed.substring(0, MAX_SAMPLE_LENGTH);
            }
            out.add(trimmed);
            if (out.size() >= MAX_CONSOLE_SAMPLES) break;
        }
        return List.copyOf(out);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    private static Path storeRoot(Path adminDir) {
        Path root = adminDir.resolve(STORE_DIR_NAME);
        if (Files.isSymbolicLink(root)) {
            throw new IllegalArgumentException("Invalid preview store directory");
        }
        return root;
    }

    private static Path captureDir(Path root, String id) {
        Path dir = root.resolve(id);
        if (!root.toAbsolutePath().normalize().equals(dir.toAbsolutePath().normalize().getParent())
                || Files.isSymbolicLink(dir)) {
            throw new IllegalArgumentException("Invalid preview capture directory");
        }
        return dir;
    }

    private static void atomicWrite(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, ".preview-", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, target, REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void writeOrRemoveImage(Path dir, String fileName, byte[] bytes) throws IOException {
        Path target = dir.resolve(fileName);
        if (Files.isSymbolicLink(target)) {
            throw new IllegalArgumentException("Invalid preview image path");
        }
        if (bytes != null) {
            atomicWrite(target, bytes);
        } else {
            Files.deleteIfExists(target);
        }
    }

    public static VisualPreviewCapture save(
            Path adminDir,
            String rawResourcePath,
            String rawViewport,
            String headSha,
            String baseSha,
            String renderer,
            String capturedBy,
            String beforePngBase64,
            String afterPngBase64,
            String diffPngBase64,
            VisualPreviewMetrics beforeMetrics,
            VisualPreviewMetrics afterMetrics,
            List<String> consoleErrorSamples,
            String note) throws IOException {
        String resourcePath = validateAndNormalizeResourcePath(rawResourcePath);
        String viewPath = extractViewPath(resourcePath);
        String viewport = validateViewport(rawViewport);

        byte[] beforeBytes = decodeOptionalPng("beforePngBase64", beforePngBase64);
        byte[] afterBytes = decodeOptionalPng("afterPngBase64", afterPngBase64);
        byte[] diffBytes = decodeOptionalPng("diffPngBase64", diffPngBase64);
        if (beforeBytes == null && afterBytes == null) {
            throw new InvalidPreviewImageException(
                    "At least one of beforePngBase64 or afterPngBase64 is required");
        }

        String id = computeCaptureId(resourcePath, viewport);
        Path root = storeRoot(adminDir);
        Files.createDirectories(root);
        Path dir = captureDir(root, id);
        Files.createDirectories(dir);

        writeOrRemoveImage(dir, "before.png", beforeBytes);
        writeOrRemoveImage(dir, "after.png", afterBytes);
        writeOrRemoveImage(dir, "diff.png", diffBytes);

        long capturedAt = Instant.now().getEpochSecond();
        String safeRenderer = Objects.requireNonNullElse(truncate(renderer, MAX_RENDERER_LENGTH), "unknown");
        String safeNote = truncate(note, MAX_NOTE_LENGTH);
        List<String> safeSamples = sanitizeSamples(consoleErrorSamples);

        VisualPreviewCapture meta = new VisualPreviewCapture(
                id,
                viewPath,
                resourcePath,
                viewport,
                headSha,
                baseSha,
                false,
                safeRenderer,
                capturedAt,
                capturedBy,
                beforeBytes != null,
                afterBytes != null,
                diffBytes != null,
                beforeMetrics,
                afterMetrics,
                safeSamples,
                safeNote);
        atomicWrite(dir.resolve("meta.json"), GitJson.toJson(meta).getBytes(UTF_8));

        evictIfNeeded(root, id);
        return meta;
    }

    public static List<VisualPreviewCapture> list(
            Path adminDir, String currentHeadSha, String filterResourcePath) throws IOException {
        Path root = storeRoot(adminDir);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) {
            return List.of();
        }
        String normalizedFilter = null;
        if (filterResourcePath != null && !filterResourcePath.isBlank()) {
            normalizedFilter = IgnitionResourceClassifier.normalize(filterResourcePath.strip());
        }

        List<VisualPreviewCapture> out = new ArrayList<>();
        try (var stream = Files.list(root)) {
            for (Path dir : stream.toList()) {
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) continue;
                String name = dir.getFileName().toString();
                if (!CAPTURE_ID_PATTERN.matcher(name).matches()) continue;
                VisualPreviewCapture stored = readMeta(dir);
                if (stored == null) continue;
                if (normalizedFilter != null && !normalizedFilter.equals(stored.resourcePath())) {
                    continue;
                }
                boolean stale = currentHeadSha != null && !currentHeadSha.equals(stored.headSha());
                boolean hasBefore = Files.isRegularFile(dir.resolve("before.png"), NOFOLLOW_LINKS);
                boolean hasAfter = Files.isRegularFile(dir.resolve("after.png"), NOFOLLOW_LINKS);
                boolean hasDiff = Files.isRegularFile(dir.resolve("diff.png"), NOFOLLOW_LINKS);
                out.add(new VisualPreviewCapture(
                        stored.id(),
                        stored.viewPath(),
                        stored.resourcePath(),
                        stored.viewport(),
                        stored.headSha(),
                        stored.baseSha(),
                        stale,
                        stored.renderer(),
                        stored.capturedEpochSeconds(),
                        stored.capturedBy(),
                        hasBefore,
                        hasAfter,
                        hasDiff,
                        stored.beforeMetrics(),
                        stored.afterMetrics(),
                        stored.consoleErrorSamples() == null ? List.of() : stored.consoleErrorSamples(),
                        stored.note()));
            }
        }
        out.sort(Comparator.comparing(VisualPreviewCapture::viewPath)
                .thenComparing(VisualPreviewCapture::viewport));
        return List.copyOf(out);
    }

    public static byte[] readImageBytes(Path adminDir, String rawCaptureId, String rawKind)
            throws IOException {
        String id = validateCaptureId(rawCaptureId);
        String kind = validateKind(rawKind);
        Path root = storeRoot(adminDir);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) {
            return null;
        }
        Path dir = captureDir(root, id);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) {
            return null;
        }
        Path file = dir.resolve(kind + ".png");
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) {
            return null;
        }
        long size = Files.size(file);
        if (size > MAX_IMAGE_BYTES) {
            throw new InvalidPreviewImageException("Stored preview image exceeds maximum size");
        }
        try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] data = in.readNBytes(MAX_IMAGE_BYTES + 1);
            if (data.length > MAX_IMAGE_BYTES) {
                throw new InvalidPreviewImageException("Stored preview image exceeds maximum size");
            }
            return data;
        }
    }

    public static boolean delete(Path adminDir, String rawCaptureId) throws IOException {
        Path root = storeRoot(adminDir);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) {
            return false;
        }
        if (rawCaptureId != null && !rawCaptureId.isBlank()) {
            String id = validateCaptureId(rawCaptureId);
            Path dir = captureDir(root, id);
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) {
                return false;
            }
            deleteDir(dir);
            return true;
        }
        boolean deletedAny = false;
        try (var stream = Files.list(root)) {
            for (Path dir : stream.toList()) {
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) continue;
                String name = dir.getFileName().toString();
                if (!CAPTURE_ID_PATTERN.matcher(name).matches()) continue;
                deleteDir(dir);
                deletedAny = true;
            }
        }
        return deletedAny;
    }

    private static VisualPreviewCapture readMeta(Path dir) {
        Path metaFile = dir.resolve("meta.json");
        if (!Files.isRegularFile(metaFile, NOFOLLOW_LINKS)) {
            return null;
        }
        try {
            return GitJson.fromJson(Files.readString(metaFile, UTF_8), VisualPreviewCapture.class);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void evictIfNeeded(Path root, String keepId) throws IOException {
        List<VisualPreviewCapture> captures = new ArrayList<>();
        try (var stream = Files.list(root)) {
            for (Path dir : stream.toList()) {
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) continue;
                String name = dir.getFileName().toString();
                if (!CAPTURE_ID_PATTERN.matcher(name).matches()) continue;
                VisualPreviewCapture meta = readMeta(dir);
                if (meta != null) {
                    captures.add(meta);
                } else if (!name.equals(keepId)) {
                    deleteDir(dir);
                }
            }
        }
        if (captures.size() <= MAX_CAPTURES) {
            return;
        }
        captures.sort(Comparator.comparingLong(VisualPreviewCapture::capturedEpochSeconds)
                .thenComparing(VisualPreviewCapture::id));
        int toRemove = captures.size() - MAX_CAPTURES;
        for (VisualPreviewCapture candidate : captures) {
            if (toRemove <= 0) break;
            if (candidate.id().equals(keepId)) continue;
            Path dir = captureDir(root, candidate.id());
            if (Files.isDirectory(dir, NOFOLLOW_LINKS)) {
                deleteDir(dir);
                toRemove--;
            }
        }
    }

    private static void deleteDir(Path dir) throws IOException {
        try (var stream = Files.walk(dir)) {
            for (Path p : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
