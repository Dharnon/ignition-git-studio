package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.JTextArea;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;

/** Text area painting a muted hint while empty. */
public class PlaceholderTextArea extends JTextArea {
    private String placeholder = "";

    public PlaceholderTextArea(String placeholder, int rows, int columns) {
        super(rows, columns);
        this.placeholder = placeholder == null ? "" : placeholder;
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (getText().isEmpty() && !placeholder.isEmpty()) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setColor(GitThemePalette.current().textMuted());
                g2.setFont(getFont());
                Insets in = getInsets();
                g2.drawString(placeholder, in.left, in.top + g2.getFontMetrics().getAscent());
            } finally {
                g2.dispose();
            }
        }
    }
}
