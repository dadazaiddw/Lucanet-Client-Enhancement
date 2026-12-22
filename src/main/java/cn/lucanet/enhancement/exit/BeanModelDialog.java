package cn.lucanet.enhancement.exit;

import java.awt.*;
import java.awt.event.*;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.*;

import static cn.lucanet.enhancement.exit.BeanModelStyle.*;
import static cn.lucanet.enhancement.exit.CustomJavaModel.call;

/** A single-target dialog becomes a two-step wizard when the user requests both nodes. */
final class BeanModelDialog {
    private final Component section;
    private final Object root,node,context;
    private final BeanModelStore store;
    private final JDialog dialog;
    private final JPanel page=new JPanel(new BorderLayout(0,12));
    private final CardLayout cards=new CardLayout();
    private final JPanel content=new JPanel(cards);
    private final JCheckBox linked=check("");
    private final JButton back=button("上一步",false),accept=button("创建",true);
    private final CustomJavaModel.StatusText message=new CustomJavaModel.StatusText();
    private final BeanForm bean;
    private final JPanel modelPanel=new JPanel(new BorderLayout(0,12));
    private final JTextField tableName=new JTextField(),modelPath=new JTextField();
    private ModelColumns model;
    private JComponent editor;
    private final boolean firstBean;
    private final boolean editing;
    private boolean second;
    private boolean saving;
    private List<Object> savedState;
    private boolean savedOnce;
    private Rectangle restoredBounds;
    private List<String> lastMapping;

    BeanModelDialog(Component section,Object root,Object node)throws Throwable {
        this(section,root,node,false);
    }

