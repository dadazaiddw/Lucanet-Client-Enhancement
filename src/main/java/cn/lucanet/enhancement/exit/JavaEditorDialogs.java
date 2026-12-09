package cn.lucanet.enhancement.exit;

import java.awt.*;
import javax.swing.*;

/** Sizes Java command dialogs from their ordinary Swing layout on the editor's monitor. */
final class JavaEditorDialogs {
    private static final float SCALE=1.5f;
    private static final String BASE_FONT="lucanet.java.dialogBaseFont";
    private static final String CONFIGURED_FONT="lucanet.java.dialogConfiguredFont";

    static void fit(JDialog dialog,Component anchor,Dimension original,int configuredFont){
        dialog.getRootPane().putClientProperty(CONFIGURED_FONT,configuredFont);
        fonts(dialog.getContentPane(),configuredFont,1);
        dialog.pack();
        Dimension baseline=original==null?dialog.getSize():original;
        fonts(dialog.getContentPane(),configuredFont,SCALE);
        int width=Math.round(baseline.width*SCALE),height=Math.round(baseline.height*SCALE);
        GraphicsConfiguration screen=anchor.getGraphicsConfiguration();
        if(screen==null)screen=dialog.getGraphicsConfiguration();
        Rectangle area=new Rectangle(screen.getBounds());
        Insets reserved=Toolkit.getDefaultToolkit().getScreenInsets(screen);
        area.x+=reserved.left;
        area.y+=reserved.top;
        area.width-=reserved.left+reserved.right;
        area.height-=reserved.top+reserved.bottom;
        dialog.setSize(Math.min(width,area.width),Math.min(height,area.height));
        dialog.setLocationRelativeTo(anchor);
        dialog.setLocation(Math.max(area.x,Math.min(dialog.getX(),area.x+area.width-dialog.getWidth())),
                Math.max(area.y,Math.min(dialog.getY(),area.y+area.height-dialog.getHeight())));
        dialog.validate();
    }

    static int configuredFont(JDialog dialog,int fallback){
        Object size=dialog.getRootPane().getClientProperty(CONFIGURED_FONT);
        return size instanceof Integer?(Integer)size:fallback;
    }

    private static void fonts(Component component,int configuredFont,float scale){
        if(component instanceof JComponent){
            JComponent child=(JComponent)component;
            Font baseline=(Font)child.getClientProperty(BASE_FONT);
            if(baseline==null&&child.isFontSet()){
                baseline=child.getFont();
                child.putClientProperty(BASE_FONT,baseline);
            }
            if(baseline!=null){
                float size=configuredFont>0?configuredFont:baseline.getSize2D();
                child.setFont(baseline.deriveFont(size*scale));
            }
        }
        if(component instanceof Container)for(Component child:((Container)component).getComponents())fonts(child,configuredFont,scale);
    }
}
