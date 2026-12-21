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
}
