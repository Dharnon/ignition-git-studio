package io.rungsmith.ignition.gitstudio.designer;

import io.rungsmith.ignition.gitstudio.designer.ui.GitDialogs;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPasswordField;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Small helpers shared by the v0.3 Designer UI tests. */
final class V03TestSupport {
    private V03TestSupport() {
    }

    static <T extends Component> List<T> all(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        collect(root, type, out);
        return out;
    }

    private static <T extends Component> void collect(Component c, Class<T> type, List<T> out) {
        if (type.isInstance(c)) {
            out.add(type.cast(c));
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                collect(child, type, out);
            }
        }
    }

    static Component byName(Container root, String name) {
        if (name.equals(root.getName())) {
            return root;
        }
        for (Component child : root.getComponents()) {
            if (name.equals(child.getName())) {
                return child;
            }
            if (child instanceof Container c) {
                Component hit = byName(c, name);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    /** Installs a modal-dialog presenter that lets {@code filler} edit the dialog body and then presses OK. */
    static void fillDialog(Consumer<JComponent> filler) {
        GitDialogs.setPresenterForTests((parent, title, body, okText, danger, noticeOnly) -> {
            filler.accept(body);
            return true;
        });
    }

    static void acceptAllDialogs() {
        GitDialogs.setPresenterForTests((parent, title, body, okText, danger, noticeOnly) -> true);
    }

    static void rejectAllDialogs() {
        GitDialogs.setPresenterForTests((parent, title, body, okText, danger, noticeOnly) -> false);
    }

    static void setText(JComponent body, int plainFieldIndex, String text) {
        List<JTextField> fields = new ArrayList<>();
        for (JTextField f : all(body, JTextField.class)) {
            if (!(f instanceof JPasswordField)) {
                fields.add(f);
            }
        }
        fields.get(plainFieldIndex).setText(text);
    }

    static void setTextArea(JComponent body, String text) {
        all(body, JTextArea.class).get(0).setText(text);
    }

    @SuppressWarnings("unchecked")
    static JComboBox<Object> combo(JComponent body, String name) {
        return (JComboBox<Object>) byName(body, name);
    }

    /** Records every window the sidebar tries to open instead of showing it. */
    static final class WindowRecorder implements GitDialogs.WindowPresenter {
        final List<String> titles = new ArrayList<>();
        final List<JComponent> contents = new ArrayList<>();
        final List<Dimension> sizes = new ArrayList<>();

        @Override
        public Window show(Component parent, String title, JComponent content, Dimension size) {
            titles.add(title);
            contents.add(content);
            sizes.add(size);
            return null;
        }

        void install() {
            GitDialogs.setWindowPresenterForTests(this);
        }

        void uninstall() {
            GitDialogs.setWindowPresenterForTests(null);
        }
    }

    static boolean intersects(Component a, Component b, Container common) {
        Rectangle ra = javax.swing.SwingUtilities.convertRectangle(a.getParent(), a.getBounds(), common);
        Rectangle rb = javax.swing.SwingUtilities.convertRectangle(b.getParent(), b.getBounds(), common);
        return ra.intersects(rb);
    }
}
