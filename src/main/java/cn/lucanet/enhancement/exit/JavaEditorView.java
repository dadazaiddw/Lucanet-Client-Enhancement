package cn.lucanet.enhancement.exit;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.text.JTextComponent;

/** Reversible expansion inside the script's own window, retaining the native component tree. */
final class JavaEditorView implements AutoCloseable {
    static final String EXPANDED="lucanet.java.expanded";
    static final String ORIGINAL_PARENT="lucanet.java.originalParent";
    private final JTextComponent text;
    private final MouseWheelListener wheel=this::wheel;
    private JComponent surface;private JRootPane root;private JLayeredPane layers;
    private Container parent;private Component placeholder;private JPanel cover;
    private Rectangle bounds;private int index,layer;private Object constraints;
    private final ComponentAdapter resize=new ComponentAdapter(){@Override public void componentResized(ComponentEvent e){fit();}};
    private Font originalFont;private double wheelRemainder;private boolean closed;
    private final JScrollPane scroller;private final MouseWheelListener[] scrolling;
    JavaEditorView(JTextComponent text){this.text=text;originalFont=text.getFont();text.addMouseWheelListener(wheel);scroller=(JScrollPane)SwingUtilities.getAncestorOfClass(JScrollPane.class,text);scrolling=scroller==null?new MouseWheelListener[0]:scroller.getMouseWheelListeners();if(scroller!=null){for(MouseWheelListener listener:scrolling)scroller.removeMouseWheelListener(listener);scroller.addMouseWheelListener(wheel);}}
    void wheel(MouseWheelEvent event){
        if(closed)return;
        if(!event.isControlDown()||event.isAltDown()||event.isMetaDown()||!text.isEditable()||!text.isEnabled()){
            if(scroller!=null){Point point=SwingUtilities.convertPoint(event.getComponent(),event.getPoint(),scroller);MouseWheelEvent forwarded=new MouseWheelEvent(scroller,event.getID(),event.getWhen(),event.getModifiersEx(),point.x,point.y,event.getXOnScreen(),event.getYOnScreen(),event.getClickCount(),event.isPopupTrigger(),event.getScrollType(),event.getScrollAmount(),event.getWheelRotation(),event.getPreciseWheelRotation());for(MouseWheelListener listener:scrolling)listener.mouseWheelMoved(forwarded);if(forwarded.isConsumed())event.consume();}return;
        }
        wheelRemainder-=event.getPreciseWheelRotation();int steps=(int)wheelRemainder;wheelRemainder-=steps;
        if(steps!=0){float size=Math.max(8,Math.min(72,text.getFont().getSize2D()+steps));text.setFont(text.getFont().deriveFont(size));text.revalidate();text.repaint();}
        event.consume();
    }
    boolean expanded(){return cover!=null;}
    void toggle(){if(closed)return;if(expanded()){restore();return;}root=SwingUtilities.getRootPane(text);if(root==null)return;
        JScrollPane scroll=(JScrollPane)SwingUtilities.getAncestorOfClass(JScrollPane.class,text);surface=scroll==null?text:scroll;
        // Lucanet wraps RTextScrollPane in OverlayLayoutManager. That layout keeps direct
        // references to both children and explicitly throws from removeLayoutComponent.
        // Move the entire overlay out of SyntaxTextArea's BorderLayout instead.
        Container wrapper=surface.getParent();
        if(wrapper instanceof JComponent&&wrapper.getLayout()!=null&&
                wrapper.getLayout().getClass().getName().equals("com.lucanet.lisa.widgets.panel.OverlayLayoutManager"))surface=(JComponent)wrapper;
        parent=surface.getParent();if(parent==null)return;layers=root.getLayeredPane();bounds=surface.getBounds();index=parent.getComponentZOrder(surface);constraints=null;
        text.putClientProperty(ORIGINAL_PARENT,parent);
        LayoutManager layout=parent.getLayout();
        if(layout instanceof BorderLayout)constraints=((BorderLayout)layout).getConstraints(surface);
        else if(layout instanceof GridBagLayout)constraints=((GridBagLayout)layout).getConstraints(surface);
        // A placeholder keeps arbitrary native/custom layout constraints attached to the same slot.
        placeholder=new JPanel();placeholder.setPreferredSize(surface.getPreferredSize());placeholder.setMinimumSize(surface.getMinimumSize());placeholder.setBounds(bounds);
        if(parent instanceof JViewport)((JViewport)parent).setView(placeholder);
        else if(parent instanceof JSplitPane){JSplitPane split=(JSplitPane)parent;layer=split.getDividerLocation();if(split.getLeftComponent()==surface){constraints="left";split.setLeftComponent(placeholder);}else{constraints="right";split.setRightComponent(placeholder);}}
        else {parent.remove(surface);parent.add(placeholder,constraints,index);}
        text.putClientProperty(EXPANDED,Boolean.TRUE);
        cover=new JPanel(new BorderLayout());cover.setName("lucanetJavaExpandedEditor");cover.add(surface);layers.add(cover,JLayeredPane.MODAL_LAYER);layers.addComponentListener(resize);fit();text.requestFocusInWindow();
    }
    private void fit(){if(cover!=null){cover.setBounds(0,0,layers.getWidth(),layers.getHeight());cover.revalidate();cover.repaint();}}
    void restore(){if(cover==null)return;cover.remove(surface);layers.removeComponentListener(resize);layers.remove(cover);
        if(parent instanceof JViewport)((JViewport)parent).setView(surface);
        else if(parent instanceof JSplitPane){JSplitPane split=(JSplitPane)parent;if("left".equals(constraints))split.setLeftComponent(surface);else split.setRightComponent(surface);split.setDividerLocation(layer);}
        else{parent.remove(placeholder);parent.add(surface,constraints,Math.min(index,parent.getComponentCount()));surface.setBounds(bounds);}
        parent.revalidate();parent.repaint();layers.revalidate();layers.repaint();cover=null;root=null;layers=null;parent=null;placeholder=null;surface=null;text.putClientProperty(EXPANDED,null);text.putClientProperty(ORIGINAL_PARENT,null);text.requestFocusInWindow();
    }
    @Override public void close(){if(closed)return;closed=true;restore();text.removeMouseWheelListener(wheel);if(scroller!=null){scroller.removeMouseWheelListener(wheel);for(MouseWheelListener listener:scrolling)scroller.addMouseWheelListener(listener);}if(originalFont!=null)text.setFont(originalFont);}
}
