package io.rungsmith.ignition.gitstudio.common.ignition;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationReport;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IgnitionResourceValidatorTest {

    @Test
    void validatesAllowedAgentResourcePaths() {
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath("project.json"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath("projects/demo/project.json"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath(
            "projects/demo/com.inductiveautomation.perspective/views/Main/view.json"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath(
            "com.inductiveautomation.vision/windows/Main/window.bin"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath(
            "ignition/script-python/plant/alarms/code.py"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath(
            "ignition/named-query/Tanks/query.sql"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath(
            "ignition/global-props/resource.json"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath(
            "ignition/webdev/api/doGet.py"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath("tags.json"));
        assertTrue(IgnitionResourceValidator.isAllowedAgentResourcePath("projects/demo/providers/tags.json"));

        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath(null));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath(""));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("../project.json"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("projects/demo/../secret/project.json"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("projects\\demo\\project.json"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("/etc/passwd"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("ignition/script-python/bad\nname/code.py"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath(".git/config"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("projects/demo/.resources/cache.bin"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("git-worktrees/agent/project.json"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("config/secrets/internal.json"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("certificates/gateway.pem"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("projects/demo/other/random.txt"));
        assertFalse(IgnitionResourceValidator.isAllowedAgentResourcePath("projects/demo/com.inductiveautomation.perspective/"));
    }

    @Test
    void enforcesStrictJsonSyntax() {
        assertTrue(IgnitionResourceValidator.validateFile("notes.txt", "not json").valid());
        assertTrue(IgnitionResourceValidator.validateFile("data.json", "{\"ok\": true}").valid());

        assertFalse(IgnitionResourceValidator.validateFile("empty.json", "   ").valid());
        assertFalse(IgnitionResourceValidator.validateFile("comment.json", "{ // comment\n \"a\": 1 }").valid());
        assertFalse(IgnitionResourceValidator.validateFile("comma.json", "{\"a\": 1,}").valid());
        assertFalse(IgnitionResourceValidator.validateFile("unquoted.json", "{a: 1}").valid());

        ValidationReport trailing = IgnitionResourceValidator.validateFile("trailing.json", "{\"a\": 1} {\"b\": 2}");
        assertFalse(trailing.valid());
        assertTrue(trailing.issues().get(0).line() >= 1);
        assertTrue(trailing.issues().get(0).column() >= 1);
    }

    @Test
    void validatesResourceJsonAndMissingSiblings() {
        String valid = """
            {
              "scope": "G",
              "version": 1,
              "restricted": false,
              "overridable": true,
              "files": ["view.json"]
            }
            """;
        assertTrue(IgnitionResourceValidator.validateFile(
            "com.inductiveautomation.perspective/views/Main/resource.json",
            valid,
            List.of("resource.json", "view.json")
        ).valid());

        ValidationReport missingSibling = IgnitionResourceValidator.validateFile(
            "com.inductiveautomation.perspective/views/Main/resource.json",
            valid,
            List.of("resource.json")
        );
        assertFalse(missingSibling.valid());
        assertTrue(missingSibling.issues().stream().anyMatch(i -> "RESOURCE_MISSING_FILE".equals(i.rule())));

        String bad = """
            {
              "scope": "",
              "version": 1.5,
              "restricted": "no",
              "overridable": 1,
              "files": [""]
            }
            """;
        ValidationReport badReport = IgnitionResourceValidator.validateFile("resource.json", bad);
        assertFalse(badReport.valid());
        assertEquals(5, badReport.issues().size());
    }

    @Test
    void validatesProjectJson() {
        assertTrue(IgnitionResourceValidator.validateFile(
            "projects/demo/project.json",
            "{\"title\":\"Demo Project\",\"enabled\":true,\"inheritable\":false}"
        ).valid());

        ValidationReport invalid = IgnitionResourceValidator.validateFile(
            "project.json",
            "{\"title\":\"  \",\"enabled\":\"yes\",\"inheritable\":123}"
        );
        assertFalse(invalid.valid());
        assertEquals(3, invalid.issues().size());
    }

    @Test
    void validatesPerspectiveViewStructureAndBindings() {
        String valid = """
            {
              "root": {
                "type": "ia.container.flex",
                "meta": { "name": "root" },
                "children": [
                  {
                    "type": "ia.display.label",
                    "meta": { "name": "Title" },
                    "propConfig": {
                      "props.text": { "binding": { "type": "tag" } }
                    }
                  }
                ]
              }
            }
            """;
        assertTrue(IgnitionResourceValidator.validateFile(
            "projects/demo/com.inductiveautomation.perspective/views/Main/view.json", valid
        ).valid());

        String invalid = """
            {
              "root": {
                "children": [
                  {
                    "type": "ia.display.label",
                    "meta": { "name": "" },
                    "propConfig": {
                      "props.text": { "binding": { "type": "" } }
                    }
                  }
                ]
              }
            }
            """;
        ValidationReport report = IgnitionResourceValidator.validateFile(
            "com.inductiveautomation.perspective/views/Main/view.json", invalid
        );
        assertFalse(report.valid());
        assertTrue(report.issues().stream().anyMatch(i -> "VIEW_ROOT_TYPE".equals(i.rule())));
        assertTrue(report.issues().stream().anyMatch(i -> "VIEW_CHILD_META_NAME".equals(i.rule())));
        assertTrue(report.issues().stream().anyMatch(i -> "VIEW_BINDING_TYPE".equals(i.rule())));
    }

    @Test
    void validatesPerspectivePageConfig() {
        String valid = """
            {
              "pages": {
                "/": { "viewPath": "Main" },
                "/alarms": { "viewPath": "Alarms/Summary" }
              }
            }
            """;
        assertTrue(IgnitionResourceValidator.validateFile(
            "projects/demo/com.inductiveautomation.perspective/page-config/config.json", valid
        ).valid());

        String invalid = """
            {
              "pages": {
                "/broken": { "viewPath": "" }
              }
            }
            """;
        ValidationReport report = IgnitionResourceValidator.validateFile(
            "com.inductiveautomation.perspective/page-config/config.json", invalid
        );
        assertFalse(report.valid());
        assertTrue(report.issues().stream().anyMatch(i -> "PAGE_CONFIG_VIEW_PATH".equals(i.rule())));
    }

    @Test
    void validatesTagsAndUdtInstances() {
        String valid = """
            {
              "tags": [
                {
                  "name": "Plant",
                  "tagType": "Folder",
                  "tags": [
                    { "name": "Pump1", "tagType": "UdtInstance", "typeId": "Motors/Pump" },
                    { "name": "Temp", "tagType": "AtomicTag" }
                  ]
                }
              ]
            }
            """;
        assertTrue(IgnitionResourceValidator.validateFile("tags.json", valid).valid());

        String invalid = """
            [
              { "name": "Pump2", "tagType": "UdtInstance" },
              { "tagType": "InvalidKind" }
            ]
            """;
        ValidationReport report = IgnitionResourceValidator.validateFile("providers/udts/pumps.json", invalid);
        assertFalse(report.valid());
        assertTrue(report.issues().stream().anyMatch(i -> "TAG_UDT_TYPE_ID".equals(i.rule())));
        assertTrue(report.issues().stream().anyMatch(i -> "TAG_NAME".equals(i.rule())));
        assertTrue(report.issues().stream().anyMatch(i -> "TAG_TYPE".equals(i.rule())));
    }

    @Test
    void validatesNamedQueryDirectoryAndMergesReports() {
        String resource = "{\"scope\":\"G\",\"version\":1,\"files\":[\"query.sql\"]}";
        assertTrue(IgnitionResourceValidator.validateNamedQueryDir(
            "ignition/named-query/Tanks",
            Map.of("resource.json", resource, "query.sql", "SELECT * FROM tanks")
        ).valid());

        ValidationReport missingSql = IgnitionResourceValidator.validateNamedQueryDir(
            "ignition/named-query/Tanks",
            Map.of("resource.json", resource, "query.sql", "   ")
        );
        assertFalse(missingSql.valid());
        assertTrue(missingSql.issues().stream().anyMatch(i -> "NAMED_QUERY_SQL_MISSING".equals(i.rule())));

        ValidationReport merged = IgnitionResourceValidator.merge(List.of(
            IgnitionResourceValidator.validateFile("a.json", "{}"),
            missingSql
        ));
        assertFalse(merged.valid());
        assertEquals(missingSql.issues().size(), merged.issues().size());
    }
}
