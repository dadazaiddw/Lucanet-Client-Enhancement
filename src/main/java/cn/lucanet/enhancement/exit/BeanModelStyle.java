package cn.lucanet.enhancement.exit;

import java.awt.*;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.plaf.basic.BasicButtonUI;

/** Local styles for the wizard. The native Model list owns its own UI scaling. */
final class BeanModelStyle {
    static final Color INK=new Color(0x092C46);
    static final Color HEADER=new Color(0x36566A);
    static final Color LINE=new Color(0xBECDD8);
    static final Color SELECTED=new Color(0xD3E9F0);
    static final Color ACCENT=new Color(0x8A42DE);
    static final Border CELL_FOCUS=BorderFactory.createLineBorder(ACCENT,2);
    static final Font FONT=UIManager.getFont("Label.font").deriveFont(Font.PLAIN,18f);
    private static final Icon CHECK=new CheckIcon();

    private BeanModelStyle() {}

    static Border fieldBorder(boolean focused,boolean arrow) {
        int right=arrow?30:9;
        if(!focused)return BorderFactory.createEmptyBorder(0,9,0,right);
        return BorderFactory.createCompoundBorder(CELL_FOCUS,BorderFactory.createEmptyBorder(0,7,0,right-2));
    }

    static JLabel label(String text) {
        JLabel label=new JLabel(text);
        label.setFont(FONT);
        label.setForeground(INK);
        return label;
    }

    static void input(JTextField field) {
        field.setFont(FONT);
        field.setForeground(INK);
        field.setBackground(Color.WHITE);
        field.setSelectionColor(SELECTED);
        field.setSelectedTextColor(INK);
        field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE),
                BorderFactory.createEmptyBorder(6,9,6,9)));
    }

    static JCheckBox check(String text) {
        JCheckBox box=new JCheckBox(text);
        box.setOpaque(false);
        box.setFont(FONT);
        box.setForeground(INK);
        box.setIcon(CHECK);
        box.setDisabledIcon(CHECK);
        box.setDisabledSelectedIcon(CHECK);
        box.setIconTextGap(9);
        return box;
    }

    static JButton button(String title,boolean primary) {
        JButton button=new JButton(title);
        button.setUI(new BasicButtonUI());
        button.setFont(FONT);
        button.setForeground(primary?Color.WHITE:INK);
        button.setBackground(primary?ACCENT:Color.WHITE);
        button.setOpaque(true);
        button.setRolloverEnabled(true);
        button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(primary?ACCENT:LINE),
                BorderFactory.createEmptyBorder(6,17,6,17)));
        button.getModel().addChangeListener(event->{
            boolean hover=button.getModel().isRollover()||button.getModel().isPressed();
            if(primary)button.setBackground(hover?ACCENT.darker():ACCENT);
            else button.setBackground(hover?SELECTED:Color.WHITE);
        });
        return button;
    }

    static Icon questionIcon() { return new QuestionIcon(); }

    private static final class CheckIcon implements Icon {
        @Override public int getIconWidth() { return 19; }
        @Override public int getIconHeight() { return 19; }
        @Override public void paintIcon(Component component,Graphics graphics,int x,int y) {
            JCheckBox box=(JCheckBox)component;
            Graphics2D g=(Graphics2D)graphics.create();
            g.translate(x,y);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            Color accent=box.isEnabled()?ACCENT:LINE;
            g.setColor(box.isSelected()?accent:Color.WHITE);
            g.fillRoundRect(0,0,18,18,5,5);
            g.setColor(box.isSelected()||box.isFocusOwner()?accent:new Color(0x94AABA));
            g.drawRoundRect(0,0,18,18,5,5);
            if(box.isSelected()) {
                g.setColor(Color.WHITE);
                g.setStroke(new BasicStroke(2.3f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                g.drawPolyline(new int[]{4,8,14},new int[]{9,13,5},3);
            }
            g.dispose();
        }
    }

    private static final class QuestionIcon implements Icon {
        @Override public int getIconWidth() { return 48; }
        @Override public int getIconHeight() { return 48; }
        @Override public void paintIcon(Component component,Graphics graphics,int x,int y) {
            Graphics2D g=(Graphics2D)graphics.create();
            g.translate(x,y);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(0x5E7D8D));
            g.setStroke(new BasicStroke(4f));
            g.drawOval(3,3,42,42);
            g.setFont(FONT.deriveFont(Font.BOLD,30f));
            FontMetrics metrics=g.getFontMetrics();
            String mark="?";
            g.drawString(mark,(48-metrics.stringWidth(mark))/2,35);
            g.dispose();
        }
    }
}
