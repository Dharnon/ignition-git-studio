package io.rungsmith.ignition.gitstudio.common.ignition;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IgnitionResourceClassifierTest {

    private static FileChange fc(String path, String status, boolean staged) {
        return new FileChange(path, null, status, staged, false, false, null, null, null, null, null);
    }

    @Test
    void classifiesPerspectiveConfigAndScriptsCorrectly() {
        var view = IgnitionResourceClassifier.classify("projects/demo/com.inductiveautomation.perspective/views/Main/view.json");
        assertEquals("Perspective View", view.category());
        assertEquals("PROJECT", view.scope());
        assertEquals("demo / Main", view.displayName());
        assertFalse(view.metadataFile());
        assertFalse(view.sensitive());

        var script = IgnitionResourceClassifier.classify("ignition/script-python/plant/alarms/code.py");
        assertEquals("Script Library", script.category());
        assertEquals("plant/alarms", script.displayName());
        assertEquals("python", IgnitionResourceClassifier.detectLanguage("ignition/script-python/plant/alarms/code.py"));

        var coreCfg = IgnitionResourceClassifier.classify("config/resources/core/ignition/database-connection/MainDB/config.json");
        assertEquals("CONFIG_CORE", coreCfg.scope());
        assertEquals("Config (core)", coreCfg.category());
    }

    @Test
    void detectsAndSuppressesMetadataOnlyNoise() {
        List<FileChange> raw = List.of(
            fc("projects/demo/com.inductiveautomation.perspective/views/NoiseOnly/resource.json", "MODIFIED", false),
            fc("projects/demo/com.inductiveautomation.perspective/views/NoiseOnly/thumbnail.png", "MODIFIED", false),
            fc("projects/demo/com.inductiveautomation.perspective/views/RealEdit/view.json", "MODIFIED", false),
            fc("projects/demo/com.inductiveautomation.perspective/views/RealEdit/resource.json", "MODIFIED", false)
        );

        var hidden = IgnitionResourceClassifier.classifyAndGroup(raw, true);
        assertEquals(2, hidden.hiddenMetadataCount());
        assertEquals(2, hidden.files().size());
        assertEquals(1, hidden.groups().size());
        assertEquals("demo / RealEdit", hidden.groups().get(0).displayName());

        var shown = IgnitionResourceClassifier.classifyAndGroup(raw, false);
        assertEquals(0, shown.hiddenMetadataCount());
        assertEquals(4, shown.files().size());
        assertEquals(2, shown.groups().size());
        assertTrue(shown.groups().stream().anyMatch(g -> g.metadataOnly() && g.displayName().contains("NoiseOnly")));
    }

    @Test
    void flagsSensitiveIgnition83Paths() {
        List<FileChange> raw = List.of(
            fc("config/secrets/internal-secrets.json", "ADDED", false),
            fc("config/resources/local/ignition/tag-provider/default/config.json", "MODIFIED", false),
            fc("certificates/gateway.p12", "ADDED", false),
            fc("projects/demo/ignition/named-query/Tanks/query.sql", "MODIFIED", false)
        );
        var res = IgnitionResourceClassifier.classifyAndGroup(raw, false);
        assertEquals(3, res.sensitiveWarnings().size());
        assertTrue(res.files().get(0).sensitive());
        assertTrue(res.files().get(1).sensitive());
        assertTrue(res.files().get(2).sensitive());
        assertFalse(res.files().get(3).sensitive());
    }
}
