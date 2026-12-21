package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.JSplitPane;

/** Split pane that applies an initial divider proportion on its first real layout. */
public final class ProportionalSplitPane extends JSplitPane {
    private final double proportion;
    private boolean applied;

    public ProportionalSplitPane(int orientation, double proportion) {
        super(orientation);
        this.proportion = proportion;
        setResizeWeight(proportion);
        setOneTouchExpandable(false);
        setContinuousLayout(true);
    }

    public ProportionalSplitPane(int orientation, java.awt.Component first, java.awt.Component second, double proportion) {
        this(orientation, proportion);
        setLeftComponent(first);
        setRightComponent(second);
    }

    @Override
    public void doLayout() {
        if (!applied) {
            int size = getOrientation() == VERTICAL_SPLIT ? getHeight() : getWidth();
            if (size > 0) {
                applied = true;
                setDividerLocation((int) Math.round(size * proportion));
            }
        }
        super.doLayout();
    }

    /** Re-arms the initial proportion (used when a hidden pane becomes visible). */
    public void resetProportion() {
        applied = false;
        revalidate();
    }
}
