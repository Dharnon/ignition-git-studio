package io.rungsmith.ignition.gitstudio.common.ignition;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticDiffResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticIgnitionDiffTest {

    @Test
    void diffsPerspectiveViewPropsComponentsAndBindings() {
        String oldView = """
            {
              "custom": { "refreshSeconds": 10 },
              "props": { "defaultSize": { "width": 1280, "height": 44 } },
              "root": {
                "type": "ia.container.flex",
                "meta": { "name": "root" },
                "children": [
                  {
                    "type": "ia.display.label",
                    "meta": { "name": "Header" },
                    "props": { "text": "Alarms" },
                    "propConfig": {
                      "props.text": { "binding": { "type": "tag", "config": { "path": "[default]Alarms/Title" } } }
                    }
                  }
                ]
              }
            }
            """;
        String newView = """
            {
              "custom": { "refreshSeconds": 5, "kpiMode": true },
              "props": { "defaultSize": { "width": 1280, "height": 56 } },
              "root": {
                "type": "ia.container.flex",
                "meta": { "name": "root" },
                "children": [
                  {
                    "type": "ia.display.label",
                    "meta": { "name": "Header" },
                    "props": { "text": "Active Alarms" },
                    "propConfig": {
                      "props.text": { "binding": { "type": "expr", "config": { "expression": "concat('Active: ', {[default]Alarms/Count})" } } }
                    }
                  },
                  {
                    "type": "ia.display.kpi",
                    "meta": { "name": "CriticalKpi" },
                    "props": { "title": "Critical" }
                  }
                ]
              }
            }
            """;

        SemanticDiffResponse res = SemanticIgnitionDiff.diff(
            "projects/PlantSCADA/com.inductiveautomation.perspective/views/Alarms/AlarmBanner/view.json",
            oldView,
            newView
        );

        assertTrue(res.supported());
        assertEquals("Perspective View", res.resourceType());
        assertTrue(res.changes().stream().anyMatch(c -> "MODIFIED".equals(c.kind()) && c.property().equals("props.defaultSize.height") && "44".equals(c.oldValue()) && "56".equals(c.newValue())));
        assertTrue(res.changes().stream().anyMatch(c -> "ADDED".equals(c.kind()) && c.target().endsWith("CriticalKpi") && c.summary().contains("ia.display.kpi")));
        assertTrue(res.changes().stream().anyMatch(c -> "BINDING".equals(c.kind()) && c.target().endsWith("Header") && c.summary().contains("expr(")));
    }

    @Test
    void diffsIgnitionConfigJsonAndRejectsNonJson() {
        SemanticDiffResponse cfg = SemanticIgnitionDiff.diff(
            "config/resources/core/ignition/database-connection/Historian/config.json",
            "{\"poolSize\": 8, \"enabled\": true}",
            "{\"poolSize\": 16, \"enabled\": true}"
        );
        assertTrue(cfg.supported());
        assertEquals("Ignition Config", cfg.resourceType());
        assertEquals(1, cfg.changes().size());
        assertEquals("poolSize", cfg.changes().get(0).property());

        SemanticDiffResponse py = SemanticIgnitionDiff.diff("ignition/script-python/a/code.py", "x=1", "x=2");
        assertFalse(py.supported());
    }

    @Test
    void matchesTagsByNameAcrossReorderingAndReportsNestedProperties() {
        String before = """
            {"tags":[{"name":"Plant","tagType":"Folder","tags":[
              {"name":"Line1","tagType":"UdtInstance","parameters":{"Unit":1},"tags":[
                {"name":"CriticalCount","dataType":"Int4","valueSource":"opc","opcItemPath":"A",
                 "documentation":"old","alarms":[{"priority":"Low"}],"expression":"1"}]},
              {"name":"Other","tagType":"AtomicTag"}]}]}
            """;
        String after = """
            {"tags":[{"name":"Plant","tagType":"Folder","tags":[
              {"name":"Other","tagType":"AtomicTag"},
              {"name":"Line1","tagType":"UdtType","parameters":{"Unit":2},"tags":[
                {"name":"CriticalCount","dataType":"Int8","valueSource":"expr","opcItemPath":"B",
                 "documentation":"new","alarms":[{"priority":"High"}],"expression":"2"}]}]}]}
            """;
        var diff = SemanticIgnitionDiff.diff("config/resources/provider/export.json", before, after);
        assertEquals("Tags / UDTs", diff.resourceType());
        assertEquals(8, diff.changes().size());
        for (var change : diff.changes()) {
            assertEquals("MODIFIED", change.kind());
            assertEquals(change.property().equals("parameters.Unit") || change.property().equals("tagType")
                    ? "Plant / Line1" : "Plant / Line1 / CriticalCount", change.target());
        }
    }

    @Test
    void indexesDuplicateTagsAndAddedAndRemovedSubtrees() {
        String before = """
            {"tags":[{"name":"A","dataType":"String"},{"name":"A","dataType":"Float4"},
                     {"name":"Old","tagType":"UdtType","tags":[{"name":"Speed"}]}]}
            """;
        String after = before.replace("Float4", "Float8").replace("Old", "New").replace("UdtType", "Folder");
        var changes = SemanticIgnitionDiff.diff("tags.json", before, after).changes();
        assertEquals(5, changes.size());
        assertEquals("A#2", changes.get(0).target());
        assertEquals("dataType", changes.get(0).property());
        assertTrue(changes.stream().anyMatch(c -> c.kind().equals("REMOVED") && c.target().equals("Old / Speed")));
        assertTrue(changes.stream().anyMatch(c -> c.kind().equals("ADDED") && c.target().equals("New / Speed")));
        assertEquals("UdtType", changes.get(1).oldValue());
        assertEquals("Folder", changes.get(3).newValue());
    }

    @Test
    void distinguishesGenericTagsAndPreservesRootMetadata() {
        var generic = SemanticIgnitionDiff.diff("labels.json", "{}", "{\"tags\":[{\"name\":\"custom\"}]}");
        assertEquals("JSON", generic.resourceType());
        String tags = "{\"version\":1,\"tags\":[{\"name\":\"A\"},{\"name\":\"B\"}]}";
        var diff = SemanticIgnitionDiff.diff("provider/tags.json", tags,
                "{\"version\":2,\"tags\":[{\"name\":\"B\"},{\"name\":\"A\"}]}");
        assertEquals(1, diff.changes().size());
        assertEquals("version", diff.changes().get(0).property());
    }
}
