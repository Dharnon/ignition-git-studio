package io.rungsmith.ignition.gitstudio.common.ignition;

import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonNull;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonPrimitive;
import com.inductiveautomation.ignition.common.gson.stream.JsonReader;
import com.inductiveautomation.ignition.common.gson.stream.JsonToken;
import com.inductiveautomation.ignition.common.gson.stream.MalformedJsonException;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationIssue;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationReport;

import java.io.EOFException;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java path allowlist and strict structural validator for Ignition 8.3 project resources.
 */
public final class IgnitionResourceValidator {
    private static final int MAX_JSON_DEPTH = 128;
    private static final Pattern LINE_COL_PATTERN = Pattern.compile("line\\s+(\\d+)\\s+column\\s+(\\d+)");

    private static final Set<String> FORBIDDEN_SEGMENTS = Set.of(
        ".git",
        ".resources",
        "git-worktrees"
    );

    private static final List<String> ALLOWED_PREFIXES = List.of(
        "com.inductiveautomation.perspective/",
        "com.inductiveautomation.vision/",
        "ignition/script-python/",
        "ignition/named-query/",
        "ignition/global-props/",
        "ignition/webdev/"
    );

    private static final Set<String> VALID_TAG_TYPES = Set.of(
        "AtomicTag",
        "Folder",
        "UdtType",
        "UdtInstance",
        "Provider"
    );

    private IgnitionResourceValidator() {
    }

