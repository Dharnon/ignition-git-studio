package io.rungsmith.ignition.gitstudio.common.ignition;

import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticDiffResponse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Produces human-readable semantic diffs for Ignition 8.3 Perspective views,
 * tags/UDTs, project manifests, and JSON Gateway configuration resources.
 */
public final class SemanticIgnitionDiff {
    private static final int MAX_CHANGES = 250;

    private SemanticIgnitionDiff() {
    }

    public static SemanticDiffResponse diff(String rawPath, String oldContent, String newContent) {
        String path = IgnitionResourceClassifier.normalize(rawPath);
        String lower = path.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".json")) {
            return new SemanticDiffResponse(
                path,
                IgnitionResourceClassifier.classify(path).category(),
                false,
                "Semantic diff supports Ignition JSON resources (Perspective views, tags/UDTs, and 8.3 config).",
                List.of()
            );
        }

        JsonElement oldEl = parseOrEmpty(oldContent);
        JsonElement newEl = parseOrEmpty(newContent);
        if (oldEl == null || newEl == null) {
            return new SemanticDiffResponse(
                path,
                "JSON",
                false,
                "Unable to parse JSON content for semantic diff.",
                List.of()
            );
        }

        if (isPerspectiveView(path, oldEl, newEl)) {
            return diffPerspectiveView(path, oldEl, newEl);
        }

        String resourceType = detectJsonResourceType(path);
        List<SemanticChange> changes = new ArrayList<>();
        diffJsonElement(resourceType, "", oldEl, newEl, changes);
        String headline = buildHeadline(resourceType, changes);
        return new SemanticDiffResponse(path, resourceType, true, headline, cap(changes));
    }

    private static boolean isPerspectiveView(String path, JsonElement oldEl, JsonElement newEl) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("com.inductiveautomation.perspective/views/") && lower.endsWith("view.json")) {
            return true;
        }
        return looksLikeView(oldEl) || looksLikeView(newEl);
    }

    private static boolean looksLikeView(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return false;
        }
        JsonObject o = el.getAsJsonObject();
        return o.has("root") && o.get("root").isJsonObject() && (o.has("props") || o.has("custom"));
    }

    private static String detectJsonResourceType(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("config/resources/")) return "Ignition Config";
        if (lower.endsWith("tags.json")) return "Tags / UDTs";
        if (lower.endsWith("project.json")) return "Project Manifest";
        if (lower.contains("com.inductiveautomation.perspective/")) return "Perspective";
        return "JSON";
    }

    private static SemanticDiffResponse diffPerspectiveView(String path, JsonElement oldEl, JsonElement newEl) {
        List<SemanticChange> changes = new ArrayList<>();
        JsonObject oldObj = oldEl.isJsonObject() ? oldEl.getAsJsonObject() : new JsonObject();
        JsonObject newObj = newEl.isJsonObject() ? newEl.getAsJsonObject() : new JsonObject();

        // Top-level view sections (props, custom, params, propConfig, permissions, etc.)
        Set<String> topKeys = new LinkedHashSet<>();
        topKeys.addAll(oldObj.keySet());
        topKeys.addAll(newObj.keySet());
        for (String key : topKeys) {
            if ("root".equals(key)) {
                continue;
            }
            if ("propConfig".equals(key)) {
                diffBindings("view", oldObj.get(key), newObj.get(key), changes);
            } else {
                diffJsonElement("view", key, oldObj.get(key), newObj.get(key), changes);
            }
        }

        // Hierarchical component index under root
        Map<String, JsonObject> oldComps = new LinkedHashMap<>();
        Map<String, JsonObject> newComps = new LinkedHashMap<>();
        if (oldObj.has("root") && oldObj.get("root").isJsonObject()) {
            indexComponentTree("root", oldObj.getAsJsonObject("root"), oldComps);
        }
        if (newObj.has("root") && newObj.get("root").isJsonObject()) {
            indexComponentTree("root", newObj.getAsJsonObject("root"), newComps);
        }

        Set<String> allPaths = new LinkedHashSet<>();
        allPaths.addAll(oldComps.keySet());
        allPaths.addAll(newComps.keySet());

        for (String compPath : allPaths) {
            JsonObject oc = oldComps.get(compPath);
            JsonObject nc = newComps.get(compPath);
            if (oc == null) {
                String type = stringProp(nc, "type", "component");
                String label = componentLabel(nc);
                String summary = label != null
                    ? "Added " + type + " (" + label + ")"
                    : "Added " + type;
                changes.add(new SemanticChange("ADDED", compPath, "component", null, type, summary));
            } else if (nc == null) {
                String type = stringProp(oc, "type", "component");
                String label = componentLabel(oc);
                String summary = label != null
                    ? "Removed " + type + " (" + label + ")"
                    : "Removed " + type;
                changes.add(new SemanticChange("REMOVED", compPath, "component", type, null, summary));
            } else {
                String ot = stringProp(oc, "type", "");
                String nt = stringProp(nc, "type", "");
                if (!ot.equals(nt)) {
                    changes.add(new SemanticChange(
                        "MODIFIED", compPath, "type", ot, nt,
                        "type: " + ot + " \u2192 " + nt
                    ));
                }
                diffJsonElement(compPath, "props", oc.get("props"), nc.get("props"), changes);
                diffJsonElement(compPath, "custom", oc.get("custom"), nc.get("custom"), changes);
                diffJsonElement(compPath, "position", oc.get("position"), nc.get("position"), changes);
                diffBindings(compPath, oc.get("propConfig"), nc.get("propConfig"), changes);
            }
            if (changes.size() >= MAX_CHANGES) {
                break;
            }
        }

        return new SemanticDiffResponse(path, "Perspective View", true, buildHeadline("Perspective View", changes), cap(changes));
    }

    private static void indexComponentTree(String path, JsonObject comp, Map<String, JsonObject> out) {
        out.put(path, comp);
        if (!comp.has("children") || !comp.get("children").isJsonArray()) {
            return;
        }
        JsonArray children = comp.getAsJsonArray("children");
        Map<String, Integer> seenNames = new LinkedHashMap<>();
        for (int i = 0; i < children.size(); i++) {
            JsonElement child = children.get(i);
            if (!child.isJsonObject()) {
                continue;
            }
            JsonObject co = child.getAsJsonObject();
            String baseName = null;
            if (co.has("meta") && co.get("meta").isJsonObject()) {
                baseName = stringProp(co.getAsJsonObject("meta"), "name", null);
            }
            if (baseName == null || baseName.isBlank()) {
                String type = stringProp(co, "type", "item");
                int dot = type.lastIndexOf('.');
                baseName = (dot >= 0 ? type.substring(dot + 1) : type) + "[" + i + "]";
            }
            int count = seenNames.merge(baseName, 1, Integer::sum);
            String uniqueName = count == 1 ? baseName : baseName + "#" + count;
            indexComponentTree(path + " / " + uniqueName, co, out);
        }
    }

    private static void diffBindings(String target, JsonElement oldCfg, JsonElement newCfg, List<SemanticChange> out) {
        JsonObject o = oldCfg != null && oldCfg.isJsonObject() ? oldCfg.getAsJsonObject() : new JsonObject();
        JsonObject n = newCfg != null && newCfg.isJsonObject() ? newCfg.getAsJsonObject() : new JsonObject();
        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(o.keySet());
        keys.addAll(n.keySet());
        for (String key : keys) {
            if (out.size() >= MAX_CHANGES) return;
            JsonElement oe = o.get(key);
            JsonElement ne = n.get(key);
            if (Objects.equals(oe, ne)) continue;
            String oldB = describeBinding(oe);
            String newB = describeBinding(ne);
            if (oe == null) {
                out.add(new SemanticChange("BINDING", target, key, null, newB, "Added binding on " + key + ": " + newB));
            } else if (ne == null) {
                out.add(new SemanticChange("BINDING", target, key, oldB, null, "Removed binding on " + key + ": " + oldB));
            } else {
                out.add(new SemanticChange("BINDING", target, key, oldB, newB, "Updated binding on " + key + ": " + oldB + " \u2192 " + newB));
            }
        }
    }

    private static String describeBinding(JsonElement el) {
        if (el == null || el.isJsonNull()) return "none";
        if (!el.isJsonObject()) return formatValue(el);
        JsonObject obj = el.getAsJsonObject();
        if (obj.has("binding") && obj.get("binding").isJsonObject()) {
            JsonObject b = obj.getAsJsonObject("binding");
            String type = stringProp(b, "type", "binding");
            JsonElement cfg = b.get("config");
            if (cfg != null && cfg.isJsonObject()) {
                JsonObject c = cfg.getAsJsonObject();
                String detail = firstNonBlank(
                    stringProp(c, "tagPath", null),
                    stringProp(c, "path", null),
                    stringProp(c, "expression", null),
                    stringProp(c, "queryPath", null)
                );
                if (detail != null) {
                    return type + "(" + truncate(detail, 56) + ")";
                }
            }
            return type;
        }
        return truncate(el.toString(), 60);
    }

    private static void diffJsonElement(String target, String prop, JsonElement o, JsonElement n, List<SemanticChange> out) {
        if (out.size() >= MAX_CHANGES || Objects.equals(o, n)) {
            return;
        }
        if (o == null || o.isJsonNull()) {
            String nv = formatValue(n);
            out.add(new SemanticChange("ADDED", target, prop, null, nv, "Added " + labelProp(prop) + " = " + nv));
            return;
        }
        if (n == null || n.isJsonNull()) {
            String ov = formatValue(o);
            out.add(new SemanticChange("REMOVED", target, prop, ov, null, "Removed " + labelProp(prop) + " (was " + ov + ")"));
            return;
        }
        if (o.isJsonObject() && n.isJsonObject()) {
            JsonObject oo = o.getAsJsonObject();
            JsonObject no = n.getAsJsonObject();
            Set<String> keys = new LinkedHashSet<>();
            keys.addAll(oo.keySet());
            keys.addAll(no.keySet());
            for (String key : keys) {
                String childProp = prop.isEmpty() ? key : prop + "." + key;
                diffJsonElement(target, childProp, oo.get(key), no.get(key), out);
                if (out.size() >= MAX_CHANGES) return;
            }
            return;
        }
        String ov = formatValue(o);
        String nv = formatValue(n);
        out.add(new SemanticChange("MODIFIED", target, prop, ov, nv, labelProp(prop) + ": " + ov + " \u2192 " + nv));
    }

    private static String componentLabel(JsonObject comp) {
        if (comp == null || !comp.has("props") || !comp.get("props").isJsonObject()) {
            return null;
        }
        JsonObject props = comp.getAsJsonObject("props");
        return firstNonBlank(
            stringProp(props, "title", null),
            stringProp(props, "text", null),
            stringProp(props, "label", null)
        );
    }

    private static String labelProp(String prop) {
        return prop == null || prop.isBlank() ? "value" : prop;
    }

    private static String formatValue(JsonElement el) {
        if (el == null || el.isJsonNull()) return "null";
        if (el.isJsonPrimitive()) {
            return truncate(el.getAsJsonPrimitive().isString()
                ? "\"" + el.getAsString() + "\""
                : el.getAsString(), 72);
        }
        return truncate(el.toString(), 80);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "\u2026";
    }

    private static String stringProp(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        JsonElement el = obj.get(key);
        return el.isJsonPrimitive() ? el.getAsString() : fallback;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static JsonElement parseOrEmpty(String content) {
        if (content == null || content.isBlank()) {
            return new JsonObject();
        }
        try {
            return JsonParser.parseString(content);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String buildHeadline(String type, List<SemanticChange> changes) {
        if (changes.isEmpty()) {
            return "No semantic changes detected";
        }
        int added = 0, removed = 0, modified = 0, bindings = 0;
        for (SemanticChange c : changes) {
            switch (c.kind()) {
                case "ADDED" -> added++;
                case "REMOVED" -> removed++;
                case "BINDING" -> bindings++;
                default -> modified++;
            }
        }
        List<String> parts = new ArrayList<>();
        if (added > 0) parts.add(added + " added");
        if (modified > 0) parts.add(modified + " modified");
        if (bindings > 0) parts.add(bindings + " binding" + (bindings == 1 ? "" : "s"));
        if (removed > 0) parts.add(removed + " removed");
        return type + " \u2014 " + String.join(", ", parts);
    }

    private static List<SemanticChange> cap(List<SemanticChange> changes) {
        return changes.size() <= MAX_CHANGES ? changes : List.copyOf(changes.subList(0, MAX_CHANGES));
    }
}
