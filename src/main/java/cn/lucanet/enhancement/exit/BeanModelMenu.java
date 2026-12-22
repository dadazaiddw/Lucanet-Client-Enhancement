package cn.lucanet.enhancement.exit;

import java.awt.Component;
import java.awt.EventQueue;
import java.awt.event.ActionEvent;
import java.lang.invoke.MethodHandles;
import java.util.*;
import javax.swing.*;

import static cn.lucanet.enhancement.exit.CustomJavaModel.*;

/** Native creation, editing and conversion actions share the same wizard. */
final class BeanModelMenu {
    static final String KEY="cn.lucanet.enhancement.beanModel.menu";
    private static final Set<Object> actions=Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<BeanModelDialog> drafts=new HashSet<>();
    private static final String NEW_MENU="com.lucanet.common.dom.base.section.DOMUserActions$NewNodeUserActionList";

    private BeanModelMenu() {}

    static void append(Object menu,Object[] args) {
        if(menu==null||!CustomJavaTypes.isEnabled()||!EventQueue.isDispatchThread())return;
        Object section=args[0],node=args[1];
        if(node==null)return;
        String kind=node.getClass().getName();
        String label;
        if(NEW_MENU.equals(menu.getClass().getName())) {
            if(isFolder(node))label="Bean";
            else if(BeanModelStore.isModelFolder(node))label="Model";
            else return;
        } else {
            if(isClass(node))label="生成 Model";
            else if(BeanModelStore.TABLE.equals(kind))label="生成 Bean";
            else return;
        }
        try {
            if(!CustomJavaTypes.usable(section))return;
            Object root=call(section,"getCurrentDOMRoot");
            if(root==null||root!=call(node,"getDOMRootNode"))return;
            if(isClass(node))addAction(menu,section,root,node,"修改Class",true);
            else if(BeanModelStore.TABLE.equals(kind))addAction(menu,section,root,node,"修改表格定义",true);
            addAction(menu,section,root,node,label,false);
        }catch(Throwable failure){EnhancementLog.error("BEAN_MODEL_MENU_FAILED",failure);}
    }

    private static void addAction(Object menu,Object section,Object root,Object node,String label,boolean edit)throws Throwable {
        Action action=new AbstractAction(label) {
            @Override public void actionPerformed(ActionEvent event) {
                EventQueue.invokeLater(()->open(section,root,node,edit));
            }
        };
        Object item=nativeAction(node.getClass().getClassLoader(),call(section,"getUIContext"),label,action);
        call(menu,"add",item);
        actions.add(item);
    }

    static void updateAvailability(boolean enabled) {
        for(Object action:new ArrayList<>(actions))try {
            call(action,"setVisible",enabled);
            call(action,"setEnabled",enabled);
        }catch(Throwable failure){EnhancementLog.error("BEAN_MODEL_ACTION_UPDATE_FAILED",failure);}
        for(BeanModelDialog dialog:new ArrayList<>(drafts))dialog.updateAvailability(enabled);
    }

    static Object nativeAction(ClassLoader loader,Object context,String label,Action action)throws Throwable {
        return create(loader,"com.lucanet.lisa.useraction.UserActionWrapper",context,text(loader,label),action);
    }

    static Object text(ClassLoader loader,String label)throws Throwable {
        Class<?> text=Class.forName("ln.base_data.text.Text",true,loader);
        return MethodHandles.lookup().unreflect(text.getMethod("valueOf",CharSequence.class)).invoke(label);
    }

    static void checkTarget(Object section,Object root,Object node)throws Throwable {
        if(!CustomJavaTypes.isEnabled()||!FeatureSettings.javaEditorAssist())
            throw new IllegalStateException("请在设置 → 代码中开启辅助编码。");
        if(!CustomJavaTypes.usable(section)||root!=call(section,"getCurrentDOMRoot")
                ||root!=call(node,"getDOMRootNode"))
            throw new IllegalStateException("脚本已切换、节点已删除或当前不可编辑，请重新打开创建窗口。");
    }

    private static void open(Object section,Object root,Object node,boolean edit) {
        try {
            checkTarget(section,root,node);
            BeanModelDialog dialog=new BeanModelDialog((Component)section,root,node,edit);
            drafts.add(dialog);
            try {dialog.show();}finally {drafts.remove(dialog);}
        }catch(Throwable failure) {
            EnhancementLog.error("BEAN_MODEL_OPEN_FAILED",failure);
            JOptionPane.showMessageDialog(section instanceof Component?(Component)section:null,
                    failure.getMessage(),"新建 Bean / Model",JOptionPane.ERROR_MESSAGE);
        }
    }
}