    /**
     * Returns true if {@code relativePath} is a safe, non-sensitive Ignition project resource path
     * permitted for agent worktree edits.
     */
    public static boolean isAllowedAgentResourcePath(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return false;
        }
        if (relativePath.indexOf('\\') >= 0 || relativePath.startsWith("/") || relativePath.endsWith("/")) {
            return false;
        }
        for (int i = 0; i < relativePath.length(); i++) {
            char ch = relativePath.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                return false;
            }
        }

        String[] rawSegments = relativePath.split("/", -1);
        for (String seg : rawSegments) {
            if (seg.isEmpty() || seg.equals("..") || seg.equals(".")) {
                return false;
            }
            if (FORBIDDEN_SEGMENTS.contains(seg.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }

        String normalized = IgnitionResourceClassifier.normalize(relativePath);
        if (normalized.isBlank()) {
            return false;
        }
        if (IgnitionResourceClassifier.sensitiveReason(normalized) != null) {
            return false;
        }

        String inner = normalized;
        if (normalized.startsWith("projects/")) {
            int nextSlash = normalized.indexOf('/', "projects/".length());
            if (nextSlash <= "projects/".length() || nextSlash >= normalized.length() - 1) {
                return false;
            }
            String projectName = normalized.substring("projects/".length(), nextSlash);
            if (projectName.isBlank() || projectName.equals(".") || projectName.equals("..")) {
                return false;
            }
            inner = normalized.substring(nextSlash + 1);
            if (IgnitionResourceClassifier.sensitiveReason(inner) != null) {
                return false;
            }
        }

        return isAllowedInnerProjectPath(inner);
    }

    private static boolean isAllowedInnerProjectPath(String inner) {
        if (inner.equals("project.json") || inner.equals("tags.json") || inner.endsWith("/tags.json")) {
            return true;
        }
        for (String prefix : ALLOWED_PREFIXES) {
            if (inner.startsWith(prefix) && inner.length() > prefix.length()) {
                return true;
            }
        }
        return false;
    }

    public static ValidationReport validateFile(String relativePath, String content) {
        return validateFile(relativePath, content, null);
    }

    public static ValidationReport validateFile(
        String relativePath,
        String content,
        Collection<String> siblingFileNames
    ) {
        String path = IgnitionResourceClassifier.normalize(relativePath);
        String lower = path.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".json")) {
            return new ValidationReport(true, List.of());
        }

        List<ValidationIssue> issues = new ArrayList<>();
        if (content == null || content.isBlank()) {
            issues.add(new ValidationIssue(path, "JSON_SYNTAX", 1, 1, "JSON file must not be empty or blank"));
            return new ValidationReport(false, issues);
        }

        JsonElement root = parseStrictJson(path, content, issues);
        if (root == null) {
            return new ValidationReport(false, issues);
        }

        int slash = lower.lastIndexOf('/');
        String fileName = slash >= 0 ? lower.substring(slash + 1) : lower;

        if (fileName.equals("resource.json")) {
            validateResourceJson(path, root, siblingFileNames, issues);
        } else if (isProjectManifestPath(lower)) {
            validateProjectJson(path, root, issues);
        } else if (isPerspectiveViewPath(lower)) {
            validatePerspectiveView(path, root, issues);
        } else if (isPerspectivePageConfigPath(lower)) {
            validatePageConfig(path, root, issues);
        } else if (isTagsOrUdtPath(lower)) {
            validateTagsJson(path, root, issues);
        }

        return new ValidationReport(issues.isEmpty(), List.copyOf(issues));
    }

    public static ValidationReport validateNamedQueryDir(String dirPath, Map<String, String> filesByName) {
        String dir = IgnitionResourceClassifier.normalize(dirPath);
        while (dir.endsWith("/")) {
            dir = dir.substring(0, dir.length() - 1);
        }
        String prefix = dir.isEmpty() ? "" : dir + "/";

        List<ValidationReport> reports = new ArrayList<>();
        if (filesByName == null || filesByName.isEmpty()) {
            return new ValidationReport(false, List.of(
                new ValidationIssue(dir, "NAMED_QUERY_EMPTY", 1, 1, "Named query directory has no files")
            ));
        }

        String resourceJson = filesByName.get("resource.json");
        if (resourceJson == null) {
            reports.add(new ValidationReport(false, List.of(
                new ValidationIssue(prefix + "resource.json", "NAMED_QUERY_RESOURCE_MISSING", 1, 1,
                    "Named query directory must contain resource.json")
            )));
        } else {
            reports.add(validateFile(prefix + "resource.json", resourceJson, filesByName.keySet()));
        }

        String querySql = filesByName.get("query.sql");
        if (querySql == null || querySql.isBlank()) {
            reports.add(new ValidationReport(false, List.of(
                new ValidationIssue(prefix + "query.sql", "NAMED_QUERY_SQL_MISSING", 1, 1,
                    "Named query directory must contain a non-blank query.sql")
            )));
        }

        return merge(reports);
    }

    public static ValidationReport merge(List<ValidationReport> reports) {
        if (reports == null || reports.isEmpty()) {
            return new ValidationReport(true, List.of());
        }
        List<ValidationIssue> all = new ArrayList<>();
        for (ValidationReport report : reports) {
            if (report != null && report.issues() != null) {
                all.addAll(report.issues());
            }
        }
        return new ValidationReport(all.isEmpty(), List.copyOf(all));
    }

    private static boolean isProjectManifestPath(String lower) {
        return lower.equals("project.json")
            || (lower.startsWith("projects/") && lower.endsWith("/project.json")
            && lower.indexOf('/', "projects/".length()) == lower.length() - "/project.json".length());
    }

    private static boolean isPerspectiveViewPath(String lower) {
        return lower.contains("com.inductiveautomation.perspective/views/") && lower.endsWith("/view.json");
    }

    private static boolean isPerspectivePageConfigPath(String lower) {
        return lower.equals("com.inductiveautomation.perspective/page-config/config.json")
            || lower.endsWith("/com.inductiveautomation.perspective/page-config/config.json");
    }

    private static boolean isTagsOrUdtPath(String lower) {
        return lower.equals("tags.json") || lower.endsWith("/tags.json") || lower.contains("/udts/");
    }

    private static JsonElement parseStrictJson(String path, String content, List<ValidationIssue> issues) {
        try (JsonReader reader = new JsonReader(new StringReader(content))) {
            reader.setLenient(false);
            JsonElement element = readValueStrict(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                int[] pos = extractLineColumn(reader.toString(), content);
                issues.add(new ValidationIssue(path, "JSON_TRAILING_TOKEN", pos[0], pos[1],
                    "Unexpected trailing token after JSON document (" + reader.peek() + ")"));
                return null;
            }
            return element;
        } catch (MalformedJsonException | IllegalStateException | EOFException | NumberFormatException ex) {
            int[] pos = extractLineColumn(ex.getMessage(), content);
            issues.add(new ValidationIssue(path, "JSON_SYNTAX", pos[0], pos[1],
                ex.getMessage() != null ? ex.getMessage() : "Malformed JSON"));
            return null;
        } catch (IOException ex) {
            issues.add(new ValidationIssue(path, "JSON_IO", 1, 1,
                ex.getMessage() != null ? ex.getMessage() : "Failed reading JSON"));
            return null;
        }
    }

    private static JsonElement readValueStrict(JsonReader reader, int depth) throws IOException {
        if (depth > MAX_JSON_DEPTH) {
            throw new MalformedJsonException("JSON nesting exceeds maximum depth of " + MAX_JSON_DEPTH);
        }
        JsonToken token = reader.peek();
        return switch (token) {
            case BEGIN_OBJECT -> {
                JsonObject obj = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    obj.add(name, readValueStrict(reader, depth + 1));
                }
                reader.endObject();
                yield obj;
            }
            case BEGIN_ARRAY -> {
                JsonArray arr = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    arr.add(readValueStrict(reader, depth + 1));
                }
                reader.endArray();
                yield arr;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> parseStrictNumber(reader.nextString());
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> {
                reader.nextNull();
                yield JsonNull.INSTANCE;
            }
            default -> throw new MalformedJsonException("Unexpected JSON token " + token + " at " + reader.getPath());
        };
    }

    private static JsonPrimitive parseStrictNumber(String raw) {
        if (raw.indexOf('.') < 0 && raw.indexOf('e') < 0 && raw.indexOf('E') < 0) {
            try {
                return new JsonPrimitive(Long.parseLong(raw));
            } catch (NumberFormatException ignored) {
                return new JsonPrimitive(new BigInteger(raw));
            }
        }
        return new JsonPrimitive(new BigDecimal(raw));
    }

    private static int[] extractLineColumn(String message, String content) {
        if (message != null) {
            Matcher m = LINE_COL_PATTERN.matcher(message);
            if (m.find()) {
                return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
            }
        }
        int line = 1;
        int col = 1;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\n') {
                line++;
                col = 1;
            } else if (c != '\r') {
                col++;
            }
        }
        return new int[]{line, col};
    }

    private static void validateResourceJson(
        String path,
        JsonElement root,
        Collection<String> siblingFileNames,
        List<ValidationIssue> issues
    ) {
        if (!root.isJsonObject()) {
            issues.add(new ValidationIssue(path, "RESOURCE_ROOT", 1, 1, "resource.json must be a JSON object"));
            return;
        }
        JsonObject obj = root.getAsJsonObject();

        JsonElement version = obj.get("version");
        if (!isIntegerAtLeast(version, 1)) {
            issues.add(new ValidationIssue(path, "RESOURCE_VERSION", 1, 1,
                "resource.json must define integer 'version' >= 1"));
        }

        if (!isNonBlankString(obj.get("scope"))) {
            issues.add(new ValidationIssue(path, "RESOURCE_SCOPE", 1, 1,
                "resource.json must define non-empty string 'scope'"));
        }

        checkOptionalBoolean(path, obj, "restricted", "RESOURCE_RESTRICTED", issues);
        checkOptionalBoolean(path, obj, "overridable", "RESOURCE_OVERRIDABLE", issues);

        JsonElement files = obj.get("files");
        if (files == null || !files.isJsonArray()) {
            issues.add(new ValidationIssue(path, "RESOURCE_FILES", 1, 1,
                "resource.json must define array 'files'"));
            return;
        }

        Set<String> siblings = siblingFileNames != null ? new LinkedHashSet<>(siblingFileNames) : null;
        int idx = 0;
        for (JsonElement item : files.getAsJsonArray()) {
            if (!isNonBlankString(item)) {
                issues.add(new ValidationIssue(path, "RESOURCE_FILES_ENTRY", 1, 1,
                    "resource.json files[" + idx + "] must be a non-empty string"));
            } else if (siblings != null) {
                String declared = item.getAsString();
                if (!siblings.contains(declared)) {
                    issues.add(new ValidationIssue(path, "RESOURCE_MISSING_FILE", 1, 1,
                        "resource.json declares missing sibling file '" + declared + "'"));
                }
            }
            idx++;
        }
    }

    private static void validateProjectJson(String path, JsonElement root, List<ValidationIssue> issues) {
        if (!root.isJsonObject()) {
            issues.add(new ValidationIssue(path, "PROJECT_ROOT", 1, 1, "project.json must be a JSON object"));
            return;
        }
        JsonObject obj = root.getAsJsonObject();
        if (!isNonBlankString(obj.get("title"))) {
            issues.add(new ValidationIssue(path, "PROJECT_TITLE", 1, 1,
                "project.json must define non-empty string 'title'"));
        }
        checkOptionalBoolean(path, obj, "enabled", "PROJECT_ENABLED", issues);
        checkOptionalBoolean(path, obj, "inheritable", "PROJECT_INHERITABLE", issues);
    }

    private static void validatePerspectiveView(String path, JsonElement root, List<ValidationIssue> issues) {
        if (!root.isJsonObject()) {
            issues.add(new ValidationIssue(path, "VIEW_ROOT", 1, 1, "view.json must be a JSON object"));
            return;
        }
        JsonObject viewObj = root.getAsJsonObject();
        validatePropConfig(path, viewObj, "view", issues);

        JsonElement rootNode = viewObj.get("root");
        if (rootNode == null || !rootNode.isJsonObject()) {
            issues.add(new ValidationIssue(path, "VIEW_ROOT_NODE", 1, 1,
                "view.json must define object 'root'"));
            return;
        }

        JsonObject rootObj = rootNode.getAsJsonObject();
        if (!isNonBlankString(rootObj.get("type"))) {
            issues.add(new ValidationIssue(path, "VIEW_ROOT_TYPE", 1, 1,
                "view.json 'root.type' must be a non-empty string"));
        }
        validatePropConfig(path, rootObj, "root", issues);
        validateComponentChildren(path, rootObj, "root", issues);
    }

    private static void validateComponentChildren(
        String path,
        JsonObject parent,
        String parentLocation,
        List<ValidationIssue> issues
    ) {
        if (!parent.has("children")) {
            return;
        }
        JsonElement childrenEl = parent.get("children");
        if (!childrenEl.isJsonArray()) {
            issues.add(new ValidationIssue(path, "VIEW_CHILDREN", 1, 1,
                parentLocation + ".children must be a JSON array"));
            return;
        }
        JsonArray children = childrenEl.getAsJsonArray();
        for (int i = 0; i < children.size(); i++) {
            String loc = parentLocation + ".children[" + i + "]";
            JsonElement childEl = children.get(i);
            if (!childEl.isJsonObject()) {
                issues.add(new ValidationIssue(path, "VIEW_CHILD_OBJECT", 1, 1,
                    loc + " must be a JSON object"));
                continue;
            }
            JsonObject child = childEl.getAsJsonObject();
            if (!isNonBlankString(child.get("type"))) {
                issues.add(new ValidationIssue(path, "VIEW_CHILD_TYPE", 1, 1,
                    loc + ".type must be a non-empty string"));
            }
            JsonElement meta = child.get("meta");
            if (meta == null || !meta.isJsonObject() || !isNonBlankString(meta.getAsJsonObject().get("name"))) {
                issues.add(new ValidationIssue(path, "VIEW_CHILD_META_NAME", 1, 1,
                    loc + ".meta.name must be a non-empty string"));
            }
            validatePropConfig(path, child, loc, issues);
            validateComponentChildren(path, child, loc, issues);
        }
    }

    private static void validatePropConfig(
        String path,
        JsonObject owner,
        String location,
        List<ValidationIssue> issues
    ) {
        if (!owner.has("propConfig")) {
            return;
        }
        JsonElement propConfigEl = owner.get("propConfig");
        if (!propConfigEl.isJsonObject()) {
            issues.add(new ValidationIssue(path, "VIEW_PROP_CONFIG", 1, 1,
                location + ".propConfig must be a JSON object"));
            return;
        }
        JsonObject propConfig = propConfigEl.getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : propConfig.entrySet()) {
            JsonElement cfgVal = entry.getValue();
            if (!cfgVal.isJsonObject()) {
                continue;
            }
            JsonObject cfgObj = cfgVal.getAsJsonObject();
            if (!cfgObj.has("binding")) {
                continue;
            }
            JsonElement bindingEl = cfgObj.get("binding");
            if (!bindingEl.isJsonObject() || !isNonBlankString(bindingEl.getAsJsonObject().get("type"))) {
                issues.add(new ValidationIssue(path, "VIEW_BINDING_TYPE", 1, 1,
                    location + ".propConfig." + entry.getKey()
                        + ".binding must be an object with non-empty string 'type'"));
            }
        }
    }

    private static void validatePageConfig(String path, JsonElement root, List<ValidationIssue> issues) {
        if (!root.isJsonObject()) {
            issues.add(new ValidationIssue(path, "PAGE_CONFIG_ROOT", 1, 1,
                "page-config/config.json must be a JSON object"));
            return;
        }
        JsonObject obj = root.getAsJsonObject();
        if (!obj.has("pages")) {
            return;
        }
        JsonElement pagesEl = obj.get("pages");
        if (!pagesEl.isJsonObject()) {
            issues.add(new ValidationIssue(path, "PAGE_CONFIG_PAGES", 1, 1,
                "page-config/config.json 'pages' must be a JSON object"));
            return;
        }
        for (Map.Entry<String, JsonElement> entry : pagesEl.getAsJsonObject().entrySet()) {
            JsonElement pageEl = entry.getValue();
            if (!pageEl.isJsonObject() || !isNonBlankString(pageEl.getAsJsonObject().get("viewPath"))) {
                issues.add(new ValidationIssue(path, "PAGE_CONFIG_VIEW_PATH", 1, 1,
                    "pages['" + entry.getKey() + "'] must be an object with non-empty string 'viewPath'"));
            }
        }
    }

    private static void validateTagsJson(String path, JsonElement root, List<ValidationIssue> issues) {
        if (root.isJsonArray()) {
            validateTagArray(path, root.getAsJsonArray(), "$", issues);
            return;
        }
        if (!root.isJsonObject()) {
            issues.add(new ValidationIssue(path, "TAGS_ROOT", 1, 1,
                "Tag/UDT JSON root must be a JSON object or array"));
            return;
        }
        JsonObject obj = root.getAsJsonObject();
        if (obj.has("tags")) {
            JsonElement tagsEl = obj.get("tags");
            if (!tagsEl.isJsonArray()) {
                issues.add(new ValidationIssue(path, "TAGS_ARRAY", 1, 1,
                    "$.tags must be a JSON array"));
            } else {
                validateTagArray(path, tagsEl.getAsJsonArray(), "$.tags", issues);
            }
            return;
        }
        if (obj.has("name") || obj.has("tagType") || obj.has("valueSource") || obj.has("dataType")) {
            validateTagObject(path, obj, "$", issues);
        }
    }

    private static void validateTagArray(
        String path,
        JsonArray tags,
        String location,
        List<ValidationIssue> issues
    ) {
        for (int i = 0; i < tags.size(); i++) {
            String loc = location + "[" + i + "]";
            JsonElement item = tags.get(i);
            if (!item.isJsonObject()) {
                issues.add(new ValidationIssue(path, "TAG_OBJECT", 1, 1, loc + " must be a JSON object"));
                continue;
            }
            validateTagObject(path, item.getAsJsonObject(), loc, issues);
        }
    }

    private static void validateTagObject(
        String path,
        JsonObject tag,
        String location,
        List<ValidationIssue> issues
    ) {
        if (!isNonBlankString(tag.get("name"))) {
            issues.add(new ValidationIssue(path, "TAG_NAME", 1, 1,
                location + ".name must be a non-empty string"));
        }
        if (tag.has("tagType")) {
            JsonElement typeEl = tag.get("tagType");
            if (!isNonBlankString(typeEl) || !VALID_TAG_TYPES.contains(typeEl.getAsString())) {
                issues.add(new ValidationIssue(path, "TAG_TYPE", 1, 1,
                    location + ".tagType must be one of " + VALID_TAG_TYPES));
            } else if ("UdtInstance".equals(typeEl.getAsString()) && !isNonBlankString(tag.get("typeId"))) {
                issues.add(new ValidationIssue(path, "TAG_UDT_TYPE_ID", 1, 1,
                    location + ".typeId must be a non-empty string when tagType is UdtInstance"));
            }
        }
        if (tag.has("tags")) {
            JsonElement nested = tag.get("tags");
            if (!nested.isJsonArray()) {
                issues.add(new ValidationIssue(path, "TAGS_ARRAY", 1, 1,
                    location + ".tags must be a JSON array"));
            } else {
                validateTagArray(path, nested.getAsJsonArray(), location + ".tags", issues);
            }
        }
    }

    private static void checkOptionalBoolean(
        String path,
        JsonObject obj,
        String field,
        String rule,
        List<ValidationIssue> issues
    ) {
        if (!obj.has(field)) {
            return;
        }
        JsonElement el = obj.get(field);
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
            issues.add(new ValidationIssue(path, rule, 1, 1,
                "'" + field + "' must be a boolean"));
        }
    }

    private static boolean isNonBlankString(JsonElement el) {
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()
            && !el.getAsString().isBlank();
    }

    private static boolean isIntegerAtLeast(JsonElement el, long min) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return false;
        }
        Number num = el.getAsJsonPrimitive().getAsNumber();
        if (num instanceof Long l) {
            return l >= min;
        }
        if (num instanceof Integer i) {
            return i >= min;
        }
        if (num instanceof BigInteger bi) {
            return bi.compareTo(BigInteger.valueOf(min)) >= 0;
        }
        return false;
    }
}
