package cn.lucanet.enhancement.exit;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.text.JTextComponent;

/** Uses only verified native UI actions; their enablement and original listeners remain authoritative. */
final class JavaNativeCommands {
    static boolean run(JTextComponent text,boolean task){
        Window window=SwingUtilities.getWindowAncestor(text);if(window==null)return false;
        try{
            JavaEditorContext context=new JavaEditorContext(text);ClassLoader loader=context.editor==null?text.getClass().getClassLoader():context.editor.getClass().getClassLoader();
            boolean platform;
            try{Class.forName("com.lucanet.common.dom.base.section.platform.DebugExecutionHandle",false,loader);platform=true;}catch(ClassNotFoundException absent){platform=false;}
            String name="com.lucanet.common.dom.script.ScriptDesignerSectionConfig$"+(platform?(task?"g":"f"):(task?"e":"d"));
            List<AbstractButton> targets=new ArrayList<>();collect(window,name,targets);if(targets.size()!=1)return false;
            // Reflection and context lookup have returned before the native listener is invoked.
            targets.get(0).doClick(0);return true;
        }catch(ThreadDeath|VirtualMachineError fatal){throw fatal;}catch(Throwable unavailable){EnhancementLog.error("JAVA_NATIVE_RUN_UNAVAILABLE",unavailable);return false;}
    }
    private static void collect(Component component,String name,List<AbstractButton> result){
        if(component instanceof AbstractButton){AbstractButton button=(AbstractButton)component;if(button.isShowing()&&button.isEnabled()){
            boolean match=button.getAction()!=null&&button.getAction().getClass().getName().equals(name);
            for(ActionListener listener:button.getActionListeners())if(listener.getClass().getName().equals(name))match=true;
            if(match)result.add(button);
        }}
        if(component instanceof Container)for(Component child:((Container)component).getComponents())collect(child,name,result);
    }
}