    BeanModelDialog(Component section,Object root,Object node,boolean editing)throws Throwable {
        this.section=section;
        this.root=root;
        this.node=node;
        this.editing=editing;
        context=call(section,"getUIContext");
        store=new BeanModelStore(root,context);
        bean=new BeanForm(store.scriptClasses().keySet());
        Window owner=SwingUtilities.getWindowAncestor(section);
        dialog=createDialog(root.getClass().getClassLoader(),context);
        boolean fromTable=BeanModelStore.TABLE.equals(node.getClass().getName());
        boolean fromClass=CustomJavaModel.isClass(node);
        firstBean=editing?fromClass:CustomJavaModel.isFolder(node)||fromTable;
        linked.setVisible(editing||!fromClass&&!fromTable);
        linked.setText(firstBean?"同时创建 Model":"同时创建 Bean");
        linked.addActionListener(event->updateButtons());
        if(editing&&fromClass) {
            bean.edit(new BeanClassEdit(node),BeanModelStore.folderPath(node,false));
        }else if(editing&&fromTable) {
            showModel(ModelColumns.read(node));
            tableName.setEditable(false);
            modelPath.setEditable(false);
        }else if(fromTable) {
            Object metadata=call(node,"getColumnMetaData");
            loadBean(BeanModelStore.label(node),ModelColumns.fields((List<?>)call(metadata,"toColumnList")));
        }else if(fromClass) {
            List<BeanDefinition.Field> fields=new ArrayList<>();
            for(Map<String,String> field:CustomJavaModel.instanceFields(node))
                fields.add(new BeanDefinition.Field(field.get("name"),field.get("type")));
            loadModel((String)call(node,"getJavaClassName"),fields);
        }else if(!firstBean)loadModel("",List.of());
        modelPanel.add(names("表格名称",tableName,modelPath),BorderLayout.NORTH);
        JPanel body=new JPanel(new BorderLayout(0,10));
        body.setBorder(BorderFactory.createEmptyBorder(20,22,18,22));
        content.add(page,"draft");
        JLabel paused=label("已暂停创建。在设置 → 代码中开启辅助编码后，可继续编辑。");
        paused.setHorizontalAlignment(SwingConstants.CENTER);
        content.add(paused,"paused");
        body.add(content);
        JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT,10,0));
        JButton cancel=button("取消",false);
        buttons.add(back);
        buttons.add(cancel);
        buttons.add(accept);
        JPanel footer=new JPanel(new BorderLayout(0,8));
        message.setFont(FONT);
        footer.add(message,BorderLayout.NORTH);
        footer.add(linked,BorderLayout.WEST);
        footer.add(buttons,BorderLayout.EAST);
        body.add(footer,BorderLayout.SOUTH);
        back.addActionListener(event->{
            try {
                commitCurrentPage();
                second=false;
                displayPage();
            }catch(Throwable failure) {showFailure(failure);}
        });
        cancel.addActionListener(event->requestClose());
        accept.addActionListener(event->advance());
        dialog.getContentPane().setLayout(new BorderLayout());
        dialog.getContentPane().add(body);
        dialog.getRootPane().registerKeyboardAction(event->requestClose(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.getRootPane().registerKeyboardAction(event->saveDraft(false),
                KeyStroke.getKeyStroke(KeyEvent.VK_S,InputEvent.CTRL_DOWN_MASK),JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.getRootPane().setDefaultButton(accept);
        dialog.getRootPane().registerKeyboardAction(event->toggleMaximized(),KeyStroke.getKeyStroke(KeyEvent.VK_F11,0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        displayPage();
        Rectangle screen=workArea(owner==null?dialog:owner);
        int width=Math.min(screen.width,Math.max(900,(int)Math.round(screen.width*0.75)));
        int height=Math.min(screen.height,Math.max(540,(int)Math.round(screen.height*0.70)));
        dialog.setResizable(true);
        dialog.setMinimumSize(new Dimension(Math.min(760,width),Math.min(480,height)));
        dialog.setPreferredSize(new Dimension(width,height));
        removeNativeCloseHandler();
        // The native delegate repositions the dialog relative to its owner during the first show.
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) { requestClose(); }
            @Override public void windowOpened(WindowEvent event) {
                dialog.setBounds(screen.x+(screen.width-width)/2,screen.y+(screen.height-height)/2,width,height);
            }
        });
        savedState=snapshot();
    }

    private void removeNativeCloseHandler() {
        for(WindowListener listener:dialog.getWindowListeners()) {
            Class<?> type=listener.getClass();
            if(type!=WindowAdapter.class&&type.getName().startsWith(
                    "com.lucanet.lisa.widgets.service.xwindowservice.swing.")&&type.getName().contains("$"))
                dialog.removeWindowListener(listener);
        }
    }

    // Compare submitted values, not table notifications from focus changes or repaints.
    private List<Object> snapshot()throws Throwable {
        List<Object> state=new ArrayList<>();
        state.add(linked.isSelected());
        if(firstBean||linked.isSelected())state.add(bean.snapshot());
        if(model!=null&&(!firstBean||linked.isSelected())) {
            state.add(tableName.getText());
            state.add(modelPath.getText());
            state.add(model.copyColumns());
        }
        return state;
    }

    private static Rectangle workArea(Window window) {
        GraphicsConfiguration screen=window.getGraphicsConfiguration();
        Rectangle bounds=new Rectangle(screen.getBounds());
        Insets insets=Toolkit.getDefaultToolkit().getScreenInsets(screen);
        bounds.x+=insets.left;
        bounds.y+=insets.top;
        bounds.width-=insets.left+insets.right;
        bounds.height-=insets.top+insets.bottom;
        return bounds;
    }

    private void toggleMaximized() {
        if(restoredBounds==null) {
            restoredBounds=dialog.getBounds();
            dialog.setBounds(workArea(dialog));
        }else {
            dialog.setBounds(restoredBounds);
            restoredBounds=null;
        }
    }

    // DataTypeTreeSelectionField positions its popup through SwingXComponent.getXWindow().
    // Only a dialog built by Lucanet has the XWindowDelegate required by that contract.
    private static JDialog createDialog(ClassLoader loader,Object context)throws Throwable {
        Class<?> factory=Class.forName("ln.ui_x.dialog.DialogBuilder",true,loader);
        Class<?> windowContext=Class.forName("ln.ui_x.dialog.XWindowContext",false,loader);
        Object builder=MethodHandles.lookup().unreflect(factory.getMethod("forSimple",windowContext)).invoke(context);
        call(builder,"owner",context);
        call(builder,"title",BeanModelMenu.text(loader,"新建 Bean / Model"));
        call(builder,"content",CustomJavaModel.create(loader,"com.lucanet.lisa.widgets.LNPanel"));
        call(builder,"modal",true);
        call(builder,"centerToScreen");
        call(builder,"disableCancelOnEscape");
        return (JDialog)call(call(builder,"create"),"getDelegate");
    }

    static JPanel names(String title,JTextField name,JTextField path) {
        JPanel row=new JPanel(new GridBagLayout());
        input(name);
        input(path);
        name.setColumns(8);
        path.setColumns(14);
        GridBagConstraints c=new GridBagConstraints();
        c.insets=new Insets(2,4,2,6);
        c.fill=GridBagConstraints.HORIZONTAL;
        JLabel caption=label(title+" *");
        int captionWidth=caption.getFontMetrics(FONT).stringWidth("Builder 名称 *")+12;
        caption.setPreferredSize(new Dimension(captionWidth,caption.getPreferredSize().height));
        caption.setLabelFor(name);
        row.add(caption,c);
        c.weightx=0.4;
        row.add(name,c);
        c.weightx=0;
        JLabel location=label("路径");
        c.insets=new Insets(2,18,2,0);
        location.setLabelFor(path);
        row.add(location,c);
        c.weightx=0.6;
        c.insets=new Insets(2,10,2,0);
        row.add(path,c);
        return row;
    }

    void show() { dialog.setVisible(true); }

    void updateAvailability(boolean enabled) {
        cards.show(content,enabled?"draft":"paused");
        accept.setEnabled(enabled);
        back.setEnabled(enabled);
        linked.setEnabled(enabled&&!second);
        message.setVisible(enabled);
    }

    private void displayPage() {
        boolean showBean=firstBean!=second;
        page.removeAll();
        page.add(showBean?bean:modelPanel);
        if(editing&&!second)dialog.setTitle(showBean?"修改Class":"修改表格定义");
        else dialog.setTitle(showBean?"新建 Bean":"新建 Model · 表格定义");
        String notice=showBean?"":model.notice();
        new CustomJavaModel.Status(notice,!notice.isEmpty()).show(message);
        updateButtons();
        page.revalidate();
        page.repaint();
        EventQueue.invokeLater(()->(showBean?bean.name:tableName).requestFocusInWindow());
    }

    private void updateButtons() {
        back.setVisible(second);
        linked.setEnabled(!second);
        if(second)accept.setText(editing?"保存并创建":"一起创建");
        else accept.setText(linked.isSelected()?"下一步":editing?"保存":"创建");
    }

    private void loadBean(String name,List<BeanDefinition.Field> fields) {
        for(BeanDefinition.Field field:fields)field.name=identifier(field.name);
        bean.load(identifier(name),fields);
    }

    private static String identifier(String text) {
        StringBuilder value=new StringBuilder();
        text.strip().codePoints().forEach(cp->value.appendCodePoint(Character.isJavaIdentifierPart(cp)?cp:'_'));
        if(value.length()>0&&!Character.isJavaIdentifierStart(value.codePointAt(0)))value.insert(0,'_');
        if(value.length()>0&&!CustomJavaTypes.validName(value.toString()))value.append('_');
        return value.toString();
    }

    private void loadModel(String name,List<BeanDefinition.Field> fields)throws Throwable {
        ModelColumns draft=new ModelColumns();
        draft.name=name;
        for(BeanDefinition.Field field:fields)if(!field.isStatic())draft.add(root.getClass().getClassLoader(),field.name,field.type);
        showModel(draft);
    }

    private void showModel(ModelColumns draft)throws Throwable {
        JComponent component=draft.editor(root,context);
        if(editor!=null)modelPanel.remove(editor);
        model=draft;
        editor=component;
        modelPanel.add(editor);
        tableName.setText(draft.name);
        modelPath.setText(draft.path);
    }

    private boolean nextPage()throws Throwable {
        if(firstBean)store.validateBean(bean.bean);
        else store.validateModel(model);
        String name=firstBean?bean.bean.name:model.name;
        List<BeanDefinition.Field> fields=firstBean?bean.bean.fields:model.fields();
        List<String> mapping=new ArrayList<>();
        mapping.add(name);
        for(BeanDefinition.Field field:fields) {
            if(field.isStatic())continue;
            mapping.add(field.name);
            mapping.add(field.type);
        }
        if(!mapping.equals(lastMapping)) {
            if(lastMapping!=null&&JOptionPane.showConfirmDialog(dialog,"来源名称或字段已变化。根据当前内容重新填写下一页？",
                    "更新关联字段",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return false;
            if(firstBean)loadModel(name,fields);
            else loadBean(name,fields);
            lastMapping=mapping;
        }
        second=true;
        displayPage();
        return true;
    }

    private void advance() {
        if(!second&&linked.isSelected()) {
            try {
                BeanModelMenu.checkTarget(section,root,node);
                commitCurrentPage();
                nextPage();
            }catch(Throwable failure) {showFailure(failure);}
            return;
        }
        saveDraft(true);
    }

    private void commitCurrentPage()throws Throwable {
        if(firstBean!=second)bean.commit();
        else {
            ModelColumns.commit(editor);
            model.name=tableName.getText().strip();
            model.path=modelPath.getText().strip();
        }
    }

    private void requestClose() {
        if(saving)return;
        try {
            commitCurrentPage();
            if(savedState.equals(snapshot())) {
                dialog.dispose();
                return;
            }
        }catch(Throwable failure) {
            // A rejected cell must still allow the user to discard or resume editing.
            showFailure(failure);
        }
        try {
            closeWithChoice(showClosePrompt());
        }catch(Throwable failure) {
            EnhancementLog.error("BEAN_MODEL_CLOSE_PROMPT_FAILED",failure);
            new CustomJavaModel.Status("无法打开保存确认窗口，请继续编辑。",true).show(message);
        }
    }

    private int showClosePrompt()throws Throwable {
        JDialog prompt=createDialog(root.getClass().getClassLoader(),context);
        prompt.setTitle("关闭");
        prompt.setResizable(false);
        JPanel body=new JPanel(new BorderLayout(0,20));
        body.setBorder(BorderFactory.createEmptyBorder(20,24,18,24));
        JPanel question=new JPanel(new FlowLayout(FlowLayout.LEFT,14,0));
        question.setOpaque(false);
        JLabel icon=new JLabel(questionIcon());
        JLabel text=label("您希望保存所有改动吗？");
        text.setFont(FONT);
        question.add(icon);
        question.add(text);
        body.add(question,BorderLayout.CENTER);
        JButton cancel=button("取消",false);
        cancel.setForeground(ACCENT);
        cancel.setBorderPainted(false);
        cancel.setContentAreaFilled(false);
        cancel.setBorder(BorderFactory.createEmptyBorder(7,17,7,17));
        JButton no=button("否",false);
        no.setForeground(ACCENT);
        no.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ACCENT),
                BorderFactory.createEmptyBorder(6,17,6,17)));
        JButton yes=button("是",true);
        JPanel choices=new JPanel(new FlowLayout(FlowLayout.CENTER,10,0));
        choices.setOpaque(false);
        choices.add(cancel);
        choices.add(no);
        choices.add(yes);
        body.add(choices,BorderLayout.SOUTH);
        prompt.setContentPane(body);
        prompt.getRootPane().putClientProperty("closeChoice",-1);
        prompt.getRootPane().setDefaultButton(yes);
        cancel.addActionListener(event->finishClosePrompt(prompt,0));
        no.addActionListener(event->finishClosePrompt(prompt,1));
        yes.addActionListener(event->finishClosePrompt(prompt,2));
        prompt.getRootPane().registerKeyboardAction(event->finishClosePrompt(prompt,0),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_IN_FOCUSED_WINDOW);
        prompt.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                finishClosePrompt(prompt,0);
            }
        });
        prompt.setSize(new Dimension(480,190));
        prompt.setLocationRelativeTo(dialog);
        prompt.setVisible(true);
        return (Integer)prompt.getRootPane().getClientProperty("closeChoice");
    }

    private static void finishClosePrompt(JDialog prompt,int choice) {
        prompt.getRootPane().putClientProperty("closeChoice",choice);
        prompt.dispose();
    }

    void closeWithChoice(int choice) {
        if(choice==1)dialog.dispose();
        else if(choice==2)saveDraft(true);
    }

    private void saveDraft(boolean close) {
        if(saving)return;
        saving=true;
        accept.setEnabled(false);
        boolean originalPage=second;
        try {
            BeanModelMenu.checkTarget(section,root,node);
            commitCurrentPage();
            if(savedOnce&&savedState.equals(snapshot())) {
                if(close)dialog.dispose();
                return;
            }
            if(!second&&linked.isSelected()) {
                if(!nextPage())return;
                commitCurrentPage();
            }
            BeanDefinition beanToCreate=firstBean||second?bean.bean:null;
            ModelColumns tableToCreate=!firstBean||second?model:null;
            if(!store.save(beanToCreate,tableToCreate,this::confirmOverwrite))return;
            savedState=snapshot();
            savedOnce=true;
            try {
                call(section,"structureChanged",true);
                call(section,"refreshDetailPanel");
            }catch(Throwable failure){EnhancementLog.error("BEAN_MODEL_REFRESH_FAILED",failure);}
            if(close)dialog.dispose();
            else if(second!=originalPage) {
                second=originalPage;
                displayPage();
            }
        }catch(Throwable failure) {
            showFailure(failure);
        }finally {
            saving=false;
            accept.setEnabled(CustomJavaTypes.isEnabled());
        }
    }

    private void showFailure(Throwable failure) {
        if(!(failure instanceof IllegalArgumentException)||failure.getSuppressed().length>0)
            EnhancementLog.error("BEAN_MODEL_CREATE_FAILED",failure);
        String text=failure.getMessage();
        if(text==null||text.isBlank())text="创建失败："+failure.getClass().getSimpleName();
        if(failure.getSuppressed().length>0)text+="。部分操作无法撤回，请检查脚本树。";
        new CustomJavaModel.Status(text,true).show(message);
    }

    private boolean confirmOverwrite(List<String> targets)throws Throwable {
        JDialog prompt=new JDialog(dialog,"确认覆盖",true);
        prompt.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel body=new JPanel(new BorderLayout(0,16));
        body.setBorder(BorderFactory.createEmptyBorder(22,24,20,24));
        JTextArea description=new JTextArea("以下元素已存在。覆盖将删除原元素及其内容，再按当前设置重新生成。\n\n"
                +String.join("\n",targets));
        description.setFont(FONT);
        description.setForeground(INK);
        description.setEditable(false);
        description.setLineWrap(true);
        description.setBackground(body.getBackground());
        description.setCaretPosition(0);
        Rectangle screen=workArea(dialog);
        int width=Math.min(640,Math.max(260,screen.width-120));
        description.setSize(width-24,Short.MAX_VALUE);
        int height=Math.min(screen.height/2,Math.max(125,description.getPreferredSize().height+16));
        JScrollPane scroll=new JScrollPane(description);
        scroll.setBorder(null);
        scroll.setPreferredSize(new Dimension(width,height));
        body.add(scroll);
        JButton cancel=button("取消",false),overwrite=button("覆盖并重新生成",true);
        JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT,8,0));
        buttons.add(cancel);
        buttons.add(overwrite);
        body.add(buttons,BorderLayout.SOUTH);
        prompt.setContentPane(body);
        prompt.getRootPane().setDefaultButton(cancel);
        cancel.addActionListener(event->prompt.dispose());
        overwrite.addActionListener(event->{
            prompt.getRootPane().putClientProperty("confirmed",true);
            prompt.dispose();
        });
        prompt.getRootPane().registerKeyboardAction(event->prompt.dispose(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        prompt.pack();
        prompt.setMinimumSize(prompt.getSize());
        prompt.setLocationRelativeTo(dialog);
        prompt.setVisible(true);
        if(!Boolean.TRUE.equals(prompt.getRootPane().getClientProperty("confirmed")))return false;
        BeanModelMenu.checkTarget(section,root,node);
        return true;
    }
}
