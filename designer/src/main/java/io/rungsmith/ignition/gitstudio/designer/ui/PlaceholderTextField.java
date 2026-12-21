package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.JTextField;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;

/** Text field painting a muted hint while empty. */
public class PlaceholderTextField extends JTextField {
    private String placeholder = "";

    public PlaceholderTextField(String placeholder, int columns) {
        super(columns);
        this.placeholder = placeholder == null ? "" : placeholder;
    }

    public void setPlaceholder(String placeholder) {
        this.placeholder = placeholder == null ? "" : placeholder;
        repaint();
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
                int y = (getHeight() - g2.getFontMetrics().getHeight()) / 2 + g2.getFontMetrics().getAscent();
                int max = Math.max(0, getWidth() - in.left - in.right);
                g2.drawString(Ui.ellipsizeEnd(g2.getFontMetrics(), placeholder, max), in.left, y);
            } finally {
                g2.dispose();
            }
        }
    }
}
