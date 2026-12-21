package io.rungsmith.ignition.gitstudio.designer.ui;

/**
 * A component that owns its own re-theming. {@link Ui#applyDeep} calls {@link #applyTheme()} on it
 * and does not descend into it automatically.
 */
public interface Themed {
    void applyTheme();
}
