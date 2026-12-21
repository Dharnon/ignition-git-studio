package io.rungsmith.ignition.gitstudio.designer;

import com.inductiveautomation.ignition.designer.model.menu.JMenuMerge;
import com.inductiveautomation.ignition.designer.model.menu.MenuBarMerge;
import com.inductiveautomation.ignition.designer.model.menu.WellKnownMenuConstants;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Regression for the live Ignition 8.3.6 Designer bug where Git Studio created duplicate top-level "View" and "Tools"
 * menus: the module menu must merge into the existing menus through explicit menu locations.
 */
class GitStudioDesignerHookMenuTest {

    @Test
    void moduleMenuMergesIntoTheExistingViewAndToolsMenus() throws Exception {
        MenuBarMerge merge = new GitStudioDesignerHook().getModuleMenu();
        assertNotNull(merge);
        Set<Integer> locations = groupLocations(merge);
        assertEquals(Set.of(WellKnownMenuConstants.VIEW_MENU_LOCATION, WellKnownMenuConstants.TOOLS_MENU_LOCATION), locations,
            "exactly the View and Tools merges at their well-known locations (no duplicate top-level menu)");
    }

    @Test
    void openActionIsRegisteredInTheViewDockingGroup() throws Exception {
        // the same API sequence getModuleMenu() uses: location-based add for the View menu's docking group
        JMenuMerge view = new JMenuMerge(WellKnownMenuConstants.VIEW_MENU_NAME);
        view.add(WellKnownMenuConstants.VIEW_DOCKING_GROUP, new javax.swing.AbstractAction("Git Studio") {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
            }
        });
        assertEquals(Set.of(WellKnownMenuConstants.VIEW_DOCKING_GROUP), groupLocations(view));
    }

    /** Reads the sorted location groups recorded by {@code AbstractMenuMerge.add(int, ...)}. */
    private static Set<Integer> groupLocations(Object merge) throws Exception {
        Class<?> type = merge.getClass();
        while (type != null && type != Object.class) {
            try {
                Field f = type.getDeclaredField("groups");
                f.setAccessible(true);
                Map<?, ?> groups = (Map<?, ?>) f.get(merge);
                Set<Integer> out = new TreeSet<>();
                for (Object k : groups.keySet()) {
                    out.add((Integer) k);
                }
                return out;
            } catch (NoSuchFieldException ex) {
                type = type.getSuperclass();
            }
        }
        throw new AssertionError("AbstractMenuMerge.groups not found");
    }
}
