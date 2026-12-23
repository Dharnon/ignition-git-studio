package io.rungsmith.ignition.gitstudio.designer.ui;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Theme;

import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Font;
import java.beans.PropertyChangeListener;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * L&F-agnostic Light & Dark theme palette for Ignition Git Studio Designer UI.
 * Detects Light vs Dark from the active LookAndFeel's Panel.background luminance
 * without ever installing or switching LookAndFeel globally.
 */
public final class GitThemePalette {

    public enum ThemeMode {
        AUTO,
        LIGHT,
        DARK
    }

    public record PillColors(Color background, Color border, Color foreground) {}

    private static volatile ThemeMode overrideMode = ThemeMode.AUTO;
    private static final List<Runnable> THEME_LISTENERS = new CopyOnWriteArrayList<>();

    private final boolean dark;
    private final Color bg;
    private final Color surface;
    private final Color surfaceElevated;
    private final Color surfaceHover;
    private final Color selectionBg;
    private final Color selectionFg;
    private final Color text;
    private final Color textMuted;
    private final Color border;
    private final Color borderSubtle;
    private final Color accent;
    private final Color accentBg;
    private final Color success;
    private final Color warning;
    private final Color warningBg;
    private final Color warningBorder;
    private final Color danger;
    private final Color dangerBg;
    private final Color dangerBorder;
    private final Color[] laneColors;
    private final PillColors headPill;
    private final PillColors localBranchPill;
    private final PillColors remoteBranchPill;
    private final PillColors tagPill;
    private final PillColors worktreePill;
    private final Color diffAddLineBg;
    private final Color diffAddInlineBg;
    private final Color diffDelLineBg;
    private final Color diffDelInlineBg;
    private final Color diffModLineBg;
    private final Color diffPadLineBg;
    private final Color editorGutterBg;
    private final Color editorGutterFg;

    private static final GitThemePalette DARK_PALETTE = new GitThemePalette(
        true,
        new Color(0x21272A), // bg
        new Color(0x21272A), // surface
        new Color(0x2B3135), // surfaceElevated
        new Color(0x3D474D), // surfaceHover
        new Color(0x254967), // selectionBg
        new Color(0xFFFFFF), // selectionFg
        new Color(0xE9ECEE), // text
        new Color(0xA7B0B5), // textMuted
        new Color(0x41494D), // border
        new Color(0x323A3E), // borderSubtle
        new Color(0x308CDA), // accent
        new Color(0x233F56), // accentBg
        new Color(0x72CA96), // success
        new Color(0xE9BD71), // warning
        new Color(0x41392D), // warningBg
        new Color(0x796442), // warningBorder
        new Color(0xFF8986), // danger
        new Color(0x462E32), // dangerBg
        new Color(0x784349), // dangerBorder
        new Color[] {
            new Color(0x79B9EF), new Color(0xADC1CF), new Color(0x94B2D7), new Color(0xC5CED3),
            new Color(0x7197B0), new Color(0xAACFE6), new Color(0xA1B3C4), new Color(0x80969D)
        },
        new PillColors(new Color(0x233F56), new Color(0x308CDA), new Color(0xA2D3FF)), // HEAD
        new PillColors(new Color(0x30414D), new Color(0x456479), new Color(0xC6E2F8)), // LOCAL_BRANCH
        new PillColors(new Color(0x363D43), new Color(0x495158), new Color(0xD4DCE1)), // REMOTE_BRANCH
        new PillColors(new Color(0x343D40), new Color(0x495158), new Color(0xD2DDE2)), // TAG
        new PillColors(new Color(0x31404A), new Color(0x456479), new Color(0xC6E2F8)), // WORKTREE
        new Color(0x1B3325), // diffAddLineBg
        new Color(0x2B6340), // diffAddInlineBg
        new Color(0x3C2024), // diffDelLineBg
        new Color(0x733039), // diffDelInlineBg
        new Color(0x342B18), // diffModLineBg
        new Color(0x282E31), // diffPadLineBg
        new Color(0x242A2D), // editorGutterBg
        new Color(0x6E7681)  // editorGutterFg
    );

