package io.rungsmith.ignition.gitstudio.designer.ui;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;

/** Inline status strip used for toasts, sensitive-file warnings and merge-state notices. */
public final class Banner extends JPanel implements Themed {

    public enum Kind { NEUTRAL, INFO, SUCCESS, WARNING, DANGER }

    private final JLabel iconLabel = new JLabel();
    private final JLabel textLabel = new JLabel();
    private final JPanel trailing = Ui.panel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0), Ui.Surface.NONE);
    private Kind kind;
    private boolean bordered = true;

    public Banner(Kind kind) {
        super(new BorderLayout(10, 0));
        this.kind = kind == null ? Kind.NEUTRAL : kind;
        add(iconLabel, BorderLayout.WEST);
        add(textLabel, BorderLayout.CENTER);
        add(trailing, BorderLayout.EAST);
        applyTheme();
    }

    public Banner flat() {
        this.bordered = false;
        applyTheme();
        return this;
    }

    public JPanel trailing() {
        return trailing;
    }

    public Kind getKind() {
        return kind;
    }

    public void setKind(Kind kind) {
        this.kind = kind == null ? Kind.NEUTRAL : kind;
        applyTheme();
    }

    public void setText(String text) {
        textLabel.setText(text == null ? "" : text);
        textLabel.setToolTipText(text == null || text.isEmpty() ? null : text);
    }

    public String getText() {
        return textLabel.getText();
    }

    private Color accent(GitThemePalette p) {
        return switch (kind) {
            case SUCCESS -> p.success();
            case WARNING -> p.warning();
            case DANGER -> p.danger();
            case INFO -> p.accent();
            default -> p.textMuted();
        };
    }

    private Color background(GitThemePalette p) {
        return switch (kind) {
            case SUCCESS -> Ui.blend(p.success(), p.surface(), 0.12f);
            case WARNING -> p.warningBg();
            case DANGER -> p.dangerBg();
            case INFO -> p.accentBg();
            default -> p.surfaceElevated();
        };
    }

    private Color border(GitThemePalette p) {
        return switch (kind) {
            case SUCCESS -> Ui.blend(p.success(), p.surface(), 0.45f);
            case WARNING -> p.warningBorder();
            case DANGER -> p.dangerBorder();
            case INFO -> Ui.blend(p.accent(), p.surface(), 0.45f);
            default -> p.border();
        };
    }

    private Icon icon(GitThemePalette p) {
        Color c = accent(p);
        return switch (kind) {
            case WARNING, DANGER -> GitIcons.warning(14, c);
            case SUCCESS -> GitIcons.commit(14, c);
            case INFO -> GitIcons.refresh(14, c);
            default -> GitIcons.branch(14, c);
        };
    }

    @Override
    public void applyTheme() {
        GitThemePalette p = GitThemePalette.current();
        setOpaque(true);
        setBackground(background(p));
        setBorder(BorderFactory.createCompoundBorder(
            bordered ? Ui.bottomLine(border(p)) : BorderFactory.createEmptyBorder(),
            Ui.pad(6, 12, 6, 10)));
        trailing.setOpaque(false);
        Ui.applyChildren(trailing);
        iconLabel.setIcon(icon(p));
        textLabel.setForeground(kind == Kind.NEUTRAL ? p.textMuted() : accent(p));
        textLabel.setFont(GitThemePalette.uiFont(Font.PLAIN, 12f));
        repaint();
    }
}
