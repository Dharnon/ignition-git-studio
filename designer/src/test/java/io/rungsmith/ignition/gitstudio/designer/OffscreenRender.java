package io.rungsmith.ignition.gitstudio.designer;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** Headless component-to-PNG rendering helpers for UI snapshot tests. */
final class OffscreenRender {
    private OffscreenRender() {
    }

    static BufferedImage render(JComponent root, int width, int height) {
        root.setSize(width, height);
        // two passes: the first applies initial split-pane proportions, the second lays out the final sizes
        layoutRecursively(root);
        layoutRecursively(root);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = image.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            root.paint(g2);
        } finally {
            g2.dispose();
        }
        return image;
    }

    /** Renders at {@code scale}x pixel density (crisp crops of small components). */
    static BufferedImage renderScaled(JComponent root, int width, int height, double scale) {
        root.setSize(width, height);
        layoutRecursively(root);
        layoutRecursively(root);
        BufferedImage image = new BufferedImage((int) Math.round(width * scale), (int) Math.round(height * scale),
            BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = image.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.scale(scale, scale);
            root.paint(g2);
        } finally {
            g2.dispose();
        }
        return image;
    }

    static void layoutRecursively(Component c) {
        if (!c.isVisible()) {
            return;
        }
        c.doLayout();
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                layoutRecursively(child);
            }
        }
    }

    static Path save(BufferedImage image, Path dir, String name) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve(name);
        ImageIO.write(image, "png", file.toFile());
        return file;
    }

    /** Mean perceived luminance (0..255) of all pixels. */
    static double averageLuminance(BufferedImage image) {
        double sum = 0;
        long count = 0;
        for (int y = 0; y < image.getHeight(); y += 2) {
            for (int x = 0; x < image.getWidth(); x += 2) {
                int argb = image.getRGB(x, y);
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                sum += 0.2126 * r + 0.7152 * g + 0.0722 * b;
                count++;
            }
        }
        return count == 0 ? 0 : sum / count;
    }

    static int distinctColors(BufferedImage image) {
        Set<Integer> colors = new HashSet<>();
        for (int y = 0; y < image.getHeight(); y += 3) {
            for (int x = 0; x < image.getWidth(); x += 3) {
                colors.add(image.getRGB(x, y));
                if (colors.size() > 5000) {
                    return colors.size();
                }
            }
        }
        return colors.size();
    }
}