    private static final GitThemePalette LIGHT_PALETTE = new GitThemePalette(
        false,
        new Color(0xF4F6F9), // bg
        new Color(0xFFFFFF), // surface
        new Color(0xEEF2F6), // surfaceElevated
        new Color(0xE6ECF3), // surfaceHover
        new Color(0xCBE3FF), // selectionBg
        new Color(0x0A2540), // selectionFg
        new Color(0x1F2328), // text
        new Color(0x59636E), // textMuted
        new Color(0xCFD7DF), // border
        new Color(0xE4E9EF), // borderSubtle
        new Color(0x0969DA), // accent
        new Color(0xDDF4FF), // accentBg
        new Color(0x1A7F37), // success
        new Color(0x9A6700), // warning
        new Color(0xFFF8C5), // warningBg
        new Color(0xD4A72C), // warningBorder
        new Color(0xCF222E), // danger
        new Color(0xFFEBE9), // dangerBg
        new Color(0xFF8182), // dangerBorder
        new Color[] {
            new Color(0x0969DA), // blue
            new Color(0x1A7F37), // green
            new Color(0x8250DF), // purple
            new Color(0xBC4C00), // orange
            new Color(0xCF222E), // red
            new Color(0x0B7A85), // teal
            new Color(0xBF3989), // magenta
            new Color(0x9A6700)  // gold
        },
        new PillColors(new Color(0xDDF4FF), new Color(0x0969DA), new Color(0x054B9E)), // HEAD
        new PillColors(new Color(0xDAFBE1), new Color(0x1A7F37), new Color(0x116329)), // LOCAL_BRANCH
        new PillColors(new Color(0xFBEFFF), new Color(0x8250DF), new Color(0x5A32A3)), // REMOTE_BRANCH
        new PillColors(new Color(0xFFF8C5), new Color(0xBF8700), new Color(0x7A5200)), // TAG
        new PillColors(new Color(0xCCFBF1), new Color(0x0D9488), new Color(0x115E59)), // WORKTREE
        new Color(0xE6FFEC), // diffAddLineBg
        new Color(0xA6F2B8), // diffAddInlineBg
        new Color(0xFFEBE9), // diffDelLineBg
        new Color(0xFFB8B6), // diffDelInlineBg
        new Color(0xFFF8C5), // diffModLineBg
        new Color(0xF1F3F6), // diffPadLineBg
        new Color(0xF6F8FA), // editorGutterBg
        new Color(0x6E7781)  // editorGutterFg
    );

    private GitThemePalette(
        boolean dark,
        Color bg,
        Color surface,
        Color surfaceElevated,
        Color surfaceHover,
        Color selectionBg,
        Color selectionFg,
        Color text,
        Color textMuted,
        Color border,
        Color borderSubtle,
        Color accent,
        Color accentBg,
        Color success,
        Color warning,
        Color warningBg,
        Color warningBorder,
        Color danger,
        Color dangerBg,
        Color dangerBorder,
        Color[] laneColors,
        PillColors headPill,
        PillColors localBranchPill,
        PillColors remoteBranchPill,
        PillColors tagPill,
        PillColors worktreePill,
        Color diffAddLineBg,
        Color diffAddInlineBg,
        Color diffDelLineBg,
        Color diffDelInlineBg,
        Color diffModLineBg,
        Color diffPadLineBg,
        Color editorGutterBg,
        Color editorGutterFg
    ) {
        this.dark = dark;
        this.bg = bg;
        this.surface = surface;
        this.surfaceElevated = surfaceElevated;
        this.surfaceHover = surfaceHover;
        this.selectionBg = selectionBg;
        this.selectionFg = selectionFg;
        this.text = text;
        this.textMuted = textMuted;
        this.border = border;
        this.borderSubtle = borderSubtle;
        this.accent = accent;
        this.accentBg = accentBg;
        this.success = success;
        this.warning = warning;
        this.warningBg = warningBg;
        this.warningBorder = warningBorder;
        this.danger = danger;
        this.dangerBg = dangerBg;
        this.dangerBorder = dangerBorder;
        this.laneColors = laneColors;
        this.headPill = headPill;
        this.localBranchPill = localBranchPill;
        this.remoteBranchPill = remoteBranchPill;
        this.tagPill = tagPill;
        this.worktreePill = worktreePill;
        this.diffAddLineBg = diffAddLineBg;
        this.diffAddInlineBg = diffAddInlineBg;
        this.diffDelLineBg = diffDelLineBg;
        this.diffDelInlineBg = diffDelInlineBg;
        this.diffModLineBg = diffModLineBg;
        this.diffPadLineBg = diffPadLineBg;
        this.editorGutterBg = editorGutterBg;
        this.editorGutterFg = editorGutterFg;
    }

    public static void setOverrideMode(ThemeMode mode) {
        overrideMode = mode == null ? ThemeMode.AUTO : mode;
        for (Runnable listener : THEME_LISTENERS) {
            listener.run();
        }
    }

    public static ThemeMode getOverrideMode() {
        return overrideMode;
    }

    public static boolean isDark() {
        ThemeMode mode = overrideMode;
        if (mode == ThemeMode.DARK) {
            return true;
        }
        if (mode == ThemeMode.LIGHT) {
            return false;
        }
        Color panelBg = UIManager.getColor("Panel.background");
        if (panelBg == null) {
            return false;
        }
        double luminance = 0.2126 * panelBg.getRed()
            + 0.7152 * panelBg.getGreen()
            + 0.0722 * panelBg.getBlue();
        return luminance < 128.0;
    }

    public static GitThemePalette current() {
        return isDark() ? DARK_PALETTE : LIGHT_PALETTE;
    }

    public static GitThemePalette darkPalette() {
        return DARK_PALETTE;
    }

    public static GitThemePalette lightPalette() {
        return LIGHT_PALETTE;
    }

    /**
     * Installs both a UIManager lookAndFeel PropertyChangeListener and an override-mode listener.
     * Returns an AutoCloseable handle that cleanly detaches both listeners.
     */
    public static AutoCloseable installLafListener(Runnable onThemeChanged) {
        PropertyChangeListener pcl = evt -> {
            if ("lookAndFeel".equals(evt.getPropertyName())) {
                onThemeChanged.run();
            }
        };
        UIManager.addPropertyChangeListener(pcl);
        THEME_LISTENERS.add(onThemeChanged);
        return () -> {
            UIManager.removePropertyChangeListener(pcl);
            THEME_LISTENERS.remove(onThemeChanged);
        };
    }

    public static Font uiFont(int style, float size) {
        Font base = UIManager.getFont("Label.font");
        if (base == null) {
            base = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        }
        return base.deriveFont(style, size);
    }

    public static Font monoFont(int style, float size) {
        Font base = new Font(Font.MONOSPACED, style, Math.round(size));
        return base.deriveFont(style, size);
    }

    /**
     * Applies the matching RSyntaxTextArea built-in XML theme (dark.xml / default.xml)
     * and aligns editor background, caret line, and selection with this palette.
     */
    public void applyToTextArea(RSyntaxTextArea area) {
        String resource = dark
            ? "/org/fife/ui/rsyntaxtextarea/themes/dark.xml"
            : "/org/fife/ui/rsyntaxtextarea/themes/default.xml";
        try (InputStream in = RSyntaxTextArea.class.getResourceAsStream(resource)) {
            if (in != null) {
                Theme theme = Theme.load(in);
                theme.apply(area);
            }
        } catch (Exception ignored) {
            // Fall back to direct palette styling below
        }
        area.setBackground(surface);
        area.setForeground(text);
        area.setCurrentLineHighlightColor(surfaceHover);
        area.setSelectionColor(selectionBg);
        area.setFadeCurrentLineHighlight(false);
        area.setHighlightCurrentLine(false);
        area.setFont(monoFont(Font.PLAIN, 12f));
    }

    public boolean dark() { return dark; }
    public Color bg() { return bg; }
    public Color surface() { return surface; }
    public Color surfaceElevated() { return surfaceElevated; }
    public Color surfaceHover() { return surfaceHover; }
    public Color selectionBg() { return selectionBg; }
    public Color selectionFg() { return selectionFg; }
    public Color text() { return text; }
    public Color textMuted() { return textMuted; }
    public Color border() { return border; }
    public Color borderSubtle() { return borderSubtle; }
    public Color accent() { return accent; }
    public Color accentBg() { return accentBg; }
    public Color success() { return success; }
    public Color warning() { return warning; }
    public Color warningBg() { return warningBg; }
    public Color warningBorder() { return warningBorder; }
    public Color danger() { return danger; }
    public Color dangerBg() { return dangerBg; }
    public Color dangerBorder() { return dangerBorder; }

    public Color laneColor(int colorIndex) {
        int idx = Math.floorMod(colorIndex, laneColors.length);
        return laneColors[idx];
    }

    public PillColors pillColors(String badgeType) {
        if (badgeType == null) {
            return localBranchPill;
        }
        return switch (badgeType) {
            case "HEAD" -> headPill;
            case "LOCAL_BRANCH" -> localBranchPill;
            case "REMOTE_BRANCH" -> remoteBranchPill;
            case "TAG" -> tagPill;
            case "WORKTREE" -> worktreePill;
            default -> localBranchPill;
        };
    }

    public Color statusColor(String status) {
        if (status == null) return textMuted;
        return switch (status) {
            case "ADDED", "UNTRACKED" -> success;
            case "DELETED", "CONFLICT" -> danger;
            case "MODIFIED", "RENAMED" -> warning;
            default -> textMuted;
        };
    }

    public Color diffAddLineBg() { return diffAddLineBg; }
    public Color diffAddInlineBg() { return diffAddInlineBg; }
    public Color diffDelLineBg() { return diffDelLineBg; }
    public Color diffDelInlineBg() { return diffDelInlineBg; }
    public Color diffModLineBg() { return diffModLineBg; }
    public Color diffPadLineBg() { return diffPadLineBg; }
    public Color editorGutterBg() { return editorGutterBg; }
    public Color editorGutterFg() { return editorGutterFg; }
}
